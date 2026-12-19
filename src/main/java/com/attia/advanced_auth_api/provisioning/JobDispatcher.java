package com.attia.advanced_auth_api.provisioning;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Hands jobs to the worker threads and picks up queued or orphaned jobs after a restart. */
@Component
public class JobDispatcher {
	private static final Logger log = LoggerFactory.getLogger(JobDispatcher.class);

	private final JobService jobs;
	private final Executor executor;
	private final ObjectProvider<JobRunner> runnerBeans;
	private volatile Map<String, JobRunner> runners;

	public JobDispatcher(JobService jobs, @Qualifier("jobTaskExecutor") Executor executor,
			ObjectProvider<JobRunner> runnerBeans) {
		this.jobs = jobs;
		this.executor = executor;
		this.runnerBeans = runnerBeans;
	}

	/** Runners are resolved on first use: they depend (indirectly) on the services that submit jobs. */
	private Map<String, JobRunner> runners() {
		Map<String, JobRunner> map = runners;
		if (map == null) {
			map = new HashMap<>();
			for (JobRunner runner : runnerBeans.orderedStream().toList()) {
				map.put(runner.type(), runner);
			}
			runners = map;
		}
		return map;
	}

	/** Runs the job on a worker thread. Safe to call twice: only one worker can claim it. */
	public void submit(String jobId) {
		executor.execute(() -> runNow(jobId));
	}

	/** Claims and runs the job on the calling thread (also used for the instant mode and by the workers). */
	public void runNow(String jobId) {
		jobs.claim(jobId).ifPresent(job -> {
			JobRunner runner = runners().get(job.getType());
			if (runner == null) {
				jobs.fail(job.getId(), 0, "unknown", "UNKNOWN_JOB_TYPE", "No runner for " + job.getType());
				return;
			}
			try {
				runner.run(job);
			} catch (RuntimeException ex) {
				log.error("Job {} ({}) crashed", job.getId(), job.getType(), ex);
				jobs.transition(job.getId(), List.of(JobDocument.RUNNING, JobDocument.WAITING), JobDocument.FAILED);
			}
		});
	}

	@EventListener(ApplicationReadyEvent.class)
	void resumeAtStartup() {
		sweep();
	}

	/** Restart safety: re-queues jobs whose worker died (expired lease) and starts any that never ran. */
	@Scheduled(fixedDelayString = "${provisioning.sweep-ms:30000}",
			initialDelayString = "${provisioning.sweep-ms:30000}")
	public void sweep() {
		try {
			for (JobDocument job : jobs.orphans()) {
				log.info("Resuming orphaned job {} ({}) at its first unfinished step", job.getId(), job.getType());
				submit(job.getId());
			}
			for (JobDocument job : jobs.queued()) {
				submit(job.getId());
			}
		} catch (RuntimeException ex) {
			log.warn("Job sweep failed: {}", ex.getMessage());
		}
	}
}
