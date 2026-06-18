package com.vkrs.playback;

public record StationRecord(
    String id,
    String name,
    String currentTrackId,
    boolean playing,
    double basePositionSeconds,
    long updatedAtEpochMillis,
    long version,
    PlaybackMode mode,
    String createdAt,
    String updatedAt
) {
}
