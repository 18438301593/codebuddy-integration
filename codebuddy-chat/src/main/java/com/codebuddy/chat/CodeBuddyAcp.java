package com.codebuddy.chat;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;

/** Shared ACP transport for clients using the same CodeBuddy gateway. */
public final class CodeBuddyAcp {
    private static final String ACP = "/api/v1/acp";
    private static final String STREAM = "application/json, text/event-stream";
    private static final Consumer<JsonNode> IGNORE_UPDATES = update -> { };

    final CodeBuddyHttp http;
    private final ReentrantLock turns = new ReentrantLock(true);

    public CodeBuddyAcp(CodeBuddyConfig config) {
        http = new CodeBuddyHttp(config);
    }

    boolean busy() {
        return turns.isLocked();
    }

    void lock() throws IOException {
        // Overlapping ACP turns on the same gateway can leave one prompt stalled.
        try {
            turns.lockInterruptibly();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for CodeBuddy", interrupted);
        }
    }

    void unlock() {
        turns.unlock();
    }

    Connection connect() throws IOException {
        var credentials = http.readJson("POST", ACP + "/connect", null);
        return new Connection(CodeBuddyHttp.requiredText(credentials, "connectionId"),
                CodeBuddyHttp.requiredText(credentials, "sessionToken"));
    }

    final class Connection implements Closeable {
        private final Map<String, String> headers;
        private int requestId;

        private Connection(String id, String token) {
            headers = Map.of("acp-connection-id", id, "acp-session-token", token);
        }

        void initialize(String clientName) throws IOException {
            call("initialize", Map.of("protocolVersion", 1, "clientCapabilities", Map.of(),
                    "clientInfo", Map.of("name", clientName, "version", "1.0")), null, IGNORE_UPDATES);
        }

        String newSession(String directory) throws IOException {
            var session = call("session/new", Map.of("cwd", directory, "workingDirectory", directory,
                    "mcpServers", List.of()), null, IGNORE_UPDATES);
            return CodeBuddyHttp.requiredText(session, "sessionId");
        }

        void resume(String sessionId, String directory) throws IOException {
            call("session/resume", Map.of("sessionId", sessionId, "cwd", directory,
                    "mcpServers", List.of()), sessionId, IGNORE_UPDATES);
        }

        void setMode(String sessionId, String modeId) throws IOException {
            call("session/set_mode", Map.of("sessionId", sessionId, "modeId", modeId), sessionId, IGNORE_UPDATES);
        }

        String prompt(String sessionId, String text, Consumer<JsonNode> updates) throws IOException {
            var result = call("session/prompt", Map.of("sessionId", sessionId,
                    "prompt", List.of(Map.of("type", "text", "text", text))), sessionId, updates);
            String reason = CodeBuddyHttp.requiredText(result, "stopReason");
            if (!result.path("errorMessage").asString("").isBlank()) {
                throw new IOException("CodeBuddy reported a prompt error");
            }
            return reason;
        }

        private JsonNode call(String method, Map<String, ?> params, String sessionId,
                Consumer<JsonNode> updates) throws IOException {
            int id = ++requestId;
            var envelope = Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params);
            var response = http.request("POST", ACP, envelope, headers, STREAM);
            try {
                CodeBuddyHttp.requireSuccess(response.getResponseCode());
                try (var reader = new BufferedReader(new InputStreamReader(response.getInputStream(),
                        StandardCharsets.UTF_8))) {
                    return readResult(reader, id, sessionId, updates);
                }
            } finally {
                response.disconnect();
            }
        }

        @Override
        public void close() throws IOException {
            var response = http.request("DELETE", ACP, null, headers, STREAM);
            try {
                int status = response.getResponseCode();
                if (status != 404) {
                    CodeBuddyHttp.requireSuccess(status);
                }
            } finally {
                response.disconnect();
            }
        }

        void closeQuietly() {
            try {
                close();
            } catch (IOException ignored) {
                // Preserve the chat turn result if its connection teardown fails.
            }
        }
    }

    private JsonNode readResult(BufferedReader reader, int id, String sessionId, Consumer<JsonNode> updates)
            throws IOException {
        var data = new StringBuilder();
        for (String line; (line = reader.readLine()) != null; ) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IOException("CodeBuddy stream interrupted");
            }
            if (line.startsWith("data:")) {
                if (!data.isEmpty()) {
                    data.append('\n');
                }
                String value = line.substring(5);
                data.append(value.startsWith(" ") ? value.substring(1) : value);
            } else if (line.isEmpty() && !data.isEmpty()) {
                JsonNode result = onFrame(http.parse(data.toString()), id, sessionId, updates);
                data.setLength(0);
                if (result != null) {
                    return result;
                }
            } else if (line.startsWith("{")) {
                JsonNode result = onFrame(http.parse(line), id, sessionId, updates);
                if (result != null) {
                    return result;
                }
            }
        }
        throw new IOException("CodeBuddy closed the ACP stream before sending a result");
    }

    private static JsonNode onFrame(JsonNode frame, int id, String sessionId, Consumer<JsonNode> updates)
            throws IOException {
        if (frame.path("id").asInt(-1) == id) {
            if (frame.hasNonNull("error")) {
                throw new IOException("CodeBuddy ACP error " + frame.path("error").path("code").asInt());
            }
            if (frame.hasNonNull("result")) {
                return frame.path("result");
            }
        }
        var params = frame.path("params");
        if (sessionId != null && sessionId.equals(params.path("sessionId").asString())
                && "session/update".equals(frame.path("method").asString())) {
            updates.accept(params.path("update"));
        }
        return null;
    }
}
