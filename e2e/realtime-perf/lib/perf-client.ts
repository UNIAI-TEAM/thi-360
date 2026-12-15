import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import http from "node:http";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import type { BrowserContext, Request } from "@playwright/test";
import { allowedHostsFrom, assertAllowedBaseUrl } from "../../../perf/k6/guard.mjs";
import { parsePerfMarks, type PerfMark } from "../../../perf/realtime/matcher.mjs";

const ALLOWED_HOSTS = allowedHostsFrom(process.env.PERF_ALLOWED_HOSTS);

function validatedBaseUrl(raw: string): string {
  const normalized = raw.replace(/\/+$/, "");
  assertAllowedBaseUrl(normalized, ALLOWED_HOSTS);
  return normalized;
}

const REPO_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../../..");
export const STUDENT_URL = validatedBaseUrl(process.env.PERF_STUDENT_URL ?? "http://127.0.0.1:18360");
export const ADMIN_URL = validatedBaseUrl(process.env.PERF_ADMIN_URL ?? "http://127.0.0.1:18364");
export const API_URL = validatedBaseUrl(process.env.PERF_API_URL ?? "http://127.0.0.1:18361");

export interface PerfSecrets {
  platformPassword: string;
  userPassword: string;
}

export interface ReceivedSseFrame {
  event: string;
  key: string | null;
  receivedAt: number;
}

export interface OpenSseResult {
  status: number;
  headers: Headers;
  principal: string | null;
  frames: AsyncGenerator<ReceivedSseFrame>;
  close(): void;
}

export type { PerfMark };

export function loadPerfSecrets(): PerfSecrets {
  const envPath = resolve(REPO_ROOT, "perf/stack/.env.perf");
  const fromFile: Record<string, string> = {};
  if (existsSync(envPath)) {
    for (const line of readFileSync(envPath, "utf8").split(/\r?\n/)) {
      const m = /^([A-Za-z_][A-Za-z0-9_]*)=(.*)$/.exec(line.trim());
      if (m?.[1] && m[2] !== undefined) fromFile[m[1]] = m[2];
    }
  }
  const platformPassword = process.env.THI360_PLATFORM_PASSWORD ?? fromFile.THI360_PLATFORM_PASSWORD ?? "";
  const userPassword = process.env.PERF_USER_PASSWORD ?? fromFile.PERF_USER_PASSWORD ?? "";
  if (!platformPassword || !userPassword) {
    throw new Error("Thiếu THI360_PLATFORM_PASSWORD hoặc PERF_USER_PASSWORD trong môi trường hoặc perf/stack/.env.perf");
  }
  return { platformPassword, userPassword };
}

export function writePerfReport(payload: unknown): void {
  const outFile = process.env.PERF_OUT_FILE;
  if (!outFile) return;
  mkdirSync(dirname(outFile), { recursive: true });
  writeFileSync(outFile, `${JSON.stringify(payload, null, 2)}\n`, "utf8");
}

export function mergePerfReport(section: string, payload: unknown): void {
  const outFile = process.env.PERF_OUT_FILE;
  if (!outFile) return;
  mkdirSync(dirname(outFile), { recursive: true });
  let existing: Record<string, unknown> = {};
  if (existsSync(outFile)) {
    try {
      const parsed = JSON.parse(readFileSync(outFile, "utf8")) as unknown;
      if (typeof parsed === "object" && parsed !== null) {
        existing = parsed as Record<string, unknown>;
      }
    } catch {
      existing = {};
    }
  }
  existing[section] = payload;
  writeFileSync(outFile, `${JSON.stringify(existing, null, 2)}\n`, "utf8");
}

function parseSseData(raw: string): string | null {
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (typeof parsed === "object" && parsed !== null && "key" in parsed) {
      const key = (parsed as { key?: unknown }).key;
      return typeof key === "string" ? key : null;
    }
  } catch {
    return null;
  }
  return null;
}

export class CookieSession {
  readonly baseUrl: string;
  readonly autoRefresh: boolean;
  readonly cookies = new Map<string, string>();
  lastPrincipal: string | null = null;

  constructor(baseUrl: string, opts: { autoRefresh?: boolean } = {}) {
    this.baseUrl = baseUrl.replace(/\/+$/, "");
    this.autoRefresh = opts.autoRefresh ?? false;
  }

  private captureCookies(headers: Headers): void {
    for (const raw of headers.getSetCookie()) {
      const pair = raw.split(";")[0] ?? "";
      const eq = pair.indexOf("=");
      if (eq > 0) {
        this.cookies.set(pair.slice(0, eq).trim(), pair.slice(eq + 1));
      }
    }
    const p = headers.get("thi360-principal");
    if (p) this.lastPrincipal = p;
  }

  private buildHeaders(method: string, extra: Record<string, string> = {}): Record<string, string> {
    const h: Record<string, string> = { origin: this.baseUrl, ...extra };
    if (this.cookies.size > 0) {
      h.cookie = [...this.cookies.entries()].map(([k, v]) => `${k}=${v}`).join("; ");
    }
    const xsrf = this.cookies.get("thi360_xsrf");
    if (xsrf && method !== "GET" && method !== "HEAD") {
      h["x-xsrf-token"] = xsrf;
    }
    return h;
  }

  async request<T = unknown>(
    method: string,
    path: string,
    opts: { body?: unknown; headers?: Record<string, string>; skipRefresh?: boolean } = {},
  ): Promise<{ status: number; headers: Headers; principal: string | null; json: T | null; text: string }> {
    const sendOnce = async () => {
      const headers = this.buildHeaders(method, opts.headers);
      if (opts.body !== undefined) headers["content-type"] = "application/json";
      const res = await fetch(`${this.baseUrl}/api/v1${path}`, {
        method,
        headers,
        body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
      });
      this.captureCookies(res.headers);
      const text = await res.text();
      let json: T | null = null;
      try {
        json = text ? (JSON.parse(text) as T) : null;
      } catch {
        json = null;
      }
      return { status: res.status, headers: res.headers, principal: res.headers.get("thi360-principal"), json, text };
    };

    const first = await sendOnce();
    if (first.status === 401 && this.autoRefresh && !opts.skipRefresh && path !== "/auth/refresh") {
      const refreshed = await this.request("POST", "/auth/refresh", { skipRefresh: true });
      if (refreshed.status === 200) {
        return sendOnce();
      }
    }
    return first;
  }

  async login(identifier: string, password: string): Promise<void> {
    const res = await this.request("POST", "/auth/login", { body: { identifier, password } });
    if (res.status !== 200) {
      throw new Error(`Đăng nhập ${identifier} tại ${this.baseUrl} thất bại: HTTP ${res.status} ${res.text.slice(0, 300)}`);
    }
  }

  async me(): Promise<{ id: string; principal: string | null }> {
    const res = await this.request<{ id: string }>("GET", "/me");
    if (res.status !== 200 || !res.json?.id) {
      throw new Error(`GET /me tại ${this.baseUrl} thất bại: HTTP ${res.status}`);
    }
    return { id: res.json.id, principal: res.principal };
  }

  async injectIntoContext(context: BrowserContext, url = this.baseUrl): Promise<void> {
    const parsed = new URL(url);
    const cookieList = [...this.cookies.entries()].map(([name, value]) => ({
      name,
      value,
      domain: parsed.hostname,
      path: "/",
      httpOnly: name === "thi360_at" || name === "thi360_rt",
      secure: false,
    }));
    await context.addCookies(cookieList);
  }

  async openSse(path: string, externalSignal?: AbortSignal): Promise<OpenSseResult> {
    const abort = new AbortController();
    const signal = externalSignal ? AbortSignal.any([externalSignal, abort.signal]) : abort.signal;
    const res = await fetch(`${this.baseUrl}/api/v1${path}`, {
      method: "GET",
      headers: this.buildHeaders("GET", { accept: "text/event-stream" }),
      signal,
    });
    this.captureCookies(res.headers);
    const body = res.body;

    async function* iterate(): AsyncGenerator<ReceivedSseFrame> {
      if (!body) return;
      const reader = body.getReader();
      const decoder = new TextDecoder("utf-8");
      let buf = "";
      let eventName = "";
      let dataLines: string[] = [];
      try {
        while (true) {
          const chunk = await reader.read();
          const now = Date.now();
          if (chunk.done) break;
          buf += decoder.decode(chunk.value, { stream: true });
          const lines = buf.split(/\r?\n/);
          buf = lines.pop() ?? "";
          for (const line of lines) {
            if (line === "") {
              if (dataLines.length > 0) {
                yield {
                  event: eventName || "message",
                  key: parseSseData(dataLines.join("\n")),
                  receivedAt: now,
                };
              }
              eventName = "";
              dataLines = [];
            } else if (line.startsWith("event:")) {
              eventName = line.slice(6).trim();
            } else if (line.startsWith("data:")) {
              dataLines.push(line.slice(5).trimStart());
            }
          }
        }
      } catch (err) {
        if (!abort.signal.aborted && !externalSignal?.aborted) throw err;
      } finally {
        try {
          await reader.cancel();
        } catch {
          // ignore
        }
        try {
          reader.releaseLock();
        } catch {
          // ignore
        }
      }
    }

    return {
      status: res.status,
      headers: res.headers,
      principal: res.headers.get("thi360-principal"),
      frames: iterate(),
      close: () => abort.abort(),
    };
  }
}

function runDocker(args: string[]): string {
  const sshHost = process.env.PERF_DOCKER_HOST_SSH?.trim();
  if (sshHost) {
    return execFileSync(
      "ssh",
      ["-n", "-o", "BatchMode=yes", "-o", "ConnectTimeout=15", sshHost, "docker", ...args],
      { encoding: "utf8" },
    );
  }
  return execFileSync("docker", args, { encoding: "utf8" });
}

export function composeControl(args: string[]): string {
  return runDocker(["compose", "-p", "thi360-perf", ...args]);
}

function redisContainerId(): string {
  const id = runDocker(["compose", "-p", "thi360-perf", "ps", "-q", "redis"]).trim();
  if (!id) throw new Error("Không tìm thấy container redis của project thi360-perf");
  return id;
}

function redisCli(args: string[]): string {
  const container = redisContainerId();
  return runDocker(["exec", container, "redis-cli", "--raw", ...args]);
}

export function clearPerfMarks(): void {
  redisCli(["DEL", "thi360:perf:marks"]);
}

export function readPerfMarks(): PerfMark[] {
  const raw = redisCli(["LRANGE", "thi360:perf:marks", "0", "-1"]);
  return parsePerfMarks(raw.split(/\r?\n/));
}

export function readSlotCount(realm: "APP" | "MASTER", accountId: string): number {
  const raw = redisCli(["ZCARD", `thi360:rt:slots:${realm}:${accountId}`]).trim();
  return Number(raw || "0");
}

export function countNginxAccessLogs(port: number, uri: string): number {
  const container = runDocker(["compose", "-p", "thi360-perf", "ps", "-q", "nginx"]).trim();
  if (!container) return 0;
  const logs = runDocker(["logs", container]);
  let count = 0;
  for (const line of logs.split(/\r?\n/)) {
    if (!line.startsWith("{")) continue;
    try {
      const entry = JSON.parse(line) as { port?: number; uri?: string };
      if (entry.port === port && entry.uri === uri) count += 1;
    } catch {
      // ignore non-JSON lines
    }
  }
  return count;
}

export async function waitUntil(
  predicate: () => Promise<boolean> | boolean,
  timeoutMs: number,
  intervalMs = 200,
): Promise<boolean> {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (await predicate()) return true;
    await new Promise((r) => setTimeout(r, intervalMs));
  }
  return false;
}

export interface ReadCounterSnapshot {
  totalReads: number;
  byGroup: Record<string, { reads: number; byPath: Record<string, number>; sseOpens: number }>;
  sseConnections: number;
}

export class ReadCounter {
  private totalReads = 0;
  private sseConnections = 0;
  private readonly byGroup = new Map<string, { reads: number; byPath: Map<string, number>; sseOpens: number }>();

  attachContext(group: string, context: BrowserContext): void {
    const entry = this.ensureGroup(group);
    context.on("request", (req) => this.record(entry, req));
  }

  private ensureGroup(group: string) {
    let entry = this.byGroup.get(group);
    if (!entry) {
      entry = { reads: 0, byPath: new Map(), sseOpens: 0 };
      this.byGroup.set(group, entry);
    }
    return entry;
  }

  private record(
    entry: { reads: number; byPath: Map<string, number>; sseOpens: number },
    req: Request,
  ): void {
    const method = req.method();
    if (method !== "GET" && method !== "HEAD") return;
    let pathname: string;
    try {
      pathname = new URL(req.url()).pathname;
    } catch {
      return;
    }
    if (!pathname.startsWith("/api/")) return;
    if (pathname === "/api/v1/me/events" || pathname === "/api/v1/admin/events") {
      entry.sseOpens += 1;
      this.sseConnections += 1;
      return;
    }
    this.totalReads += 1;
    entry.reads += 1;
    const normalized = pathname.replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi, ":id");
    entry.byPath.set(normalized, (entry.byPath.get(normalized) ?? 0) + 1);
  }

  snapshot(): ReadCounterSnapshot {
    const byGroup: ReadCounterSnapshot["byGroup"] = {};
    for (const [k, v] of this.byGroup.entries()) {
      byGroup[k] = {
        reads: v.reads,
        byPath: Object.fromEntries(v.byPath.entries()),
        sseOpens: v.sseOpens,
      };
    }
    return { totalReads: this.totalReads, byGroup, sseConnections: this.sseConnections };
  }
}

export interface BufferedSseOpen {
  openedAt: number;
  readySentAt: number | null;
  closedAt: number | null;
}

export async function createBufferingProxy(
  upstreamBaseUrl: string,
  mode: "before-ready" | "after-ready",
): Promise<{ url: string; sseOpens: BufferedSseOpen[]; close(): Promise<void> }> {
  const target = new URL(upstreamBaseUrl);
  const sseOpens: BufferedSseOpen[] = [];
  const server = http.createServer((req, res) => {
    const isSse = req.method === "GET" && /^\/api\/v1\/(me|admin)\/events(?:\?|$)/.test(req.url ?? "");
    const openRecord: BufferedSseOpen | null = isSse
      ? { openedAt: Date.now(), readySentAt: null, closedAt: null }
      : null;
    if (openRecord) sseOpens.push(openRecord);

    const upstreamReq = http.request(
      {
        hostname: target.hostname,
        port: target.port,
        path: req.url,
        method: req.method,
        headers: { ...req.headers, host: target.host },
      },
      (upstreamRes) => {
        if (!isSse) {
          res.writeHead(upstreamRes.statusCode ?? 502, upstreamRes.headers);
          upstreamRes.pipe(res);
          return;
        }
        res.writeHead(upstreamRes.statusCode ?? 200, upstreamRes.headers);
        res.flushHeaders();
        let passedReady = false;
        let pending = "";
        upstreamRes.on("data", (chunk: Buffer) => {
          if (mode === "before-ready") {
            return;
          }
          if (!passedReady) {
            pending += chunk.toString("utf8");
            const boundary = pending.indexOf("\n\n");
            if (boundary !== -1) {
              const firstFrame = pending.slice(0, boundary + 2);
              res.write(firstFrame);
              passedReady = true;
              if (openRecord) openRecord.readySentAt = Date.now();
            }
          }
        });
        upstreamRes.on("end", () => res.end());
      },
    );
    res.on("close", () => {
      if (!res.writableEnded) {
        if (openRecord && openRecord.closedAt === null) {
          openRecord.closedAt = Date.now();
        }
        upstreamReq.destroy();
      }
    });
    upstreamReq.on("error", () => {
      if (!res.headersSent) res.writeHead(502);
      res.end();
    });
    req.pipe(upstreamReq);
  });

  await new Promise<void>((resolveListen) => server.listen(0, "127.0.0.1", () => resolveListen()));
  const addr = server.address();
  if (!addr || typeof addr === "string") throw new Error("Không mở được proxy gom đệm cục bộ");
  return {
    url: `http://127.0.0.1:${addr.port}`,
    sseOpens,
    close: () => new Promise<void>((resolveClose) => server.close(() => resolveClose())),
  };
}
