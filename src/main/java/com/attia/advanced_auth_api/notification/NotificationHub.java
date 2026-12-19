package com.attia.advanced_auth_api.notification;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * S-04: the open SSE connections of the admin app, grouped by store. One process only (a second API node would
 * need Redis pub/sub); a heartbeat comment every 20 s keeps proxies from closing idle streams.
 */
@Component
public class NotificationHub {
	private static final Logger log = LoggerFactory.getLogger(NotificationHub.class);
	private final Map<String, List<SseEmitter>> byStore = new ConcurrentHashMap<>();
	private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "sse-heartbeat");
		t.setDaemon(true);
		return t;
	});

	public NotificationHub() {
		heartbeat.scheduleAtFixedRate(this::ping, 20, 20, TimeUnit.SECONDS);
	}

	public SseEmitter subscribe(String storeId) {
		SseEmitter emitter = new SseEmitter(0L);
		List<SseEmitter> list = byStore.computeIfAbsent(storeId, k -> new CopyOnWriteArrayList<>());
		list.add(emitter);
		Runnable remove = () -> list.remove(emitter);
		emitter.onCompletion(remove);
		emitter.onTimeout(remove);
		emitter.onError(e -> remove.run());
		try {
			emitter.send(SseEmitter.event().name("ready").data("ok"));
		} catch (IOException | IllegalStateException ex) {
			remove.run();
		}
		return emitter;
	}

	public void publish(String storeId, String event, Object payload) {
		for (SseEmitter emitter : byStore.getOrDefault(storeId, List.of())) {
			try {
				emitter.send(SseEmitter.event().name(event).data(payload));
			} catch (IOException | IllegalStateException ex) {
				byStore.get(storeId).remove(emitter);
				log.debug("Dropped a closed SSE connection of store {}", storeId);
			}
		}
	}

	public int connections(String storeId) {
		return byStore.getOrDefault(storeId, List.of()).size();
	}

	private void ping() {
		byStore.forEach((storeId, list) -> {
			for (SseEmitter emitter : list) {
				try {
					emitter.send(SseEmitter.event().comment("keep-alive"));
				} catch (IOException | IllegalStateException ex) {
					list.remove(emitter);
				}
			}
		});
	}

	@PreDestroy
	void stop() {
		heartbeat.shutdownNow();
		byStore.values().forEach(list -> list.forEach(SseEmitter::complete));
	}
}
