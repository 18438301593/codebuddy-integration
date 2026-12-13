package org.example.dingtalk;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.dingtalk.open.app.api.models.bot.ChatbotMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

final class DingTalkAiCardReply {
    private static final Logger log = LoggerFactory.getLogger(DingTalkAiCardReply.class);
    private static final Duration UPDATE_INTERVAL = Duration.ofMillis(800);
    private static final List<String> DEMO_CHUNKS = List.of(
            "你好，收到消息！",
            "这是一段钉钉 AI 卡片的流式输出演示。",
            "\n\n我会把这段文字分成几部分，",
            "依次追加到同一张卡片里。",
            "现在演示结束。");

    private final DingTalkCardClient client;
    private final Executor executor;
    private final String templateId;

    DingTalkAiCardReply(DingTalkCardClient client, Executor executor, String templateId) {
        this.client = client;
        this.executor = executor;
        this.templateId = templateId;
    }

    boolean submit(ChatbotMessage message, Runnable replyWithText) {
        if (!StringUtils.hasText(templateId)) {
            return false;
        }

        boolean group = "2".equals(message.getConversationType());
        String recipient = group ? message.getConversationId() : message.getSenderStaffId();
        if ((!group && !"1".equals(message.getConversationType())) || !StringUtils.hasText(recipient)) {
            log.warn("DingTalk AI card destination unavailable, messageId={}", message.getMsgId());
            return false;
        }

        String messageId = message.getMsgId();
        UUID cardId = StringUtils.hasText(messageId)
                ? UUID.nameUUIDFromBytes(messageId.getBytes(StandardCharsets.UTF_8))
                : UUID.randomUUID();
        String outTrackId = "demo-" + cardId;
        executor.execute(() -> streamDemo(group, recipient, outTrackId, replyWithText));
        return true;
    }

    private void streamDemo(boolean group, String recipient, String outTrackId, Runnable replyWithText) {
        boolean delivered = false;
        boolean finalized = false;
        StringBuilder content = new StringBuilder();
        try {
            client.createAndDeliver(templateId, outTrackId, group, recipient);
            delivered = true;

            for (int index = 0; index < DEMO_CHUNKS.size(); index++) {
                Thread.sleep(UPDATE_INTERVAL);
                content.append(DEMO_CHUNKS.get(index));
                boolean last = index == DEMO_CHUNKS.size() - 1;
                client.updateStream(outTrackId, content.toString(), last, false);
            }
            finalized = true;
            client.updateState(outTrackId, content.toString(), "3");
            log.info("DingTalk AI card demo finished, outTrackId={}", outTrackId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("DingTalk AI card demo failed, outTrackId={}, error={}", outTrackId, e.getMessage());
            if (delivered && !finalized) {
                finishWithError(outTrackId, content.toString());
            } else if (!delivered && e instanceof DingTalkCardClient.RequestRejected) {
                try {
                    replyWithText.run();
                } catch (RuntimeException replyError) {
                    log.warn("DingTalk text reply failed, outTrackId={}, error={}", outTrackId, replyError.getMessage());
                }
            }
        }
    }

    private void finishWithError(String outTrackId, String content) {
        try {
            client.updateStream(outTrackId, content, true, true);
        } catch (RuntimeException e) {
            log.warn("DingTalk AI card error stream could not be finalized, outTrackId={}, error={}",
                    outTrackId, e.getMessage());
        }
        try {
            client.updateState(outTrackId, content, "5");
        } catch (RuntimeException e) {
            log.warn("DingTalk AI card could not enter failed state, outTrackId={}, error={}",
                    outTrackId, e.getMessage());
        }
    }
}
