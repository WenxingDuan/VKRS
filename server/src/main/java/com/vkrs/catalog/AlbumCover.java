package com.vkrs.catalog;

import java.nio.file.Path;

public record AlbumCover(
    String albumId,
    Path filePath
) {
}
