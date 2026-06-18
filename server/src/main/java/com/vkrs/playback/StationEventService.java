package com.vkrs.playback;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class StationEventService {

    private static final long EMITTER_TIMEOUT_MILLIS = 0L;
    private final Map<String, CopyOnWriteArrayList<SseEmitter>> emittersByStation = new ConcurrentHashMap<>();

    public SseEmitter subscribe(String stationId, Supplier<StationSnapshot> initialSnapshotSupplier) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MILLIS);
        CopyOnWriteArrayList<SseEmitter> emitters = emittersByStation.computeIfAbsent(stationId, ignored -> new CopyOnWriteArrayList<>());
        emitters.add(emitter);

        Runnable remove = () -> {
            emitters.remove(emitter);
            broadcastListenerCount(stationId);
        };
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(error -> remove.run());

        broadcastListenerCount(stationId);
        sendSnapshot(emitter, initialSnapshotSupplier.get());
        return emitter;
    }

    public int listenerCount(String stationId) {
        List<SseEmitter> emitters = emittersByStation.get(stationId);
        return emitters == null ? 0 : emitters.size();
    }

    public void broadcast(StationSnapshot snapshot) {
        List<SseEmitter> emitters = emittersByStation.get(snapshot.stationId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }

        for (SseEmitter emitter : emitters) {
            sendSnapshot(emitter, snapshot);
        }
    }

    private void broadcastListenerCount(String stationId) {
        List<SseEmitter> emitters = emittersByStation.get(stationId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }

        StationListenerCount count = new StationListenerCount(stationId, emitters.size());
        for (SseEmitter emitter : emitters) {
            sendListenerCount(emitter, count);
        }
    }

    private static void sendSnapshot(SseEmitter emitter, StationSnapshot snapshot) {
        try {
            emitter.send(SseEmitter.event()
                .name("snapshot")
                .id(Long.toString(snapshot.version()))
                .data(snapshot));
        } catch (IOException | IllegalStateException ex) {
            emitter.completeWithError(ex);
        }
    }

    private static void sendListenerCount(SseEmitter emitter, StationListenerCount count) {
        try {
            emitter.send(SseEmitter.event()
                .name("listeners")
                .data(count));
        } catch (IOException | IllegalStateException ex) {
            emitter.completeWithError(ex);
        }
    }

    public record StationListenerCount(String stationId, int listenerCount) {
    }
}
