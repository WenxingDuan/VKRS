package com.vkrs.playback;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StationRepository {

    private final JdbcTemplate jdbcTemplate;

    public StationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<StationRecord> find(String stationId) {
        return jdbcTemplate.query(
            """
            SELECT id, name, current_track_id, playing, base_position_seconds,
                   updated_at_epoch_millis, version, mode, created_at, updated_at
            FROM station
            WHERE id = ?
            """,
            rs -> {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapStation(rs));
            },
            stationId
        );
    }

    public StationRecord insert(String stationId, String currentTrackId, long nowEpochMillis) {
        String now = Instant.ofEpochMilli(nowEpochMillis).toString();
        StationRecord station = new StationRecord(
            stationId,
            stationId,
            currentTrackId,
            false,
            0.0,
            nowEpochMillis,
            0L,
            PlaybackMode.SEQUENTIAL,
            now,
            now
        );
        jdbcTemplate.update(
            """
            INSERT INTO station (
                id, name, current_track_id, playing, base_position_seconds,
                updated_at_epoch_millis, version, mode, created_at, updated_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            station.id(),
            station.name(),
            station.currentTrackId(),
            station.playing() ? 1 : 0,
            station.basePositionSeconds(),
            station.updatedAtEpochMillis(),
            station.version(),
            station.mode().name(),
            station.createdAt(),
            station.updatedAt()
        );
        return station;
    }

    public StationRecord save(StationRecord station) {
        jdbcTemplate.update(
            """
            UPDATE station
            SET name = ?,
                current_track_id = ?,
                playing = ?,
                base_position_seconds = ?,
                updated_at_epoch_millis = ?,
                version = ?,
                mode = ?,
                updated_at = ?
            WHERE id = ?
            """,
            station.name(),
            station.currentTrackId(),
            station.playing() ? 1 : 0,
            station.basePositionSeconds(),
            station.updatedAtEpochMillis(),
            station.version(),
            station.mode().name(),
            station.updatedAt(),
            station.id()
        );
        return station;
    }

    private static StationRecord mapStation(ResultSet rs) throws SQLException {
        return new StationRecord(
            rs.getString("id"),
            rs.getString("name"),
            rs.getString("current_track_id"),
            rs.getInt("playing") != 0,
            rs.getDouble("base_position_seconds"),
            rs.getLong("updated_at_epoch_millis"),
            rs.getLong("version"),
            PlaybackMode.valueOf(rs.getString("mode")),
            rs.getString("created_at"),
            rs.getString("updated_at")
        );
    }
}
