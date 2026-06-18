package com.vkrs.catalog;

public record AudioMetadata(
    String title,
    String artist,
    String albumTitle,
    String albumArtist,
    Integer discNumber,
    Integer trackNumber,
    double durationSeconds,
    boolean embeddedCover
) {

    static AudioMetadata empty() {
        return new AudioMetadata(null, null, null, null, null, null, 0.0, false);
    }
}
