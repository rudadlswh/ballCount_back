// 볼카운트 조회 API 부하 테스트. 로컬 주소에만 실행된다.
//   k6 run -e SUMMARY=out.json api-load.js            엔드포인트별 최대 처리량(순차)
//   k6 run -e MODE=mixed -e SUMMARY=out.json api-load.js   앱 사용을 가정한 혼합 부하
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://127.0.0.1:18088';
if (!/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(BASE)) {
  throw new Error(`로컬 주소에만 부하를 걸 수 있습니다: ${BASE}`);
}
const VUS = Number(__ENV.VUS || 20);
const SECONDS = Number(__ENV.SECONDS || 8);
const GAP = 1;
const MODE = __ENV.MODE || 'isolated';
// iOS URLSession처럼 gzip을 받는다. GZIP=0이면 끈다.
const ENCODING = __ENV.GZIP === '0' ? {} : { 'Accept-Encoding': 'gzip' };

const pick = (list) => list[Math.floor(Math.random() * list.length)];
const pad = (n, width) => String(n).padStart(width, '0');
const installation = (n) => `00000000-0000-4000-8000-${pad(n, 12)}`;

let warming = false;
const tag = (name, headers = {}) => ({ tags: { name: warming ? 'setup' : name }, headers: { ...ENCODING, ...headers } });

const requests = {
  bootstrap: () => http.get(`${BASE}/v1/bootstrap`, tag('bootstrap')),
  // 앱이 저장한 ETag로 다시 확인하는 요청. 데이터가 그대로면 304가 정상이다.
  bootstrap_revalidate: (d) => http.get(`${BASE}/v1/bootstrap`, tag('bootstrap_revalidate', d.etag ? { 'If-None-Match': d.etag } : {})),
  month: () => http.get(`${BASE}/api/v1/games/month?year=${pick([2024, 2025, 2026])}&month=${pick([4, 5, 6, 7, 8, 9])}`, tag('month')),
  date: (d) => http.get(`${BASE}/api/v1/games?date=${pick(d.dates)}`, tag('date')),
  detail: (d) => http.get(`${BASE}/api/v1/games/${pick(d.ids)}/detail`, tag('detail')),
  live_state: (d) => http.get(`${BASE}/api/v1/games/${pick(d.ids)}/realtime`, tag('live_state')),
  standings: () => http.get(`${BASE}/api/v1/standings?season=2026`, tag('standings')),
  attendance_list: () => http.get(`${BASE}/api/v1/attendance?installationId=${installation(1 + Math.floor(Math.random() * 2000))}`, tag('attendance_list')),
  // 시드와 겹치지 않는 설치 ID(900001~)만 사용해 실행 전후 정리가 쉽다.
  attendance_save: (d) => http.post(`${BASE}/api/v1/attendance`,
    JSON.stringify({ installationId: installation(900001 + Math.floor(Math.random() * 500)), gameId: pick(d.ids) }),
    tag('attendance_save', { 'Content-Type': 'application/json' })),
};
const names = __ENV.TARGETS ? __ENV.TARGETS.split(',') : Object.keys(requests);
// 앱 흐름을 가정한 비율(실측 트래픽이 아님): 경기 중 폴링이 가장 많고 첫 실행과 일정 조회가 뒤따른다.
const mix = [['live_state', 40], ['bootstrap', 15], ['month', 15], ['detail', 12], ['date', 6], ['attendance_list', 5], ['standings', 4], ['attendance_save', 3]];

const scenarios = {};
const thresholds = {};
if (MODE === 'mixed') {
  scenarios.mixed = { executor: 'constant-vus', vus: VUS, duration: `${SECONDS}s`, exec: 'mixed' };
} else {
  names.forEach((name, i) => {
    scenarios[name] = {
      executor: 'constant-vus', vus: VUS, duration: `${SECONDS}s`, startTime: `${i * (SECONDS + GAP)}s`,
      gracefulStop: `${GAP}s`, exec: 'single', env: { TARGET: name },
    };
  });
}
// 태그별 통계를 요약에 남기기 위한 항상 참인 기준
names.forEach((name) => {
  thresholds[`http_req_duration{name:${name}}`] = ['max>=0'];
  thresholds[`http_reqs{name:${name}}`] = ['count>=0'];
});
thresholds.checks = ['rate>0.999'];

export const options = { scenarios, thresholds, summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'] };

export function setup() {
  const dates = [];
  const ids = [];
  for (const [year, month] of [[2026, 5], [2026, 6], [2026, 7]]) {
    const body = http.get(`${BASE}/api/v1/games/month?year=${year}&month=${month}`, { tags: { name: 'setup' } }).json();
    body.games.forEach((game) => { ids.push(game.gameId || game.publicGameId || game.id); dates.push(game.gameDate || game.date); });
  }
  if (!ids[0] || !dates[0]) throw new Error('시드 데이터를 먼저 넣어주세요');
  // 워밍업: JIT과 버퍼 캐시 영향을 줄인다
  const etag = http.get(`${BASE}/v1/bootstrap`, { tags: { name: 'setup' } }).headers.Etag || null;
  warming = true;
  for (let i = 0; i < 40; i++) names.forEach((name) => requests[name]({ ids, dates, etag }));
  return { ids, dates, etag };
}

const verify = (res) => check(res, { 'status 200 or 304': (r) => r.status === 200 || r.status === 304 });
export function single(data) { verify(requests[__ENV.TARGET](data)); }
export function mixed(data) {
  let roll = Math.random() * 100;
  for (const [name, weight] of mix) {
    roll -= weight;
    if (roll < 0) { verify(requests[name](data)); return; }
  }
  verify(requests.live_state(data));
}

export function handleSummary(data) {
  const ms = (v) => Number(v.toFixed(2));
  const rows = names.map((name) => {
    const t = data.metrics[`http_req_duration{name:${name}}`].values;
    const n = data.metrics[`http_reqs{name:${name}}`].values.count;
    return { name, requests: n, rps: ms(n / SECONDS), avg: ms(t.avg), p50: ms(t.med), p95: ms(t['p(95)']), p99: ms(t['p(99)']), max: ms(t.max) };
  });
  const total = rows.reduce((sum, r) => sum + r.requests, 0);
  const result = { mode: MODE, vus: VUS, seconds: SECONDS, failed: data.metrics.http_req_failed.values.rate,
    receivedMBps: ms(data.metrics.data_received.values.count / SECONDS / 1e6), rows };
  if (MODE === 'mixed') {
    const t = data.metrics.http_req_duration.values;
    result.total = { rps: ms(total / SECONDS), p50: ms(t.med), p95: ms(t['p(95)']), p99: ms(t['p(99)']) };
  }
  const text = `수신 ${result.receivedMBps} MB/s\n` + rows.map((r) => `${r.name.padEnd(16)} rps=${String(r.rps).padStart(8)} p50=${String(r.p50).padStart(7)} p95=${String(r.p95).padStart(7)} p99=${String(r.p99).padStart(7)}`).join('\n');
  const out = { stdout: `${text}\n${result.total ? `전체 ${JSON.stringify(result.total)}\n` : ''}실패율 ${result.failed}\n` };
  if (__ENV.SUMMARY) out[__ENV.SUMMARY] = JSON.stringify(result, null, 2);
  return out;
}
