package com.vkrs.catalog;

public record TrackResponse(
    String id,
    String title,
    String artist,
    Integer discNumber,
    Integer trackNumber,
    double durationSeconds,
    String fileName,
    String mimeType,
    String streamUrl
) {
}
