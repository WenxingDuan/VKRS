package com.vkrs.media;

import com.vkrs.catalog.AlbumCover;
import com.vkrs.catalog.CatalogRepository;
import com.vkrs.catalog.TrackMedia;
import com.vkrs.config.VkrsProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/media")
public class MediaController {

    private final CatalogRepository repository;
    private final VkrsProperties properties;

    public MediaController(CatalogRepository repository, VkrsProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @GetMapping("/tracks/{trackId}/stream")
    public ResponseEntity<?> streamTrack(
        @PathVariable String trackId,
        @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader
    ) throws IOException {
        TrackMedia media = repository.findTrackMedia(trackId).orElse(null);
        if (media == null || !isAllowedLibraryFile(media.filePath()) || !Files.isRegularFile(media.filePath())) {
            return ResponseEntity.notFound().build();
        }

        FileSystemResource resource = new FileSystemResource(media.filePath());
        long size = Files.size(media.filePath());
        MediaType contentType = MediaType.parseMediaType(media.mimeType());

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.ACCEPT_RANGES, "bytes");
        headers.setCacheControl("private, max-age=86400");
        headers.setContentType(contentType);

        if (rangeHeader == null || rangeHeader.isBlank()) {
            headers.setContentLength(size);
            return new ResponseEntity<>(resource, headers, HttpStatus.OK);
        }

        List<HttpRange> ranges = HttpRange.parseRanges(rangeHeader);
        if (ranges.isEmpty()) {
            headers.setContentLength(size);
            return new ResponseEntity<>(resource, headers, HttpStatus.OK);
        }

        HttpRange range = ranges.getFirst();
        long start = range.getRangeStart(size);
        long end = range.getRangeEnd(size);
        long count = end - start + 1;
        headers.set(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + size);
        headers.setContentLength(count);
        return new ResponseEntity<>(
            new InputStreamResource(new BoundedFileInputStream(media.filePath(), start, count)),
            headers,
            HttpStatus.PARTIAL_CONTENT
        );
    }

    @GetMapping("/albums/{albumId}/cover")
    public ResponseEntity<Resource> albumCover(@PathVariable String albumId) throws IOException {
        AlbumCover cover = repository.findAlbumCover(albumId).orElse(null);
        if (cover == null || !isAllowedCoverFile(cover.filePath()) || !Files.isRegularFile(cover.filePath())) {
            return ResponseEntity.notFound().build();
        }

        FileSystemResource resource = new FileSystemResource(cover.filePath());
        return ResponseEntity.ok()
            .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofDays(7)).cachePrivate())
            .contentType(MediaType.parseMediaType(mimeType(cover.filePath())))
            .contentLength(Files.size(cover.filePath()))
            .body(resource);
    }

    private boolean isAllowedLibraryFile(Path filePath) {
        Path libraryRoot = properties.getLibrary().getRoot().toAbsolutePath().normalize();
        Path normalizedFile = filePath.toAbsolutePath().normalize();
        return normalizedFile.startsWith(libraryRoot);
    }

    private boolean isAllowedCoverFile(Path filePath) {
        Path normalizedFile = filePath.toAbsolutePath().normalize();
        Path libraryRoot = properties.getLibrary().getRoot().toAbsolutePath().normalize();
        Path coverCacheRoot = properties.coverCacheDir().toAbsolutePath().normalize();
        return normalizedFile.startsWith(libraryRoot) || normalizedFile.startsWith(coverCacheRoot);
    }

    private static String mimeType(Path path) {
        String fileName = path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (fileName.endsWith(".jpg") || fileName.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (fileName.endsWith(".png")) {
            return "image/png";
        }
        if (fileName.endsWith(".webp")) {
            return "image/webp";
        }
        if (fileName.endsWith(".gif")) {
            return "image/gif";
        }
        if (fileName.endsWith(".bmp")) {
            return "image/bmp";
        }
        if (fileName.endsWith(".avif")) {
            return "image/avif";
        }
        return "application/octet-stream";
    }

    private static final class BoundedFileInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        private BoundedFileInputStream(Path path, long start, long count) throws IOException {
            this.delegate = Files.newInputStream(path);
            this.delegate.skipNBytes(start);
            this.remaining = count;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int value = delegate.read();
            if (value >= 0) {
                remaining -= 1;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int requested = (int) Math.min(length, remaining);
            int read = delegate.read(buffer, offset, requested);
            if (read > 0) {
                remaining -= read;
            }
            return read;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
