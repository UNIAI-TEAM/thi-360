// AC-6: kịch bản và công cụ dựng dữ liệu chỉ được nhắm stack đo; kiểm trước khi gửi request nào.

export const DEFAULT_ALLOWED_HOSTS = [
  "localhost",
  "127.0.0.1",
  "host.docker.internal",
  // Tailscale của máy cty, nơi chạy stack thi360-perf.
  "100.110.60.114",
];

// Tên miền demo bị chặn kể cả khi ai đó thêm nó vào danh sách cho phép.
const DEMO_DOMAIN = "zone17.click";

function isDemoHost(host) {
  return host === DEMO_DOMAIN || host.endsWith(`.${DEMO_DOMAIN}`);
}

// k6 không có WHATWG `URL`, nên tách giao thức và host bằng biểu thức; thông tin người dùng (`a@b`) bị từ chối.
const URL_PATTERN = /^(https?):\/\/([^/?#@:\s]+)(?::\d+)?(?:[/?#]|$)/i;

/** @returns {{ok: true, host: string} | {ok: false, reason: string}} */
export function checkBaseUrl(baseUrl, allowedHosts) {
  const match = URL_PATTERN.exec(baseUrl ?? "");
  if (!match) {
    return { ok: false, reason: `BASE_URL phải là URL http(s) không kèm thông tin người dùng: ${baseUrl}` };
  }
  // Tên miền đầy đủ có dấu chấm cuối (`thi360.zone17.click.`) phân giải như không có.
  const host = match[2].toLowerCase().replace(/\.+$/, "");
  if (isDemoHost(host)) {
    return { ok: false, reason: `${host} là tên miền demo` };
  }
  if (!allowedHosts.map((h) => h.toLowerCase()).includes(host)) {
    return { ok: false, reason: `${host} không nằm trong danh sách cho phép (${allowedHosts.join(", ")})` };
  }
  return { ok: true, host };
}

export function allowedHostsFrom(extra) {
  const added = (extra ?? "").split(",").map((h) => h.trim()).filter(Boolean);
  return [...DEFAULT_ALLOWED_HOSTS, ...added];
}

export function assertAllowedBaseUrl(baseUrl, allowedHosts) {
  const result = checkBaseUrl(baseUrl, allowedHosts);
  if (!result.ok) throw new Error(`[perf-guard] từ chối chạy: ${result.reason}`);
  return result.host;
}
