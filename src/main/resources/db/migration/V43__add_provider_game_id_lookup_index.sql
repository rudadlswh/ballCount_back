-- 기존 인덱스는 (provider, provider_game_id) 순서라 provider_game_id 단독 조회에 쓸 수 없다.
CREATE INDEX IF NOT EXISTS idx_games_provider_game_id_lookup
    ON ${appSchema}.games (provider_game_id);
