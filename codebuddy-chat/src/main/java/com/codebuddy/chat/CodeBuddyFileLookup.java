package com.codebuddy.chat;

import static java.lang.System.Logger.Level.INFO;
import static java.lang.System.Logger.Level.WARNING;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/** Reads an uploaded file through a disposable ACP session and returns one answer. */
public final class CodeBuddyFileLookup {
    private static final System.Logger LOG = System.getLogger(CodeBuddyFileLookup.class.getName());
    private static final Pattern EXTENSION = Pattern.compile("\\.[A-Za-z0-9]{1,12}$");

    private final CodeBuddyAcp acp;
    private final CodeBuddyHttp http;

    public CodeBuddyFileLookup(CodeBuddyAcp acp) {
        this.acp = acp;
        this.http = acp.http;
    }

    public String lookup(String employeeId, String originalName, byte[] bytes, String instructions) throws IOException {
        acp.lock();
        try {
            var workspace = CodeBuddyWorkspace.open(http, employeeId);
            var extension = EXTENSION.matcher(originalName == null ? "" : originalName);
            String name = "upload-" + UUID.randomUUID();
            if (extension.find()) {
                name += extension.group().toLowerCase(Locale.ROOT);
            }

            try (var lookup = new Lookup(workspace, name)) {
                String uploadRoute = "/api/v1/files/upload?path=" + encode(lookup.path);
                LOG.log(INFO, "CodeBuddy upload started file={0} url={1} path={2} bytes={3}",
                        name, http.endpoint(uploadRoute), lookup.path, bytes.length);
                http.readJson("POST", uploadRoute, bytes);
                LOG.log(INFO, "CodeBuddy upload completed file={0}", name);
                String prompt = "仅读取当前工作目录中的文件 %s。%s".formatted(name, instructions);
                return lookup.ask(prompt);
            } catch (IOException | RuntimeException failure) {
                LOG.log(WARNING, "CodeBuddy file lookup or cleanup failed file={0}", name);
                throw failure;
            }
        } finally {
            acp.unlock();
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private final class Lookup implements AutoCloseable {
        private final String fileName;
        private final String directory;
        private final String path;
        private CodeBuddyAcp.Connection connection;
        private String sessionId;
        private boolean promptPending;

        private Lookup(CodeBuddyWorkspace workspace, String fileName) {
            this.fileName = fileName;
            this.directory = workspace.directory();
            this.path = workspace.resolve(fileName);
        }

        private String ask(String prompt) throws IOException {
            connection = acp.connect();
            connection.initialize("codebuddy-file-lookup");
            sessionId = connection.newSession(directory);
            LOG.log(INFO, "CodeBuddy ACP session created file={0} sessionId={1} cwd={2}",
                    fileName, sessionId, directory);
            connection.setMode(sessionId, "dontAsk");

            var answer = new StringBuilder();
            promptPending = true;
            LOG.log(INFO, "CodeBuddy ACP prompt file={0} sessionId={1} prompt={2}",
                    fileName, sessionId, prompt.replace("\r", "").replace('\n', ' ').strip());
            long started = System.nanoTime();
            String reason = connection.prompt(sessionId, prompt, update -> collectAnswer(answer, update));
            promptPending = false;
            String result = answer.toString().strip();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            LOG.log(INFO, "CodeBuddy ACP prompt finished file={0} sessionId={1} stopReason={2} answerLength={3} elapsedMs={4}",
                    fileName, sessionId, reason, result.length(), elapsedMs);
            if (!"end_turn".equals(reason)) {
                throw new IOException("CodeBuddy file lookup ended with " + reason);
            }
            if (result.isEmpty()) {
                throw new IOException("CodeBuddy file lookup returned no answer");
            }
            return result;
        }

        @Override
        public void close() throws IOException {
            boolean interrupted = Thread.interrupted();
            try {
                if (connection != null) {
                    try {
                        connection.close();
                    } catch (IOException failure) {
                        if (!promptPending) {
                            try {
                                cleanUp();
                            } catch (IOException | RuntimeException cleanupFailure) {
                                failure.addSuppressed(cleanupFailure);
                            }
                        }
                        throw failure;
                    }
                }
                cleanUp();
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private void cleanUp() throws IOException {
            try {
                deleteSession();
            } catch (IOException | RuntimeException sessionFailure) {
                if (!promptPending) {
                    try {
                        removeFile();
                    } catch (IOException | RuntimeException fileFailure) {
                        sessionFailure.addSuppressed(fileFailure);
                    }
                }
                throw sessionFailure;
            }
            removeFile();
        }

        private void deleteSession() throws IOException {
            if (sessionId == null) {
                return;
            }
            String route = "/api/v1/sessions/" + encode(sessionId) + "?cwd=" + encode(directory);
            var response = http.request("DELETE", route, null, Map.of(), CodeBuddyHttp.JSON);
            try {
                int status = response.getResponseCode();
                if (status == 404) {
                    LOG.log(INFO, "CodeBuddy ACP session already absent file={0} sessionId={1}", fileName, sessionId);
                } else {
                    CodeBuddyHttp.requireSuccess(status);
                    LOG.log(INFO, "CodeBuddy ACP session deleted file={0} sessionId={1}", fileName, sessionId);
                }
            } finally {
                response.disconnect();
            }
        }

        private void removeFile() throws IOException {
            try {
                http.readJson("POST", "/api/v1/fs/remove", Map.of("path", path));
                LOG.log(INFO, "CodeBuddy uploaded file deleted file={0} path={1}", fileName, path);
            } catch (CodeBuddyHttp.HttpFailure failure) {
                if (failure.status != 404) {
                    throw failure;
                }
                LOG.log(INFO, "CodeBuddy uploaded file already absent file={0} path={1}", fileName, path);
            }
        }
    }

    private static void collectAnswer(StringBuilder answer, JsonNode update) {
        switch (update.path("sessionUpdate").asString()) {
            case "agent_message_chunk" -> answer.append(update.path("content").path("text").asString(""));
            case "tool_call" -> answer.setLength(0);
            default -> { }
        }
    }
}
