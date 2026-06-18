package com.vkrs.catalog;

import java.util.List;

public record AlbumResponse(
    String id,
    String title,
    String albumArtist,
    String coverUrl,
    int trackCount,
    List<TrackResponse> tracks
) {
}
