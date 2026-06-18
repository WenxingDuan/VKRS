package com.vkrs.catalog;

import java.nio.file.Path;
import java.util.List;

public record ScannedAlbum(
    String id,
    String title,
    String albumArtist,
    Path folderPath,
    Path coverPath,
    List<ScannedTrack> tracks,
    String createdAt,
    String updatedAt
) {
}
