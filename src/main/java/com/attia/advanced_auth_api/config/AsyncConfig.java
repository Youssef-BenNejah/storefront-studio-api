package com.attia.advanced_auth_api.config;

import java.util.concurrent.Executor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableAsync
@EnableScheduling
public class AsyncConfig {
	@Bean(name = "auditTaskExecutor")
	public Executor auditTaskExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(8);
		executor.setQueueCapacity(200);
		executor.setThreadNamePrefix("audit-");
		executor.initialize();
		return executor;
	}

	/** Job workers: one virtual thread per job, so a job that waits for DNS costs nothing while it sleeps. */
	@Bean(name = "jobTaskExecutor")
	public Executor jobTaskExecutor() {
		SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("job-");
		executor.setVirtualThreads(true);
		return executor;
	}
}
