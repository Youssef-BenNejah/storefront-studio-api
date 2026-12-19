package com.attia.advanced_auth_api.provisioning;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * G-02: persists every job event ({@code job_events}, sequence = SSE id) and fans it out to the open streams of
 * the same process. A client that reconnects with {@code Last-Event-ID} gets the missed events replayed from Mongo
 * before it joins the live feed, so no event is lost or repeated.
 */
@Component
public class JobEvents {
	private static final Logger log = LoggerFactory.getLogger(JobEvents.class);

	private static final class Subscriber {
		private final SseEmitter emitter;
		private long last;

		private Subscriber(SseEmitter emitter, long last) {
			this.emitter = emitter;
			this.last = last;
		}
	}

	private final MongoTemplate mongo;
	private final JobEventRepository events;
	private final ObjectMapper mapper;
	private final Map<String, List<Subscriber>> byJob = new ConcurrentHashMap<>();
	private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "job-sse-heartbeat");
		t.setDaemon(true);
		return t;
	});

	public JobEvents(MongoTemplate mongo, JobEventRepository events, ObjectMapper mapper) {
		this.mongo = mongo;
		this.events = events;
		this.mapper = mapper;
		heartbeat.scheduleAtFixedRate(this::ping, 15, 15, TimeUnit.SECONDS);
	}

	/** Stores the event and pushes it to the live streams of the job. Returns its sequence number. */
	public long emit(String jobId, String name, Object payload) {
		JobDocument bumped = mongo.findAndModify(Query.query(Criteria.where("_id").is(jobId)),
				new Update().inc("eventSeq", 1), FindAndModifyOptions.options().returnNew(true), JobDocument.class);
		if (bumped == null) {
			return 0;
		}
		long seq = bumped.getEventSeq();
		String json;
		try {
			json = mapper.writeValueAsString(payload);
		} catch (JsonProcessingException ex) {
			json = "{}";
		}
		events.save(JobEventDocument.builder().jobId(jobId).seq(seq).name(name).data(json).at(Instant.now())
				.build());
		publish(jobId, seq, name, json);
		return seq;
	}

	public SseEmitter subscribe(String jobId, long lastEventId, boolean jobTerminal) {
		SseEmitter emitter = new SseEmitter(0L);
		Subscriber subscriber = new Subscriber(emitter, Math.max(0, lastEventId));
		List<Subscriber> list = byJob.computeIfAbsent(jobId, k -> new CopyOnWriteArrayList<>());
		Runnable remove = () -> list.remove(subscriber);
		emitter.onCompletion(remove);
		emitter.onTimeout(remove);
		emitter.onError(e -> remove.run());
		synchronized (subscriber) {
			list.add(subscriber);
			try {
				for (JobEventDocument event : events.findByJobIdAndSeqGreaterThanOrderBySeqAsc(jobId,
						subscriber.last)) {
					send(subscriber, event.getSeq(), event.getName(), event.getData());
				}
				if (jobTerminal) {
					emitter.complete();
					remove.run();
				}
			} catch (IOException | IllegalStateException ex) {
				remove.run();
			}
		}
		return emitter;
	}

	private void publish(String jobId, long seq, String name, String json) {
		List<Subscriber> list = byJob.get(jobId);
		if (list == null) {
			return;
		}
		boolean terminal = "done".equals(name) || "error".equals(name);
		for (Subscriber subscriber : list) {
			synchronized (subscriber) {
				if (seq <= subscriber.last) {
					continue;
				}
				try {
					send(subscriber, seq, name, json);
					if (terminal) {
						subscriber.emitter.complete();
						list.remove(subscriber);
					}
				} catch (IOException | IllegalStateException ex) {
					list.remove(subscriber);
					log.debug("Dropped a closed job stream of {}", jobId);
				}
			}
		}
	}

	private static void send(Subscriber subscriber, long seq, String name, String json) throws IOException {
		subscriber.emitter.send(SseEmitter.event().id(String.valueOf(seq)).name(name).data(json));
		subscriber.last = seq;
	}

	public int connections(String jobId) {
		return byJob.getOrDefault(jobId, List.of()).size();
	}

	private void ping() {
		byJob.forEach((jobId, list) -> {
			for (Subscriber subscriber : list) {
				synchronized (subscriber) {
					try {
						subscriber.emitter.send(SseEmitter.event().comment("keep-alive"));
					} catch (IOException | IllegalStateException ex) {
						list.remove(subscriber);
					}
				}
			}
		});
	}

	@PreDestroy
	void stop() {
		heartbeat.shutdownNow();
		byJob.values().forEach(list -> list.forEach(s -> s.emitter.complete()));
	}
}
