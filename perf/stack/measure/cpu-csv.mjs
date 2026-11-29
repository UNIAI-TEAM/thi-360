#!/usr/bin/env node
// Gộp mẫu của sample-stats.sh thành CSV một dòng mỗi giây, một cột mỗi container (% một lõi).
// `docker stats` lặp mỗi mẫu nhiều dòng; dòng trùng (cùng giây, container, giá trị) chỉ tính một lần,
// các mẫu khác nhau trong cùng giây lấy trung bình.
//   node perf/stack/measure/cpu-csv.mjs <stats.jsonl> > cpu-per-second.csv
import { readFileSync } from "node:fs";

const rows = readFileSync(process.argv[2], "utf8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
const short = (name) => name.replace(/^thi360-perf-/, "").replace(/-1$/, "");
const bySecond = new Map();
for (const r of rows) {
  const name = short(r.name);
  // nginx-exporter dùng ~0% CPU (max 0,01% ở N=1000); bỏ cột để CSV gọn.
  if (name === "nginx-exporter") continue;
  const second = bySecond.get(r.ts) ?? bySecond.set(r.ts, new Map()).get(r.ts);
  (second.get(name) ?? second.set(name, new Set()).get(name)).add(r.cpu);
}
const names = [...new Set(rows.map((r) => short(r.name)))].filter((n) => n !== "nginx-exporter").sort();
console.log(["ts", ...names].join(","));
for (const ts of [...bySecond.keys()].sort()) {
  const second = bySecond.get(ts);
  const cell = (n) => {
    const values = [...(second.get(n) ?? [])];
    return values.length ? (values.reduce((a, b) => a + b, 0) / values.length).toFixed(1) : "";
  };
  console.log([ts, ...names.map(cell)].join(","));
}
