package com.vkrs.playback;

public record PlaybackTrackResponse(
    String id,
    String title,
    String albumId,
    String albumTitle,
    double durationSeconds,
    String mimeType,
    String streamUrl,
    String coverUrl
) {
}
