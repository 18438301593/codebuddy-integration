package com.codebuddy.chat;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Properties;

public record CodeBuddyConfig(URI baseUrl, String password, Duration connectTimeout, Duration readTimeout) {
    public CodeBuddyConfig {
        if (baseUrl.getHost() == null || baseUrl.getUserInfo() != null
                || !("http".equals(baseUrl.getScheme()) || "https".equals(baseUrl.getScheme()))) {
            throw new IllegalArgumentException("CodeBuddy requires an HTTP(S) server URL");
        }
        if (connectTimeout.toMillis() < 1 || readTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("CodeBuddy timeouts must be positive");
        }
    }

    public static CodeBuddyConfig defaults() {
        var properties = new Properties();
        try (var stream = CodeBuddyConfig.class.getResourceAsStream("/codebuddy-chat.properties")) {
            if (stream == null) {
                throw new IllegalStateException("Missing codebuddy-chat.properties");
            }
            properties.load(stream);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot load CodeBuddy defaults", failure);
        }
        return new CodeBuddyConfig(URI.create(properties.getProperty("base-url")),
                properties.getProperty("password", ""),
                Duration.ofSeconds(Long.parseLong(properties.getProperty("connect-timeout-seconds"))),
                Duration.ofSeconds(Long.parseLong(properties.getProperty("read-timeout-seconds"))));
    }

    @Override
    public String toString() {
        return "CodeBuddyConfig[baseUrl=%s, connectTimeout=%s, readTimeout=%s]"
                .formatted(baseUrl, connectTimeout, readTimeout);
    }
}
