# 조회 API 부하 테스트와 쿼리 개선 (2026-12-21, 2차 2026-12-24)

## 1차 결과: 쿼리 개선 (2026-12-21)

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

## 2차 결과: bootstrap 캐시, ETag, 압축 (2026-12-24)

1차 이후 `/v1/bootstrap`이 여전히 전 시즌 경기 약 769KB를 매번 계산해서 내려줬습니다. 앱은 이미 저장한 ETag를 `If-None-Match`로 보내고 304를 처리하는데, 서버가 ETag를 주지 않았습니다. 앱 수정 없이 서버만 고쳤습니다.

- 직렬화된 응답, 미리 압축한 gzip 본문, ETag를 2초(`BOOTSTRAP_CACHE_TTL`) 동안 보관합니다. 동시에 몰린 요청은 한 번만 계산합니다.
- `If-None-Match`가 같으면 본문 없이 304로 응답합니다.
- `Accept-Encoding: gzip`이면 미리 압축한 본문(약 80KB)을 내려줍니다.
- 처음에는 서버 전체에 gzip을 켰습니다. 그러자 월별·날짜별·상세·실시간 API의 처리량이 25~35% 떨어져서 되돌렸습니다. Tomcat은 길이를 모르는 작은 응답까지 매 요청 압축하기 때문입니다.

1차 커밋과 번갈아 3회씩 측정한 중앙값입니다. 요청은 앱처럼 `Accept-Encoding: gzip`을 보냈고, 실패한 요청은 없습니다.

| 대상 | RPS 1차 → 2차 | p50 (ms) | p95 (ms) | p99 (ms) |
| --- | --- | --- | --- | --- |
| **혼합 부하 전체** | **1,254 → 4,207 (3.4배)** | 6.1 → 2.9 | **62.4 → 12.4** | 144.6 → 27.9 |
| `GET /v1/bootstrap` | 243 → 1,819 | 56.7 → 8.3 | 188.9 → 26.8 | 269.0 → 41.7 |
| `GET /v1/bootstrap` + `If-None-Match` | 290 → 42,843 | 47.5 → 0.3 | 171.1 → 0.9 | 231.6 → 1.8 |
| 월별 / 상세 (변경 없음) | 3,303 → 3,163 / 4,045 → 4,047 | | 17.6 → 16.2 / 12.9 → 12.0 | |
| 날짜별 / 실시간 (변경 없음) | 13,755 → 12,490 / 8,707 → 7,384 | | 3.0 → 3.5 / 5.5 → 6.3 | |

- 혼합 부하의 수신량은 168 → 110MB/s입니다.
- 날짜별·실시간 API는 이번에 바꾸지 않았는데 단독 측정에서 9~15% 낮게 나왔습니다. 원인은 확인하지 못했습니다. 혼합 부하에서는 실시간 p95가 35.1 → 7.9ms로 오히려 좋아졌습니다.
- 회차별 원본은 `results-2026-12-24-bootstrap.json`에 있습니다.

**알아둘 점:** bootstrap은 데이터가 바뀌어도 최대 2초 늦게 반영될 수 있습니다. 실시간 점수는 앱이 별도 실시간 API로 받습니다. `BOOTSTRAP_CACHE_TTL=PT0S`로 캐시를 끌 수 있습니다.

## 빈 DB 마이그레이션

예전에는 빈 DB에서 V11(`anon`, `authenticated` 역할이 없음)과 V25(`games.official_provider_game_id` 컬럼이 없음)가 실패했습니다. 이제 `FreshDatabaseMigrationCallback`이 해당 버전 직전에 빠진 객체를 만듭니다. 이미 적용된 운영 DB에서는 동작하지 않습니다. 새 PostgreSQL 클러스터에서 V1~V43이 수동 작업 없이 적용되는 것을 확인했습니다.

## 다시 실행하기

`~/.config/kbo/.env`는 원격 DB를 가리킵니다. 앱을 띄울 때 `-Duser.home=<빈 폴더>`로 이 파일을 차단하고 `SPRING_DATASOURCE_URL`에 로컬 주소를 직접 지정해야 합니다.

1. 로컬 PostgreSQL에 `kbo_loadtest` DB를 만들고 앱을 한 번 띄워 마이그레이션합니다(역할, 컬럼 수동 추가 불필요).
   프로필은 `production`(스키마 이름이 고정되어 있음), `APP_SYNC_ENABLED=false`, `KBO_PUSH_ENABLED=false`, `KBO_FCM_PUSH_ENABLED=false`, 포트는 18088입니다.
2. `psql -d kbo_loadtest -f loadtest/seed.sql`
3. `k6 run loadtest/api-load.js` (엔드포인트별) 또는 `k6 run -e MODE=mixed -e SECONDS=15 loadtest/api-load.js` (혼합)
   `TARGETS=bootstrap,month`로 대상을 고를 수 있고, `GZIP=0`이면 압축 요청을 끕니다. 1차 수치는 압축 요청 없이 측정했습니다.

k6 스크립트는 로컬 주소가 아니면 실행을 거부합니다.
