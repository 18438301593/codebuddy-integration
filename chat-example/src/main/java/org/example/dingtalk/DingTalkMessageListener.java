package org.example.dingtalk;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import com.dingtalk.open.app.api.callback.OpenDingTalkCallbackListener;
import com.dingtalk.open.app.api.models.bot.ChatbotMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import shade.com.alibaba.fastjson2.JSONObject;
import tools.jackson.databind.JsonNode;

final class DingTalkMessageListener implements OpenDingTalkCallbackListener<JSONObject, Map<String, Object>> {
    private static final Logger log = LoggerFactory.getLogger(DingTalkMessageListener.class);
    private final RestClient replyClient;
    private final DingTalkAiCardReply cardReply;

    DingTalkMessageListener(RestClient replyClient, DingTalkAiCardReply cardReply) {
        this.replyClient = replyClient;
        this.cardReply = cardReply;
    }

    @Override
    public Map<String, Object> execute(JSONObject payload) {
        ChatbotMessage message = payload.toJavaObject(ChatbotMessage.class);
        String conversationType = message.getConversationType();
        boolean group = "2".equals(conversationType);
        if (group ? Boolean.FALSE.equals(payload.getBoolean("isInAtList")) : !"1".equals(conversationType)) {
            return Map.of();
        }

        log.info("Received DingTalk bot message, messageId={}, type={}, conversationType={}",
                message.getMsgId(), message.getMsgtype(), conversationType);
        if (!StringUtils.hasText(message.getSenderStaffId())) {
            replyWithText(message, "无法识别你的钉钉员工身份，暂时无法发起对话。");
            return Map.of();
        }
        var text = message.getText();
        String prompt = text == null || text.getContent() == null ? "" : text.getContent().strip();
        if (!"text".equals(message.getMsgtype()) || prompt.isEmpty() || prompt.length() > 500) {
            replyWithText(message, "请输入 1–500 个字符的文本消息。");
            return Map.of();
        }
        try {
            cardReply.submit(message, prompt, reply -> replyWithText(message, reply));
        } catch (RejectedExecutionException busy) {
            replyWithText(message, "当前请求较多，请稍后重试。");
        }
        return Map.of();
    }

    private void replyWithText(ChatbotMessage message, String reply) {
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
                    .body(Map.of("msgtype", "text", "text", Map.of("content", reply)))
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
