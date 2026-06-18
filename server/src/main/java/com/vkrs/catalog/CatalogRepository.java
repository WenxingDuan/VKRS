package com.vkrs.catalog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class CatalogRepository {

    private final JdbcTemplate jdbcTemplate;

    public CatalogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public void replaceCatalog(List<ScannedAlbum> albums) {
        jdbcTemplate.update("DELETE FROM album");

        for (ScannedAlbum album : albums) {
            jdbcTemplate.update(
                """
                INSERT INTO album (id, title, album_artist, folder_path, cover_path, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                album.id(),
                album.title(),
                album.albumArtist(),
                album.folderPath().toString(),
                album.coverPath() == null ? null : album.coverPath().toString(),
                album.createdAt(),
                album.updatedAt()
            );

            for (ScannedTrack track : album.tracks()) {
                jdbcTemplate.update(
                    """
                    INSERT INTO track (
                        id, album_id, title, artist, disc_number, track_number, duration_seconds,
                        file_path, file_name, file_size_bytes, file_mtime, file_hash, mime_type,
                        created_at, updated_at
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    track.id(),
                    album.id(),
                    track.title(),
                    track.artist(),
                    track.discNumber(),
                    track.trackNumber(),
                    track.durationSeconds(),
                    track.filePath().toString(),
                    track.fileName(),
                    track.fileSizeBytes(),
                    track.fileMtime(),
                    track.fileHash(),
                    track.mimeType(),
                    track.createdAt(),
                    track.updatedAt()
                );
            }
        }
    }

    public List<AlbumResponse> listAlbums() {
        return readAlbums(null);
    }

    public Optional<AlbumResponse> findAlbum(String albumId) {
        List<AlbumResponse> albums = readAlbums(albumId);
        return albums.stream().findFirst();
    }

    public Optional<TrackMedia> findTrackMedia(String trackId) {
        return jdbcTemplate.query(
            """
            SELECT id, file_path, file_size_bytes, mime_type
            FROM track
            WHERE id = ?
            """,
            rs -> {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new TrackMedia(
                    rs.getString("id"),
                    java.nio.file.Path.of(rs.getString("file_path")),
                    rs.getLong("file_size_bytes"),
                    rs.getString("mime_type")
                ));
            },
            trackId
        );
    }

    public Optional<AlbumCover> findAlbumCover(String albumId) {
        return jdbcTemplate.query(
            """
            SELECT id, cover_path
            FROM album
            WHERE id = ? AND cover_path IS NOT NULL AND cover_path <> ''
            """,
            rs -> {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new AlbumCover(
                    rs.getString("id"),
                    java.nio.file.Path.of(rs.getString("cover_path"))
                ));
            },
            albumId
        );
    }

    public Optional<PlaybackTrackView> findPlaybackTrack(String trackId) {
        return jdbcTemplate.query(
            """
            SELECT
                t.id AS track_id,
                t.title AS track_title,
                t.duration_seconds,
                t.mime_type,
                a.id AS album_id,
                a.title AS album_title,
                a.cover_path
            FROM track t
            JOIN album a ON a.id = t.album_id
            WHERE t.id = ?
            """,
            rs -> {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(toPlaybackTrackView(rs));
            },
            trackId
        );
    }

    public Optional<PlaybackTrackView> firstPlaybackTrack() {
        List<PlaybackTrackView> tracks = orderedPlaybackTracks();
        return tracks.stream().findFirst();
    }

    public Optional<PlaybackTrackView> nextPlaybackTrack(String currentTrackId, boolean shuffle) {
        List<PlaybackTrackView> tracks = orderedPlaybackTracks();
        if (tracks.isEmpty()) {
            return Optional.empty();
        }
        if (shuffle) {
            if (tracks.size() == 1) {
                return Optional.of(tracks.getFirst());
            }
            List<PlaybackTrackView> choices = tracks.stream()
                .filter(track -> !track.id().equals(currentTrackId))
                .toList();
            return Optional.of(choices.get(ThreadLocalRandom.current().nextInt(choices.size())));
        }
        int index = indexOfTrack(tracks, currentTrackId);
        if (index < 0) {
            return Optional.of(tracks.getFirst());
        }
        return Optional.of(tracks.get((index + 1) % tracks.size()));
    }

    public Optional<PlaybackTrackView> previousPlaybackTrack(String currentTrackId) {
        List<PlaybackTrackView> tracks = orderedPlaybackTracks();
        if (tracks.isEmpty()) {
            return Optional.empty();
        }
        int index = indexOfTrack(tracks, currentTrackId);
        if (index < 0) {
            return Optional.of(tracks.getFirst());
        }
        int previous = index == 0 ? tracks.size() - 1 : index - 1;
        return Optional.of(tracks.get(previous));
    }

    private List<AlbumResponse> readAlbums(String albumId) {
        String sql = """
            SELECT
                a.id AS album_id,
                a.title AS album_title,
                a.album_artist,
                a.cover_path,
                t.id AS track_id,
                t.title AS track_title,
                t.artist AS track_artist,
                t.disc_number,
                t.track_number,
                t.duration_seconds,
                t.file_name,
                t.mime_type
            FROM album a
            LEFT JOIN track t ON t.album_id = a.id
            %s
            ORDER BY a.title COLLATE NOCASE, t.disc_number, t.track_number, t.file_name COLLATE NOCASE
            """.formatted(albumId == null ? "" : "WHERE a.id = ?");

        Object[] args = albumId == null ? new Object[] {} : new Object[] {albumId};
        Map<String, AlbumAccumulator> albums = new LinkedHashMap<>();

        jdbcTemplate.query(sql, rs -> {
            String id = rs.getString("album_id");
            AlbumAccumulator album = albums.get(id);
            if (album == null) {
                album = new AlbumAccumulator(
                    id,
                    rs.getString("album_title"),
                    rs.getString("album_artist"),
                    coverUrl(id, rs.getString("cover_path")),
                    new ArrayList<>()
                );
                albums.put(id, album);
            }

            String trackId = rs.getString("track_id");
            if (trackId != null) {
                album.tracks().add(new TrackResponse(
                    trackId,
                    rs.getString("track_title"),
                    rs.getString("track_artist"),
                    nullableInteger(rs, "disc_number"),
                    nullableInteger(rs, "track_number"),
                    rs.getDouble("duration_seconds"),
                    rs.getString("file_name"),
                    rs.getString("mime_type"),
                    "/api/media/tracks/" + trackId + "/stream"
                ));
            }
        }, args);

        return albums.values().stream()
            .map(album -> new AlbumResponse(
                album.id(),
                album.title(),
                album.albumArtist(),
                album.coverUrl(),
                album.tracks().size(),
                List.copyOf(album.tracks())
            ))
            .toList();
    }

    private List<PlaybackTrackView> orderedPlaybackTracks() {
        return jdbcTemplate.query(
            """
            SELECT
                t.id AS track_id,
                t.title AS track_title,
                t.duration_seconds,
                t.mime_type,
                a.id AS album_id,
                a.title AS album_title,
                a.cover_path
            FROM track t
            JOIN album a ON a.id = t.album_id
            ORDER BY a.title COLLATE NOCASE, t.disc_number, t.track_number, t.file_name COLLATE NOCASE
            """,
            (rs, rowNum) -> toPlaybackTrackView(rs)
        );
    }

    private static int indexOfTrack(List<PlaybackTrackView> tracks, String trackId) {
        for (int i = 0; i < tracks.size(); i += 1) {
            if (tracks.get(i).id().equals(trackId)) {
                return i;
            }
        }
        return -1;
    }

    private static PlaybackTrackView toPlaybackTrackView(java.sql.ResultSet rs) throws java.sql.SQLException {
        String albumId = rs.getString("album_id");
        String coverPath = rs.getString("cover_path");
        return new PlaybackTrackView(
            rs.getString("track_id"),
            rs.getString("track_title"),
            albumId,
            rs.getString("album_title"),
            rs.getDouble("duration_seconds"),
            rs.getString("mime_type"),
            "/api/media/tracks/" + rs.getString("track_id") + "/stream",
            coverUrl(albumId, coverPath)
        );
    }

    private static String coverUrl(String albumId, String coverPath) {
        if (coverPath == null || coverPath.isBlank()) {
            return null;
        }
        return "/api/media/albums/" + albumId + "/cover";
    }

    private static Integer nullableInteger(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private record AlbumAccumulator(
        String id,
        String title,
        String albumArtist,
        String coverUrl,
        List<TrackResponse> tracks
    ) {
    }
}
