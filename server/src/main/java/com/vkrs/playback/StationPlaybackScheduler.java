package com.vkrs.playback;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
public class StationPlaybackScheduler {

    private static final long END_GRACE_MILLIS = 100L;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(new SchedulerThreadFactory());
    private final Map<String, ScheduledFuture<?>> futuresByStation = new ConcurrentHashMap<>();
    private final ObjectProvider<StationService> stationServiceProvider;

    public StationPlaybackScheduler(ObjectProvider<StationService> stationServiceProvider) {
        this.stationServiceProvider = stationServiceProvider;
    }

    public void schedule(StationSnapshot snapshot) {
        if (!snapshot.playing() || snapshot.track() == null || snapshot.track().durationSeconds() <= 0) {
            cancel(snapshot.stationId());
            return;
        }

        double remainingSeconds = snapshot.track().durationSeconds() - snapshot.currentPositionSeconds();
        long delayMillis = Math.max(END_GRACE_MILLIS, Math.round(remainingSeconds * 1000.0) + END_GRACE_MILLIS);
        ScheduledFuture<?> future = executor.schedule(
            () -> stationServiceProvider.getObject().advanceIfCurrentVersion(snapshot.stationId(), snapshot.version()),
            delayMillis,
            TimeUnit.MILLISECONDS
        );
        ScheduledFuture<?> previous = futuresByStation.put(snapshot.stationId(), future);
        if (previous != null) {
            previous.cancel(false);
        }
    }

    public void cancel(String stationId) {
        ScheduledFuture<?> previous = futuresByStation.remove(stationId);
        if (previous != null) {
            previous.cancel(false);
        }
    }

    @PreDestroy
    public void stop() {
        for (ScheduledFuture<?> future : futuresByStation.values()) {
            future.cancel(false);
        }
        futuresByStation.clear();
        executor.shutdownNow();
        try {
            executor.awaitTermination(Duration.ofSeconds(2).toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class SchedulerThreadFactory implements ThreadFactory {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "vkrs-station-scheduler");
            thread.setDaemon(true);
            return thread;
        }
    }
}
