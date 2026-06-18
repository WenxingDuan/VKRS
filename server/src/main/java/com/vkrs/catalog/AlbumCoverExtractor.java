package com.vkrs.catalog;

import com.vkrs.config.VkrsProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

@Service
public class AlbumCoverExtractor {

    private static final long FFMPEG_TIMEOUT_SECONDS = 15;

    private final VkrsProperties properties;

    public AlbumCoverExtractor(VkrsProperties properties) {
        this.properties = properties;
    }

    public Optional<Path> extractEmbeddedCover(String albumId, List<ScannedTrack> tracks) {
        List<ScannedTrack> candidates = tracks.stream()
            .filter(ScannedTrack::embeddedCover)
            .sorted(Comparator
                .comparing((ScannedTrack track) -> track.discNumber() == null ? Integer.MAX_VALUE : track.discNumber())
                .thenComparing(track -> track.trackNumber() == null ? Integer.MAX_VALUE : track.trackNumber())
                .thenComparing(ScannedTrack::fileName, String.CASE_INSENSITIVE_ORDER))
            .toList();

        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        Path coverCacheDir = properties.coverCacheDir().toAbsolutePath().normalize();
        Path output = coverCacheDir.resolve(albumId + ".jpg");
        Path temporary = coverCacheDir.resolve(albumId + ".tmp.jpg");

        for (ScannedTrack candidate : candidates) {
            if (tryExtract(candidate.filePath(), coverCacheDir, temporary, output)) {
                return Optional.of(output);
            }
        }
        return Optional.empty();
    }

    private boolean tryExtract(Path audioPath, Path coverCacheDir, Path temporary, Path output) {
        Process process = null;
        try {
            Files.createDirectories(coverCacheDir);
            Files.deleteIfExists(temporary);
            process = new ProcessBuilder(
                properties.getMedia().getFfmpegPath(),
                "-v", "error",
                "-y",
                "-i", audioPath.toString(),
                "-map", "0:v:0",
                "-frames:v", "1",
                "-an",
                temporary.toString()
            )
                .redirectErrorStream(true)
                .start();

            boolean completed = process.waitFor(FFMPEG_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!completed) {
                process.destroyForcibly();
                return false;
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(temporary) || Files.size(temporary) == 0) {
                Files.deleteIfExists(temporary);
                return false;
            }

            Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | InterruptedException | RuntimeException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // A stale temporary cover is harmless; the next scan will overwrite it.
            }
            return false;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
}
