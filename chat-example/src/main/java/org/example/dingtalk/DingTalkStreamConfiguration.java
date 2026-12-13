package org.example.dingtalk;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import com.codebuddy.chat.CodeBuddyChat;
import com.dingtalk.open.app.api.OpenDingTalkClient;
import com.dingtalk.open.app.api.OpenDingTalkStreamClientBuilder;
import com.dingtalk.open.app.api.callback.DingTalkStreamTopics;
import com.dingtalk.open.app.api.security.AuthClientCredential;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.util.Assert;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "dingtalk.stream", name = "enabled", havingValue = "true")
class DingTalkStreamConfiguration {
    @Bean(initMethod = "start", destroyMethod = "stop")
    OpenDingTalkClient dingTalkStreamClient(
            @Value("${dingtalk.stream.app-key}") String appKey,
            @Value("${dingtalk.stream.app-secret}") String appSecret,
            @Value("${dingtalk.ai-card.template-id:}") String templateId,
            @Qualifier("dingTalkCardExecutor") ThreadPoolTaskExecutor cardExecutor,
            @Qualifier("dingTalkScheduler") ScheduledExecutorService scheduler,
            CodeBuddyChat codeBuddy, StringRedisTemplate redis) throws Exception {
        Assert.hasText(appKey, "dingtalk.stream.app-key is required when DingTalk Stream is enabled");
        Assert.hasText(appSecret, "dingtalk.stream.app-secret is required when DingTalk Stream is enabled");

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        RestClient replyClient = RestClient.builder().requestFactory(requestFactory).build();
        RestClient openApi = replyClient.mutate().baseUrl("https://api.dingtalk.com").build();
        DingTalkConversationService conversations = new DingTalkConversationService(codeBuddy, redis, scheduler);
        DingTalkAiCardReply cardReply = new DingTalkAiCardReply(
                new DingTalkCardClient(openApi, appKey, appSecret), conversations, cardExecutor, scheduler, templateId);

        return OpenDingTalkStreamClientBuilder.custom()
                .credential(new AuthClientCredential(appKey, appSecret))
                .registerCallbackListener(DingTalkStreamTopics.BOT_MESSAGE_TOPIC,
                        new DingTalkMessageListener(replyClient, cardReply))
                .build();
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskExecutor dingTalkCardExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("dingtalk-card-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(16);
        return executor;
    }

    @Bean(defaultCandidate = false, destroyMethod = "shutdownNow")
    ScheduledExecutorService dingTalkScheduler() {
        var scheduler = new ScheduledThreadPoolExecutor(4, Thread.ofPlatform().name("dingtalk-update-", 0).factory());
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
