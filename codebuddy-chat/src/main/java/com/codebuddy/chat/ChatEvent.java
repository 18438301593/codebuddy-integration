package com.codebuddy.chat;

public record ChatEvent(String type, String text, String id, String title, String status) {
    public static ChatEvent update(String type, String text, String status) {
        return new ChatEvent(type, text, null, null, status);
    }
}
