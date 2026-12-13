package org.example.dingtalk;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class DingTalkCardClient {
    private static final String CARD_INSTANCES = "/v1.0/card/instances";
    private static final String CONTENT_KEY = "content";

    private final RestClient api;
    private final String appKey;
    private final String appSecret;
    private String token;
    private Instant refreshAt = Instant.EPOCH;

    DingTalkCardClient(RestClient api, String appKey, String appSecret) {
        this.api = api;
        this.appKey = appKey;
        this.appSecret = appSecret;
    }

    void createAndDeliver(String templateId, String outTrackId, boolean group, String recipient) {
        Map<String, Object> request = new HashMap<>(Map.of(
                "cardTemplateId", templateId,
                "outTrackId", outTrackId,
                "callbackType", "STREAM",
                "userIdType", 1,
                "cardData", cardData("正在等待 CodeBuddy 回复…", "2")));
        if (group) {
            request.put("openSpaceId", "dtv1.card//IM_GROUP." + recipient);
            request.put("imGroupOpenSpaceModel", Map.of("supportForward", true));
            request.put("imGroupOpenDeliverModel", Map.of("robotCode", appKey));
        } else {
            request.put("userId", recipient);
            request.put("openSpaceId", "dtv1.card//im_robot." + recipient);
            request.put("imRobotOpenSpaceModel", Map.of("supportForward", true));
            request.put("imRobotOpenDeliverModel", Map.of("spaceType", "IM_ROBOT", "robotCode", appKey));
        }

        JsonNode response = cardRequest(HttpMethod.POST, CARD_INSTANCES + "/createAndDeliver", request);
        JsonNode deliveries = response.path("result").path("deliverResults");
        if (!deliveries.isArray() || deliveries.isEmpty()) {
            throw new IllegalStateException("DingTalk did not confirm card delivery");
        }
        for (JsonNode delivery : deliveries) {
            if (!delivery.path("success").asBoolean(false)) {
                throw new RequestRejected("DingTalk card delivery failed" + errorDetails(delivery));
            }
        }
    }

    void updateStream(String outTrackId, String content, boolean last, boolean error) {
        cardRequest(HttpMethod.PUT, "/v1.0/card/streaming", Map.of(
                "outTrackId", outTrackId,
                "guid", UUID.randomUUID().toString(),
                "key", CONTENT_KEY,
                "content", content,
                "isFull", true,
                "isFinalize", last,
                "isError", error));
    }

    void updateState(String outTrackId, String content, String state) {
        cardRequest(HttpMethod.PUT, CARD_INSTANCES, Map.of(
                "outTrackId", outTrackId,
                "cardData", cardData(content, state),
                "cardUpdateOptions", Map.of("updateCardDataByKey", true)));
    }

    private Map<String, Object> cardData(String content, String state) {
        return Map.of("cardParamMap", Map.of(CONTENT_KEY, content, "flowStatus", state));
    }

    private JsonNode cardRequest(HttpMethod method, String path, Map<String, Object> body) {
        JsonNode response = request(api.method(method).uri(path)
                .header("x-acs-dingtalk-access-token", accessToken()), path, body);
        JsonNode success = response.path("success");
        JsonNode result = response.path("result");
        if ((success.isBoolean() && !success.asBoolean()) || (result.isBoolean() && !result.asBoolean())) {
            throw new RequestRejected("DingTalk rejected " + path + errorDetails(response));
        }
        if (!success.asBoolean(false)) {
            throw new IllegalStateException("DingTalk returned no success flag for " + path);
        }
        return response;
    }

    private synchronized String accessToken() {
        Instant now = Instant.now();
        if (token != null && now.isBefore(refreshAt)) {
            return token;
        }
        String path = "/v1.0/oauth2/accessToken";
        JsonNode response = request(api.post().uri(path), path, Map.of("appKey", appKey, "appSecret", appSecret));
        String newToken = response.path("accessToken").asString("");
        long expiresIn = response.path("expireIn").asLong();
        if (!StringUtils.hasText(newToken) || expiresIn <= 0) {
            throw new IllegalStateException("DingTalk access token response is incomplete");
        }
        token = newToken;
        refreshAt = now.plusSeconds(expiresIn - Math.min(60, expiresIn / 2));
        return token;
    }

    private JsonNode request(RestClient.RequestBodySpec request, String path, Map<String, Object> body) {
        try {
            JsonNode response = request.contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(JsonNode.class);
            if (response == null) {
                throw new IllegalStateException("DingTalk returned an empty response for " + path);
            }
            return response;
        } catch (RestClientResponseException e) {
            String description = "DingTalk " + path + " returned HTTP " + e.getStatusCode().value();
            description += errorDetails(e.getResponseBodyAsByteArray());
            if (e.getStatusCode().is4xxClientError()) {
                throw new RequestRejected(description);
            }
            throw new IllegalStateException(description);
        } catch (RestClientException e) {
            throw new IllegalStateException("DingTalk " + path + " failed: " + e.getClass().getSimpleName());
        }
    }

    private String errorDetails(byte[] responseBody) {
        try {
            return errorDetails(JsonMapper.shared().readTree(responseBody));
        } catch (JacksonException e) {
            return "";
        }
    }

    private String errorDetails(JsonNode response) {
        if (response == null) {
            return "";
        }
        String code = response.path("code").asString(response.path("errorCode").asString(""));
        String requestId = response.path("requestId").asString(response.path("requestid").asString(""));
        return logField("code", code) + logField("requestId", requestId);
    }

    private String logField(String name, String value) {
        return value.matches("[A-Za-z0-9._-]{1,128}") ? ", " + name + "=" + value : "";
    }

    static final class RequestRejected extends IllegalStateException {
        RequestRejected(String message) {
            super(message);
        }
    }
}
