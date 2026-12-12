package org.example.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.example.dto.ChatReply;
import org.example.dto.ChatRequest;
import org.example.model.ChatUser;
import org.example.service.ChatLoginService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ChatController {
    private final ChatLoginService loginService;

    @PostMapping("/chat")
    public ResponseEntity<ChatReply> chat(@RequestBody ChatRequest chat, HttpServletRequest request) {
        ChatUser user = loginService.requireUser(request);
        String message = chat.getMessage();
        if (message == null || message.isBlank() || message.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1–500 个字符。");
        }
        ChatReply reply = new ChatReply("收到，%s！这是一条模拟回复。你可以继续发送消息，体验文字逐个显示的效果。"
                .formatted(user.getName()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reply);
    }
}
