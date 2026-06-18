package com.vkrs.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vkrs.config.VkrsProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class AudioMetadataReader {

    private static final long FFPROBE_TIMEOUT_SECONDS = 10;
    private static final Pattern FIRST_INTEGER_PATTERN = Pattern.compile("(\\d+)");

    private final VkrsProperties properties;
    private final ObjectMapper objectMapper;

    public AudioMetadataReader(VkrsProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public AudioMetadata read(Path audioPath) {
        Process process = null;
        try {
            process = new ProcessBuilder(
                properties.getMedia().getFfprobePath(),
                "-v", "error",
                "-show_format",
                "-show_streams",
                "-of", "json",
                audioPath.toString()
            )
                .redirectErrorStream(true)
                .start();

            boolean completed = process.waitFor(FFPROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!completed) {
                process.destroyForcibly();
                return AudioMetadata.empty();
            }
            if (process.exitValue() != 0) {
                return AudioMetadata.empty();
            }

            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return parseProbeOutput(output);
        } catch (IOException | InterruptedException | RuntimeException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return AudioMetadata.empty();
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    AudioMetadata parseProbeOutput(String output) throws IOException {
        if (output.isBlank()) {
            return AudioMetadata.empty();
        }

        JsonNode root = objectMapper.readTree(output);
        JsonNode format = root.path("format");
        JsonNode tags = format.path("tags");
        return new AudioMetadata(
            tag(tags, "title").orElse(null),
            tag(tags, "artist").orElse(null),
            tag(tags, "album").orElse(null),
            tag(tags, "album_artist", "albumartist", "album artist", "albumartistsort").orElse(null),
            tag(tags, "disc", "discnumber", "disc number", "part_of_a_set", "tpos")
                .flatMap(AudioMetadataReader::firstInteger)
                .orElse(null),
            tag(tags, "track", "tracknumber", "track number", "trck")
                .flatMap(AudioMetadataReader::firstInteger)
                .orElse(null),
            positiveDouble(format.path("duration").asText(null)).orElse(0.0),
            hasEmbeddedCover(root.path("streams"))
        );
    }

    private static Optional<String> tag(JsonNode tags, String... requestedNames) {
        if (!tags.isObject()) {
            return Optional.empty();
        }

        List<String> normalizedRequestedNames = java.util.Arrays.stream(requestedNames)
            .map(AudioMetadataReader::normalizeTagName)
            .toList();
        Iterator<String> names = tags.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (normalizedRequestedNames.contains(normalizeTagName(name))) {
                String value = tags.path(name).asText(null);
                if (value != null && !value.isBlank()) {
                    return Optional.of(value.trim());
                }
            }
        }
        return Optional.empty();
    }

    private static String normalizeTagName(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[_\\-\\s]+", "");
    }

    private static Optional<Integer> firstInteger(String value) {
        Matcher matcher = FIRST_INTEGER_PATTERN.matcher(value);
        if (!matcher.find()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Integer.parseInt(matcher.group(1)));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private static Optional<Double> positiveDouble(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            double parsed = Double.parseDouble(value);
            return parsed > 0 ? Optional.of(parsed) : Optional.empty();
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private static boolean hasEmbeddedCover(JsonNode streams) {
        if (!streams.isArray()) {
            return false;
        }
        for (JsonNode stream : streams) {
            JsonNode disposition = stream.path("disposition");
            if (disposition.path("attached_pic").asInt(0) == 1) {
                return true;
            }
        }
        return false;
    }
}
