// node --test perf/seed/deadline-align.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import {
  DEFAULT_CONTAINER,
  allowedContainersFrom,
  checkComposeProject,
  checkTarget,
  parseAt,
} from "./deadline-align.mjs";

const allowed = allowedContainersFrom("");
const script = fileURLToPath(new URL("./deadline-align.mjs", import.meta.url));

test("nhận container postgres của thi360-perf trên Docker cục bộ", () => {
  for (const dockerHost of [undefined, "", "unix:///var/run/docker.sock", "npipe:////./pipe/docker_engine"]) {
    assert.equal(checkTarget({ container: DEFAULT_CONTAINER, dockerHost }, allowed).ok, true, String(dockerHost));
  }
});

test("từ chối container ngoài danh sách, kể cả cơ sở dữ liệu demo", () => {
  for (const container of ["thi360-demo-postgres-1", "thi360-postgres-1", "uniwork-postgres-1", "postgres", ""]) {
    const result = checkTarget({ container, dockerHost: undefined }, allowed);
    assert.equal(result.ok, false, container);
    assert.match(result.reason, /không nằm trong danh sách cho phép/);
  }
});

test("từ chối Docker từ xa", () => {
  for (const dockerHost of ["tcp://100.91.171.22:2375", "ssh://ubuntu@bro"]) {
    const result = checkTarget({ container: DEFAULT_CONTAINER, dockerHost }, allowed);
    assert.equal(result.ok, false, dockerHost);
    assert.match(result.reason, /không phải Docker cục bộ/);
  }
});

test("container trùng tên nhưng thuộc project khác bị từ chối", () => {
  assert.equal(checkComposeProject("thi360-perf").ok, true);
  for (const project of ["thi360-demo", "", "<no value>"]) assert.equal(checkComposeProject(project).ok, false, project);
});

test("PERF_ALLOWED_DB_CONTAINERS mở thêm container", () => {
  assert.equal(checkTarget({ container: "x-postgres", dockerHost: undefined }, allowedContainersFrom(" x-postgres ,")).ok, true);
});

test("--at nhận ISO và epoch mili giây, từ chối giá trị hỏng", () => {
  assert.equal(parseAt("2026-11-30T10:00:00Z"), Date.parse("2026-11-30T10:00:00Z"));
  assert.equal(parseAt("1796032800000"), 1796032800000);
  for (const raw of [undefined, "", "soon", "12:00"]) assert.throws(() => parseAt(raw), /--at/);
});

test("CLI dừng với đích ngoài danh sách trước lệnh docker đầu tiên", () => {
  // PATH rỗng: nếu công cụ gọi docker trước khi kiểm đích thì lỗi sẽ là ENOENT, không phải lý do từ chối.
  const run = spawnSync(process.execPath, [script, "--container", "thi360-demo-postgres-1", "--at", "0", "--expect", "1"], {
    env: { PATH: "" },
    encoding: "utf8",
  });
  assert.equal(run.status, 2);
  assert.match(run.stderr, /từ chối chạy: container thi360-demo-postgres-1 không nằm trong danh sách cho phép/);
});

test("CLI dừng với tham số hỏng trước lệnh docker đầu tiên", () => {
  const run = spawnSync(process.execPath, [script, "--at", "0", "--expect", "1", "--lead-sec", "30"], {
    env: { PATH: "" },
    encoding: "utf8",
  });
  assert.equal(run.status, 2);
  assert.match(run.stderr, /--lead-sec phải là số nguyên >= 60/);
});
