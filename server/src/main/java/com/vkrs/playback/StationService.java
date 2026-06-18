package com.vkrs.playback;

import com.vkrs.catalog.CatalogRepository;
import com.vkrs.catalog.PlaybackTrackView;
import com.vkrs.config.VkrsProperties;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
public class StationService {

    private static final double PREVIOUS_RESTART_THRESHOLD_SECONDS = 3.0;

    private final StationRepository stationRepository;
    private final CatalogRepository catalogRepository;
    private final VkrsProperties properties;
    private final StationEventService stationEventService;
    private final StationPlaybackScheduler playbackScheduler;
    private final Clock clock;

    @Autowired
    public StationService(
        StationRepository stationRepository,
        CatalogRepository catalogRepository,
        VkrsProperties properties,
        StationEventService stationEventService,
        StationPlaybackScheduler playbackScheduler
    ) {
        this(stationRepository, catalogRepository, properties, stationEventService, playbackScheduler, Clock.systemUTC());
    }

    StationService(
        StationRepository stationRepository,
        CatalogRepository catalogRepository,
        VkrsProperties properties,
        StationEventService stationEventService,
        StationPlaybackScheduler playbackScheduler,
        Clock clock
    ) {
        this.stationRepository = stationRepository;
        this.catalogRepository = catalogRepository;
        this.properties = properties;
        this.stationEventService = stationEventService;
        this.playbackScheduler = playbackScheduler;
        this.clock = clock;
    }

    @Transactional
    public synchronized StationSnapshot status(String stationId) {
        long now = nowMillis();
        StationRecord station = autoAdvanceIfEnded(ensureStation(stationId), now);
        return snapshotAndSchedule(station, nowMillis());
    }

    @Transactional
    public synchronized StationSnapshot play(String stationId) {
        long now = nowMillis();
        StationRecord station = ensureStation(stationId);
        if (station.currentTrackId() == null) {
            station = withCurrentTrack(station, catalogRepository.firstPlaybackTrack().orElse(null), now);
        }
        StationRecord updated = mutate(station, station.currentTrackId(), true, currentPosition(station, now), now, station.mode());
        stationRepository.save(updated);
        return publish(updated, now);
    }

    @Transactional
    public synchronized StationSnapshot pause(String stationId) {
        long now = nowMillis();
        StationRecord station = ensureStation(stationId);
        StationRecord updated = mutate(station, station.currentTrackId(), false, currentPosition(station, now), now, station.mode());
        stationRepository.save(updated);
        return publish(updated, now);
    }

    @Transactional
    public synchronized StationSnapshot seek(String stationId, double positionSeconds) {
        long now = nowMillis();
        StationRecord station = ensureStation(stationId);
        double clamped = clampPosition(positionSeconds, station.currentTrackId());
        StationRecord updated = mutate(station, station.currentTrackId(), station.playing(), clamped, now, station.mode());
        stationRepository.save(updated);
        return publish(updated, now);
    }

    @Transactional
    public synchronized StationSnapshot next(String stationId) {
        long now = nowMillis();
        StationRecord station = ensureStation(stationId);
        PlaybackTrackView next = station.currentTrackId() == null
            ? catalogRepository.firstPlaybackTrack().orElse(null)
            : catalogRepository.nextPlaybackTrack(station.currentTrackId(), station.mode() == PlaybackMode.SHUFFLE).orElse(null);
        StationRecord updated = withCurrentTrack(station, next, now);
        stationRepository.save(updated);
        return publish(updated, now);
    }

    @Transactional
    public synchronized StationSnapshot previous(String stationId) {
        long now = nowMillis();
        StationRecord station = ensureStation(stationId);
        double position = currentPosition(station, now);
        if (station.currentTrackId() != null && position > PREVIOUS_RESTART_THRESHOLD_SECONDS) {
            StationRecord restarted = mutate(station, station.currentTrackId(), station.playing(), 0.0, now, station.mode());
            stationRepository.save(restarted);
            return publish(restarted, now);
        }

        PlaybackTrackView previous = station.currentTrackId() == null
            ? catalogRepository.firstPlaybackTrack().orElse(null)
            : catalogRepository.previousPlaybackTrack(station.currentTrackId()).orElse(null);
        StationRecord updated = withCurrentTrack(station, previous, now);
        stationRepository.save(updated);
        return publish(updated, now);
    }

    @Transactional
    public synchronized StationSnapshot playTrack(String stationId, String trackId) {
        long now = nowMillis();
        PlaybackTrackView track = catalogRepository.findPlaybackTrack(trackId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "track not found"));
        StationRecord station = ensureStation(stationId);
        StationRecord updated = mutate(station, track.id(), true, 0.0, now, station.mode());
        stationRepository.save(updated);
        return publish(updated, now);
    }

    @Transactional
    public synchronized StationSnapshot setMode(String stationId, PlaybackMode mode) {
        long now = nowMillis();
        StationRecord station = ensureStation(stationId);
        StationRecord updated = mutate(station, station.currentTrackId(), station.playing(), currentPosition(station, now), now, mode);
        stationRepository.save(updated);
        return publish(updated, now);
    }

    @Transactional
    public synchronized StationSnapshot advanceIfCurrentVersion(String stationId, long expectedVersion) {
        long now = nowMillis();
        StationRecord station = ensureStation(stationId);
        if (station.version() != expectedVersion) {
            return snapshotAndSchedule(station, now);
        }
        StationRecord updated = autoAdvanceIfEnded(station, now);
        if (updated.version() == station.version()) {
            return snapshotAndSchedule(updated, now);
        }
        return publish(updated, now);
    }

    private StationRecord ensureStation(String stationId) {
        String normalizedId = stationId == null || stationId.isBlank()
            ? properties.getStation().getDefaultId()
            : stationId;
        StationRecord station = stationRepository.find(normalizedId)
            .orElseGet(() -> stationRepository.insert(
                normalizedId,
                catalogRepository.firstPlaybackTrack().map(PlaybackTrackView::id).orElse(null),
                nowMillis()
            ));
        if (station.currentTrackId() == null) {
            PlaybackTrackView firstTrack = catalogRepository.firstPlaybackTrack().orElse(null);
            if (firstTrack != null) {
                StationRecord updated = withCurrentTrack(station, firstTrack, nowMillis());
                stationRepository.save(updated);
                return updated;
            }
        }
        return station;
    }

    private StationSnapshot snapshot(StationRecord station, long nowEpochMillis) {
        PlaybackTrackView track = station.currentTrackId() == null
            ? null
            : catalogRepository.findPlaybackTrack(station.currentTrackId()).orElse(null);
        return new StationSnapshot(
            station.id(),
            station.version(),
            nowEpochMillis,
            station.playing(),
            station.mode(),
            toResponse(track),
            station.basePositionSeconds(),
            station.updatedAtEpochMillis(),
            clampPosition(currentPosition(station, nowEpochMillis), station.currentTrackId()),
            stationEventService.listenerCount(station.id())
        );
    }

    private StationSnapshot publish(StationRecord station, long nowEpochMillis) {
        StationSnapshot snapshot = snapshot(station, nowEpochMillis);
        stationEventService.broadcast(snapshot);
        playbackScheduler.schedule(snapshot);
        return snapshot;
    }

    private StationSnapshot snapshotAndSchedule(StationRecord station, long nowEpochMillis) {
        StationSnapshot snapshot = snapshot(station, nowEpochMillis);
        playbackScheduler.schedule(snapshot);
        return snapshot;
    }

    private StationRecord withCurrentTrack(StationRecord station, PlaybackTrackView track, long now) {
        return mutate(station, track == null ? null : track.id(), station.playing(), 0.0, now, station.mode());
    }

    private StationRecord mutate(
        StationRecord station,
        String currentTrackId,
        boolean playing,
        double basePositionSeconds,
        long nowEpochMillis,
        PlaybackMode mode
    ) {
        String now = Instant.ofEpochMilli(nowEpochMillis).toString();
        return new StationRecord(
            station.id(),
            station.name(),
            currentTrackId,
            playing,
            clampPosition(basePositionSeconds, currentTrackId),
            nowEpochMillis,
            station.version() + 1,
            mode,
            station.createdAt(),
            now
        );
    }

    private StationRecord autoAdvanceIfEnded(StationRecord station, long nowEpochMillis) {
        if (!station.playing() || station.currentTrackId() == null) {
            return station;
        }
        PlaybackTrackView currentTrack = catalogRepository.findPlaybackTrack(station.currentTrackId()).orElse(null);
        if (currentTrack == null || currentTrack.durationSeconds() <= 0) {
            return station;
        }
        if (currentPosition(station, nowEpochMillis) < currentTrack.durationSeconds()) {
            return station;
        }

        PlaybackTrackView next = catalogRepository.nextPlaybackTrack(
            station.currentTrackId(),
            station.mode() == PlaybackMode.SHUFFLE
        ).orElse(null);
        StationRecord updated = mutate(station, next == null ? null : next.id(), true, 0.0, nowEpochMillis, station.mode());
        stationRepository.save(updated);
        return updated;
    }

    private double currentPosition(StationRecord station, long nowEpochMillis) {
        double position = station.basePositionSeconds();
        if (station.playing()) {
            position += Math.max(0, nowEpochMillis - station.updatedAtEpochMillis()) / 1000.0;
        }
        return clampPosition(position, station.currentTrackId());
    }

    private double clampPosition(double positionSeconds, String trackId) {
        double position = Math.max(0.0, positionSeconds);
        if (trackId == null) {
            return position;
        }
        return catalogRepository.findPlaybackTrack(trackId)
            .map(PlaybackTrackView::durationSeconds)
            .filter(duration -> duration > 0)
            .map(duration -> Math.min(position, duration))
            .orElse(position);
    }

    private long nowMillis() {
        return clock.millis();
    }

    private static PlaybackTrackResponse toResponse(PlaybackTrackView track) {
        if (track == null) {
            return null;
        }
        return new PlaybackTrackResponse(
            track.id(),
            track.title(),
            track.albumId(),
            track.albumTitle(),
            track.durationSeconds(),
            track.mimeType(),
            track.streamUrl(),
            track.coverUrl()
        );
    }
}
