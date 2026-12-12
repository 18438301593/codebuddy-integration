package org.example.config;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.codebuddy.chat.CodeBuddyAcp;
import com.codebuddy.chat.CodeBuddyChat;
import com.codebuddy.chat.CodeBuddyConfig;
import com.codebuddy.chat.CodeBuddyFileLookup;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
public class CodeBuddyChatConfig {
    @Bean
    public CodeBuddyConfig codeBuddyConfig(Environment environment) {
        var defaults = CodeBuddyConfig.defaults();
        return new CodeBuddyConfig(URI.create(environment.getProperty("codebuddy.base-url",
                defaults.baseUrl().toString())), environment.getProperty("codebuddy.password", defaults.password()),
                Duration.ofSeconds(environment.getProperty("codebuddy.connect-timeout-seconds", Long.class,
                        defaults.connectTimeout().toSeconds())),
                Duration.ofSeconds(environment.getProperty("codebuddy.read-timeout-seconds", Long.class,
                        defaults.readTimeout().toSeconds())));
    }

    @Bean
    public CodeBuddyAcp codeBuddyAcp(CodeBuddyConfig config) {
        return new CodeBuddyAcp(config);
    }

    @Bean
    public CodeBuddyChat codeBuddyChat(CodeBuddyAcp acp) {
        return new CodeBuddyChat(acp);
    }

    @Bean
    public CodeBuddyFileLookup codeBuddyFileLookup(CodeBuddyAcp acp) {
        return new CodeBuddyFileLookup(acp);
    }

    @Bean(destroyMethod = "shutdownNow")
    public ExecutorService chatExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
