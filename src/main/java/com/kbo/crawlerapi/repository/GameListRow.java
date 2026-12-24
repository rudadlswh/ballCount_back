package com.kbo.crawlerapi.repository;

import com.kbo.crawlerapi.domain.Game;
import com.kbo.crawlerapi.domain.GameCancelReason;
import com.kbo.crawlerapi.domain.GameStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 경기 목록 응답에 필요한 컬럼만 담는 조회 전용 행입니다.
 * 목록에서 쓰지 않는 lineup_data(jsonb)를 읽지 않도록 엔티티 대신 사용합니다.
 */
public record GameListRow(
        UUID id,
        String publicGameId,
        String provider,
        String providerGameId,
        LocalDate gameDate,
        OffsetDateTime scheduledAt,
        String stadium,
        GameStatus status,
        String statusReason,
        boolean cancelled,
        boolean postponed,
        GameCancelReason cancelReason,
        String awayTeamCode,
        String awayTeamName,
        String awayTeamShortName,
        String awayTeamLogoUrl,
        String homeTeamCode,
        String homeTeamName,
        String homeTeamShortName,
        String homeTeamLogoUrl,
        Integer awayScore,
        Integer homeScore,
        String inningState,
        String awayStartingPitcherName,
        String homeStartingPitcherName,
        String seasonType,
        Integer seriesId,
        OffsetDateTime updatedAt,
        OffsetDateTime sourceUpdatedAt
) {
    public boolean isRemovedFromSchedule() {
        return Game.isRemovedFromSchedule(status, seasonType, statusReason);
    }
}
