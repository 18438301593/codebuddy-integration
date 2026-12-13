package org.example.dingtalk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.codebuddy.chat.ChatEvent;
import com.codebuddy.chat.CodeBuddyChat;
import com.dingtalk.open.app.api.models.bot.ChatbotMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

final class DingTalkConversationService {
    private static final Logger log = LoggerFactory.getLogger(DingTalkConversationService.class);
    private static final Duration USER_TTL = Duration.ofDays(3);
    private static final Duration TURN_TTL = Duration.ofMinutes(5);
    private static final String USER_TTL_SECONDS = Long.toString(USER_TTL.toSeconds());
    private static final String TURN_TTL_SECONDS = Long.toString(TURN_TTL.toSeconds());
    private static final RedisScript<String> TOUCH_USER = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return nil end
            redis.call('HSET', KEYS[2], 'senderStaffId', ARGV[3],
                'senderId', ARGV[4], 'senderNick', ARGV[5], 'senderCorpId', ARGV[6])
            redis.call('EXPIRE', KEYS[2], ARGV[2])
            return redis.call('HGET', KEYS[2], 'sessionId') or ''
            """, String.class);
    private static final RedisScript<Long> SAVE_SESSION = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('HSET', KEYS[2], 'sessionId', ARGV[3])
            redis.call('EXPIRE', KEYS[2], ARGV[2])
            return 1
            """, Long.class);
    private static final RedisScript<Long> REFRESH_TURN = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('EXPIRE', KEYS[1], ARGV[2])
            """, Long.class);
    private static final RedisScript<Long> RELEASE_TURN = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('DEL', KEYS[1])
            """, Long.class);

    private final CodeBuddyChat client;
    private final StringRedisTemplate redis;
    private final ScheduledExecutorService scheduler;

    DingTalkConversationService(CodeBuddyChat client, StringRedisTemplate redis, ScheduledExecutorService scheduler) {
        this.client = client;
        this.redis = redis;
        this.scheduler = scheduler;
    }

    ChatEvent chat(ChatbotMessage message, String prompt, Runnable onStart, Consumer<ChatEvent> events)
            throws IOException {
        String staffId = message.getSenderStaffId();
        String identity = Base64.getUrlEncoder().withoutPadding().encodeToString(staffId.getBytes(StandardCharsets.UTF_8));
        String prefix = "codebuddy:dingtalk:acp:{" + identity + "}:";
        String lockKey = prefix + "turn";
        String owner = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lockKey, owner, TURN_TTL))) {
            return ChatEvent.update("error", "上一条消息还在处理中，请稍后重试。", null);
        }

        ScheduledFuture<?> renewal = null;
        try {
            List<String> keys = List.of(lockKey, prefix + "user");
            String previousSession = redis.execute(TOUCH_USER, keys, owner, USER_TTL_SECONDS, staffId,
                    value(message.getSenderId()), value(message.getSenderNick()), value(message.getSenderCorpId()));
            if (previousSession == null) {
                throw new IllegalStateException("DingTalk turn lock expired before reading the session");
            }
            renewal = scheduler.scheduleWithFixedDelay(() -> refreshTurn(lockKey, owner), 1, 1, TimeUnit.MINUTES);
            onStart.run();
            return client.chat("dingtalk-" + staffId, previousSession.isEmpty() ? null : previousSession, prompt,
                    session -> {
                        Long saved = redis.execute(SAVE_SESSION, keys, owner, USER_TTL_SECONDS, session);
                        if (!Long.valueOf(1).equals(saved)) {
                            throw new IllegalStateException("DingTalk turn lock expired before binding the session");
                        }
                    }, events);
        } finally {
            if (renewal != null) {
                renewal.cancel(false);
            }
            releaseTurn(lockKey, owner);
        }
    }

    private void refreshTurn(String key, String owner) {
        try {
            redis.execute(REFRESH_TURN, List.of(key), owner, TURN_TTL_SECONDS);
        } catch (RuntimeException failure) {
            log.warn("Could not refresh the DingTalk CodeBuddy turn lock", failure);
        }
    }

    private void releaseTurn(String key, String owner) {
        boolean interrupted = Thread.interrupted();
        try {
            redis.execute(RELEASE_TURN, List.of(key), owner);
        } catch (RuntimeException failure) {
            log.warn("Could not release the DingTalk CodeBuddy turn lock; it will expire", failure);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
