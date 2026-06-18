package com.vkrs.catalog;

import java.nio.file.Path;

public record TrackMedia(
    String trackId,
    Path filePath,
    long fileSizeBytes,
    String mimeType
) {
}
