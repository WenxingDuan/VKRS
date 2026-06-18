package com.vkrs.catalog;

import com.vkrs.config.VkrsProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

@Service
public class CatalogScanner {

    private static final Pattern DISC_FOLDER_PATTERN = Pattern.compile("^(?:cd|disc|disk|vol(?:ume)?)\\s*0*(\\d{1,2})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_DISC_TOKEN_PATTERN = Pattern.compile("^(?:cd|disc|disk)\\s*0*(\\d{1,2})\\s*[-_. ]+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DISC_TRACK_PATTERN = Pattern.compile("^(\\d{1,2})\\s*[-_.]\\s*(\\d{1,3})(?:\\s*[-_.)]\\s*|\\s+)(.+)$");
    private static final Pattern TRACK_NUMBER_PATTERN = Pattern.compile("^(\\d{1,3})(?:\\s*[-_.、.)]\\s*|\\s+)(.+)$");
    private static final Pattern YEAR_PATTERN = Pattern.compile("^(?:[\\[(])?((?:19|20)\\d{2})(?:[\\])])?$");
    private static final Pattern TRAILING_YEAR_PATTERN = Pattern.compile("\\s*[\\[(](?:19|20)\\d{2}[\\])]\\s*$");
    private static final Set<String> COVER_IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif");
    private static final List<String> PREFERRED_COVER_NAMES = List.of("cover", "folder", "front", "album", "artwork", "art", "jacket", "sleeve");

    private final VkrsProperties properties;
    private final CatalogRepository repository;
    private final AudioMetadataReader metadataReader;
    private final AlbumCoverExtractor coverExtractor;
    private volatile CatalogScanStatus status = CatalogScanStatus.empty();

    public CatalogScanner(
        VkrsProperties properties,
        CatalogRepository repository,
        AudioMetadataReader metadataReader,
        AlbumCoverExtractor coverExtractor
    ) {
        this.properties = properties;
        this.repository = repository;
        this.metadataReader = metadataReader;
        this.coverExtractor = coverExtractor;
    }

    public synchronized CatalogScanResult scan() {
        Instant startedAt = Instant.now();
        status = new CatalogScanStatus(true, startedAt, status.lastCompletedAt(), status.lastAlbumCount(), status.lastTrackCount(), status.lastErrors());

        List<String> errors = new ArrayList<>();
        List<ScannedAlbum> albums = scanFilesystem(errors);
        repository.replaceCatalog(albums);

        Instant completedAt = Instant.now();
        int trackCount = albums.stream().mapToInt(album -> album.tracks().size()).sum();
        CatalogScanResult result = new CatalogScanResult(startedAt, completedAt, albums.size(), trackCount, List.copyOf(errors));
        status = new CatalogScanStatus(false, startedAt, completedAt, albums.size(), trackCount, List.copyOf(errors));
        return result;
    }

    public CatalogScanStatus status() {
        return status;
    }

    private List<ScannedAlbum> scanFilesystem(List<String> errors) {
        Path root = properties.getLibrary().getRoot().toAbsolutePath().normalize();
        Set<String> allowedExtensions = normalizedExtensions(properties.getMedia().getAllowedExtensions());
        if (!Files.exists(root)) {
            errors.add("Library root does not exist: " + root);
            return List.of();
        }

        Map<Path, List<Path>> tracksByAlbumDir = new HashMap<>();
        try (Stream<Path> paths = Files.walk(root)) {
            paths
                .filter(Files::isRegularFile)
                .filter(path -> allowedExtensions.contains(AudioMimeTypes.extension(path)))
                .forEach(path -> tracksByAlbumDir.computeIfAbsent(albumDirectoryForTrack(root, path), ignored -> new ArrayList<>()).add(path));
        } catch (IOException ex) {
            errors.add("Failed to scan library root " + root + ": " + ex.getMessage());
        }

        Instant now = Instant.now();
        return tracksByAlbumDir.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(Comparator.comparing(path -> relativePath(root, path))))
            .map(entry -> toAlbum(root, entry.getKey(), entry.getValue(), now, errors))
            .flatMap(Optional::stream)
            .toList();
    }

    private Optional<ScannedAlbum> toAlbum(Path root, Path albumDir, List<Path> trackPaths, Instant now, List<String> errors) {
        List<ScannedTrack> tracks = trackPaths.stream()
            .sorted(Comparator.comparing(path -> path.getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
            .map(path -> toTrack(root, albumDir, path, now, errors))
            .flatMap(Optional::stream)
            .toList();

        if (tracks.isEmpty()) {
            return Optional.empty();
        }

        String relativeFolder = relativePath(root, albumDir);
        String albumId = stableId("album:" + relativeFolder);
        String folderTitle = albumDir.getFileName() == null ? root.getFileName().toString() : albumDir.getFileName().toString();
        AlbumFolderInfo folderInfo = albumFolderInfo(root, albumDir);
        String title = firstNonBlank(mostCommonNonBlank(tracks.stream().map(ScannedTrack::albumTitle).toList()), folderInfo.title(), cleanDisplayName(folderTitle));
        String albumArtist = firstNonBlank(
            mostCommonNonBlank(tracks.stream().map(ScannedTrack::albumArtist).toList()),
            folderInfo.artist(),
            commonTrackArtist(tracks)
        );
        Path coverPath = findFolderCover(albumDir)
            .or(() -> coverExtractor.extractEmbeddedCover(albumId, tracks))
            .orElse(null);
        return Optional.of(new ScannedAlbum(
            albumId,
            title,
            albumArtist,
            albumDir.toAbsolutePath().normalize(),
            coverPath,
            tracks,
            now.toString(),
            now.toString()
        ));
    }

    private Optional<ScannedTrack> toTrack(Path root, Path albumDir, Path trackPath, Instant now, List<String> errors) {
        try {
            String fileName = trackPath.getFileName().toString();
            String stem = stripExtension(fileName);
            TrackFileInfo fileInfo = trackFileInfo(stem);
            AudioMetadata metadata = metadataReader.read(trackPath);
            FileTime modifiedTime = Files.getLastModifiedTime(trackPath);
            long size = Files.size(trackPath);
            String relativeTrack = relativePath(root, trackPath);
            return Optional.of(new ScannedTrack(
                stableId("track:" + relativeTrack),
                firstNonBlank(metadata.title(), fileInfo.title()),
                firstNonBlank(metadata.artist(), fileInfo.artist()),
                metadata.albumTitle(),
                metadata.albumArtist(),
                firstNonNull(metadata.discNumber(), fileInfo.discNumber(), discNumberFromTrackFolder(albumDir, trackPath.getParent())),
                firstNonNull(metadata.trackNumber(), fileInfo.trackNumber()),
                metadata.durationSeconds(),
                trackPath.toAbsolutePath().normalize(),
                fileName,
                size,
                modifiedTime.toMillis(),
                relativeTrack + ":" + size + ":" + modifiedTime.toMillis(),
                AudioMimeTypes.mimeType(trackPath),
                metadata.embeddedCover(),
                now.toString(),
                now.toString()
            ));
        } catch (IOException ex) {
            errors.add("Failed to read track " + trackPath + ": " + ex.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<Path> findFolderCover(Path albumDir) {
        try (Stream<Path> paths = Files.walk(albumDir, 2)) {
            return paths
                .filter(Files::isRegularFile)
                .filter(CatalogScanner::isCoverImage)
                .min(Comparator
                    .comparingInt((Path path) -> coverScore(albumDir, path))
                    .thenComparing(path -> relativePath(albumDir, path), String.CASE_INSENSITIVE_ORDER))
                .map(path -> path.toAbsolutePath().normalize());
        } catch (IOException ex) {
            return Optional.empty();
        }
    }

    private static Set<String> normalizedExtensions(List<String> extensions) {
        Set<String> normalized = new HashSet<>();
        for (String extension : extensions) {
            normalized.add(extension.toLowerCase(Locale.ROOT).replaceFirst("^\\.", ""));
        }
        return normalized;
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? fileName : fileName.substring(0, dot);
    }

    private static Path albumDirectoryForTrack(Path root, Path trackPath) {
        Path trackDir = trackPath.getParent();
        if (trackDir == null) {
            return root;
        }
        if (discNumberFromFolderName(trackDir.getFileName()) != null && trackDir.getParent() != null) {
            Path parent = trackDir.getParent().toAbsolutePath().normalize();
            if (parent.startsWith(root)) {
                return parent;
            }
        }
        return trackDir;
    }

    private static AlbumFolderInfo albumFolderInfo(Path root, Path albumDir) {
        String folderName = cleanDisplayName(albumDir.getFileName() == null ? root.getFileName().toString() : albumDir.getFileName().toString());
        String parentArtist = parentArtistName(root, albumDir);
        ArtistTitleParts parsed = artistAlbumFromFolderName(folderName);
        if (parsed != null) {
            return new AlbumFolderInfo(cleanAlbumTitle(parsed.title()), firstNonBlank(parsed.artist(), parentArtist));
        }
        return new AlbumFolderInfo(cleanAlbumTitle(folderName), parentArtist);
    }

    private static String parentArtistName(Path root, Path albumDir) {
        Path parent = albumDir.getParent();
        if (parent == null || parent.toAbsolutePath().normalize().equals(root)) {
            return null;
        }

        String parentName = cleanDisplayName(parent.getFileName().toString());
        String normalized = parentName.toLowerCase(Locale.ROOT);
        if (Set.of("music", "musiclib", "library", "albums", "album", "lossless", "flac").contains(normalized)) {
            return null;
        }
        return parentName;
    }

    private static ArtistTitleParts artistAlbumFromFolderName(String folderName) {
        List<String> parts = splitDashParts(folderName);
        if (parts.size() < 2) {
            return null;
        }

        if (parts.size() >= 3 && isYear(parts.get(0))) {
            return new ArtistTitleParts(parts.get(1), joinParts(parts, 2, parts.size()));
        }
        if (parts.size() >= 3 && isYear(parts.get(1))) {
            return new ArtistTitleParts(parts.get(0), joinParts(parts, 2, parts.size()));
        }
        if (isYear(parts.get(0))) {
            return new ArtistTitleParts(null, joinParts(parts, 1, parts.size()));
        }
        if (isYear(parts.getLast()) && parts.size() >= 3) {
            return new ArtistTitleParts(parts.get(0), joinParts(parts, 1, parts.size() - 1));
        }
        return new ArtistTitleParts(parts.get(0), joinParts(parts, 1, parts.size()));
    }

    private static TrackFileInfo trackFileInfo(String stem) {
        String working = cleanDisplayName(stem);
        Integer discNumber = null;
        Integer trackNumber = null;

        Matcher matcher = LEADING_DISC_TOKEN_PATTERN.matcher(working);
        if (matcher.matches()) {
            discNumber = parseInteger(matcher.group(1));
            working = matcher.group(2).trim();
        }

        matcher = DISC_TRACK_PATTERN.matcher(working);
        if (matcher.matches()) {
            discNumber = firstNonNull(discNumber, parseInteger(matcher.group(1)));
            trackNumber = parseInteger(matcher.group(2));
            working = matcher.group(3).trim();
        } else {
            matcher = TRACK_NUMBER_PATTERN.matcher(working);
            if (matcher.matches()) {
                trackNumber = parseInteger(matcher.group(1));
                working = matcher.group(2).trim();
            }
        }

        ArtistTitleParts titleParts = artistTitleFromTrackName(working);
        return new TrackFileInfo(titleParts.title(), titleParts.artist(), discNumber, trackNumber);
    }

    private static ArtistTitleParts artistTitleFromTrackName(String trackName) {
        List<String> parts = splitDashParts(trackName);
        if (parts.size() < 2) {
            return new ArtistTitleParts(null, cleanDisplayName(trackName));
        }
        return new ArtistTitleParts(parts.get(0), joinParts(parts, 1, parts.size()));
    }

    private static Integer discNumberFromTrackFolder(Path albumDir, Path trackDir) {
        if (trackDir == null || trackDir.toAbsolutePath().normalize().equals(albumDir.toAbsolutePath().normalize())) {
            return null;
        }
        return discNumberFromFolderName(trackDir.getFileName());
    }

    private static Integer discNumberFromFolderName(Path folderName) {
        if (folderName == null) {
            return null;
        }
        Matcher matcher = DISC_FOLDER_PATTERN.matcher(cleanDisplayName(folderName.toString()));
        return matcher.matches() ? parseInteger(matcher.group(1)) : null;
    }

    private static boolean isCoverImage(Path path) {
        return COVER_IMAGE_EXTENSIONS.contains(AudioMimeTypes.extension(path));
    }

    private static int coverScore(Path albumDir, Path path) {
        int score = path.getParent() != null && path.getParent().toAbsolutePath().normalize().equals(albumDir.toAbsolutePath().normalize()) ? 0 : 1000;
        String stem = normalizedCoverStem(stripExtension(path.getFileName().toString()));
        int exactIndex = PREFERRED_COVER_NAMES.indexOf(stem);
        if (exactIndex >= 0) {
            return score + exactIndex;
        }

        for (int index = 0; index < PREFERRED_COVER_NAMES.size(); index += 1) {
            if (stem.contains(PREFERRED_COVER_NAMES.get(index))) {
                return score + 100 + index;
            }
        }
        return score + 500;
    }

    private static String normalizedCoverStem(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }

    private static String mostCommonNonBlank(List<String> values) {
        Map<String, Integer> counts = new HashMap<>();
        Map<String, String> originals = new HashMap<>();
        for (String value : values) {
            if (value == null || value.isBlank()) {
                continue;
            }
            String trimmed = value.trim();
            String key = trimmed.toLowerCase(Locale.ROOT);
            counts.merge(key, 1, Integer::sum);
            originals.putIfAbsent(key, trimmed);
        }
        return counts.entrySet().stream()
            .max(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
            .map(entry -> originals.get(entry.getKey()))
            .orElse(null);
    }

    private static String commonTrackArtist(List<ScannedTrack> tracks) {
        String mostCommon = mostCommonNonBlank(tracks.stream().map(ScannedTrack::artist).toList());
        if (mostCommon == null) {
            return null;
        }
        long distinctArtists = tracks.stream()
            .map(ScannedTrack::artist)
            .filter(value -> value != null && !value.isBlank())
            .map(value -> value.trim().toLowerCase(Locale.ROOT))
            .distinct()
            .count();
        return distinctArtists == 1 ? mostCommon : null;
    }

    private static String cleanDisplayName(String value) {
        return value.replace('_', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String cleanAlbumTitle(String value) {
        String cleaned = cleanDisplayName(value);
        cleaned = cleaned.replaceFirst("^(?:[\\[(])?(?:19|20)\\d{2}(?:[\\])])?\\s*[-_. ]+", "");
        cleaned = TRAILING_YEAR_PATTERN.matcher(cleaned).replaceFirst("");
        return cleanDisplayName(cleaned);
    }

    private static boolean isYear(String value) {
        return YEAR_PATTERN.matcher(value.trim()).matches();
    }

    private static List<String> splitDashParts(String value) {
        return Stream.of(value.split("\\s+-\\s+"))
            .map(CatalogScanner::cleanDisplayName)
            .filter(part -> !part.isBlank())
            .toList();
    }

    private static String joinParts(List<String> parts, int startInclusive, int endExclusive) {
        return String.join(" - ", parts.subList(startInclusive, endExclusive)).trim();
    }

    private static Integer parseInteger(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String relativePath(Path root, Path path) {
        return root.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    private static String stableId(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private record AlbumFolderInfo(String title, String artist) {
    }

    private record ArtistTitleParts(String artist, String title) {
    }

    private record TrackFileInfo(String title, String artist, Integer discNumber, Integer trackNumber) {
    }
}
