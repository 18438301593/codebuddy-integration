package org.example.dingtalk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.codebuddy.chat.ChatEvent;
import com.dingtalk.open.app.api.models.bot.ChatbotMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

final class DingTalkAiCardReply {
    private static final Logger log = LoggerFactory.getLogger(DingTalkAiCardReply.class);
    private static final Duration UPDATE_INTERVAL = Duration.ofMillis(800);

    private final DingTalkCardClient client;
    private final DingTalkConversationService conversations;
    private final Executor executor;
    private final ScheduledExecutorService scheduler;
    private final String templateId;

    DingTalkAiCardReply(DingTalkCardClient client, DingTalkConversationService conversations, Executor executor,
            ScheduledExecutorService scheduler, String templateId) {
        this.client = client;
        this.conversations = conversations;
        this.executor = executor;
        this.scheduler = scheduler;
        this.templateId = templateId;
    }

    void submit(ChatbotMessage message, String prompt, Consumer<String> replyWithText) {
        executor.execute(() -> reply(message, prompt, replyWithText));
    }

    private void reply(ChatbotMessage message, String prompt, Consumer<String> replyWithText) {
        CardOutput output = new CardOutput();
        String error = null;
        try {
            ChatEvent result = conversations.chat(message, prompt, () -> output.open(message), output::append);
            if ("error".equals(result.type())) {
                error = result.text();
            }
        } catch (IOException | RuntimeException failure) {
            error = "CodeBuddy 对话失败，请稍后重试。";
            if (!Thread.currentThread().isInterrupted()) {
                log.warn("DingTalk CodeBuddy turn failed, messageId={}", message.getMsgId(), failure);
            }
        } finally {
            output.stopUpdates();
        }

        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        String content = output.completedText(error);
        try {
            if (!output.finishCard(content, error != null)) {
                replyWithText.accept(content);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            log.warn("DingTalk text reply failed, messageId={}, error={}", message.getMsgId(), failure.getMessage());
        }
    }

    private final class CardOutput {
        private final StringBuilder answer = new StringBuilder();
        private String outTrackId;
        private ScheduledFuture<?> updates;
        private int sentLength;
        private long lastUpdateAt;
        private boolean streamFailed;

        void open(ChatbotMessage message) {
            boolean group = "2".equals(message.getConversationType());
            String recipient = group ? message.getConversationId() : message.getSenderStaffId();
            if (!StringUtils.hasText(templateId) || !StringUtils.hasText(recipient)) {
                return;
            }
            String messageId = message.getMsgId();
            UUID id = StringUtils.hasText(messageId)
                    ? UUID.nameUUIDFromBytes(messageId.getBytes(StandardCharsets.UTF_8))
                    : UUID.randomUUID();
            String trackId = "codebuddy-" + id;
            try {
                client.createAndDeliver(templateId, trackId, group, recipient);
                outTrackId = trackId;
                updates = scheduler.scheduleWithFixedDelay(this::flush, UPDATE_INTERVAL.toMillis(),
                        UPDATE_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
            } catch (RuntimeException failure) {
                log.warn("DingTalk AI card could not start streaming, outTrackId={}, error={}",
                        trackId, failure.getMessage());
            }
        }

        synchronized void append(ChatEvent event) {
            if ("text".equals(event.type()) && event.text() != null) {
                answer.append(event.text());
            }
        }

        synchronized void flush() {
            if (streamFailed || sentLength == answer.length()) {
                return;
            }
            try {
                client.updateStream(outTrackId, answer.toString(), false, false);
                sentLength = answer.length();
            } catch (RuntimeException failure) {
                streamFailed = true;
                log.warn("DingTalk AI card streaming update failed, outTrackId={}, error={}",
                        outTrackId, failure.getMessage());
            } finally {
                lastUpdateAt = System.nanoTime();
            }
        }

        void stopUpdates() {
            if (updates != null) {
                updates.cancel(false);
            }
        }

        synchronized String completedText(String error) {
            String content = answer.toString();
            if (content.isBlank()) {
                return error == null ? "CodeBuddy 未返回文本内容。" : error;
            }
            return error == null ? content : content + "\n\n" + error;
        }

        synchronized boolean finishCard(String content, boolean error) throws InterruptedException {
            if (outTrackId == null) {
                return false;
            }
            if (lastUpdateAt != 0) {
                long remaining = UPDATE_INTERVAL.toNanos() - (System.nanoTime() - lastUpdateAt);
                if (remaining > 0) {
                    Thread.sleep(Duration.ofNanos(remaining));
                }
            }
            boolean finalized = false;
            try {
                client.updateStream(outTrackId, content, true, error);
                finalized = true;
            } catch (RuntimeException failure) {
                log.warn("DingTalk AI card stream could not be finalized, outTrackId={}, error={}",
                        outTrackId, failure.getMessage());
            }
            try {
                client.updateState(outTrackId, content, error ? "5" : "3");
                return true;
            } catch (RuntimeException failure) {
                log.warn("DingTalk AI card state could not be updated, outTrackId={}, error={}",
                        outTrackId, failure.getMessage());
                return finalized;
            }
        }
    }
}
