package org.example.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.example.dto.ChatRequest;
import org.example.model.ChatUser;
import org.example.service.ChatConversationService;
import org.example.service.ChatLoginService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ChatController {
    private final ChatLoginService loginService;
    private final ChatConversationService conversations;

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chat(@RequestBody ChatRequest chat, HttpServletRequest request) {
        ChatUser user = loginService.requireUser(request);
        String message = chat.getMessage();
        if (message == null || message.isBlank() || message.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1–500 个字符。");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no")
                .body(conversations.stream(user.getEmployeeId(), message));
    }
}
