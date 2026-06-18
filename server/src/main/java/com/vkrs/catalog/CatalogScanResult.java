package com.vkrs.catalog;

import java.time.Instant;
import java.util.List;

public record CatalogScanResult(
    Instant startedAt,
    Instant completedAt,
    int albumCount,
    int trackCount,
    List<String> errors
) {
}
