// AC-6: node --test perf/k6/guard.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { allowedHostsFrom, checkBaseUrl } from "./guard.mjs";
import { parseConfig } from "./config.mjs";

const allowed = allowedHostsFrom("");

test("nhận đích của stack đo", () => {
  for (const url of ["http://127.0.0.1:18360", "http://localhost:18360", "http://100.110.60.114:18360", "http://host.docker.internal:18360"]) {
    assert.equal(checkBaseUrl(url, allowed).ok, true, url);
  }
});

test("từ chối tên miền demo kể cả khi nằm trong danh sách cho phép", () => {
  const withDemo = allowedHostsFrom("thi360.zone17.click,admin.thi360.zone17.click,zone17.click,thi360.zone17.click.");
  for (const url of ["https://thi360.zone17.click", "https://admin.thi360.zone17.click", "https://ZONE17.click/x", "http://a.b.zone17.click:18360", "https://thi360.zone17.click."]) {
    const result = checkBaseUrl(url, withDemo);
    assert.equal(result.ok, false, url);
    assert.match(result.reason, /tên miền demo/);
  }
});

test("từ chối đích ngoài danh sách cho phép", () => {
  for (const url of ["http://10.0.0.5:18360", "https://example.com", "http://127.0.0.2"]) {
    const result = checkBaseUrl(url, allowed);
    assert.equal(result.ok, false, url);
    assert.match(result.reason, /không nằm trong danh sách cho phép/);
  }
});

test("từ chối URL hỏng và giao thức khác http(s)", () => {
  for (const url of ["", "not a url", "ftp://127.0.0.1", "file:///etc/passwd", "http://127.0.0.1@thi360.zone17.click"]) {
    assert.equal(checkBaseUrl(url, allowed).ok, false, url);
  }
});

test("PERF_ALLOWED_HOSTS mở thêm đích", () => {
  assert.equal(checkBaseUrl("http://10.0.0.5:18360", allowedHostsFrom(" 10.0.0.5 ,")).ok, true);
});

test("parseConfig dừng trước khi có cấu hình khi đích bị chặn", () => {
  assert.throws(
    () => parseConfig({ BASE_URL: "https://thi360.zone17.click", PERF_USER_PASSWORD: "x" }),
    /từ chối chạy: thi360\.zone17\.click là tên miền demo/,
  );
});

test("parseConfig từ chối số không hợp lệ thay vì tự lấy mặc định", () => {
  assert.throws(() => parseConfig({ USERS: "abc", PERF_USER_PASSWORD: "x" }), /USERS/);
  assert.throws(() => parseConfig({ BEARER_SHARE: "1.5", PERF_USER_PASSWORD: "x" }), /BEARER_SHARE/);
  assert.throws(() => parseConfig({}), /PERF_USER_PASSWORD/);
});
