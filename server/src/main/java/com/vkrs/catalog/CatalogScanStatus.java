package com.vkrs.catalog;

import java.time.Instant;
import java.util.List;

public record CatalogScanStatus(
    boolean running,
    Instant lastStartedAt,
    Instant lastCompletedAt,
    int lastAlbumCount,
    int lastTrackCount,
    List<String> lastErrors
) {

    static CatalogScanStatus empty() {
        return new CatalogScanStatus(false, null, null, 0, 0, List.of());
    }
}
