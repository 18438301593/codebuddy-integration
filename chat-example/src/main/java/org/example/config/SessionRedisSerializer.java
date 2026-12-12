package org.example.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class SessionRedisSerializer implements RedisSerializer<Object> {
    private static final JsonMapper LEGACY_JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final RedisSerializer<Object> json;

    SessionRedisSerializer(RedisSerializer<Object> json) {
        this.json = json;
    }

    @Override
    public byte[] serialize(Object value) {
        return json.serialize(value);
    }

    @Override
    public Object deserialize(byte[] bytes) {
        if (bytes != null && bytes.length >= 2 && bytes[0] == (byte) 0xac && bytes[1] == (byte) 0xed) {
            return readLegacyJava(bytes);
        }
        if (bytes != null && bytes.length > 0 && bytes[0] == '{') {
            String payload = new String(bytes, StandardCharsets.UTF_8);
            if (payload.contains(LegacySessionInputStream.LEGACY_TYPE_PREFIX)) {
                try {
                    JsonNode node = LEGACY_JSON.readTree(payload);
                    Class<?> movedType = LegacySessionInputStream.replacementFor(node.path("@class").stringValue());
                    if (movedType != null) {
                        return LEGACY_JSON.treeToValue(node, movedType);
                    }
                } catch (JacksonException failure) {
                    throw new SerializationException("Could not read legacy JSON Redis session data", failure);
                }
            }
        }
        return json.deserialize(bytes);
    }

    private static Object readLegacyJava(byte[] bytes) {
        try (var input = new LegacySessionInputStream(bytes)) {
            return input.readObject();
        } catch (IOException | ClassNotFoundException failure) {
            throw new SerializationException("Could not read legacy Java Redis session data", failure);
        }
    }
}
