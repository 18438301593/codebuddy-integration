package org.example.dingtalk;

import java.net.URI;
import java.util.Map;

import com.dingtalk.open.app.api.callback.OpenDingTalkCallbackListener;
import com.dingtalk.open.app.api.models.bot.ChatbotMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

final class DingTalkMessageListener implements OpenDingTalkCallbackListener<ChatbotMessage, Map<String, Object>> {
    private static final Logger log = LoggerFactory.getLogger(DingTalkMessageListener.class);
    private static final Map<String, Object> REPLY = Map.of(
            "msgtype", "text", "text", Map.of("content", "收到消息"));

    private final RestClient replyClient;
    private final DingTalkAiCardReply cardReply;

    DingTalkMessageListener(RestClient replyClient, DingTalkAiCardReply cardReply) {
        this.replyClient = replyClient;
        this.cardReply = cardReply;
    }

    @Override
    public Map<String, Object> execute(ChatbotMessage message) {
        log.info("Received DingTalk bot message, messageId={}, type={}", message.getMsgId(), message.getMsgtype());
        if (!cardReply.submit(message, () -> replyWithText(message))) {
            replyWithText(message);
        }
        return Map.of();
    }

    private void replyWithText(ChatbotMessage message) {
        String sessionWebhook = message.getSessionWebhook();
        if (!StringUtils.hasText(sessionWebhook)) {
            log.warn("DingTalk bot message has no session webhook, messageId={}", message.getMsgId());
            return;
        }

        JsonNode response;
        try {
            response = replyClient.post()
                    .uri(URI.create(sessionWebhook))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(REPLY)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw new IllegalStateException("DingTalk reply failed with HTTP status " + e.getStatusCode().value());
        } catch (RestClientException | IllegalArgumentException e) {
            // The webhook URL contains a token and may be included in HTTP client exceptions.
            throw new IllegalStateException("DingTalk reply failed: " + e.getClass().getSimpleName());
        }

        JsonNode errorCode = response == null ? null : response.get("errcode");
        if (errorCode == null || !errorCode.isIntegralNumber()) {
            throw new IllegalStateException("DingTalk reply response is missing an error code");
        }
        if (errorCode.asInt() != 0) {
            throw new IllegalStateException("DingTalk rejected reply, errcode=" + errorCode.asInt());
        }
    }
}
