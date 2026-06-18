package com.vkrs.catalog;

import java.nio.file.Path;

public record ScannedTrack(
    String id,
    String title,
    String artist,
    String albumTitle,
    String albumArtist,
    Integer discNumber,
    Integer trackNumber,
    double durationSeconds,
    Path filePath,
    String fileName,
    long fileSizeBytes,
    long fileMtime,
    String fileHash,
    String mimeType,
    boolean embeddedCover,
    String createdAt,
    String updatedAt
) {
}
