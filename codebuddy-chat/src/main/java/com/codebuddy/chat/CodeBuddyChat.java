package com.codebuddy.chat;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;

/** Blocking conversation client. The caller owns session persistence and chooses the thread for a turn. */
public final class CodeBuddyChat {
    private final CodeBuddyAcp acp;
    private final CodeBuddyHttp http;

    public CodeBuddyChat(CodeBuddyConfig config) {
        this(new CodeBuddyAcp(config));
    }

    public CodeBuddyChat(CodeBuddyAcp acp) {
        this.acp = acp;
        this.http = acp.http;
    }

    public ChatEvent chat(String employeeId, String previousSessionId, String message,
            Consumer<String> saveSession, Consumer<ChatEvent> events) throws IOException {
        if (acp.busy()) {
            events.accept(ChatEvent.update("status", "正在等待 CodeBuddy 处理前面的请求…", null));
        }
        acp.lock();
        try {
            events.accept(ChatEvent.update("status", "正在连接 CodeBuddy…", null));
            return runTurn(employeeId, previousSessionId, message, saveSession, events);
        } finally {
            acp.unlock();
        }
    }

    private ChatEvent runTurn(String employeeId, String previousSessionId, String message,
            Consumer<String> saveSession, Consumer<ChatEvent> events) throws IOException {
        String directory = CodeBuddyWorkspace.open(http, employeeId).directory();
        String sessionId = sessionExists(previousSessionId) ? previousSessionId : null;
        var connection = acp.connect();
        try {
            connection.initialize("codebuddy-chat");
            if (sessionId == null) {
                sessionId = connection.newSession(directory);
                saveSession.accept(sessionId);
            } else {
                connection.resume(sessionId, directory);
            }
            String status = connection.prompt(sessionId, message, update -> forwardUpdate(update, events));
            return ChatEvent.update("done", null, status);
        } finally {
            connection.closeQuietly();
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
        var response = http.request("GET", "/api/v1/sessions/" + id + "/history", null, Map.of(), CodeBuddyHttp.JSON);
        try {
            int status = response.getResponseCode();
            if (status == 404) {
                return false;
            }
            CodeBuddyHttp.requireSuccess(status);
            return true;
        } finally {
            response.disconnect();
        }
    }

    private static void forwardUpdate(JsonNode update, Consumer<ChatEvent> events) {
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
