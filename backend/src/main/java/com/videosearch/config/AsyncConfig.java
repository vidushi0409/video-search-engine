package com.videosearch.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * The background worker for video processing: a pool with exactly ONE thread. Two videos at
 * once would compete for memory (the model and a chunk of frames each), so jobs wait in a
 * queue and run one after another (DESIGN.md 10.3).
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    public static final String PROCESSING_EXECUTOR = "processingExecutor";

    @Bean(name = PROCESSING_EXECUTOR)
    public ThreadPoolTaskExecutor processingExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(Integer.MAX_VALUE);   // never refuse a job; it just waits
        executor.setThreadNamePrefix("processing-");
        executor.initialize();
        return executor;
    }
}
