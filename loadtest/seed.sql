-- 부하 테스트용 합성 데이터. 실제 사용자 데이터나 운영 데이터를 포함하지 않는다.
-- 반드시 로컬의 빈 테스트 DB에서만 실행한다.
\set ON_ERROR_STOP on
SET search_path = kbo_crawler_api;
DO $$ BEGIN
  IF current_database() <> 'kbo_loadtest' THEN RAISE EXCEPTION 'kbo_loadtest DB에서만 실행하세요'; END IF;
END $$;
SELECT setseed(0.42);

INSERT INTO teams (id, team_code, name, short_name, english_name)
SELECT md5('team' || code)::uuid, code, initcap(code), initcap(code), initcap(code)
FROM unnest(ARRAY['lg','ssg','kia','doosan','samsung','lotte','nc','kiwoom','kt','hanwha']) code;

-- 3개 시즌 x 144일 x 5경기 = 2,160경기 + 오늘 진행 중인 5경기
CREATE TEMP TABLE codes AS
SELECT ord - 1 AS idx, code, md5('team' || code)::uuid AS id
FROM unnest(ARRAY['lg','ssg','kia','doosan','samsung','lotte','nc','kiwoom','kt','hanwha']) WITH ORDINALITY t(code, ord);

CREATE TEMP TABLE days AS
SELECT season, make_date(season, 3, 24) + (n * 195 / 144) AS d, n FROM generate_series(2024, 2026) season, generate_series(0, 143) n
UNION ALL SELECT 2026, (now() AT TIME ZONE 'Asia/Seoul')::date, 144;

INSERT INTO games (id, public_game_id, provider, provider_game_id, game_date, scheduled_at, stadium, status,
                   home_team_id, away_team_id, home_score, away_score, season_type, series_id,
                   home_starting_pitcher_name, away_starting_pitcher_name, lineup_data, source_updated_at, final_confirmed_at)
SELECT md5('game' || d || g)::uuid,
       to_char(d, 'YYYYMMDD') || '-' || upper(a.code) || '-' || upper(h.code),
       'kbo', to_char(d, 'YYYYMMDD') || upper(left(a.code, 2)) || upper(left(h.code, 2)) || g,
       d, (d + time '18:30') AT TIME ZONE 'Asia/Seoul', '구장' || g,
       CASE WHEN n = 144 THEN 'live' ELSE 'final' END,
       h.id, a.id, floor(random() * 10)::int, floor(random() * 10)::int, 'regular_season', 0,
       '홈선발' || g, '원정선발' || g,
       (SELECT jsonb_build_object('rawHash', md5(d::text || g) || md5(g::text || d), 'awayTeamCode', a.code, 'homeTeamCode', h.code,
               'away', jsonb_agg(jsonb_build_object('battingOrder', b::text, 'position', 'CF', 'name', '원정타자' || b, 'teamCode', a.code)),
               'home', jsonb_agg(jsonb_build_object('battingOrder', b::text, 'position', 'CF', 'name', '홈타자' || b, 'teamCode', h.code)))
          FROM generate_series(1, 13) b),
       now(), CASE WHEN n = 144 THEN NULL ELSE now() END
FROM days CROSS JOIN generate_series(0, 4) g
JOIN codes h ON h.idx = (g * 2 + n) % 10
JOIN codes a ON a.idx = (g * 2 + 1 + n) % 10;

-- 스냅샷은 2026시즌만 경기당 350건(변경이 있을 때만 저장되는 구조를 반영)
INSERT INTO game_snapshots (id, game_id, inning, inning_half, inning_label, balls, strikes, outs, runner_on_first,
    home_score, away_score, home_hits, away_hits, home_errors, away_errors, home_balls, away_balls,
    raw_hash, source_updated_at, fetched_at, created_at, current_pitcher_name, current_batter_name)
SELECT gen_random_uuid(), g.id, 1 + s / 40, CASE WHEN s % 40 < 20 THEN 'top' ELSE 'bottom' END, (1 + s / 40) || '회',
       s % 4, s % 3, s % 3, s % 2 = 0, s / 60, s / 70, s / 30, s / 35, 0, 1, 3, 2,
       md5(g.id::text || s) || md5(s::text), g.scheduled_at + s * interval '30 s', g.scheduled_at + s * interval '30 s',
       g.scheduled_at + s * interval '30 s', '투수' || s % 9, '타자' || s % 9
FROM games g CROSS JOIN generate_series(1, 350) s WHERE g.game_date >= '2026-01-01';

INSERT INTO line_scores (id, game_id, inning_number, away_runs, home_runs)
SELECT gen_random_uuid(), g.id, i, floor(random() * 3)::int, floor(random() * 3)::int FROM games g CROSS JOIN generate_series(1, 9) i;

INSERT INTO game_batter_records (id, game_id, team_id, source_order, batting_order, position, player_name, at_bats, runs, hits, rbi, home_runs, walks, strikeouts, errors, batting_average)
SELECT gen_random_uuid(), g.id, t, o, 1 + o % 9, 'CF', '타자' || o, 4, 1, 1, 1, 0, 1, 1, 0, '0.280'
FROM games g CROSS JOIN LATERAL unnest(ARRAY[g.home_team_id, g.away_team_id]) t CROSS JOIN generate_series(1, 13) o;

INSERT INTO game_pitcher_records (id, game_id, team_id, source_order, pitching_order, player_name, appearance, innings_pitched, pitch_count, strikeouts, runs, earned_runs, era)
SELECT gen_random_uuid(), g.id, t, o, o, '투수' || o, CASE WHEN o = 1 THEN '선발' ELSE '구원' END, '2', 30, 2, 1, 1, '3.50'
FROM games g CROSS JOIN LATERAL unnest(ARRAY[g.home_team_id, g.away_team_id]) t CROSS JOIN generate_series(1, 5) o;

INSERT INTO team_ranks (season, team_id, rank, team_name, games_played, wins, losses, draws, winning_percentage, games_behind, streak_count)
SELECT s, id, idx + 1, code, 144, 72, 70, 2, 0.507, idx, 1 FROM codes CROSS JOIN generate_series(2024, 2026) s;

-- 설치 2,000개 x 15경기 = 직관 기록 30,000건 (설치 ID는 k6 스크립트와 같은 규칙으로 생성)
INSERT INTO attendance_records (installation_id, game_id)
SELECT ('00000000-0000-4000-8000-' || lpad(i::text, 12, '0'))::uuid, g.id
FROM generate_series(1, 2000) i
CROSS JOIN LATERAL (SELECT id FROM games ORDER BY md5(id::text || i) LIMIT 15) g;

ANALYZE;
SELECT relname, n_live_tup FROM pg_stat_user_tables WHERE schemaname = 'kbo_crawler_api' AND n_live_tup > 0 ORDER BY 2 DESC;
