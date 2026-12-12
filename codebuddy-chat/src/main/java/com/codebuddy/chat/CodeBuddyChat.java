package com.codebuddy.chat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Blocking client. The caller owns session persistence and chooses the thread for a turn. */
public final class CodeBuddyChat {
    private static final String ACP = "/api/v1/acp";
    private static final String JSON = "application/json";
    private static final String STREAM = "application/json, text/event-stream";
    private static final Consumer<ChatEvent> IGNORE_EVENTS = event -> { };

    private final ObjectMapper json = new ObjectMapper();
    private final CodeBuddyConfig config;
    private final ReentrantLock turns = new ReentrantLock(true);
    private volatile String token;

    public CodeBuddyChat(CodeBuddyConfig config) {
        this.config = config;
    }

    public ChatEvent chat(String employeeId, String previousSessionId, String message,
            Consumer<String> saveSession, Consumer<ChatEvent> events) throws IOException {
        // The current gateway can stall an existing prompt when another ACP turn starts.
        if (turns.isLocked()) {
            events.accept(ChatEvent.update("status", "正在等待 CodeBuddy 处理前面的请求…", null));
        }
        try {
            turns.lockInterruptibly();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for CodeBuddy", interrupted);
        }
        try {
            events.accept(ChatEvent.update("status", "正在连接 CodeBuddy…", null));
            return runTurn(employeeId, previousSessionId, message, saveSession, events);
        } finally {
            turns.unlock();
        }
    }

    private ChatEvent runTurn(String employeeId, String previousSessionId, String message,
            Consumer<String> saveSession, Consumer<ChatEvent> events) throws IOException {
        var info = readJson("GET", "/api/v1/info", null, null).path("data");
        String cwd = requiredText(info, "cwd");
        boolean windows = "win32".equals(info.path("os").asString())
                || "windows".equalsIgnoreCase(info.path("os").asString());
        String directory = workspacePath(cwd, employeeId, windows);
        ensureDirectory(directory);

        String sessionId = sessionExists(previousSessionId) ? previousSessionId : null;
        try (AcpConnection connection = connect()) {
            connection.call("initialize", Map.of("protocolVersion", 1, "clientCapabilities", Map.of(),
                    "clientInfo", Map.of("name", "codebuddy-chat", "version", "1.0")), null, IGNORE_EVENTS);
            if (sessionId == null) {
                var session = connection.call("session/new", Map.of("cwd", directory, "workingDirectory", directory,
                        "mcpServers", List.of()), null, IGNORE_EVENTS);
                sessionId = requiredText(session, "sessionId");
                saveSession.accept(sessionId);
            } else {
                connection.call("session/resume", Map.of("sessionId", sessionId, "cwd", directory,
                        "mcpServers", List.of()), sessionId, IGNORE_EVENTS);
            }

            var result = connection.call("session/prompt", Map.of("sessionId", sessionId,
                    "prompt", List.of(Map.of("type", "text", "text", message))), sessionId, events);
            String status = requiredText(result, "stopReason");
            if (!result.path("errorMessage").asString("").isBlank()) {
                throw new IOException("CodeBuddy reported a prompt error");
            }
            return ChatEvent.update("done", null, status);
        }
    }

    private boolean sessionExists(String id) throws IOException {
        if (id == null) {
            return false;
        }
        try {
            UUID.fromString(id);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid stored CodeBuddy session ID", invalid);
        }
        // Resume can accept an unknown ID. Check existence separately and discard the history body.
        var response = openAuthenticated("GET", "/api/v1/sessions/" + id + "/history", null, null, JSON);
        try {
            int status = response.getResponseCode();
            if (status == 404) {
                return false;
            }
            requireSuccess(status);
            return true;
        } finally {
            response.disconnect();
        }
    }

    private void ensureDirectory(String directory) throws IOException {
        var path = Map.of("path", directory);
        var response = openAuthenticated("POST", "/api/v1/fs/stat", path, null, JSON);
        try {
            int status = response.getResponseCode();
            if (status != 404) {
                requireSuccess(status);
                try (var body = response.getInputStream()) {
                    var entry = json.readTree(body).path("data").path("entry");
                    if (!"directory".equals(entry.path("type").asString())) {
                        throw new IOException("CodeBuddy workspace path is not a directory");
                    }
                }
                return;
            }
        } finally {
            response.disconnect();
        }
        readJson("POST", "/api/v1/fs/mkdir", path, null);
    }

    static String workspacePath(String cwd, String employeeId, boolean windows) throws IOException {
        String separator = windows ? "\\" : "/";
        String root = windows ? cwd.replace('/', '\\') : cwd;
        if (employeeId.isBlank() || (windows ? !root.matches("(?s)(?:[A-Za-z]:\\\\|\\\\\\\\).*")
                : !root.startsWith("/"))) {
            throw new IOException("Invalid CodeBuddy workspace root or employee ID");
        }
        StringBuilder segment = new StringBuilder();
        for (byte value : employeeId.getBytes(StandardCharsets.UTF_8)) {
            if (value >= 'a' && value <= 'z' || value >= '0' && value <= '9'
                    || value == '-' || value == '_' || !windows && value >= 'A' && value <= 'Z') {
                segment.append((char) value);
            } else {
                segment.append('%').append(HexFormat.of().toHexDigits(value));
            }
        }
        if (windows && segment.toString().matches("con|prn|aux|nul|com[1-9]|lpt[1-9]")) {
            segment.replace(0, 1, "%" + HexFormat.of().toHexDigits((byte) segment.charAt(0)));
        }
        if (segment.length() > 255) {
            throw new IOException("Employee ID is too long for a workspace name");
        }
        return root + (root.endsWith(separator) ? "" : separator) + segment;
    }

    private AcpConnection connect() throws IOException {
        var credentials = readJson("POST", ACP + "/connect", null, null);
        return new AcpConnection(requiredText(credentials, "connectionId"),
                requiredText(credentials, "sessionToken"));
    }

    private JsonNode readJson(String method, String path, Object payload, AcpConnection connection)
            throws IOException {
        var response = openAuthenticated(method, path, payload, connection, JSON);
        try {
            requireSuccess(response.getResponseCode());
            try (var body = response.getInputStream()) {
                return json.readTree(body);
            }
        } finally {
            response.disconnect();
        }
    }

    private HttpURLConnection openAuthenticated(String method, String path, Object payload,
            AcpConnection acp, String accept) throws IOException {
        String bearer = config.password().isEmpty() ? null : authenticate(null);
        var response = open(method, path, payload, acp, bearer, accept);
        if (response.getResponseCode() == 401 && bearer != null) {
            response.disconnect();
            response = open(method, path, payload, acp, authenticate(bearer), accept);
        }
        return response;
    }

    private synchronized String authenticate(String rejectedToken) throws IOException {
        if (token != null && !token.equals(rejectedToken)) {
            return token;
        }
        var response = open("POST", "/api/v1/auth/login", Map.of("password", config.password()), null, null, JSON);
        try {
            requireSuccess(response.getResponseCode());
            try (var body = response.getInputStream()) {
                token = requiredText(json.readTree(body), "token");
                return token;
            }
        } finally {
            response.disconnect();
        }
    }

    private HttpURLConnection open(String method, String path, Object payload, AcpConnection acp,
            String bearer, String accept) throws IOException {
        if (!"DELETE".equals(method) && Thread.currentThread().isInterrupted()) {
            throw new IOException("CodeBuddy request interrupted");
        }
        var connection = (HttpURLConnection) config.baseUrl().resolve(path).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(Math.toIntExact(config.connectTimeout().toMillis()));
        connection.setReadTimeout(Math.toIntExact(config.readTimeout().toMillis()));
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("X-CodeBuddy-Request", "1");
        if (bearer != null) {
            connection.setRequestProperty("Authorization", "Bearer " + bearer);
        }
        if (acp != null) {
            connection.setRequestProperty("acp-connection-id", acp.id);
            connection.setRequestProperty("acp-session-token", acp.sessionToken);
        }
        try {
            if (payload != null) {
                byte[] bytes = json.writeValueAsBytes(payload);
                connection.setRequestProperty("Content-Type", JSON);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (var body = connection.getOutputStream()) {
                    body.write(bytes);
                }
            }
            connection.getResponseCode();
            return connection;
        } catch (IOException failure) {
            connection.disconnect();
            throw failure;
        }
    }

    private static void requireSuccess(int status) throws IOException {
        if (status < 200 || status >= 300) {
            throw new IOException("CodeBuddy returned HTTP " + status);
        }
    }

    private static String requiredText(JsonNode value, String key) throws IOException {
        String text = value.path(key).asString("");
        if (text.isBlank()) {
            throw new IOException("CodeBuddy response is missing " + key);
        }
        return text;
    }

    private final class AcpConnection implements AutoCloseable {
        private final String id;
        private final String sessionToken;
        private int requestId;

        private AcpConnection(String id, String sessionToken) {
            this.id = id;
            this.sessionToken = sessionToken;
        }

        private JsonNode call(String method, Map<String, ?> parameters, String sessionId,
                Consumer<ChatEvent> events) throws IOException {
            int id = ++requestId;
            var envelope = Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", parameters);
            var response = openAuthenticated("POST", ACP, envelope, this, STREAM);
            try {
                requireSuccess(response.getResponseCode());
                try (var reader = new BufferedReader(new InputStreamReader(response.getInputStream(),
                        StandardCharsets.UTF_8))) {
                    return readResult(reader, id, sessionId, events);
                }
            } finally {
                response.disconnect();
            }
        }

        @Override
        public void close() {
            try {
                openAuthenticated("DELETE", ACP, null, this, STREAM).disconnect();
            } catch (IOException ignored) {
                // A network failure during teardown must not replace the turn result.
            }
        }
    }

    private JsonNode readResult(BufferedReader reader, int id, String sessionId, Consumer<ChatEvent> events)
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
                JsonNode result = onFrame(json.readTree(data.toString()), id, sessionId, events);
                data.setLength(0);
                if (result != null) {
                    return result;
                }
            } else if (line.startsWith("{")) {
                JsonNode result = onFrame(json.readTree(line), id, sessionId, events);
                if (result != null) {
                    return result;
                }
            }
        }
        throw new IOException("CodeBuddy closed the ACP stream before sending a result");
    }

    private static JsonNode onFrame(JsonNode frame, int id, String sessionId, Consumer<ChatEvent> events)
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
            var update = params.path("update");
            String text = update.path("content").path("text").asString(null);
            String title = update.path("title").asString(update.path("toolName").asString(null));
            switch (update.path("sessionUpdate").asString()) {
                case "agent_message_chunk" -> events.accept(ChatEvent.update("text", text, null));
                case "agent_thought_chunk" -> events.accept(ChatEvent.update("thought", text, null));
                case "tool_call", "tool_call_update" -> events.accept(new ChatEvent("tool", null,
                        update.path("toolCallId").asString(null), title, update.path("status").asString(null)));
                case "interruption_request" -> events.accept(new ChatEvent("permission", null, null, title, null));
                case "plan" -> events.accept(new ChatEvent("plan", planText(update.path("entries")), null, null, null));
                default -> { }
            }
        }
        return null;
    }

    private static String planText(JsonNode entries) {
        var lines = new StringBuilder();
        for (var entry : entries) {
            if (!lines.isEmpty()) {
                lines.append('\n');
            }
            lines.append("completed".equals(entry.path("status").asString()) ? "✓ " : "• ");
            lines.append(entry.path("content").asString());
        }
        return lines.toString();
    }
}
