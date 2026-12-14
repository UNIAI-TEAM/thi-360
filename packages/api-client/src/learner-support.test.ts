import { readFileSync } from "node:fs";
import { describe, expect, it, vi } from "vitest";
import index from "../../../contracts/mobile/api/index.json";
import created from "../../../contracts/mobile/api/support-createSupportTicket-200.json";
import posted from "../../../contracts/mobile/api/support-addMySupportMessage-200.json";
import missing from "../../../contracts/mobile/api/support-getMySupportMessageReceipt-200-missing.json";
import uploaded from "../../../contracts/mobile/api/evidence-putMySupportUpload-200.json";
import { createApiClient, createLearnerSupportAdapter, SupportHttpError } from "./index";

const entries = index.filter(e => e.path.startsWith("/api/v1/me/support/"));
const read = (file: string) => readFileSync(new URL("../../../contracts/mobile/" + file, import.meta.url));
const command = { requestKey: created.requestKey, category: "OTHER", description: "Mobile contract" } as const;
const message = { messageKey: posted.messageKey, text: "Supplement" };
const { ticketId: id } = created;
const mk = posted.messageKey, fk = "selected";
const png = () => new Blob([new Uint8Array(read("evidence/sample.png"))], { type: "image/png" });

function harness() {
  const fetch = vi.fn<(r: Request) => Promise<Response>>();
  const client = createApiClient("https://fixture.invalid", { fetch });
  client.use({ onRequest({ request }) { request.headers.set("X-Test-Session", "present"); } });
  return { adapter: createLearnerSupportAdapter(client), fetch };
}

type Adapter = ReturnType<typeof createLearnerSupportAdapter>;
type Entry = (typeof entries)[number];
const invoke = {
  getMySupportIntakeState: (a) => a.getMySupportIntakeState(),
  createSupportTicket: (a) => a.createSupportTicket(command),
  getMySupportReceipt: (a, e) => a.getMySupportReceipt(e.variant === "missing" ? "absent" : command.requestKey),
  listMySupportReceipts: (a) => a.listMySupportReceipts(),
  listMySupportSources: (a, e) => a.listMySupportSources(e.variant === "owned" ? "RESULT" : "OTHER"),
  listMySupportTickets: (a, e) => a.listMySupportTickets(e.status === 400 ? { size: 0 } : {}),
  getMySupportTicket: (a) => a.getMySupportTicket(id),
  listMySupportMessages: (a, e) => a.listMySupportMessages(id, e.variant === "attached" ? { size: 1 } : {}),
  addMySupportMessage: (a) => a.addMySupportMessage(id, message),
  getMySupportMessageReceipt: (a, e) => a.getMySupportMessageReceipt(
    e.variant === "missing" ? missing.ticketId : id, e.variant === "missing" ? missing.messageKey : mk),
  getMySupportUpload: (a) => a.getMySupportUpload(mk, fk),
  putMySupportUpload: (a) => a.putMySupportUpload(mk, fk, png()),
  getMySupportFile: (a) => a.getMySupportFile(uploaded.fileId),
  headMySupportFile: (a) => a.headMySupportFile(uploaded.fileId),
  removeMySupportUpload: (a) => a.removeMySupportUpload(mk, fk),
} satisfies Record<keyof Adapter, (a: Adapter, e: Entry) => Promise<unknown>>;

const empty = entries.filter(e => e.method === "HEAD" || e.status === 204);
const json = entries.filter(e => !empty.includes(e));
function replay(row: Entry) {
  return new Response(read(row.file).toString("utf8"), {
    status: row.status, headers: { "Content-Type": "application/json" },
  });
}
function indexed(operationId: string, variant: string) {
  const entry = entries.find(e => e.operationId === operationId && e.variant === variant && e.status === 200);
  if (!entry) throw new Error(`Missing capture: ${operationId} ${variant}`);
  return replay(entry);
}

describe("accepted learner support responses", () => {
  it("covers every learner method and its distinct indexed captures", () => {
    expect(Object.keys(invoke).sort()).toEqual([...new Set(entries.map(e => e.operationId))].sort());
    expect(json).toHaveLength(24);
    expect(empty).toHaveLength(2);
    expect(new Set(entries.map(e => [e.operationId,e.status,e.variant].join(":"))).size).toBe(26);
  });

  it.each(json)("$operationId $status $variant", async row => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(replay(row));
    const result = invoke[row.operationId as keyof Adapter](adapter, row);
    const wire: unknown = JSON.parse(read(row.file).toString("utf8"));
    if (row.status === 200) await expect(result).resolves.toStrictEqual(wire);
    else await expect(result).rejects.toMatchObject({ name: "SupportHttpError", status: row.status, detail: wire });
    expect(fetch).toHaveBeenCalledTimes(1);
    const req = fetch.mock.calls[0]![0];
    const url = new URL(req.url);
    expect(req.method).toBe(row.method);
    expect(req.headers.get("X-Test-Session")).toBe("present");
    const pathId = row.operationId === "getMySupportFile" ? uploaded.fileId :
      row.operationId === "getMySupportMessageReceipt" && row.variant === "missing" ? missing.ticketId : id;
    expect(url.pathname).toBe(row.path.replace("{id}", pathId)
      .replace("{requestKey}", row.variant === "missing" ? "absent" : command.requestKey)
      .replace("{messageKey}", row.variant === "missing" ? "absent" : mk).replace("{fileKey}", fk));
    if (row.operationId === "listMySupportSources") expect(url.searchParams.get("kind")).toBe(row.variant === "owned" ? "RESULT" : "OTHER");
    if (row.variant === "invalid-size") expect(url.searchParams.get("size")).toBe("0");
    if (row.variant === "attached") expect(url.searchParams.get("size")).toBe("1");
  });

  it("reads the current decision again after success and propagates loss of session", async () => {
    const { adapter, fetch } = harness();
    const readState: () => Promise<{ intakeAllowed: boolean }> = adapter.getMySupportIntakeState;
    fetch.mockResolvedValueOnce(indexed("getMySupportIntakeState", "approved"))
      .mockResolvedValueOnce(replay(entries.find(e => e.operationId === "getMySupportIntakeState" && e.status === 401)!))
      .mockResolvedValueOnce(indexed("getMySupportIntakeState", "closed"))
      .mockRejectedValueOnce(new Error("offline"));
    await expect(readState()).resolves.toEqual({ intakeAllowed: true });
    await expect(readState()).rejects.toMatchObject({ status: 401, detail: { code: "UNAUTHENTICATED" } });
    await expect(readState()).resolves.toEqual({ intakeAllowed: false });
    await expect(readState()).rejects.toThrow("offline");
    expect(fetch.mock.calls.map(([r]) => r.cache)).toEqual(Array(4).fill("no-store"));
  });

  it.each([{}, { intakeAllowed: "false" }, { intakeAllowed: null }, { canModify: true }])(
    "rejects a malformed intake decision %j", async body => {
      const { adapter, fetch } = harness();
      fetch.mockResolvedValueOnce(Response.json(body));
      await expect(adapter.getMySupportIntakeState()).rejects.toThrow("Invalid learner support response");
    });

  it("preserves a public deadline and never derives missing learner fields from a desk SLA", async () => {
    const { adapter, fetch } = harness();
    const wire = await indexed("getMySupportTicket", "support").json();
    const deadline = "2027-01-01T00:00:00Z";
    fetch.mockResolvedValueOnce(Response.json({ ...wire, publicDeadlineAt: deadline }));
    expect((await adapter.getMySupportTicket(id)).publicDeadlineAt).toBe(deadline);
    delete wire.latestVisibleAt;
    delete wire.publicDeadlineAt;
    delete wire.shortTitle;
    fetch.mockResolvedValueOnce(Response.json({ ...wire, slaDueAt: deadline }));
    expect(await adapter.getMySupportTicket(id)).toStrictEqual(wire);
  });

  it("preserves optional human-readable label on support sources", async () => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(
      Response.json([
        { kind: "ORDER", id: "11111111-1111-4111-8111-111111111111", label: "DH-20261214-0001" },
        { kind: "ORDER", id: "22222222-2222-4222-8222-222222222222" },
      ]),
    );
    await expect(adapter.listMySupportSources("ORDER")).resolves.toStrictEqual([
      { kind: "ORDER", id: "11111111-1111-4111-8111-111111111111", label: "DH-20261214-0001" },
      { kind: "ORDER", id: "22222222-2222-4222-8222-222222222222" },
    ]);
  });

  it("sends an opaque pagination cursor unchanged", async () => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(indexed("listMySupportMessages", "attached"));
    const first = await adapter.listMySupportMessages(id, { size: 1 });
    fetch.mockResolvedValueOnce(indexed("listMySupportMessages", "support"));
    await adapter.listMySupportMessages(id, { cursor: first.nextCursor!, size: 1 });
    expect(new URL(fetch.mock.calls[1]![0].url).searchParams.get("cursor")).toBe(first.nextCursor);
  });

  it.each(["ticket","message"] as const)("recovers a lost %s POST using its own receipt without another write", async kind => {
    const { adapter, fetch } = harness();
    const ticket = kind === "ticket";
    const original = new Error("connection closed before response");
    fetch.mockRejectedValueOnce(original).mockResolvedValueOnce(indexed(
      ticket ? "getMySupportReceipt" : "getMySupportMessageReceipt", "support"));
    await expect(ticket ? adapter.createSupportTicket(command) : adapter.addMySupportMessage(id, message)).rejects.toBe(original);
    const receipt = ticket ? await adapter.createSupportTicket(command, "resume") :
      await adapter.addMySupportMessage(id, message, "resume");
    expect(receipt).toStrictEqual(ticket ? created : posted);
    expect(fetch.mock.calls.map(([r]) => r.method)).toEqual(["POST", "GET"]);
    expect(await fetch.mock.calls[0]![0].json()).toEqual(ticket ? command : message);
  });

  it.each(["ticket","message"] as const)("resubmits the identical %s intent after an explicit missing receipt", async kind => {
    const { adapter, fetch } = harness();
    const ticket = kind === "ticket";
    // The absent capture echoes the lookup key; never treat another key's receipt as ours.
    const key = "absent";
    const send = (mode: "submit" | "resume") => ticket ? adapter.createSupportTicket({ ...command, requestKey: key }, mode) :
      adapter.addMySupportMessage(missing.ticketId, { ...message, messageKey: key }, mode);
    fetch.mockRejectedValueOnce(new Error("connection interrupted"))
      .mockResolvedValueOnce(indexed(ticket ? "getMySupportReceipt" : "getMySupportMessageReceipt", "missing"))
      .mockRejectedValueOnce(new Error("still unconfirmed"));
    await expect(send("submit")).rejects.toThrow("interrupted");
    await expect(send("resume")).rejects.toThrow("unconfirmed");
    expect(fetch.mock.calls.map(([r]) => r.method)).toEqual(["POST","GET","POST"]);
    expect(await fetch.mock.calls[2]![0].text()).toBe(await fetch.mock.calls[0]![0].text());
  });

  it("rejects a receipt for a different intent instead of reporting success", async () => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(indexed("getMySupportReceipt", "support"));
    await expect(adapter.getMySupportReceipt("absent")).rejects.toThrow("Invalid learner support response");
  });

  it("does not post when the recovery lookup is denied or unavailable", async () => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(new Response(null, { status: 403 })).mockRejectedValueOnce(new Error("offline"));
    await expect(adapter.createSupportTicket(command, "resume")).rejects.toMatchObject({ status: 403 });
    await expect(adapter.addMySupportMessage(id, message, "resume")).rejects.toThrow("offline");
    expect(fetch.mock.calls.map(([r]) => r.method)).toEqual(["GET","GET"]);
  });
});

describe("authenticated byte and empty responses", () => {
  it.each([["png","image/png"], ["jpeg","image/jpeg"], ["pdf","application/pdf"]])("transfers the exact %s sample", async (ext, mime) => {
    const { adapter, fetch } = harness();
    const bytes = new Uint8Array(read("evidence/sample." + ext));
    const blob = new Blob([bytes], { type: mime });
    fetch.mockResolvedValueOnce(indexed("putMySupportUpload", ""))
      .mockResolvedValueOnce(new Response(bytes, { headers: { "Content-Type": mime } }))
      .mockResolvedValueOnce(new Response(null, { headers: { "Content-Type": mime } }));
    const file = await adapter.putMySupportUpload(mk, fk, blob);
    const downloaded = await adapter.getMySupportFile(file.fileId);
    expect(new Uint8Array(await downloaded.arrayBuffer())).toStrictEqual(bytes);
    expect(downloaded.type).toBe(mime);
    expect(await adapter.headMySupportFile(file.fileId)).toEqual({ mime, contentLength: null });
    const [put,get,head] = fetch.mock.calls.map(([r]) => r);
    expect(put!.headers.get("Content-Type")).toBe(mime);
    expect(new Uint8Array(await put!.arrayBuffer())).toStrictEqual(bytes);
    expect(get!.url).toBe("https://fixture.invalid/api/v1/me/support/files/" + file.fileId + "/content");
    expect(head!.url).toBe(get!.url);
    expect(fetch.mock.calls.map(([r]) => [r.method, r.headers.get("X-Test-Session")]))
      .toEqual([["PUT","present"],["GET","present"],["HEAD","present"]]);
  });

  it.each(empty)("consumes indexed zero bytes for $operationId", async row => {
    const { adapter, fetch } = harness();
    expect(read(row.file).byteLength).toBe(0);
    const len = png().size;
    fetch.mockResolvedValueOnce(new Response(null, { status: row.status, headers: row.method === "HEAD"
      ? { "Content-Type": "image/png", "Content-Length": String(len) } : {} }));
    if (row.method === "HEAD") expect(await adapter.headMySupportFile(uploaded.fileId)).toEqual({ mime: "image/png", contentLength: len });
    else expect(await adapter.removeMySupportUpload(mk, fk)).toBeUndefined();
    const req = fetch.mock.calls[0]![0];
    expect(req.method).toBe(row.method);
    expect(new URL(req.url).pathname).toBe(row.path.replace("{id}", uploaded.fileId).replace("{messageKey}",mk).replace("{fileKey}",fk));
  });

  it.each([401,403,404,503])("keeps bodyless HEAD %i as an HTTP failure", async status => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(new Response(null, { status }));
    await expect(adapter.headMySupportFile(uploaded.fileId)).rejects.toMatchObject({ status, detail: undefined });
  });

  it("does not infer a file from an empty 200, fabricate MIME, or allow a relocated route", async () => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(new Response(null)).mockResolvedValueOnce(new Response(null, {headers: {"Content-Type":"image/png"}}));
    await expect(adapter.headMySupportFile(uploaded.fileId)).rejects.toThrow("Invalid learner support response");
    await expect(adapter.getMySupportFile(uploaded.fileId)).rejects.toThrow("Invalid learner support response");
    await expect(adapter.putMySupportUpload(mk, fk, new Blob([]))).rejects.toThrow("MIME");
    await expect(adapter.getMySupportUpload("..", fk)).rejects.toThrow("path segment");
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it("requires 204 to confirm discard", async () => {
    const { adapter, fetch } = harness();
    fetch.mockResolvedValueOnce(new Response(null, { status: 202, headers: { "Content-Length": "0" } }));
    await expect(adapter.removeMySupportUpload(mk, fk)).rejects.toBeInstanceOf(SupportHttpError);
  });
});
