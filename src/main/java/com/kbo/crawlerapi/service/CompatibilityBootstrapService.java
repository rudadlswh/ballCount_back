package com.kbo.crawlerapi.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapGameDto;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapGameEventDto;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapNotificationDto;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapResponse;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapRunnerStateDto;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapTeamDto;
import com.kbo.crawlerapi.domain.GameSnapshot;
import com.kbo.crawlerapi.domain.GameStatus;
import com.kbo.crawlerapi.domain.Team;
import com.kbo.crawlerapi.repository.GameListRow;
import com.kbo.crawlerapi.repository.GameRepository;
import com.kbo.crawlerapi.repository.GameSnapshotRepository;
import com.kbo.crawlerapi.repository.TeamRepository;

@Service
public class CompatibilityBootstrapService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final GameRepository gameRepository;
    private final GameSnapshotRepository gameSnapshotRepository;
    private final TeamRepository teamRepository;
    private final Clock applicationClock;

    public CompatibilityBootstrapService(
            GameRepository gameRepository,
            GameSnapshotRepository gameSnapshotRepository,
            TeamRepository teamRepository,
            Clock applicationClock
    ) {
        this.gameRepository = gameRepository;
        this.gameSnapshotRepository = gameSnapshotRepository;
        this.teamRepository = teamRepository;
        this.applicationClock = applicationClock;
    }

    public CompatibilityBootstrapResponse getBootstrap() {
        LocalDate today = LocalDate.now(applicationClock);
        List<GameListRow> allGames = gameRepository.findAllListRows()
                .stream().filter(game -> !game.isRemovedFromSchedule()).toList();

        Map<UUID, GameSnapshot> todaysSnapshotsByGameId = new HashMap<>();
        allGames.stream()
                .filter(game -> game.gameDate().equals(today))
                .forEach(game -> {
                    GameSnapshot latestSnapshot = findLatestSnapshotForGame(game);
                    if (latestSnapshot != null) {
                        todaysSnapshotsByGameId.put(game.id(), latestSnapshot);
                    }
                });

        return new CompatibilityBootstrapResponse(
                teamRepository.findAll().stream()
                        .sorted((left, right) -> left.getTeamCode().compareTo(right.getTeamCode()))
                        .map(this::toTeamDto)
                        .toList(),
                allGames.stream()
                        .map(game -> toGameDto(game, todaysSnapshotsByGameId.get(game.id())))
                        .toList(),
                List.<CompatibilityBootstrapNotificationDto>of(),
                null
        );
    }

    private GameSnapshot findLatestSnapshotForGame(GameListRow game) {
        return gameSnapshotRepository.findTopByGame_IdOrderByFetchedAtDescCreatedAtDesc(game.id())
                .orElse(null);
    }

    private CompatibilityBootstrapTeamDto toTeamDto(Team team) {
        return new CompatibilityBootstrapTeamDto(
                team.getTeamCode(),
                team.getName(),
                team.getShortName(),
                team.getEnglishName() != null ? team.getEnglishName() : team.getName(),
                team.getShortName(),
                null
        );
    }

    private CompatibilityBootstrapGameDto toGameDto(GameListRow game, GameSnapshot latestSnapshot) {
        return new CompatibilityBootstrapGameDto(
                game.id(),
                game.providerGameId(),
                toKst(game.scheduledAt()),
                game.stadium(),
                game.awayTeamCode(),
                game.homeTeamCode(),
                resolvedAwayScore(game, latestSnapshot),
                resolvedHomeScore(game, latestSnapshot),
                toStatusCode(game),
                toStatusText(game),
                game.seasonType(),
                toInningText(game, latestSnapshot),
                toRunnerState(latestSnapshot),
                latestSnapshot != null ? latestSnapshot.getOuts() : null,
                null,
                List.<CompatibilityBootstrapGameEventDto>of(),
                null,
                game.seriesId()
        );
    }

    private Integer resolvedAwayScore(GameListRow game, GameSnapshot latestSnapshot) {
        if (latestSnapshot != null && latestSnapshot.getAwayScore() != null) {
            return latestSnapshot.getAwayScore();
        }
        return game.awayScore();
    }

    private Integer resolvedHomeScore(GameListRow game, GameSnapshot latestSnapshot) {
        if (latestSnapshot != null && latestSnapshot.getHomeScore() != null) {
            return latestSnapshot.getHomeScore();
        }
        return game.homeScore();
    }

    private String toStatusCode(GameListRow game) {
        return switch (game.status()) {
            case SCHEDULED -> "PRE";
            case LIVE -> "LIVE";
            case FINAL -> "FINAL";
            case POSTPONED, DELAYED, SUSPENDED -> "DELAY";
            case CANCELLED -> "CANCELLED";
            case UNKNOWN -> "PRE";
        };
    }

    private String toStatusText(GameListRow game) {
        return switch (game.status()) {
            case SCHEDULED -> "예정";
            case LIVE -> "LIVE";
            case FINAL -> "종료";
            case POSTPONED, DELAYED -> "경기 지연";
            case SUSPENDED -> "우천 중단";
            case CANCELLED -> "취소";
            case UNKNOWN -> "예정";
        };
    }

    private String toInningText(GameListRow game, GameSnapshot latestSnapshot) {
        if (latestSnapshot != null && latestSnapshot.getInningLabel() != null) {
            return latestSnapshot.getInningLabel();
        }
        if (game.status() == GameStatus.FINAL) {
            return "종료";
        }
        if (game.status() == GameStatus.CANCELLED) {
            return "취소";
        }
        return game.inningState();
    }

    private CompatibilityBootstrapRunnerStateDto toRunnerState(GameSnapshot latestSnapshot) {
        if (latestSnapshot == null || latestSnapshot.getInning() == null) {
            return null;
        }
        return new CompatibilityBootstrapRunnerStateDto(
                latestSnapshot.isRunnerOnFirst(),
                latestSnapshot.isRunnerOnSecond(),
                latestSnapshot.isRunnerOnThird()
        );
    }

    private OffsetDateTime toKst(OffsetDateTime value) {
        return value == null ? null : value.atZoneSameInstant(KST).toOffsetDateTime();
    }
}
