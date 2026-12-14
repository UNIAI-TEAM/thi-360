import type { ApiClient, components, operations } from "./index";
import { PRINCIPAL_HEADER_NAME, createStreamReaderOwner } from "./principal";

type S = components["schemas"];
type Query<K extends keyof operations> = NonNullable<operations[K]["parameters"]["query"]>;
type Body<K extends keyof operations> = operations[K] extends { requestBody: { content: { "application/json": infer B } } } ? B : never;
const dictionary = "/api/v1/admin/reports/dictionary";
const snapshots = "/api/v1/admin/reports/snapshots";
const saved = "/api/v1/admin/reports/snapshots/{id}";
const jobs = "/api/v1/admin/reports/exports";
const job = "/api/v1/admin/reports/exports/{id}";
const file = "/api/v1/admin/reports/exports/{id}/download";
const protectedRead = { cache: "no-store", redirect: "error" } as const;
const scoped = (id: string) => ({ path: { id } });

export class ReportHttpError extends Error {
  constructor(readonly status: number, readonly code?: string, readonly nextAction?: "REAPPLY") {
    super("Report request failed (HTTP " + status + ")");
    this.name = "ReportHttpError";
  }
}
function record(x: unknown): x is Record<string, unknown> {
  return x !== null && typeof x === "object" && !Array.isArray(x);
}
function failure(status: number, x: unknown) {
  const code = record(x) && typeof x.code === "string" && /^[A-Z][A-Z0-9_]{0,79}$/.test(x.code) ? x.code : undefined;
  return new ReportHttpError(status, code,
    status === 410 && code === "REPORT_SNAPSHOT_EXPIRED" && record(x) && x.nextAction === "REAPPLY" ? "REAPPLY" : undefined);
}
function result<T>(r: { response: Response; data?: T; error?: unknown }, expected = 200): T {
  if (r.response.redirected || r.response.status !== expected) throw failure(r.response.status, r.error);
  if (r.data == null) throw new TypeError("Missing report response");
  return r.data;
}

function original<T extends { snapshotId?: string }>(row: T, id?: string) {
  if (!row.snapshotId || (id !== undefined && row.snapshotId !== id)) throw new TypeError("Unexpected report snapshot");
  return { ...row, snapshotId: row.snapshotId };
}
function cash(page: S["ReportCashFieldPage"], id?: string) {
  const checked = original(page, id);
  if (typeof page.total !== "number" || !Number.isSafeInteger(page.total) || !Array.isArray(page.sourceFields) ||
      page.total < page.sourceFields.length || page.sourceFields.some(row => {
        const fields = Object.entries(row);
        return fields.length !== 1 || !fields.every(([k, v]) =>
          ["paymentAmountVnd", "refundAmountVnd", "reversalAmountVnd"].includes(k) && Number.isSafeInteger(v));
      })) throw new TypeError("Invalid cash source page");
  return { ...checked, sourceFields: page.sourceFields, total: page.total };
}

export async function getReportDictionary(c: ApiClient): Promise<S["ReportMetricDefinition"][]> {
  return result(await c.GET(dictionary, protectedRead));
}
export async function applyReportSnapshot(c: ApiClient, body: Body<"applyReportSnapshot">) {
  return original(result(await c.POST(snapshots, { ...protectedRead, body })));
}
export async function getReportSnapshotSummary(c: ApiClient, id: string) {
  return original(result(await c.GET(saved, { ...protectedRead, params: scoped(id) })), id);
}
export async function applySupportTicketReport(c: ApiClient, body: Body<"applySupportTicketReport">) {
  return original(result(await c.POST("/api/v1/admin/reports/snapshots/tickets", { ...protectedRead, body })));
}
export async function readSavedSupportTicketPage(c: ApiClient, id: string, query: Query<"readSavedSupportTicketPage"> = {}) {
  const page = original(result(await c.GET("/api/v1/admin/reports/snapshots/{id}/tickets", { ...protectedRead, params: { ...scoped(id), query } })), id);
  if (!Array.isArray(page.items)) throw new TypeError("Missing ticket report rows");
  const items = page.items.map(row => {
    if (!row.metric || !row.businessDate) throw new TypeError("Incomplete ticket report row");
    return { metric: row.metric, businessDate: row.businessDate };
  });
  return { ...page, items };
}
export async function applyCommerceSourceFieldReport(c: ApiClient, body: Body<"applyCommerceSourceFieldReport">, query: Query<"applyCommerceSourceFieldReport"> = {}) {
  return cash(result(await c.POST("/api/v1/admin/reports/snapshots/cash-source-fields", { ...protectedRead, body, params: { query } })));
}
export async function readSavedCommerceSourceFields(c: ApiClient, id: string, query: Query<"readSavedCommerceSourceFields"> = {}) {
  return cash(result(await c.GET("/api/v1/admin/reports/snapshots/{id}/cash-source-fields", { ...protectedRead, params: { ...scoped(id), query } })), id);
}
export async function createReportExportJob(c: ApiClient, key: string, body: Body<"createReportExportJob">) {
  return result(await c.POST(jobs, { ...protectedRead, params: { header: { "Idempotency-Key": key } }, body }), 202);
}
export async function getReportExportStatus(c: ApiClient, id: string) {
  return result(await c.GET(job, { ...protectedRead, params: scoped(id) }));
}

export type ReportFileFormat = "csv" | "description";
export type ReportFileMetadata = { filename: "report.csv" | "report.json"; contentType: "text/csv" | "application/json"; length: number };
const maxBytes = 16 * 1024 * 1024; // CsvCells.MAX_BYTES; also a consumer ceiling for the companion.
function metadata(response: Response, format: ReportFileFormat): ReportFileMetadata {
  const filename = format === "csv" ? "report.csv" : "report.json";
  const contentType = format === "csv" ? "text/csv" : "application/json";
  const raw = response.headers.get("content-length");
  const length = Number(raw);
  if (!raw || !/^\d+$/.test(raw) || length < 1 || length > maxBytes ||
      response.headers.get("content-type")?.split(";")[0]?.trim().toLowerCase() !== contentType ||
      response.headers.get("content-disposition") !== "attachment; filename=" + filename) {
    throw new TypeError("Invalid protected file metadata");
  }
  return { filename, contentType, length };
}
async function readBytes(body: ReadableStream<Uint8Array>, limit: number) {
  const reader = body.getReader();
  const parts: ArrayBuffer[] = [];
  let total = 0;
  try {
    for (;;) {
      const chunk = await reader.read();
      if (chunk.done) break;
      total += chunk.value.byteLength;
      if (total > limit) { await reader.cancel(); throw new RangeError("Report response exceeds its byte limit"); }
      parts.push(new Uint8Array(chunk.value).buffer);
    }
    return { parts, total };
  } finally { reader.releaseLock(); }
}

const maxErrorBytes = 8192;

function createBoundedReportErrorStream(
  source: ReadableStream<Uint8Array>,
  status: number,
  skipBody: boolean,
): ReadableStream<Uint8Array> {
  const owner = createStreamReaderOwner(source);
  let cancelled = false;

  return new ReadableStream<Uint8Array>(
    {
      async pull(controller) {
        if (cancelled) return;
        if (skipBody) {
          await owner.cancel();
          if (!cancelled) {
            controller.close();
          }
          return;
        }
        const active = owner.getReader();
        const chunks: Uint8Array[] = [];
        let total = 0;
        for (;;) {
          let chunk: ReadableStreamReadResult<Uint8Array>;
          try {
            chunk = await active.read();
          } catch (error) {
            if (cancelled) return;
            owner.release(active);
            controller.error(error);
            return;
          }
          if (cancelled) return;
          if (chunk.done) break;
          total += chunk.value.byteLength;
          if (total > maxErrorBytes) {
            await owner.cancel();
            if (!cancelled) {
              controller.close();
            }
            return;
          }
          chunks.push(chunk.value);
        }
        owner.release(active);
        if (total > 0) {
          const combined = new Uint8Array(total);
          let offset = 0;
          for (const chunk of chunks) {
            combined.set(chunk, offset);
            offset += chunk.byteLength;
          }
          try {
            const parsed: unknown = JSON.parse(new TextDecoder("utf-8").decode(combined));
            const { code, nextAction } = failure(status, parsed);
            if (code !== undefined || nextAction !== undefined) {
              controller.enqueue(new TextEncoder().encode(JSON.stringify({ code, nextAction })));
            }
          } catch {
            // Non-JSON rejection body carries no report error envelope.
          }
        }
        if (!cancelled) {
          controller.close();
        }
      },
      async cancel(reason) {
        cancelled = true;
        await owner.cancel(reason);
      },
    },
    { highWaterMark: 0 },
  );
}

// Filter rejection bodies lazily so header-level middlewares (e.g. PrincipalGuard) run before any read.
const guarded = new WeakSet<ApiClient>();
function guardDownload(c: ApiClient) {
  if (guarded.has(c)) return;
  c.use({
    onResponse({ schemaPath, request, response, options }) {
      if (schemaPath !== file || options.parseAs !== "stream" || response.ok) return;
      const headers = new Headers();
      const principal = response.headers.get(PRINCIPAL_HEADER_NAME);
      if (principal !== null) {
        headers.set(PRINCIPAL_HEADER_NAME, principal);
      }
      if (!response.body) {
        return new Response(null, { status: response.status, headers });
      }
      const isJson =
        request.method !== "HEAD" &&
        response.headers.get("content-type")?.split(";")[0]?.trim().toLowerCase() ===
          "application/json";
      const rawLength = response.headers.get("content-length");
      const declaredLength = rawLength && /^\d+$/.test(rawLength) ? Number(rawLength) : null;
      const skipBody = !isJson || (declaredLength !== null && declaredLength > maxErrorBytes);
      if (!skipBody) {
        headers.set("content-type", "application/json");
      }
      return new Response(
        createBoundedReportErrorStream(response.body, response.status, skipBody),
        { status: response.status, headers },
      );
    },
  });
  guarded.add(c);
}

// Spring implements HEAD through these exact GET mappings. No HEAD operation is
// emitted in 308. Keep the stock client's HEAD implementation and a two-path type.
type MetadataHead = (path: typeof file | typeof job, init: typeof protectedRead & {
  parseAs: "stream"; params: { path: { id: string }; query?: { format: ReportFileFormat } };
}) => Promise<{ response: Response; error?: unknown }>;
export async function headReportExportStatus(c: ApiClient, id: string): Promise<void> {
  const r = await (c.HEAD as MetadataHead)(job, { ...protectedRead, parseAs: "stream", params: scoped(id) });
  if (r.response.status !== 200 || r.response.redirected) throw failure(r.response.status, r.error);
}
export async function headReportExportFile(c: ApiClient, id: string, format: ReportFileFormat = "csv") {
  guardDownload(c);
  const r = await (c.HEAD as MetadataHead)(file, { ...protectedRead, parseAs: "stream", params: { ...scoped(id), query: { format } } });
  if (r.response.status !== 200 || r.response.redirected) {
    await r.response.body?.cancel();
    throw failure(r.response.status, r.error);
  }
  return metadata(r.response, format);
}
export async function downloadReportExportFile(c: ApiClient, id: string, format: ReportFileFormat = "csv") {
  guardDownload(c);
  const r = await c.GET(file, { ...protectedRead, parseAs: "stream", params: { ...scoped(id), query: { format } } });
  if (r.response.status !== 200 || r.response.redirected) {
    if (r.response.ok) await r.response.body?.cancel();
    throw failure(r.response.status, r.error);
  }
  let m: ReportFileMetadata;
  try { m = metadata(r.response, format); } catch (e) { await r.response.body?.cancel(); throw e; }
  if (!r.response.body) throw new TypeError("Missing protected file");
  const { parts, total } = await readBytes(r.response.body, m.length);
  if (total !== m.length) throw new TypeError("Incomplete protected file");
  return { ...m, blob: new Blob(parts, { type: m.contentType }) };
}
