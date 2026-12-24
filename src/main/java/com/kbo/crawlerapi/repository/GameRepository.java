package com.kbo.crawlerapi.repository;

import java.time.Instant;
import java.time.LocalDate;
//import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.kbo.crawlerapi.domain.Game;
import com.kbo.crawlerapi.domain.GameStatus;

public interface GameRepository extends JpaRepository<Game, UUID> {

    String LIST_ROW_SELECT = """
            SELECT new com.kbo.crawlerapi.repository.GameListRow(
                g.id, g.publicGameId, g.provider, g.providerGameId, g.gameDate, g.scheduledAt, g.stadium,
                g.status, g.statusReason, g.isCancelled, g.isPostponed, g.cancelReason,
                away.teamCode, away.name, away.shortName, away.logoUrl,
                home.teamCode, home.name, home.shortName, home.logoUrl,
                g.awayScore, g.homeScore, g.inningState, g.awayStartingPitcherName, g.homeStartingPitcherName,
                g.seasonType, g.seriesId, g.updatedAt, g.sourceUpdatedAt)
            FROM Game g
            JOIN g.awayTeam away
            JOIN g.homeTeam home
            """;

    @Query(LIST_ROW_SELECT + """
            ORDER BY g.gameDate ASC, g.scheduledAt ASC, g.publicGameId ASC
            """)
    List<GameListRow> findAllListRows();

    @EntityGraph(attributePaths = {"homeTeam", "awayTeam"})
    List<Game> findByGameDateOrderByScheduledAtAscPublicGameIdAsc(LocalDate gameDate);

    @Query(LIST_ROW_SELECT + """
            WHERE g.gameDate BETWEEN :startDate AND :endDate
            ORDER BY g.gameDate ASC, g.scheduledAt ASC, g.publicGameId ASC
            """)
    List<GameListRow> findListRowsBetween(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @EntityGraph(attributePaths = {"homeTeam", "awayTeam"})
    List<Game> findByGameDateBetweenAndStatusOrderByGameDateAscScheduledAtAscPublicGameIdAsc(
            LocalDate startDate,
            LocalDate endDate,
            GameStatus status
    );

    @EntityGraph(attributePaths = {"homeTeam", "awayTeam"})
    Optional<Game> findByPublicGameId(String publicGameId);

    @EntityGraph(attributePaths = {"homeTeam", "awayTeam"})
    Optional<Game> findByProviderGameId(String providerGameId);

    Optional<Game> findByProviderAndProviderGameId(String provider, String providerGameId);

    List<Game> findAllByProviderAndGameDateAndHomeTeam_IdAndAwayTeam_Id(
            String provider,
            LocalDate gameDate,
            UUID homeTeamId,
            UUID awayTeamId
    );

    @Query(value = """
            SELECT
                g.id AS id,
                g.public_game_id AS "publicGameId",
                g.provider_game_id AS "providerGameId",
                g.status AS status,
                g.final_confirmed_at AS "finalConfirmedAt"
            FROM games g
            WHERE g.game_date = :gameDate
              AND g.status = 'final'
              AND (
                  NOT EXISTS (
                      SELECT 1
                      FROM game_batter_records br
                      WHERE br.game_id = g.id
                  )
                  OR NOT EXISTS (
                      SELECT 1
                      FROM game_pitcher_records pr
                      WHERE pr.game_id = g.id
                  )
              )
            ORDER BY g.scheduled_at ASC NULLS LAST, g.public_game_id ASC
            """, nativeQuery = true)
    List<BoxscoreBackfillTarget> findFinalBoxscoreBackfillTargetsByDate(@Param("gameDate") LocalDate gameDate);

    interface BoxscoreBackfillTarget {
        UUID getId();

        String getPublicGameId();

        String getProviderGameId();

        String getStatus();

        Instant getFinalConfirmedAt();
    }
}
