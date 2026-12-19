package com.attia.advanced_auth_api.provisioning;

/** Executes one kind of job. Implementations must be idempotent: a job can be resumed after a crash. */
public interface JobRunner {
	String type();

	/** Called on a worker thread with a job this worker has just claimed (state {@code running}). */
	void run(JobDocument job);
}
