package org.example.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;

import com.codebuddy.chat.ChatEvent;
import com.codebuddy.chat.CodeBuddyChat;
import com.codebuddy.chat.CodeBuddyConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class ChatConversationService {
    private static final Logger log = LoggerFactory.getLogger(ChatConversationService.class);
    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(5);
    private static final RedisScript<Long> BIND_SESSION = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                redis.call('SET', KEYS[2], ARGV[2])
                return 1
            end
            return 0
            """, Long.class);
    private static final RedisScript<Long> RELEASE_TURN = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final CodeBuddyChat client;
    private final StringRedisTemplate redis;
    private final ExecutorService chatExecutor;
    private final Duration lockDuration;

    public ChatConversationService(CodeBuddyChat client, StringRedisTemplate redis, ExecutorService chatExecutor,
            CodeBuddyConfig config) {
        this.client = client;
        this.redis = redis;
        this.chatExecutor = chatExecutor;
        this.lockDuration = STREAM_TIMEOUT.plus(config.connectTimeout()).plus(config.readTimeout().multipliedBy(2))
                .plusMinutes(1);
    }

    public SseEmitter stream(String employeeId, String message) {
        var emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
        var task = new FutureTask<Void>(() -> {
            runTurn(employeeId, message, emitter);
            return null;
        });
        emitter.onCompletion(() -> task.cancel(true));
        emitter.onError(error -> task.cancel(true));
        emitter.onTimeout(() -> {
            task.cancel(true);
            emitter.complete();
        });
        chatExecutor.execute(task);
        return emitter;
    }

    private void runTurn(String employeeId, String message, SseEmitter emitter) {
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(employeeId.getBytes(StandardCharsets.UTF_8));
        String prefix = "codebuddy:chat:acp:{" + key + "}:";
        String lockKey = prefix + "turn";
        String sessionKey = prefix + "session";
        String owner = UUID.randomUUID().toString();
        boolean acquired = false;
        ChatEvent outcome = null;
        try {
            acquired = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lockKey, owner, lockDuration));
            if (!acquired) {
                outcome = ChatEvent.update("error", "上一条消息还在处理中，请稍后重试。", null);
                return;
            }
            outcome = client.chat(employeeId, redis.opsForValue().get(sessionKey), message, session -> {
                Long saved = redis.execute(BIND_SESSION, List.of(lockKey, sessionKey), owner, session);
                if (!Long.valueOf(1).equals(saved)) {
                    throw new IllegalStateException("CodeBuddy turn lock expired before binding the session");
                }
            }, event -> send(emitter, event));
        } catch (UncheckedIOException disconnected) {
            // The browser disconnected while the turn was streaming.
        } catch (IOException | RuntimeException failure) {
            if (!Thread.currentThread().isInterrupted()) {
                log.warn("CodeBuddy chat turn failed", failure);
                outcome = ChatEvent.update("error", "CodeBuddy 对话失败，请稍后重试。", null);
            }
        } finally {
            if (acquired) {
                boolean interrupted = Thread.interrupted();
                try {
                    redis.execute(RELEASE_TURN, List.of(lockKey), owner);
                } catch (RuntimeException failure) {
                    log.warn("Could not release the CodeBuddy turn lock; it will expire", failure);
                } finally {
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            try {
                if (outcome != null) {
                    send(emitter, outcome);
                }
            } catch (UncheckedIOException disconnected) {
                // The browser disconnected before receiving the final event.
            } finally {
                emitter.complete();
            }
        }
    }

    private static void send(SseEmitter emitter, ChatEvent event) {
        try {
            emitter.send(SseEmitter.event().name(event.type()).data(event, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException disconnected) {
            throw new UncheckedIOException(new IOException("Chat stream closed", disconnected));
        }
    }
}
