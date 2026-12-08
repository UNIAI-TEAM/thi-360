import { describe, expect, it } from "vitest";
import { createApiClient, getAuditTraceEventDetail, listAuditEvents, openAuditEventChain } from "./index";

const id = "00000000-0000-4000-8000-000000000001";
const child = "00000000-0000-4000-8000-000000000002";
const evidence = "00000000-0000-4000-8000-000000000003";
function dry(body: unknown, status = 200) {
  let seen: Request | undefined;
  const transport = async (req: Request) => { seen = req; return Response.json(body, { status }); };
  const client = createApiClient("https://admin.test", { fetch: transport });
  client.use({ onRequest({ request }) { request.headers.set("X-Test-Session", "existing"); } });
  return { client, request: () => { if (!seen) throw new Error("No request"); return seen; } };
}

describe("admin audit HTTP adapter (dry, synthetic wire examples)", () => {
  it("preserves the list filters and deep-link version independently", async () => {
    const page = { items: [], totalElements: 0 };
    const { client, request } = dry(page);
    const query = { targetType: "exam", targetId: child, targetVersion: "0003", actorId: id,
      action: "PUBLISHED", from: "2026-01-01T00:00:00Z", to: "2026-01-02T00:00:00Z",
      module: "exam", actorType: "USER", outcome: "SUCCESS", correlationId: "trace/abc+1",
      relatedAccountId: id, orderCode: "ORDER-001", paymentCode: "PAY-002",
      page: 0, size: 25, sort: "occurredAt,desc" } as const;
    expect(await listAuditEvents(client, query)).toEqual(page);
    const url = new URL(request().url);
    expect(url.pathname).toBe("/api/v1/admin/audit-events");
    expect(Object.fromEntries(url.searchParams)).toEqual({ ...query, page: "0", size: "25" });
    expect(request().headers.get("X-Test-Session")).toBe("existing");
  });

  it("reads the event summary using the event id and preserves its traceId", async () => {
    const summary = { id, targetId: child, traceId: "correlation-1", action: "PUBLISHED" };
    const { client, request } = dry(summary);
    expect(await getAuditTraceEventDetail(client, id)).toEqual(summary);
    expect(new URL(request().url).pathname).toBe("/api/v1/admin/audit-events/" + id);
  });

  it("keeps branches, direction, ordered via, cursor and version on the original event", async () => {
    const from = { kind: "RESULT", id }, to = { kind: "QUESTION", id: child, version: 2 };
    const body = { branches: [{ state: "RESTRICTED" }, { state: "PRESENT", targets: [to],
      edges: [{ from, relation: "USES_VERSION", to, evidenceId: evidence }], nextAfter: evidence,
      unavailable: [{ state: "RESTRICTED" }] }] };
    const { client, request } = dry(body);
    const via = ["RESULT:" + evidence + ":" + id, "QUESTION:" + evidence + ":" + child];
    expect(await openAuditEventChain(client, id, { direction: "REVERSE", requestedKind: "QUESTION",
      via, after: evidence, size: 5 })).toEqual(body);
    const url = new URL(request().url);
    expect(url.pathname).toBe("/api/v1/admin/audit-events/" + id + "/chain");
    expect(url.searchParams.getAll("via")).toEqual(via);
    expect(Object.fromEntries(url.searchParams)).toMatchObject({ direction: "REVERSE",
      requestedKind: "QUESTION", after: evidence, size: "5" });
  });

  it.each(["RESTRICTED", "NOT_APPLICABLE", "NOT_YET", "MISSING_SOURCE"])(
    "returns only state for %s, even if the reply contains surplus target data", async state => {
      const { client } = dry({ state, targets: [{ kind: "ORDER", id }], nextAfter: evidence });
      expect(await openAuditEventChain(client, id)).toEqual({ state });
    });

  it.each([401, 403, 404])("keeps HTTP %i separate from an unavailable branch", async status => {
    const detail = { code: "DRY", message: "Denied", traceId: "test", fieldErrors: [] };
    const { client } = dry(detail, status);
    await expect(openAuditEventChain(client, id)).rejects.toMatchObject({ status, detail });
  });
  it("rejects malformed chain data instead of synthesizing navigation", async () => {
    await expect(openAuditEventChain(dry({ state: "PRESENT" }).client, id)).rejects.toThrow(TypeError);
  });
});
