package com.vkrs.playback;

public record StationSnapshot(
    String stationId,
    long version,
    long serverTimeEpochMillis,
    boolean playing,
    PlaybackMode mode,
    PlaybackTrackResponse track,
    double basePositionSeconds,
    long updatedAtEpochMillis,
    double currentPositionSeconds,
    int listenerCount
) {
}
