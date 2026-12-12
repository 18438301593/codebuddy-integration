package org.example.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.example.dto.LoginRequest;
import org.example.model.ChatUser;
import org.example.service.ChatLoginService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/login")
@RequiredArgsConstructor
public class LoginController {
    private final ChatLoginService loginService;

    @PostMapping
    public ResponseEntity<ChatUser> login(@RequestBody LoginRequest login, HttpServletRequest request) {
        ChatUser user = loginService.login(request, login.getEmployeeId(), login.getName());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(user);
    }

    @GetMapping
    public ResponseEntity<ChatUser> currentUser(HttpServletRequest request) {
        ChatUser user = loginService.requireUser(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(user);
    }

    @DeleteMapping
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        loginService.logout(request);
        return ResponseEntity.noContent().build();
    }
}
