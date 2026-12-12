package org.example.config;

import org.example.model.ChatLogin;
import org.example.model.ChatUser;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

@Configuration(proxyBeanMethods = false)
public class RedisConfig {
    @Bean
    public RedisSerializer<Object> springSessionDefaultRedisSerializer() {
        var types = BasicPolymorphicTypeValidator.builder()
                .allowIfSubType(ChatLogin.class)
                .allowIfSubType(ChatUser.class)
                .allowIfSubType(Long.class)
                .build();
        var json = GenericJacksonJsonRedisSerializer.builder().enableDefaultTyping(types).build();
        return new SessionRedisSerializer(json);
    }

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory,
            RedisSerializer<Object> springSessionDefaultRedisSerializer) {
        var template = new RedisTemplate<String, Object>();
        template.setConnectionFactory(connectionFactory);
        template.setKeySerializer(RedisSerializer.string());
        template.setHashKeySerializer(RedisSerializer.string());
        template.setValueSerializer(springSessionDefaultRedisSerializer);
        template.setHashValueSerializer(springSessionDefaultRedisSerializer);
        return template;
    }
}
