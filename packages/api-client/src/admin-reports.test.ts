import { describe, expect, expectTypeOf, it, vi } from "vitest";
import * as api from "./index";
import type { components } from "./index";

function mock(...responses: Response[]) {
  const calls: Request[] = [];
  const client = api.createApiClient("https://admin.test", { fetch: async r => {
    calls.push(r); const response = responses.shift(); if (!response) throw Error("extra request"); return response;
  } });
  client.use({ onRequest({ request }) { request.headers.set("X-Dry-Auth", "session"); } });
  return { client, calls };
}
const json = (x: unknown, status = 200) => Response.json(x, { status });
const sid = "dry-original", cursor = "dry-cursor", id = "dry-job";
const summary = { snapshotId: sid, totals: { a: { availability: "SOURCE_UNAVAILABLE", value: null },
  b: { availability: "CONFIRMED_ZERO", value: 0 } }, watermarks: { demo: 7 }, scopeVersion: 9 };
const csvHeaders = { "content-type": "text/csv;charset=UTF-8", "content-length": "3", "content-disposition": "attachment; filename=report.csv" };
describe("BOARD transport - dry wire cases", () => {
  it("keeps the original cut and availability separate from value", async () => {
    const {client,calls} = mock(json([]), json(summary), json(summary));
    expect(await api.getReportDictionary(client)).toEqual([]);
    const body = { filterVersion: 3, filter: {} };
    expect(await api.applyReportSnapshot(client, body)).toEqual(summary);
    expect(await api.getReportSnapshotSummary(client, sid)).toEqual(summary);
    expect(await calls[1]?.json()).toEqual(body);
    expect(calls.map(r=>new URL(r.url).pathname)).toEqual(["dictionary","snapshots","snapshots/"+sid].map(x=>"/api/v1/admin/reports/"+x));
    expect(calls.every(r=>r.headers.get("X-Dry-Auth")==="session")).toBe(true);
  });
  it("ticket POST returns summary and saved GET returns only the issued page", async () => {
    const page={snapshotId:sid,items:[],total:0,nextCursor:null};
    const {client,calls}=mock(json(summary),json(page));
    const body={cell:"RECEIVED",filterVersion:2,filter:{}} as const;
    const applied = await api.applySupportTicketReport(client,body);
    const loaded = await api.readSavedSupportTicketPage(client,sid,{cursor,size:20});
    expectTypeOf<keyof typeof applied>().toEqualTypeOf<keyof components["schemas"]["ReportSnapshotSummary"]>();
    expectTypeOf<keyof typeof loaded>().toEqualTypeOf<keyof components["schemas"]["ReportTicketPage"]>();
    expectTypeOf(applied.snapshotId).toEqualTypeOf<string>();
    expectTypeOf(loaded.snapshotId).toEqualTypeOf<string>();
    expectTypeOf(loaded.items).toEqualTypeOf<Required<components["schemas"]["ReportTicketRow"]>[]>();
    expect(applied).toEqual(summary);
    expect(loaded).toEqual(page);
    expect(await calls[0]?.json()).toEqual(body);
    expect(calls.map(r=>[r.method,new URL(r.url).pathname.split("snapshots/")[1]])).toEqual([["POST","tickets"],["GET",sid+"/tickets"]]);
  });
  it("rejects a replacement snapshot or multi-field source row as a whole", async () => {
    const page={snapshotId:sid,sourceFields:[{refundAmountVnd:7}],total:1};
    const {client}=mock(json(page),json({...page,snapshotId:"other"}),json({...page,sourceFields:[{refundAmountVnd:7,reversalAmountVnd:7}]}));
    expect(await api.applyCommerceSourceFieldReport(client,{filter:{},filterVersion:1},{size:3})).toEqual(page);
    await expect(api.readSavedCommerceSourceFields(client,sid,{cursor})).rejects.toThrow("snapshot");
    await expect(api.readSavedCommerceSourceFields(client,sid)).rejects.toThrow("cash source");
  });
  it("sends one election with the given key and reads job state independently",async()=>{
    const j={jobId:id,state:"QUEUED"};const {client,calls}=mock(json(j,202),json(j));
    const body={snapshotId:sid,detail:"ORDER_DETAILS",metric:"cashSourceFields"} as const;
    expect(await api.createReportExportJob(client,"dry-key",body)).toEqual(j);
    expect(await api.getReportExportStatus(client,id)).toEqual(j);
    expect(calls[0]?.headers.get("Idempotency-Key")).toBe("dry-key");
    expect(await calls[0]?.json()).toEqual(body);
  });
  it("HEADs status and file, and performs one protected GET per chosen format",async()=>{
    const description='{"rowCount":0}';
    const {client,calls}=mock(new Response(null),new Response(null,{headers:csvHeaders}),new Response("a\r\n",{headers:csvHeaders}),
      new Response(description,{headers:{"content-type":"application/json","content-length":String(description.length),"content-disposition":"attachment; filename=report.json"}}));
    await api.headReportExportStatus(client,id);
    expect(await api.headReportExportFile(client,id)).toEqual({filename:"report.csv",contentType:"text/csv",length:3});
    expect(await (await api.downloadReportExportFile(client,id)).blob.text()).toBe("a\r\n");
    expect(await (await api.downloadReportExportFile(client,id,"description")).blob.text()).toBe(description);
    expect(calls.map(r=>r.method)).toEqual(["HEAD","HEAD","GET","GET"]);
    expect(calls[3]?.url).toContain("format=description");
  });
  it.each([401,403,404,409,410])("does not expose private error bytes or retry HTTP %i",async status=>{
    const {client,calls}=mock(new Response("private-key-not-for-ui",{status}));
    await expect(api.downloadReportExportFile(client,id)).rejects.toMatchObject({status,code:undefined,nextAction:undefined});
    expect(calls).toHaveLength(1);
  });
  it("keeps reapply distinct from plain expiry; oversized errors carry no body",async()=>{
    const err={code:"REPORT_SNAPSHOT_EXPIRED",nextAction:"REAPPLY",message:"private"};
    const {client}=mock(json(err,410),json({...err,message:"z".repeat(9000)},410));
    await expect(api.downloadReportExportFile(client,id)).rejects.toMatchObject({status:410,code:err.code,nextAction:"REAPPLY"});
    await expect(api.downloadReportExportFile(client,id)).rejects.toMatchObject({status:410,code:undefined,nextAction:undefined});
  });
  it.each([["oversize","16777217","x"],["short","5","abc"],["overrun","1","abc"]])("rejects %s protected content", async(_case,length,bytes)=>{
    const {client}=mock(new Response(bytes,{headers:{...csvHeaders,"content-length":length!}}));
    await expect(api.downloadReportExportFile(client,id)).rejects.toThrow();
  });

  it("checks principal on download/HEAD rejection headers before filtering body, keeps 410 nextAction, and handles stalled/errored/oversized bodies", async () => {
    const encoder = new TextEncoder();

    {
      const guard = api.createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const responses = [
        Response.json(
          { code: "FORBIDDEN", message: "secret-a", detail: "hidden" },
          {
            status: 403,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-a",
              Location: "https://storage.invalid/secret",
            },
          },
        ),
        Response.json(
          { code: "FORBIDDEN", message: "secret-b" },
          { status: 403, headers: { [api.PRINCIPAL_HEADER_NAME]: "p-b" } },
        ),
        Response.json(
          { code: "REPORT_SNAPSHOT_EXPIRED", nextAction: "REAPPLY", message: "private" },
          {
            status: 410,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-a",
              Location: "https://storage.invalid/secret",
            },
          },
        ),
        new Response(null, {
          status: 403,
          headers: {
            [api.PRINCIPAL_HEADER_NAME]: "p-b",
            Location: "https://storage.invalid/secret",
          },
        }),
      ];
      const client = api.createApiClient("https://admin.test", {
        fetch: async () => {
          const next = responses.shift();
          if (!next) throw new Error("extra request");
          return next;
        },
      });
      client.use(guard.middleware);

      let sameErr: unknown;
      try {
        await api.downloadReportExportFile(client, id);
      } catch (error) {
        sameErr = error;
      }
      expect(sameErr).toBeInstanceOf(api.ReportHttpError);
      expect(sameErr).toMatchObject({ status: 403, code: "FORBIDDEN", nextAction: undefined });
      expect(JSON.stringify(sameErr)).not.toContain("secret-a");
      expect("detail" in (sameErr as object)).toBe(false);
      expect("location" in (sameErr as object)).toBe(false);
      expect(mismatch).not.toHaveBeenCalled();

      await expect(api.downloadReportExportFile(client, id)).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "mismatch",
      });
      expect(mismatch).toHaveBeenCalledTimes(1);

      let expiredErr: unknown;
      try {
        await api.downloadReportExportFile(client, id);
      } catch (error) {
        expiredErr = error;
      }
      expect(expiredErr).toBeInstanceOf(api.ReportHttpError);
      expect(expiredErr).toMatchObject({
        status: 410,
        code: "REPORT_SNAPSHOT_EXPIRED",
        nextAction: "REAPPLY",
      });
      expect(JSON.stringify(expiredErr)).not.toContain("private");
      expect(mismatch).toHaveBeenCalledTimes(1);

      await expect(api.headReportExportFile(client, id)).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "mismatch",
      });
      expect(mismatch).toHaveBeenCalledTimes(2);
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      let cancelled = false;
      const stalledSrc = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
        cancel() {
          cancelled = true;
        },
      });
      const guard = api.createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const client = api.createApiClient("https://admin.test", {
        fetch: async () =>
          new Response(stalledSrc, {
            status: 403,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-b",
              "content-type": "application/json",
            },
          }),
      });
      client.use(guard.middleware);

      await expect(api.downloadReportExportFile(client, id)).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "mismatch",
      });
      expect(mismatch).toHaveBeenCalledTimes(1);
      expect(cancelled).toBe(true);
      expect(stalledSrc.locked).toBe(false);
      ctl.error(new TypeError("late-transport"));
      expect(mismatch).toHaveBeenCalledTimes(1);
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const guard = api.createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const client = api.createApiClient("https://admin.test", {
        fetch: async () =>
          new Response(src, {
            status: 403,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-a",
              "content-type": "application/json",
            },
          }),
      });
      client.use(guard.middleware);

      const pending = api.downloadReportExportFile(client, id);
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(src.locked).toBe(true);

      const transportError = new TypeError("transport");
      ctl.error(transportError);
      await expect(pending).rejects.toBe(transportError);
      expect(mismatch).not.toHaveBeenCalled();
      expect(src.locked).toBe(false);
    }

    {
      let ctl!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(c) {
          ctl = c;
        },
      });
      const guard = api.createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const client = api.createApiClient("https://admin.test", {
        fetch: async () =>
          new Response(src, {
            status: 403,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-a",
              "content-type": "application/json",
            },
          }),
      });
      client.use(guard.middleware);

      const pending = api.downloadReportExportFile(client, id);
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(src.locked).toBe(true);

      guard.bind("p-b");
      guard.bind("p-a");
      ctl.enqueue(encoder.encode(JSON.stringify({ code: "FORBIDDEN" })));
      ctl.close();

      await expect(pending).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(mismatch).not.toHaveBeenCalled();
      expect(src.locked).toBe(false);
    }

    {
      const exact8192 = JSON.stringify({
        code: "REPORT_SNAPSHOT_EXPIRED",
        nextAction: "REAPPLY",
      }).padEnd(8192);
      let chunkPulls = 0;
      let chunkCancels = 0;
      const streamedOversize = new ReadableStream<Uint8Array>(
        {
          pull(controller) {
            chunkPulls += 1;
            if (chunkPulls > 10) {
              controller.close();
              return;
            }
            controller.enqueue(encoder.encode("x".repeat(4096)));
          },
          cancel() {
            chunkCancels += 1;
          },
        },
        { highWaterMark: 0 },
      );
      let declaredPulls = 0;
      let declaredCancels = 0;
      const declaredOversize = new ReadableStream<Uint8Array>(
        {
          pull(controller) {
            declaredPulls += 1;
            controller.enqueue(encoder.encode("x".repeat(8193)));
            controller.close();
          },
          cancel() {
            declaredCancels += 1;
          },
        },
        { highWaterMark: 0 },
      );
      const responses = [
        new Response(exact8192, {
          status: 410,
          headers: {
            [api.PRINCIPAL_HEADER_NAME]: "p-a",
            "content-type": "application/json",
          },
        }),
        new Response(streamedOversize, {
          status: 410,
          headers: {
            [api.PRINCIPAL_HEADER_NAME]: "p-a",
            "content-type": "application/json",
          },
        }),
        new Response(declaredOversize, {
          status: 410,
          headers: {
            [api.PRINCIPAL_HEADER_NAME]: "p-a",
            "content-type": "application/json",
            "content-length": "8193",
          },
        }),
      ];
      const guard = api.createPrincipalGuard();
      guard.bind("p-a");
      const client = api.createApiClient("https://admin.test", {
        fetch: async () => {
          const next = responses.shift();
          if (!next) throw new Error("extra request");
          return next;
        },
      });
      client.use(guard.middleware);

      await expect(api.downloadReportExportFile(client, id)).rejects.toMatchObject({
        status: 410,
        code: "REPORT_SNAPSHOT_EXPIRED",
        nextAction: "REAPPLY",
      });
      await expect(api.downloadReportExportFile(client, id)).rejects.toMatchObject({
        status: 410,
        code: undefined,
        nextAction: undefined,
      });
      expect(chunkPulls).toBe(3);
      expect(chunkCancels).toBe(1);
      expect(streamedOversize.locked).toBe(false);

      await expect(api.downloadReportExportFile(client, id)).rejects.toMatchObject({
        status: 410,
        code: undefined,
        nextAction: undefined,
      });
      expect(declaredPulls).toBe(0);
      expect(declaredCancels).toBe(1);
      expect(declaredOversize.locked).toBe(false);
    }
  });
});
