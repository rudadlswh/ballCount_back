package com.kbo.crawlerapi.repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AttendanceRepository {

    private final JdbcTemplate jdbcTemplate;

    public AttendanceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean gameExists(UUID gameId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM games WHERE id = ?)",
                Boolean.class,
                gameId
        );
        return Boolean.TRUE.equals(exists);
    }

    public Optional<UUID> resolveGameId(String gameIdentifier) {
        // 조건마다 인덱스를 타도록 나눕니다. id::text 비교나 OR로 묶으면 games 전체를 순차 스캔합니다.
        return jdbcTemplate.query(
                """
                SELECT id
                FROM (
                    SELECT id, 0 AS priority FROM games WHERE id = CAST(? AS uuid)
                    UNION ALL
                    SELECT id, 1 AS priority FROM games WHERE public_game_id = ?
                    UNION ALL
                    SELECT id, 2 AS priority FROM games WHERE provider_game_id = ?
                ) matches
                ORDER BY priority
                LIMIT 1
                """,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                canonicalUuidOrNull(gameIdentifier),
                gameIdentifier,
                gameIdentifier
        ).stream().findFirst();
    }

    private String canonicalUuidOrNull(String value) {
        try {
            return UUID.fromString(value).toString().equals(value) ? value : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public void upsert(UUID installationId, UUID gameId) {
        jdbcTemplate.update("""
                INSERT INTO attendance_records (installation_id, game_id, source)
                VALUES (?, ?, 'manual')
                ON CONFLICT (installation_id, game_id)
                DO UPDATE SET
                    source = 'manual',
                    updated_at = now()
                """, installationId, gameId);
    }

    public void delete(UUID installationId, UUID gameId) {
        jdbcTemplate.update(
                "DELETE FROM attendance_records WHERE installation_id = ? AND game_id = ?",
                installationId,
                gameId
        );
    }

    public List<UUID> findGameIds(UUID installationId) {
        return jdbcTemplate.query(
                """
                SELECT game_id
                FROM attendance_records
                WHERE installation_id = ?
                ORDER BY created_at ASC, game_id ASC
                """,
                (rs, rowNum) -> rs.getObject("game_id", UUID.class),
                installationId
        );
    }

    public List<AttendanceGameRecordRow> findRecords(UUID installationId) {
        return jdbcTemplate.query(
                """
                SELECT
                    g.id AS game_id,
                    g.public_game_id,
                    g.game_date,
                    g.scheduled_at,
                    g.stadium,
                    g.status,
                    g.is_cancelled,
                    g.is_postponed,
                    away.team_code AS away_team_id,
                    away.name AS away_team_name,
                    away.short_name AS away_team_short_name,
                    away.logo_url AS away_team_logo_url,
                    home.team_code AS home_team_id,
                    home.name AS home_team_name,
                    home.short_name AS home_team_short_name,
                    home.logo_url AS home_team_logo_url,
                    g.away_score,
                    g.home_score
                FROM attendance_records attendance
                JOIN games g ON g.id = attendance.game_id
                JOIN teams away ON away.id = g.away_team_id
                JOIN teams home ON home.id = g.home_team_id
                WHERE attendance.installation_id = ?
                ORDER BY g.scheduled_at DESC NULLS LAST, g.game_date DESC, attendance.created_at DESC
                """,
                (rs, rowNum) -> new AttendanceGameRecordRow(
                        rs.getObject("game_id", UUID.class),
                        rs.getString("public_game_id"),
                        rs.getObject("game_date", LocalDate.class),
                        rs.getObject("scheduled_at", OffsetDateTime.class),
                        rs.getString("stadium"),
                        rs.getString("status"),
                        rs.getBoolean("is_cancelled"),
                        rs.getBoolean("is_postponed"),
                        rs.getString("away_team_id"),
                        rs.getString("away_team_name"),
                        rs.getString("away_team_short_name"),
                        rs.getString("away_team_logo_url"),
                        rs.getString("home_team_id"),
                        rs.getString("home_team_name"),
                        rs.getString("home_team_short_name"),
                        rs.getString("home_team_logo_url"),
                        (Integer) rs.getObject("away_score"),
                        (Integer) rs.getObject("home_score")
                ),
                installationId
        );
    }
}
