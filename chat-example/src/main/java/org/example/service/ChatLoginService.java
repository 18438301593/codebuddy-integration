package org.example.service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.example.model.ChatLogin;
import org.example.model.ChatUser;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ChatLoginService {
    private static final String LOGIN_ATTRIBUTE = ChatLoginService.class.getName() + ".login";
    private static final String LOGIN_KEY_PREFIX = "codebuddy:chat:login:";
    // The token is a UUID. Existing leases hold the same UUID without the JSON quotes.
    private static final String MATCH_TOKEN = """
            local stored = redis.call('GET', KEYS[1])
            local token = ARGV[1]
            if stored ~= token and stored ~= string.sub(token, 2, -2) then
                return 0
            end
            """;
    private static final RedisScript<Long> RENEW_LOGIN = RedisScript.of("""
            %s
            redis.call('SET', KEYS[1], token, 'EX', ARGV[2])
            return 1
            """.formatted(MATCH_TOKEN), Long.class);
    private static final RedisScript<Long> RELEASE_LOGIN = RedisScript.of("""
            %s
            return redis.call('DEL', KEYS[1])
            """.formatted(MATCH_TOKEN), Long.class);

    private final RedisTemplate<String, Object> redis;

    public ChatUser login(HttpServletRequest request, String employeeId, String name) {
        if (employeeId == null || employeeId.isBlank() || name == null || name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入工号和姓名。");
        }

        ChatUser user = new ChatUser(employeeId.strip(), name.strip());
        HttpSession session = request.getSession(false);
        ChatLogin existing = activeLogin(session);
        if (existing != null) {
            if (existing.getUser().equals(user)) {
                return existing.getUser();
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先退出当前账号。");
        }

        ChatLogin login = new ChatLogin(user, UUID.randomUUID().toString());
        HttpSession newSession = request.getSession();
        Boolean claimed = redis.opsForValue().setIfAbsent(key(login), login.getToken(),
                Duration.ofSeconds(newSession.getMaxInactiveInterval()));
        if (!Boolean.TRUE.equals(claimed)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该工号已登录，请先在原页面退出。");
        }

        try {
            request.changeSessionId();
            newSession.setAttribute(LOGIN_ATTRIBUTE, login);
            return user;
        } catch (RuntimeException failure) {
            release(login);
            throw failure;
        }
    }

    public ChatUser requireUser(HttpServletRequest request) {
        ChatLogin login = activeLogin(request.getSession(false));
        if (login == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录。");
        }
        return login.getUser();
    }

    public void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }
        ChatLogin login = (ChatLogin) session.getAttribute(LOGIN_ATTRIBUTE);
        if (login != null) {
            release(login);
        }
        session.invalidate();
    }

    private ChatLogin activeLogin(HttpSession session) {
        if (session == null || !(session.getAttribute(LOGIN_ATTRIBUTE) instanceof ChatLogin login)) {
            return null;
        }
        Long updated = redis.execute(RENEW_LOGIN, List.of(key(login)), login.getToken(), session.getMaxInactiveInterval());
        if (Long.valueOf(1).equals(updated)) {
            return login;
        }
        session.invalidate();
        return null;
    }

    private void release(ChatLogin login) {
        redis.execute(RELEASE_LOGIN, List.of(key(login)), login.getToken());
    }

    private static String key(ChatLogin login) {
        return LOGIN_KEY_PREFIX + login.getUser().getEmployeeId();
    }
}
