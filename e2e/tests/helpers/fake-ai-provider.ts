import { mkdirSync, rmSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import os from "node:os";
import path from "node:path";
import { createPlatformApiContext } from "./platform";

const ADMIN_URL = (process.env.THI360_ADMIN_URL ?? "http://localhost:3001").replace(/\/+$/, "");
const AI_CONFIG_LOCK_DIR = path.join(os.tmpdir(), "thi360-e2e-ai-config-lock");
const LOCK_STALE_MS = 15 * 60 * 1000;

export interface RecordedProviderRequest {
  method: string;
  path: string;
  authorization?: string;
  xiApiKey?: string;
  body: string;
}

export interface ChatCompletionParsedBody {
  model?: string;
  messages?: Array<{ role?: string; content?: unknown }>;
}

export interface FakeProviderOptions {
  validKeys: readonly string[];
  chatReply?: (body: string, parsed: ChatCompletionParsedBody) => string | Promise<string>;
  responsesReply?: (body: string, parsed: { model?: string }) => string | Promise<string>;
}

export interface FakeProviderHandle {
  rootUrl: string;
  baseUrl: string;
  requests: RecordedProviderRequest[];
  close: () => Promise<void>;
}

async function readBody(req: IncomingMessage): Promise<string> {
  const chunks: Buffer[] = [];
  for await (const chunk of req) {
    chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk));
  }
  return Buffer.concat(chunks).toString("utf8");
}

function writeJson(res: ServerResponse, status: number, payload: unknown) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
  });
  res.end(body);
}

export async function startFakeAiProvider(
  input: readonly string[] | FakeProviderOptions,
): Promise<FakeProviderHandle> {
  const options: FakeProviderOptions = "validKeys" in input ? input : { validKeys: input };
  const allowed = new Set(options.validKeys);
  const requests: RecordedProviderRequest[] = [];

  const server = createServer(async (req, res) => {
    const body = await readBody(req);
    const urlPath = new URL(req.url ?? "/", "http://127.0.0.1").pathname;
    const authorization =
      typeof req.headers.authorization === "string" ? req.headers.authorization : undefined;
    const xiApiKey =
      typeof req.headers["xi-api-key"] === "string" ? req.headers["xi-api-key"] : undefined;

    requests.push({
      method: req.method ?? "GET",
      path: urlPath,
      authorization,
      xiApiKey,
      body,
    });

    const bearer = authorization?.startsWith("Bearer ")
      ? authorization.slice("Bearer ".length)
      : undefined;
    const keyOk =
      (bearer !== undefined && allowed.has(bearer)) ||
      (xiApiKey !== undefined && allowed.has(xiApiKey));
    if (!keyOk) {
      if (urlPath.endsWith("/speech-to-text")) {
        writeJson(res, 401, {
          detail: { status: "invalid_api_key", message: "Incorrect API key provided" },
        });
      } else {
        writeJson(res, 401, {
          error: { code: "invalid_api_key", message: "Incorrect API key provided" },
        });
      }
      return;
    }

    if (req.method === "GET" && urlPath.endsWith("/models")) {
      writeJson(res, 200, {
        object: "list",
        data: [
          { id: "gpt-6.1-terra", object: "model" },
          { id: "gpt-5-mini", object: "model" },
        ],
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/chat/completions")) {
      const parsed = JSON.parse(body) as ChatCompletionParsedBody;
      const content = options.chatReply ? await options.chatReply(body, parsed) : "ok";
      writeJson(res, 200, {
        id: "chatcmpl-e2e",
        model: parsed.model ?? "gpt-6.1-terra",
        choices: [{ index: 0, message: { role: "assistant", content } }],
        usage: { prompt_tokens: 15, completion_tokens: 4, total_tokens: 19 },
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/responses")) {
      const parsed = JSON.parse(body) as { model?: string };
      const reply = options.responsesReply
        ? await options.responsesReply(body, parsed)
        : body.includes('"input_image"')
          ? "x + 7 = 12, x = 5"
          : "ok";
      writeJson(res, 200, {
        id: "resp-e2e",
        model: parsed.model ?? "gpt-6.1-terra",
        output_text: reply,
        output: [{ type: "message", role: "assistant", content: [{ type: "output_text", text: reply }] }],
        usage: { input_tokens: 20, output_tokens: 6 },
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/speech-to-text")) {
      writeJson(res, 200, {
        text: "The library opens at 9:30 on Monday.",
        language_code: "eng",
        audio_duration_secs: 3,
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/audio/transcriptions")) {
      writeJson(res, 200, { text: "The library opens at 9:30 on Monday." });
      return;
    }

    writeJson(res, 404, { error: { code: "not_found", message: `Unknown path ${urlPath}` } });
  });

  await new Promise<void>((resolve) => {
    server.listen(0, "127.0.0.1", () => resolve());
  });
  const port = (server.address() as AddressInfo).port;
  const rootUrl = `http://127.0.0.1:${port}`;
  return {
    rootUrl,
    baseUrl: `${rootUrl}/v1`,
    requests,
    close: () =>
      new Promise<void>((resolve, reject) => {
        server.close((err) => (err ? reject(err) : resolve()));
      }),
  };
}

export async function acquireAiConfigLock(timeoutMs = 120_000): Promise<() => void> {
  const deadline = Date.now() + timeoutMs;
  while (true) {
    try {
      mkdirSync(AI_CONFIG_LOCK_DIR);
      return () => {
        try {
          rmSync(AI_CONFIG_LOCK_DIR, { recursive: true, force: true });
        } catch {
          // Ignore cleanup errors if already removed.
        }
      };
    } catch {
      try {
        const stats = statSync(AI_CONFIG_LOCK_DIR);
        if (Date.now() - stats.mtimeMs > LOCK_STALE_MS) {
          rmSync(AI_CONFIG_LOCK_DIR, { recursive: true, force: true });
          continue;
        }
      } catch {
        continue;
      }
      if (Date.now() >= deadline) {
        throw new Error(`Timed out waiting for AI config E2E lock at ${AI_CONFIG_LOCK_DIR}`);
      }
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
  }
}

export async function resetAiConfigViaPlatformApi(): Promise<void> {
  const { api, xsrf } = await createPlatformApiContext();
  try {
    const getRes = await api.get("/api/v1/admin/ai/config");
    if (!getRes.ok()) return;
    const current = (await getRes.json()) as { version: number };
    await api.put("/api/v1/admin/ai/config", {
      headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf },
      data: {
        version: current.version,
        enabled: false,
        connections: {
          MAIN: { enabled: false, mode: "OWN" },
          VISION: { enabled: false, mode: "SHARED" },
          STT: { enabled: false, mode: "SHARED" },
        },
      },
    });
  } finally {
    await api.dispose();
  }
}

export async function configureMainCustomAiViaPlatformApi(options: {
  baseUrl: string;
  apiKey: string;
  model?: string;
  apiStyle?: "CHAT_COMPLETIONS" | "RESPONSES";
  enabled?: boolean;
}): Promise<void> {
  const { api, xsrf } = await createPlatformApiContext();
  try {
    const getRes = await api.get("/api/v1/admin/ai/config");
    if (!getRes.ok()) {
      throw new Error(`GET /api/v1/admin/ai/config failed: ${getRes.status()} ${await getRes.text()}`);
    }
    const current = (await getRes.json()) as { version: number };
    const putRes = await api.put("/api/v1/admin/ai/config", {
      headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf },
      data: {
        version: current.version,
        enabled: options.enabled ?? true,
        connections: {
          MAIN: {
            enabled: true,
            mode: "OWN",
            provider: "CUSTOM",
            apiStyle: options.apiStyle ?? "CHAT_COMPLETIONS",
            baseUrl: options.baseUrl,
            apiKey: options.apiKey,
            model: options.model ?? "gpt-6.1-terra",
          },
          VISION: { enabled: false, mode: "SHARED" },
          STT: { enabled: false, mode: "SHARED" },
        },
      },
    });
    if (!putRes.ok()) {
      throw new Error(`PUT /api/v1/admin/ai/config failed: ${putRes.status()} ${await putRes.text()}`);
    }
  } finally {
    await api.dispose();
  }
}
