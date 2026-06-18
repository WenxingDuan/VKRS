package com.vkrs;

import static org.assertj.core.api.Assertions.assertThat;

import com.vkrs.catalog.CatalogRepository;
import com.vkrs.catalog.CatalogScanResult;
import com.vkrs.catalog.CatalogScanner;
import com.vkrs.playback.PlaybackMode;
import com.vkrs.playback.StationService;
import com.vkrs.playback.StationSnapshot;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.FileSystemUtils;

@SpringBootTest(properties = {
    "vkrs.data-dir=build/test-data",
    "vkrs.library.root=build/test-library"
})
class VkrsApplicationTests {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CatalogScanner scanner;

    @Autowired
    private CatalogRepository repository;

    @Autowired
    private StationService stationService;

    @BeforeEach
    void resetTestState() throws Exception {
        jdbcTemplate.update("DELETE FROM queue_item");
        jdbcTemplate.update("DELETE FROM play_history");
        jdbcTemplate.update("DELETE FROM station");
        jdbcTemplate.update("DELETE FROM album");
        FileSystemUtils.deleteRecursively(Path.of("build/test-library"));
    }

    @Test
    void contextLoadsAndRunsInitialMigration() {
        Integer tableCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('album', 'track', 'station')",
            Integer.class
        );

        assertThat(tableCount).isEqualTo(3);
    }

    @Test
    void scansLibraryIntoCatalog() throws Exception {
        Path albumDir = Path.of("build/test-library/Test Album");
        Files.createDirectories(albumDir);
        Files.writeString(albumDir.resolve("01 - First Track.flac"), "test audio placeholder");

        CatalogScanResult result = scanner.scan();

        assertThat(result.albumCount()).isEqualTo(1);
        assertThat(result.trackCount()).isEqualTo(1);
        assertThat(result.errors()).isEmpty();
        assertThat(repository.listAlbums())
            .singleElement()
            .satisfies(album -> {
                assertThat(album.title()).isEqualTo("Test Album");
                assertThat(album.tracks()).singleElement().satisfies(track -> {
                    assertThat(track.title()).isEqualTo("First Track");
                    assertThat(track.trackNumber()).isEqualTo(1);
                    assertThat(track.mimeType()).isEqualTo("audio/flac");
                });
            });
    }

    @Test
    void scansFolderFilenameAndFolderCoverFallbacks() throws Exception {
        Path albumDir = Path.of("build/test-library/Example Artist - 2024 - Folder Album");
        Path discDir = albumDir.resolve("Disc 2");
        Files.createDirectories(discDir);
        Files.writeString(albumDir.resolve("front.png"), "fake image placeholder");
        Files.writeString(discDir.resolve("03 - Guest Artist - Folder Song.flac"), "test audio placeholder");

        CatalogScanResult result = scanner.scan();

        assertThat(result.albumCount()).isEqualTo(1);
        assertThat(result.trackCount()).isEqualTo(1);
        assertThat(repository.listAlbums())
            .singleElement()
            .satisfies(album -> {
                assertThat(album.title()).isEqualTo("Folder Album");
                assertThat(album.albumArtist()).isEqualTo("Example Artist");
                assertThat(album.coverUrl()).isEqualTo("/api/media/albums/" + album.id() + "/cover");
                assertThat(repository.findAlbumCover(album.id()))
                    .get()
                    .satisfies(cover -> assertThat(cover.filePath().getFileName().toString()).isEqualTo("front.png"));
                assertThat(album.tracks()).singleElement().satisfies(track -> {
                    assertThat(track.title()).isEqualTo("Folder Song");
                    assertThat(track.artist()).isEqualTo("Guest Artist");
                    assertThat(track.discNumber()).isEqualTo(2);
                    assertThat(track.trackNumber()).isEqualTo(3);
                });
            });
    }

    @Test
    void scansAdditionalAudioFormatsIntoCatalog() throws Exception {
        Path albumDir = Path.of("build/test-library/Mixed Formats");
        Files.createDirectories(albumDir);
        Files.writeString(albumDir.resolve("01 - Lossless Wave.wav"), "test audio placeholder");
        Files.writeString(albumDir.resolve("02 - Mpeg Layer Three.mp3"), "test audio placeholder");
        Files.writeString(albumDir.resolve("03 - Apple Container.m4a"), "test audio placeholder");
        Files.writeString(albumDir.resolve("04 - Raw Aac.aac"), "test audio placeholder");
        Files.writeString(albumDir.resolve("05 - Ogg Audio.oga"), "test audio placeholder");
        Files.writeString(albumDir.resolve("06 - Matroska Audio.mka"), "test audio placeholder");
        Files.writeString(albumDir.resolve("07 - Windows Media.wma"), "test audio placeholder");
        Files.writeString(albumDir.resolve("08 - Wave Alias.wave"), "test audio placeholder");
        Files.writeString(albumDir.resolve("09 - Ogg Container.ogg"), "test audio placeholder");
        Files.writeString(albumDir.resolve("10 - Opus Audio.opus"), "test audio placeholder");
        Files.writeString(albumDir.resolve("11 - Webm Audio.webm"), "test audio placeholder");
        Files.writeString(albumDir.resolve("12 - Aiff Short.aif"), "test audio placeholder");
        Files.writeString(albumDir.resolve("13 - Aiff Long.aiff"), "test audio placeholder");
        Files.writeString(albumDir.resolve("14 - Aiff Compressed.aifc"), "test audio placeholder");
        Files.writeString(albumDir.resolve("15 - Apple Lossless.alac"), "test audio placeholder");
        Files.writeString(albumDir.resolve("16 - Monkey Audio.ape"), "test audio placeholder");
        Files.writeString(albumDir.resolve("ignored.txt"), "not audio");

        CatalogScanResult result = scanner.scan();

        assertThat(result.albumCount()).isEqualTo(1);
        assertThat(result.trackCount()).isEqualTo(16);
        Map<String, String> mimeTypesByFileName = repository.listAlbums().getFirst().tracks().stream()
            .collect(Collectors.toMap(track -> track.fileName().toLowerCase(), track -> track.mimeType()));
        assertThat(mimeTypesByFileName)
            .containsEntry("01 - lossless wave.wav", "audio/wav")
            .containsEntry("02 - mpeg layer three.mp3", "audio/mpeg")
            .containsEntry("03 - apple container.m4a", "audio/mp4")
            .containsEntry("04 - raw aac.aac", "audio/aac")
            .containsEntry("05 - ogg audio.oga", "audio/ogg")
            .containsEntry("06 - matroska audio.mka", "audio/x-matroska")
            .containsEntry("07 - windows media.wma", "audio/x-ms-wma")
            .containsEntry("08 - wave alias.wave", "audio/wav")
            .containsEntry("09 - ogg container.ogg", "audio/ogg")
            .containsEntry("10 - opus audio.opus", "audio/opus")
            .containsEntry("11 - webm audio.webm", "audio/webm")
            .containsEntry("12 - aiff short.aif", "audio/aiff")
            .containsEntry("13 - aiff long.aiff", "audio/aiff")
            .containsEntry("14 - aiff compressed.aifc", "audio/aiff")
            .containsEntry("15 - apple lossless.alac", "audio/alac")
            .containsEntry("16 - monkey audio.ape", "audio/x-ape")
            .doesNotContainKey("ignored.txt");
    }

    @Test
    void controlsStationTimeline() throws Exception {
        Path albumDir = Path.of("build/test-library/Test Album");
        Files.createDirectories(albumDir);
        Files.writeString(albumDir.resolve("01 - First Track.flac"), "test audio placeholder");
        Files.writeString(albumDir.resolve("02 - Second Track.flac"), "test audio placeholder");
        scanner.scan();

        StationSnapshot initial = stationService.status("main");
        assertThat(initial.playing()).isFalse();
        assertThat(initial.track().title()).isEqualTo("First Track");

        StationSnapshot playing = stationService.play("main");
        assertThat(playing.playing()).isTrue();
        assertThat(playing.version()).isGreaterThan(initial.version());

        StationSnapshot seeked = stationService.seek("main", 12.5);
        assertThat(seeked.currentPositionSeconds()).isEqualTo(12.5);
        assertThat(seeked.basePositionSeconds()).isEqualTo(12.5);

        StationSnapshot paused = stationService.pause("main");
        assertThat(paused.playing()).isFalse();
        assertThat(paused.currentPositionSeconds()).isGreaterThanOrEqualTo(12.5);

        StationSnapshot next = stationService.next("main");
        assertThat(next.track().title()).isEqualTo("Second Track");
        assertThat(next.currentPositionSeconds()).isZero();

        StationSnapshot previous = stationService.previous("main");
        assertThat(previous.track().title()).isEqualTo("First Track");

        StationSnapshot shuffle = stationService.setMode("main", PlaybackMode.SHUFFLE);
        assertThat(shuffle.mode()).isEqualTo(PlaybackMode.SHUFFLE);
    }

    @Test
    void advancesFinishedTrackWhenScheduledVersionStillMatches() throws Exception {
        Path albumDir = Path.of("build/test-library/Test Album");
        Files.createDirectories(albumDir);
        Files.writeString(albumDir.resolve("01 - First Track.flac"), "test audio placeholder");
        Files.writeString(albumDir.resolve("02 - Second Track.flac"), "test audio placeholder");
        scanner.scan();
        jdbcTemplate.update("UPDATE track SET duration_seconds = 0.1 WHERE file_name = ?", "01 - First Track.flac");

        stationService.play("main");
        StationSnapshot ended = stationService.seek("main", 0.1);
        StationSnapshot advanced = stationService.advanceIfCurrentVersion("main", ended.version());

        assertThat(advanced.track().title()).isEqualTo("Second Track");
        assertThat(advanced.playing()).isTrue();
        assertThat(advanced.currentPositionSeconds()).isZero();
        assertThat(advanced.version()).isGreaterThan(ended.version());
    }
}
