package com.vkrs.catalog;

public record PlaybackTrackView(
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
