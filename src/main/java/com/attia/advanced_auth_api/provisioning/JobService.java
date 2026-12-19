package com.attia.advanced_auth_api.provisioning;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The job state machine on top of Mongo. Every transition is one conditional update, so two workers (or a worker
 * and a cancel request) can never both win, and a restart loses nothing: all state lives in the document.
 */
@Service
public class JobService {
	public record StepDef(String id, String label) {
	}

	private final JobRepository jobs;
	private final MongoTemplate mongo;
	private final JobEvents events;
	private final ProvisioningProperties props;

	public JobService(JobRepository jobs, MongoTemplate mongo, JobEvents events, ProvisioningProperties props) {
		this.jobs = jobs;
		this.mongo = mongo;
		this.events = events;
		this.props = props;
	}

	public JobEvents events() {
		return events;
	}

	public JobDocument create(String storeId, String type, String userId, List<StepDef> steps,
			Map<String, Object> options) {
		List<JobDocument.Step> list = new ArrayList<>();
		for (StepDef def : steps) {
			list.add(new JobDocument.Step(def.id(), def.label(), JobDocument.STEP_PENDING, null));
		}
		return jobs.save(JobDocument.builder().storeId(storeId).type(type).state(JobDocument.QUEUED)
				.startedBy(userId).steps(list).options(new LinkedHashMap<>(options)).build());
	}

	public JobDocument get(String jobId) {
		return jobs.findById(jobId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
				"Job not found"));
	}

	public Optional<JobDocument> find(String jobId) {
		return jobs.findById(jobId);
	}

	/** Takes the job for one worker: queued, or running/waiting with an expired lease (its worker died). */
	public Optional<JobDocument> claim(String jobId) {
		Instant now = Instant.now();
		Criteria claimable = new Criteria().orOperator(Criteria.where("state").is(JobDocument.QUEUED),
				Criteria.where("state").in(JobDocument.RUNNING, JobDocument.WAITING).and("leaseUntil").lt(now));
		JobDocument claimed = mongo.findAndModify(
				Query.query(Criteria.where("_id").is(jobId).andOperator(claimable)),
				new Update().set("state", JobDocument.RUNNING).set("leaseUntil", now.plus(lease()))
						.set("updatedAt", now).inc("attempts", 1),
				FindAndModifyOptions.options().returnNew(true), JobDocument.class);
		return Optional.ofNullable(claimed);
	}

	/** Moves the job to {@code to} only while it is in one of {@code from}. False when someone else got there. */
	public boolean transition(String jobId, Collection<String> from, String to) {
		Instant now = Instant.now();
		Update update = new Update().set("state", to).set("updatedAt", now);
		if (JobDocument.DONE.equals(to) || JobDocument.FAILED.equals(to) || JobDocument.CANCELLED.equals(to)) {
			update.set("finishedAt", now).unset("leaseUntil");
		} else {
			update.set("leaseUntil", now.plus(lease()));
		}
		return mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId).and("state").in(from)), update,
				JobDocument.class).getModifiedCount() > 0;
	}

	public void renew(String jobId) {
		mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId).and("state").in(JobDocument.RUNNING,
				JobDocument.WAITING)), new Update().set("leaseUntil", Instant.now().plus(lease())),
				JobDocument.class);
	}

	public void stepState(String jobId, int index, String state, String detail) {
		Update update = new Update().set("steps." + index + ".state", state).set("updatedAt", Instant.now());
		if (detail != null) {
			update.set("steps." + index + ".detail", detail);
		}
		mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId)), update, JobDocument.class);
	}

	public void setOption(String jobId, String key, Object value) {
		mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId)), new Update().set("options." + key, value),
				JobDocument.class);
	}

	public void setDelayNotice(String jobId, boolean on) {
		mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId)), new Update().set("delayNotice", on),
				JobDocument.class);
	}

	/** Marks the running step failed and the job failed. */
	public boolean fail(String jobId, int stepIndex, String stepId, String code, String message) {
		stepState(jobId, stepIndex, JobDocument.STEP_FAILED, message);
		mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId)),
				new Update().set("error", new JobDocument.JobError(stepId, code, message)), JobDocument.class);
		return transition(jobId, List.of(JobDocument.RUNNING, JobDocument.WAITING), JobDocument.FAILED);
	}

	public boolean finish(String jobId, Map<String, Object> result) {
		mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId)), new Update().set("result", result),
				JobDocument.class);
		return transition(jobId, List.of(JobDocument.RUNNING, JobDocument.WAITING), JobDocument.DONE);
	}

	/** G-05: only a queued, running or waiting job can be cancelled. */
	public boolean cancel(String jobId) {
		return transition(jobId, List.of(JobDocument.QUEUED, JobDocument.RUNNING, JobDocument.WAITING),
				JobDocument.CANCELLED);
	}

	/** G-04: a failed or cancelled job goes back to the queue and resumes at its first unfinished step. */
	public Optional<JobDocument> requeue(String jobId) {
		JobDocument job = get(jobId);
		if (!JobDocument.FAILED.equals(job.getState()) && !JobDocument.CANCELLED.equals(job.getState())) {
			return Optional.empty();
		}
		Update update = new Update().set("state", JobDocument.QUEUED).unset("error").unset("finishedAt")
				.set("delayNotice", false).set("options.skipWait", false).set("updatedAt", Instant.now());
		for (int i = 0; i < job.getSteps().size(); i++) {
			String state = job.getSteps().get(i).getState();
			if (JobDocument.STEP_FAILED.equals(state) || JobDocument.STEP_RUNNING.equals(state)) {
				update.set("steps." + i + ".state", JobDocument.STEP_PENDING).unset("steps." + i + ".detail");
			}
		}
		JobDocument updated = mongo.findAndModify(
				Query.query(Criteria.where("_id").is(jobId).and("state").in(JobDocument.FAILED,
						JobDocument.CANCELLED)), update, FindAndModifyOptions.options().returnNew(true),
				JobDocument.class);
		return Optional.ofNullable(updated);
	}

	public List<JobDocument> orphans() {
		return jobs.findByStateInAndLeaseUntilBefore(List.of(JobDocument.RUNNING, JobDocument.WAITING),
				Instant.now());
	}

	public List<JobDocument> queued() {
		return jobs.findByStateIn(List.of(JobDocument.QUEUED));
	}

	private Duration lease() {
		return Duration.ofSeconds(props.getLeaseSeconds());
	}
}
