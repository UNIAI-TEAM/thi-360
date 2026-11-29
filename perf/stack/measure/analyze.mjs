#!/usr/bin/env node
// Số liệu phía máy chủ của một lần đo buổi thi chuẩn, cho báo cáo:
//   node perf/stack/measure/analyze.mjs <cpu-per-second.csv> <nginx.jsonl> [LOGIN_WINDOW_SEC=600] [START_WINDOW_SEC=120]
// t0 là dòng log cổng 80 đầu tiên (request đầu của k6 sau setup). Pha: đăng nhập [t0, t0+login),
// bắt đầu [t0+login, t0+login+start), làm bài [t0+login+start, hết). Phân vị: phần tử thứ floor(p·n) của dãy đã sắp.
import { readFileSync } from "node:fs";

const [csvPath, nginxPath, loginSec = "600", startSec = "120"] = process.argv.slice(2);
const pct = (xs, p) => {
  const s = [...xs].sort((a, b) => a - b);
  return s.length ? s[Math.min(s.length - 1, Math.floor(p * s.length))] : null;
};
const r1 = (x) => (x == null ? null : Math.round(x * 10) / 10);
const max = (xs) => xs.reduce((a, b) => Math.max(a, b), -Infinity);
const mean = (xs) => xs.reduce((a, b) => a + b, 0) / xs.length;

const nginx = readFileSync(nginxPath, "utf8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
const edge = nginx.filter((r) => r.port === 80);
const t0 = edge.reduce((m, r) => Math.min(m, Date.parse(r.t)), Infinity);
const loginEnd = t0 + Number(loginSec) * 1000;
const startEnd = loginEnd + Number(startSec) * 1000;
const phaseOf = (t) => (t < t0 ? null : t < loginEnd ? "login" : t < startEnd ? "start" : "exam");

// CPU
const [header, ...lines] = readFileSync(csvPath, "utf8").split("\n").filter(Boolean);
const names = header.split(",").slice(1);
const cpu = {};
const totalBySecond = { login: [], start: [], exam: [] };
for (const line of lines) {
  const [ts, ...cells] = line.split(",");
  const phase = phaseOf(Date.parse(ts));
  if (!phase) continue;
  let total = 0;
  cells.forEach((c, i) => {
    if (c === "") return;
    const v = Number(c);
    total += v;
    ((cpu[names[i]] ??= {})[phase] ??= []).push(v);
  });
  totalBySecond[phase].push(total);
}
const cpuTable = Object.fromEntries(
  Object.entries(cpu).map(([n, byPhase]) => [n, Object.fromEntries(
    Object.entries(byPhase).map(([p, xs]) => [p, { avg: r1(mean(xs)), p95: r1(pct(xs, 0.95)), max: r1(max(xs)) }]),
  )]),
);
const totalCores = Object.fromEntries(Object.entries(totalBySecond).map(([p, xs]) => [p, r1(mean(xs) / 100)]));

// Phần chậm thêm do proxy: rt cổng 80 trừ rt cổng 8081 cùng rid, cho PUT .../answers.
const byRid = new Map();
for (const r of nginx) if (r.rid) (byRid.get(r.rid) ?? byRid.set(r.rid, {}).get(r.rid))[r.port] = r;
const overhead = [];
for (const pair of byRid.values()) {
  if (pair[80]?.m === "PUT" && pair[80].uri.endsWith("/answers") && pair[8081]) overhead.push((pair[80].rt - pair[8081].rt) * 1000);
}

// Cửa sổ hết hạn: từ GET .../result đầu tiên tới cuối cùng; heartbeat trong đó là của lượt chưa hết giờ.
const resultTimes = edge.filter((r) => r.m === "GET" && r.uri.endsWith("/result")).map((r) => Date.parse(r.t));
const [wFrom, wTo] = [Math.min(...resultTimes), Math.max(...resultTimes)];
const hb = { 80: [], 8081: [] };
for (const r of nginx) {
  const t = Date.parse(r.t);
  if (r.uri.endsWith("/heartbeat") && t >= wFrom && t <= wTo && hb[r.port]) hb[r.port].push(r.rt * 1000);
}

// Băng thông thân phản hồi ở cổng 80: trung bình 12 phút từ giờ thi và đỉnh trung bình 10 giây.
const bytesBySecond = new Map();
for (const r of edge) {
  const s = Math.floor((Date.parse(r.t) - t0) / 1000);
  bytesBySecond.set(s, (bytesBySecond.get(s) ?? 0) + r.bytes);
}
const totalBytes = edge.reduce((n, r) => n + r.bytes, 0);
const examFrom = Number(loginSec);
// 12 phút từ giờ thi: 2 phút bắt đầu + phần lớn 15 phút làm bài, khi ảnh và audio được tải.
const EXAM_WINDOW_SEC = 720;
let windowBytes = 0;
for (let s = examFrom; s < examFrom + EXAM_WINDOW_SEC; s++) windowBytes += bytesBySecond.get(s) ?? 0;
let peak10 = 0;
const lastSecond = max([...bytesBySecond.keys()]);
for (let s = 0; s <= lastSecond; s++) {
  let b = 0;
  for (let k = s; k < s + 10; k++) b += bytesBySecond.get(k) ?? 0;
  peak10 = Math.max(peak10, b);
}
// Mỗi người ảo đăng nhập đúng một lần, nên số request đăng nhập tới nginx là số người đã bắt đầu.
const logins = edge.filter((r) => r.uri === "/api/v1/auth/login" || r.uri === "/api/v1/auth/mobile/login").length;

console.log(JSON.stringify({
  t0: new Date(t0).toISOString(),
  edge: { requests: edge.length, s5xx: edge.filter((r) => r.s >= 500).length, s502: edge.filter((r) => r.s === 502).length, s504: edge.filter((r) => r.s === 504).length },
  proxyOverheadSaveAnswerMs: { n: overhead.length, p50: r1(pct(overhead, 0.5)), p95: r1(pct(overhead, 0.95)), p99: r1(pct(overhead, 0.99)) },
  heartbeatInDeadlineWindowMs: {
    windowSec: [Math.round((wFrom - t0) / 1000), Math.round((wTo - t0) / 1000)],
    port80: { n: hb[80].length, p95: r1(pct(hb[80], 0.95)) },
    port8081: { n: hb[8081].length, p95: r1(pct(hb[8081], 0.95)) },
  },
  bandwidth: {
    mbPerUser: Math.round(totalBytes / Math.max(1, logins) / 1e4) / 100,
    examWindowAvgMbps: r1((windowBytes * 8) / EXAM_WINDOW_SEC / 1e6),
    peak10sMbps: r1((peak10 * 8) / 10 / 1e6),
  },
  totalCpuCoresAvg: totalCores,
  cpuPercentOfOneCore: cpuTable,
}, null, 2));
