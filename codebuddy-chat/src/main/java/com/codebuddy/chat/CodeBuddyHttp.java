package com.codebuddy.chat;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class CodeBuddyHttp {
    static final String JSON = "application/json";

    private final CodeBuddyConfig config;
    private final ObjectMapper json = new ObjectMapper();
    private String token;

    CodeBuddyHttp(CodeBuddyConfig config) {
        this.config = config;
    }

    URI endpoint(String path) {
        return config.baseUrl().resolve(path);
    }

    JsonNode readJson(String method, String path, Object payload) throws IOException {
        return readResponse(request(method, path, payload, Map.of(), JSON));
    }

    JsonNode parse(String value) {
        return json.readTree(value);
    }

    HttpURLConnection request(String method, String path, Object payload, Map<String, String> headers,
            String accept) throws IOException {
        String bearer = config.password().isEmpty() ? null : authenticate(null);
        var response = open(method, path, payload, headers, bearer, accept);
        if (response.getResponseCode() == 401 && bearer != null) {
            response.disconnect();
            return open(method, path, payload, headers, authenticate(bearer), accept);
        }
        return response;
    }

    JsonNode readResponse(HttpURLConnection response) throws IOException {
        try {
            requireSuccess(response.getResponseCode());
            try (var body = response.getInputStream()) {
                return json.readTree(body);
            }
        } finally {
            response.disconnect();
        }
    }

    private synchronized String authenticate(String rejectedToken) throws IOException {
        if (token != null && !token.equals(rejectedToken)) {
            return token;
        }
        var response = open("POST", "/api/v1/auth/login", Map.of("password", config.password()), Map.of(), null, JSON);
        token = requiredText(readResponse(response), "token");
        return token;
    }

    private HttpURLConnection open(String method, String path, Object payload, Map<String, String> headers,
            String bearer, String accept) throws IOException {
        if (!"DELETE".equals(method) && Thread.currentThread().isInterrupted()) {
            throw new IOException("CodeBuddy request interrupted");
        }
        var connection = (HttpURLConnection) endpoint(path).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(Math.toIntExact(config.connectTimeout().toMillis()));
        connection.setReadTimeout(Math.toIntExact(config.readTimeout().toMillis()));
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("X-CodeBuddy-Request", "1");
        if (bearer != null) {
            connection.setRequestProperty("Authorization", "Bearer " + bearer);
        }
        headers.forEach(connection::setRequestProperty);
        try {
            if (payload != null) {
                boolean binary = payload instanceof byte[];
                byte[] bytes = binary ? (byte[]) payload : json.writeValueAsBytes(payload);
                connection.setRequestProperty("Content-Type", binary ? "application/octet-stream" : JSON);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (var body = connection.getOutputStream()) {
                    body.write(bytes);
                }
            }
            connection.getResponseCode();
            return connection;
        } catch (IOException | RuntimeException failure) {
            connection.disconnect();
            throw failure;
        }
    }

    static void requireSuccess(int status) throws IOException {
        if (status < 200 || status >= 300) {
            throw new HttpFailure(status);
        }
    }

    static String requiredText(JsonNode value, String key) throws IOException {
        String text = value.path(key).asString("");
        if (text.isBlank()) {
            throw new IOException("CodeBuddy response is missing " + key);
        }
        return text;
    }

    static final class HttpFailure extends IOException {
        final int status;

        HttpFailure(int status) {
            super("CodeBuddy returned HTTP " + status);
            this.status = status;
        }
    }
}
