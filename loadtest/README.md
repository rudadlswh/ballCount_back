# 조회 API 부하 테스트와 쿼리 개선 (2026-12-21)

## 결과

k6 동시 사용자 20명, 이전/이후를 번갈아 6회씩 측정한 중앙값입니다. 실패한 요청은 없습니다.

| 대상 | RPS 이전 → 이후 | p50 (ms) | p95 (ms) | p99 (ms) |
| --- | --- | --- | --- | --- |
| **혼합 부하 전체** | **349 → 1,258 (3.6배)** | 16.1 → 4.9 | **271.9 → 68.9 (-75%)** | 356.3 → 148.2 |
| `GET /v1/bootstrap` | 52 → 259 (5.0배) | 396.7 → 57.3 | 585.0 → 182.6 (-69%) | 677.6 → 265.8 |
| `GET /api/v1/games/month` | 1,109 → 3,357 (3.0배) | 14.0 → 3.7 | 36.5 → 15.6 (-57%) | 136.3 → 59.1 |
| `GET /api/v1/games?date=` | 8,972 → 16,658 (1.9배) | 1.3 → 0.8 | 4.3 → 2.7 | 17.6 → 8.0 |
| `POST /api/v1/attendance` | 5,245 → 13,094 (2.5배) | 2.8 → 1.0 | 6.4 → 2.4 (-63%) | 21.9 → 8.0 |

쿼리를 바꾸지 않은 엔드포인트입니다. 측정 환경의 편차를 보여줍니다.

| 대상 | RPS 이전 → 이후 | p95 (ms) |
| --- | --- | --- |
| `GET /api/v1/games/{id}/detail` | 4,668 → 4,730 | 11.0 → 10.6 |
| `GET /api/v1/games/{id}/realtime` | 10,280 → 10,070 | 4.0 → 4.0 |
| `GET /api/v1/standings` | 18,555 → 16,954 | 1.9 → 2.2 |
| `GET /api/v1/attendance` | 13,681 → 13,613 | 2.3 → 2.3 |

## 원인과 수정

### 1. 경기 목록이 쓰지 않는 컬럼까지 읽음

- `/v1/bootstrap`은 전 시즌 경기 2,165건을 매번 모두 읽습니다. `EXPLAIN ANALYZE`에서 DB 내부 실행은 3ms인데, 부하 중 `pg_stat_statements`의 평균은 144.5ms였습니다. 전체를 읽는 쿼리라 순차 스캔이 맞고, 인덱스로 줄일 수 없습니다.
- 목록 응답에 없는 `lineup_data`(jsonb)를 포함해 넓은 행을 전송하고 엔티티로 만드는 비용이 문제였습니다.
- 필요한 컬럼만 담는 `GameListRow` 조회로 바꿨습니다. bootstrap, 월별, 날짜별, 스코어보드가 함께 씁니다. 부하 중 bootstrap 쿼리 평균은 144.5ms → 15.1ms입니다.

### 2. 직관 저장의 경기 ID 조회가 순차 스캔

```
이전  Seq Scan on games  (Rows Removed by Filter: 2164, Buffers: shared hit=217)  0.589 ms
이후  Index Scan using idx_games_public_game_id
      Index Scan using idx_games_provider_game_id_lookup  (Buffers: shared hit=5)  0.036 ms
```

- `id::text = ? OR public_game_id = ? OR provider_game_id = ?` 조건은 인덱스를 쓸 수 없습니다. `UNION ALL`로 나누고 UUID는 `uuid` 타입으로 비교합니다. 우선순위(UUID → 공개 ID → 제공자 ID)는 그대로입니다.
- 기존 인덱스는 `(provider, provider_game_id)` 순서라 `provider_game_id` 단독 조회에 맞지 않아 V43으로 인덱스를 추가했습니다.
- 부하 중 쿼리 평균은 0.84ms → 0.01ms입니다.

## 검증

- 이전/이후 빌드의 GET 응답 20종이 바이트 단위로 같습니다.
- 전체 테스트 756개 중 실패 0개입니다. DB가 필요해 건너뛴 8개는 임시 DB로 따로 실행해 통과했습니다.

## 측정 조건과 한계

- Apple M3 / 16GB, Java 17(힙 1GB), PostgreSQL 16. k6, 앱, DB가 모두 같은 Mac에서 돌았으므로 **절대값은 운영 성능이 아니며** 전후 비교용입니다.
- 데이터는 합성입니다: 경기 2,165건(3시즌), 스냅샷 253,750건, 직관 기록 30,000건. bootstrap의 개선 폭은 저장된 경기 수에 따라 달라집니다.
- 혼합 비율은 앱 흐름을 가정한 값이며 실제 트래픽 비율이 아닙니다.
- "이후" 1·2회차는 바꾸지 않은 API까지 느려졌습니다. 원인은 확인하지 못했고, 제외하지 않고 중앙값에 포함했습니다.
- IP당 요청 제한은 전후 모두 껐습니다(`REGISTRATION_RATE_LIMIT_ENABLED=false`).
- 회차별 원본은 `results-2026-12-21.json`에 있습니다.

## 남은 문제

- `/v1/bootstrap`은 여전히 전 시즌 경기 약 769KB를 한 번에 내려줍니다. 더 줄이려면 앱과 맞춰 기간을 제한하거나 캐시해야 합니다.
- 빈 DB에서는 V25 마이그레이션이 실패합니다. `games.official_provider_game_id`를 만드는 마이그레이션이 없습니다. 테스트 DB에서는 컬럼을 직접 추가했습니다.

## 다시 실행하기

`~/.config/kbo/.env`는 원격 DB를 가리킵니다. 앱을 띄울 때 `-Duser.home=<빈 폴더>`로 이 파일을 차단하고 `SPRING_DATASOURCE_URL`에 로컬 주소를 직접 지정해야 합니다.

1. 로컬 PostgreSQL에 `kbo_loadtest` DB를 만들고 앱을 한 번 띄워 마이그레이션합니다.
   프로필은 `production`(스키마 이름이 고정되어 있음), `APP_SYNC_ENABLED=false`, `KBO_PUSH_ENABLED=false`, `KBO_FCM_PUSH_ENABLED=false`, 포트는 18088입니다.
2. `psql -d kbo_loadtest -f loadtest/seed.sql`
3. `k6 run loadtest/api-load.js` (엔드포인트별) 또는 `k6 run -e MODE=mixed -e SECONDS=15 loadtest/api-load.js` (혼합)

k6 스크립트는 로컬 주소가 아니면 실행을 거부합니다.
