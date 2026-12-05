package cn.iocoder.yudao.module.aiplatform.controller.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
class AssistantStreamConfiguration {
    @Bean
    ThreadPoolTaskExecutor assistantStreamExecutor(@Value("${yudao.ai-workshop.max-streams:64}") int capacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(0);
        executor.setMaxPoolSize(capacity);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("assistant-stream-");
        return executor;
    }
}
