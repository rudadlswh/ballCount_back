package com.kbo.crawlerapi.repository;

import com.kbo.crawlerapi.domain.Game;
import java.util.List;
import java.util.stream.Stream;

/** 테스트용 엔티티를 목록 조회 행으로 바꿉니다. */
public final class GameListRows {

    private GameListRows() {
    }

    public static List<GameListRow> of(Game... games) {
        return Stream.of(games).map(GameListRows::from).toList();
    }

    private static GameListRow from(Game g) {
        return new GameListRow(g.getId(), g.getPublicGameId(), g.getProvider(), g.getProviderGameId(), g.getGameDate(),
                g.getScheduledAt(), g.getStadium(), g.getStatus(), g.getStatusReason(), g.isCancelled(), g.isPostponed(),
                g.getCancelReason(), g.getAwayTeam().getTeamCode(), g.getAwayTeam().getName(), g.getAwayTeam().getShortName(),
                g.getAwayTeam().getLogoUrl(), g.getHomeTeam().getTeamCode(), g.getHomeTeam().getName(),
                g.getHomeTeam().getShortName(), g.getHomeTeam().getLogoUrl(), g.getAwayScore(), g.getHomeScore(),
                g.getInningState(), g.getAwayStartingPitcherName(), g.getHomeStartingPitcherName(), g.getSeasonType(),
                g.getSeriesId(), g.getUpdatedAt(), g.getSourceUpdatedAt());
    }
}
