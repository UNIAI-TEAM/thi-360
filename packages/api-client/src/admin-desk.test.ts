import { describe, expect, it, vi } from "vitest";
import * as api from "./index";
const id = "00000000-0000-4000-8000-000000000001", other = id.slice(0, -1) + "1";
function fixture(...out: Response[]) {
  const calls: Request[] = [];
  const c = api.createApiClient("https://desk.test", { fetch: async r => {
    calls.push(r); const next = out.shift(); if (!next) throw Error("Unexpected request"); return next;
  } });
  c.use({onRequest({request}) {request.headers.set("X-Dry-Session", "staff");}});
  return {c,calls};
}
const json = (x:unknown,status=200) => Response.json(x,{status});
const headers = {"Content-Type":"image/png","Content-Length":"3","Content-Disposition":"attachment","X-Content-Type-Options":"nosniff"};
describe("DESK offline transport",()=>{
  it("lists student grants and linked incident info for outage assessment",async()=>{
    const grant = id.slice(0,-1) + "2";
    const payload = {
      incidentId: other,
      incidentCode: "SC261210OUT01",
      incidentTitle: "System outage",
      incidentLostAt: "2026-12-08T01:00:00Z",
      incidentRestoredAt: "2026-12-10T03:00:00Z",
      grants: [{
        grantId: grant,
        examCode: "HSA-01",
        examName: "HSA Exam 01",
        sourceKind: "CLASS",
        deadlineKind: "LIMITED",
        currentDeadline: "2026-12-12T10:00:00Z",
        attemptsTotal: 2,
        attemptsRemaining: 1,
        revoked: false,
        suggested: true,
        alreadyApplied: false,
      }],
    };
    const {c,calls} = fixture(json(payload));
    expect(await api.listTicketOutageGrants(c,id)).toEqual(payload);
    expect(calls).toHaveLength(1);
    expect(new URL(calls[0]!.url).pathname).toBe(`/api/v1/admin/support/tickets/${id}/outage-assessment/grants`);
    expect(calls[0]!.cache).toBe("no-store");
  });
  it("assesses the selected grant on the linked incident without a second write",async()=>{
    const grant = id.slice(0,-1) + "2";
    const receipt = {transitionId: other, ticketVersion: 4, decision: {status:"UNCHANGED",reason:"UNBOUNDED"}};
    const {c,calls} = fixture(json(receipt));
    expect(await api.assessTicketOutageEntitlement(c,id,other,grant,3)).toEqual(receipt);
    expect(calls).toHaveLength(1);
    const request = calls[0];
    if (!request) throw new Error("Missing outage request");
    expect(new URL(request.url).pathname).toBe(`/api/v1/admin/support/tickets/${id}/incidents/${other}/grants/${grant}/outage-assessment`);
    expect(await request.json()).toEqual({expectedVersion:3});
  });
  it("preserves the filtered scope, opaque cursor and authorized server total",async()=>{
    const {c,calls}=fixture(json({items:[],total:39,nextCursor:"server"}));
    const q={filterVersion:1, category:"ATTEMPT",accountId:id, assigneeRealm:"MASTER",assigneeId:other,
      oldestFirst:false, cursor:"a+b/c",size:10} as const;
    expect((await api.searchSupportQueue(c,q)).total).toBe(39);
    expect(Object.fromEntries(new URL(calls[0]!.url).searchParams)).toEqual({...q,filterVersion:"1",oldestFirst:"false",size:"10"});
    expect(calls[0]!.headers.get("X-Dry-Session")).toBe("staff");
  });
  it("does not return unverified related IDs, deadlines or source destinations",async()=>{
    const current={ticketId:id,category:"ORDER",state:"NEW",receivedAt:"t"};
    const {c}=fixture(json({version:2,ownerId:id,queueId:other,ticket:{...current,relatedTicketId:other,source:{kind:"ORDER",id:other},publicDeadlineAt:"t"}}));
    expect((await api.getSupportDeskTicket(c,id)).ticket).toEqual(current);
  });
  it("partitions fetched notes and public conversation without duplicating text",async()=>{
    const note={kind:"NOTE",text:"internal"},reply={kind:"REPLY",text:"public"};
    const {c}=fixture(json({items:[note,reply],nextCursor:"tail"}));
    expect(await api.listSupportDeskMessages(c,id)).toEqual({publicMessages:[reply],internalNotes:[note],nextCursor:"tail"});
  });
  it("isolates the two draft fields, replay keys and endpoints",async()=>{
    const confirmed=(key:string)=>json({result:"RECORDED",ticketId:id,messageId:other,messageKey:key,fileIds:[]});
    const {c,calls}=fixture(confirmed("public"),confirmed("staff"));
    const inputs={expectedVersion:4,publicText:"external",internalText:"private",messageKey:"public",spoofedRole:"staff"};
    await api.replyToSupportTicket(c,id,inputs);
    await api.addInternalSupportNote(c,id,{...inputs,messageKey:"staff",expectedVersion:5});
    expect(calls.map(r=>new URL(r.url).pathname.split("/").pop())).toEqual(["replies","notes"]);
    expect(await calls[0]!.json()).toEqual({expectedVersion:4,messageKey:"public",text:"external"});
    expect(await calls[1]!.json()).toEqual({expectedVersion:5,messageKey:"staff",text:"private"});
  });
  it("keeps observed ticket version distinct from scope and never retries a stale claim",async()=>{
    const {c,calls}=fixture(json({code:"VERSION_CONFLICT",message:"private",version:99},409));
    const cmd={expectedVersion:7,scopeVersion:80};
    await expect(api.assignSupportTicket(c,id,cmd)).rejects.toMatchObject({status:409,code:"VERSION_CONFLICT"});
    expect(calls).toHaveLength(1);expect(await calls[0]!.json()).toEqual({expectedVersion:7});
  });
  it("requires separate closure texts, and quarantines only the specified message",async()=>{
    const {c,calls}=fixture(json({version:9,transitionId:other}),new Response(null,{status:204}));
    const cmd={expectedVersion:8,conclusion:"investigation",publicResponse:"answer"};
    await expect(api.closeSupportTicket(c,id,{...cmd,conclusion:" "})).rejects.toThrow();
    await api.closeSupportTicket(c,id,cmd);
    await api.quarantineSupportMessage(c,id,other);
    expect(await calls[0]!.json()).toEqual(cmd);
    expect(calls[1]!.url).toContain("/tickets/"+id+"/messages/"+other+"/quarantine");
    expect(calls[1]!.body).toBeNull();
  });
  it("preserves ticket, incident and evidence identities and unknown clock state",async()=>{
    const clock={response:"UNKNOWN",window:"UNKNOWN",missingCalendarYear:2028};
    const {c,calls}=fixture(json({version:3,transitionId:other}),json(clock));
    const cmd={action:"LINK",expectedVersion:2,incidentId:other,reason:"verified"} as const;
    await api.linkSupportTicket(c,id,cmd); expect(await calls[0]!.json()).toEqual(cmd);
    expect(await api.getRefundCorrespondenceClock(c,id)).toEqual(clock);
  });
  it.each([401,403,404,429])("never exposes rejection details or falls back to a held file (%i)",async status=>{
    const {c,calls}=fixture(json({message:"private",location:"private"},status));
    await expect(api.getDeskSupportFile(c,id)).rejects.toMatchObject({status,code:undefined,message:"Support desk request failed (HTTP "+status+")"});
    expect(calls).toHaveLength(1);
  });
  it("reads only a complete attachment from the authenticated DESK endpoint",async()=>{
    const {c,calls}=fixture(new Response("abc",{headers}),new Response("ab",{headers}),new Response("abcd",{headers}),
      new Response("abc",{headers:{...headers,"Content-Type":"text/html"}}));
    expect(await (await api.getDeskSupportFile(c,id)).text()).toBe("abc");
    for(let i=0;i<3;i++) await expect(api.getDeskSupportFile(c,id)).rejects.toThrow(TypeError);
    expect(calls.every(r=>r.cache==="no-store" && r.redirect==="error")).toBe(true);
  });
  it("preserves SYSTEM channel, questionConflict, and AI_OUTPUT destination on desk tickets",async()=>{
    const outputId = "00000000-0000-4000-8000-000000000099";
    const questionId = "00000000-0000-4000-8000-000000000088";
    const conflict = {questionId,versionNo:3,description:"Stem conflicts with note",reportCount:2,outputId};
    const {c}=fixture(json({
      version:1,queueId:other,channel:"SYSTEM",
      destination:{kind:"AI_OUTPUT",key:outputId},
      questionConflict:conflict,
      ticket:{ticketId:id,category:"QUESTION",state:"NEW",receivedAt:"2026-12-09T02:15:00Z"},
    }));
    const row = await api.getSupportDeskTicket(c,id);
    expect(row.ownerId).toBeUndefined();
    expect(row.channel).toBe("SYSTEM");
    expect(row.destination).toEqual({kind:"AI_OUTPUT",key:outputId});
    expect(row.questionConflict).toEqual(conflict);
    expect(row.ticket.category).toBe("QUESTION");
  });
  it("preserves readable owner, assignee, short code, incident, queue and destination label on desk tickets",async()=>{
    const incId = "00000000-0000-4000-8000-000000000077";
    const {c}=fixture(json({
      version:2,ownerId:id,queueId:other,channel:"WEB",
      ownerName:"Nguyễn Văn An",ownerUsername:"an.nv",ownerEmailMasked:"an***@example.com",
      assignee:{realm:"APP",id:other,displayName:"Trần Thị Hỗ Trợ",username:"support01"},
      destination:{kind:"ORDER",key:"DH20261210",label:"DH20261210"},
      summary:"Chưa thấy mở bài sau thanh toán",
      responseDueAt:"2026-12-11T05:00:00Z",
      incident:{incidentId:incId,code:"SC261210ABC123",title:"Gián đoạn thanh toán"},
      queueNameVi:"Tiếp nhận chung",
      queueNameEn:"General intake",
      ticket:{ticketId:id,code:"HT261210XYZ999",category:"ORDER",state:"IN_PROGRESS",receivedAt:"2026-12-10T02:00:00Z"},
    }));
    const row = await api.getSupportDeskTicket(c,id);
    expect(row.ticket.code).toBe("HT261210XYZ999");
    expect(row.summary).toBe("Chưa thấy mở bài sau thanh toán");
    expect(row.responseDueAt).toBe("2026-12-11T05:00:00Z");
    expect(row.incident).toEqual({incidentId:incId,code:"SC261210ABC123",title:"Gián đoạn thanh toán"});
    expect(row.queueNameVi).toBe("Tiếp nhận chung");
    expect(row.queueNameEn).toBe("General intake");
    expect(row.ownerName).toBe("Nguyễn Văn An");
    expect(row.ownerUsername).toBe("an.nv");
    expect(row.ownerEmailMasked).toBe("an***@example.com");
    expect(row.assignee).toEqual({realm:"APP",id:other,displayName:"Trần Thị Hỗ Trợ",username:"support01"});
    expect(row.destination).toEqual({kind:"ORDER",key:"DH20261210",label:"DH20261210"});
  });
  it("lists eligible assignees and transfer queues for a support ticket",async()=>{
    const assignees = [{realm:"APP",id:other,displayName:"Trần Thị Hỗ Trợ",username:"support01",emailMasked:"su***@example.com",platformAdmin:false}];
    const queues = [{queueId:other,defaultIntake:false,nameVi:"Hỗ trợ thanh toán",nameEn:"Payment support"}];
    const {c,calls}=fixture(json(assignees),json(queues));
    expect(await api.listSupportTicketAssignees(c,id,{q:"Trần"})).toEqual(assignees);
    expect(new URL(calls[0]!.url).pathname).toBe(`/api/v1/admin/support/tickets/${id}/assignees`);
    expect(new URL(calls[0]!.url).searchParams.get("q")).toBe("Trần");
    expect(await api.listSupportTransferQueues(c,id)).toEqual(queues);
    expect(new URL(calls[1]!.url).pathname).toBe(`/api/v1/admin/support/tickets/${id}/transfer-queues`);
  });
  it("reads the published AI source with no-store and surfaces HTTP 403/404",async()=>{
    const outputId = "00000000-0000-4000-8000-000000000099";
    const payload = {
      outputId,feature:"EXPLANATION",locale:"vi",schemaVersion:1,promptVersion:1,
      createdAt:"2026-12-09T01:00:00Z",publishedAt:"2026-12-09T01:00:05Z",
      content:{summary:"Explanation body"},
      question:{questionId:other,versionNo:3,questionCode:"HSA-Q104",stem:"u1=2, d=3",outcome:"WRONG",options:[]},
    };
    const {c,calls}=fixture(json(payload),json({code:"NOT_FOUND"},404),json({code:"FORBIDDEN"},403),json({feature:"EXPLANATION"}));
    expect(await api.getSupportDeskAiSource(c,id)).toEqual(payload);
    expect(new URL(calls[0]!.url).pathname).toBe(`/api/v1/admin/support/tickets/${id}/ai-source`);
    expect(calls[0]!.cache).toBe("no-store");
    await expect(api.getSupportDeskAiSource(c,id)).rejects.toMatchObject({status:404});
    await expect(api.getSupportDeskAiSource(c,id)).rejects.toMatchObject({status:403});
    await expect(api.getSupportDeskAiSource(c,id)).rejects.toThrow(TypeError);
  });

  it("preserves 403 error code to distinguish ORIGIN_INVALID from resource 403 while hiding detail", async () => {
    const { c } = fixture(
      json(
        { code: "ORIGIN_INVALID", message: "Secret origin mismatch", traceId: "tr-1", fieldErrors: [] },
        403,
      ),
      json(
        { code: "SUPPORT_TICKET_FORBIDDEN", message: "Secret queue scope", traceId: "tr-2", fieldErrors: [] },
        403,
      ),
      json(
        { code: "NOT_FOUND", message: "Hidden record", traceId: "tr-3", fieldErrors: [] },
        404,
      ),
    );

    let originErr: unknown;
    try {
      await api.getSupportDeskTicket(c, id);
    } catch (error) {
      originErr = error;
    }
    expect(originErr).toBeInstanceOf(api.DeskHttpError);
    expect(originErr).toMatchObject({
      status: 403,
      code: "ORIGIN_INVALID",
      message: "Support desk request failed (HTTP 403)",
    });
    expect("detail" in (originErr as object)).toBe(false);

    let resourceErr: unknown;
    try {
      await api.getSupportDeskTicket(c, id);
    } catch (error) {
      resourceErr = error;
    }
    expect(resourceErr).toBeInstanceOf(api.DeskHttpError);
    expect(resourceErr).toMatchObject({
      status: 403,
      code: "SUPPORT_TICKET_FORBIDDEN",
      message: "Support desk request failed (HTTP 403)",
    });
    expect((originErr as api.DeskHttpError).code).not.toBe((resourceErr as api.DeskHttpError).code);
    expect("detail" in (resourceErr as object)).toBe(false);

    await expect(api.getSupportDeskTicket(c, id)).rejects.toMatchObject({
      status: 404,
      code: "NOT_FOUND",
      message: "Support desk request failed (HTTP 404)",
    });
  });

  it("preserves bounded 4xx error codes and Thi360-Principal on getDeskSupportFile without leaking details or oversized payloads", async () => {
    const encoder = new TextEncoder();
    let oversizedCancelled = false;
    let oversizedPulledChunks = 0;
    const oversizedStream = new ReadableStream<Uint8Array>(
      {
        pull(controller) {
          oversizedPulledChunks += 1;
          if (oversizedPulledChunks > 20) {
            controller.close();
            return;
          }
          controller.enqueue(encoder.encode("x".repeat(4096)));
        },
        cancel() {
          oversizedCancelled = true;
        },
      },
      { highWaterMark: 0 },
    );

    const replies = [
      Response.json(
        { code: "ORIGIN_INVALID", message: "Secret origin", detail: "Hidden", fieldErrors: [], traceId: "tr-f1" },
        {
          status: 403,
          headers: {
            [api.PRINCIPAL_HEADER_NAME]: "p-a",
            Location: "https://internal.test/secret",
          },
        },
      ),
      Response.json(
        { code: "SUPPORT_FILE_FORBIDDEN", message: "Secret file", traceId: "tr-f2" },
        { status: 403, headers: { [api.PRINCIPAL_HEADER_NAME]: "p-a" } },
      ),
      Response.json(
        { code: "NOT_FOUND", message: "Missing file", traceId: "tr-f3" },
        { status: 404, headers: { [api.PRINCIPAL_HEADER_NAME]: "p-a" } },
      ),
      Response.json(
        { message: "No code field", detail: "Hidden" },
        { status: 403, headers: { [api.PRINCIPAL_HEADER_NAME]: "p-a" } },
      ),
      new Response("<html>Forbidden</html>", {
        status: 403,
        headers: { "content-type": "text/html", [api.PRINCIPAL_HEADER_NAME]: "p-a" },
      }),
      new Response(oversizedStream, {
        status: 403,
        headers: { "content-type": "application/json", [api.PRINCIPAL_HEADER_NAME]: "p-a" },
      }),
      Response.json(
        { code: "ORIGIN_INVALID", message: "Wrong principal", traceId: "tr-f4" },
        { status: 403, headers: { [api.PRINCIPAL_HEADER_NAME]: "p-b" } },
      ),
    ];

    const guard = api.createPrincipalGuard();
    const mismatch = vi.fn();
    guard.onMismatch(mismatch);
    guard.bind("p-a");
    const c = api.createApiClient("https://desk.test", {
      fetch: async () => {
        const next = replies.shift();
        if (!next) throw new Error("Unexpected request");
        return next;
      },
    });
    c.use(guard.middleware);

    let originErr: unknown;
    try {
      await api.getDeskSupportFile(c, id);
    } catch (error) {
      originErr = error;
    }
    expect(originErr).toBeInstanceOf(api.DeskHttpError);
    expect(originErr).toMatchObject({
      status: 403,
      code: "ORIGIN_INVALID",
      message: "Support desk request failed (HTTP 403)",
    });
    expect("detail" in (originErr as object)).toBe(false);
    expect("location" in (originErr as object)).toBe(false);
    expect(mismatch).not.toHaveBeenCalled();

    let resourceErr: unknown;
    try {
      await api.getDeskSupportFile(c, id);
    } catch (error) {
      resourceErr = error;
    }
    expect(resourceErr).toBeInstanceOf(api.DeskHttpError);
    expect(resourceErr).toMatchObject({
      status: 403,
      code: "SUPPORT_FILE_FORBIDDEN",
      message: "Support desk request failed (HTTP 403)",
    });
    expect((originErr as api.DeskHttpError).code).not.toBe((resourceErr as api.DeskHttpError).code);
    expect("detail" in (resourceErr as object)).toBe(false);

    await expect(api.getDeskSupportFile(c, id)).rejects.toMatchObject({
      status: 404,
      code: "NOT_FOUND",
      message: "Support desk request failed (HTTP 404)",
    });

    await expect(api.getDeskSupportFile(c, id)).rejects.toMatchObject({
      status: 403,
      code: undefined,
      message: "Support desk request failed (HTTP 403)",
    });

    await expect(api.getDeskSupportFile(c, id)).rejects.toMatchObject({
      status: 403,
      code: undefined,
      message: "Support desk request failed (HTTP 403)",
    });

    await expect(api.getDeskSupportFile(c, id)).rejects.toMatchObject({
      status: 403,
      code: undefined,
      message: "Support desk request failed (HTTP 403)",
    });
    expect(oversizedCancelled).toBe(true);
    expect(oversizedPulledChunks).toBeLessThanOrEqual(5);
    expect(mismatch).not.toHaveBeenCalled();

    await expect(api.getDeskSupportFile(c, id)).rejects.toMatchObject({
      name: "PrincipalMismatchError",
      reason: "mismatch",
    });
    expect(mismatch).toHaveBeenCalledTimes(1);
  });

  it("checks principal on 403 file headers immediately, preserves same-principal transport errors, and drops stale mid-body reads", async () => {
    const encoder = new TextEncoder();

    {
      let streamController!: ReadableStreamDefaultController<Uint8Array>;
      let cancelled = false;
      const src = new ReadableStream<Uint8Array>({
        start(controller) {
          streamController = controller;
        },
        cancel() {
          cancelled = true;
        },
      });
      const guard = api.createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const c = api.createApiClient("https://desk.test", {
        fetch: async () =>
          new Response(src, {
            status: 403,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-b",
              "content-type": "application/json",
            },
          }),
      });
      c.use(guard.middleware);

      const pending = api.getDeskSupportFile(c, id);
      await expect(pending).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "mismatch",
      });
      expect(mismatch).toHaveBeenCalledTimes(1);
      expect(cancelled).toBe(true);
      expect(src.locked).toBe(false);

      streamController.error(new TypeError("transport"));
      expect(mismatch).toHaveBeenCalledTimes(1);
    }

    {
      let streamController!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(controller) {
          streamController = controller;
        },
      });
      const guard = api.createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const c = api.createApiClient("https://desk.test", {
        fetch: async () =>
          new Response(src, {
            status: 403,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-a",
              "content-type": "application/json",
            },
          }),
      });
      c.use(guard.middleware);

      const pending = api.getDeskSupportFile(c, id);
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(src.locked).toBe(true);
      expect(mismatch).not.toHaveBeenCalled();

      const transportError = new TypeError("transport");
      streamController.error(transportError);
      await expect(pending).rejects.toBe(transportError);
      expect(mismatch).not.toHaveBeenCalled();
      expect(src.locked).toBe(false);
    }

    {
      let streamController!: ReadableStreamDefaultController<Uint8Array>;
      const src = new ReadableStream<Uint8Array>({
        start(controller) {
          streamController = controller;
        },
      });
      const guard = api.createPrincipalGuard();
      const mismatch = vi.fn();
      guard.onMismatch(mismatch);
      guard.bind("p-a");
      const c = api.createApiClient("https://desk.test", {
        fetch: async () =>
          new Response(src, {
            status: 403,
            headers: {
              [api.PRINCIPAL_HEADER_NAME]: "p-a",
              "content-type": "application/json",
            },
          }),
      });
      c.use(guard.middleware);

      const pending = api.getDeskSupportFile(c, id);
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(src.locked).toBe(true);

      guard.bind("p-b");
      guard.bind("p-a");
      streamController.enqueue(encoder.encode(JSON.stringify({ code: "ORIGIN_INVALID" })));
      streamController.close();

      await expect(pending).rejects.toMatchObject({
        name: "PrincipalMismatchError",
        reason: "stale-epoch",
      });
      expect(mismatch).not.toHaveBeenCalled();
      expect(src.locked).toBe(false);
    }

    {
      const exactBody = ('{"code":"ORIGIN_INVALID","detail":"hidden"}').padEnd(16384);
      let pulls = 0;
      let cancels = 0;
      const declaredOversized = new ReadableStream<Uint8Array>(
        {
          pull(controller) {
            pulls += 1;
            controller.enqueue(encoder.encode("x".repeat(16385)));
            controller.close();
          },
          cancel() {
            cancels += 1;
          },
        },
        { highWaterMark: 0 },
      );
      const responses = [
        new Response(exactBody, {
          status: 403,
          headers: {
            [api.PRINCIPAL_HEADER_NAME]: "p-a",
            "content-type": "application/json",
          },
        }),
        new Response(declaredOversized, {
          status: 403,
          headers: {
            [api.PRINCIPAL_HEADER_NAME]: "p-a",
            "content-type": "application/json",
            "content-length": "16385",
          },
        }),
      ];
      const guard = api.createPrincipalGuard();
      guard.bind("p-a");
      const c = api.createApiClient("https://desk.test", {
        fetch: async () => {
          const next = responses.shift();
          if (!next) throw new Error("Unexpected request");
          return next;
        },
      });
      c.use(guard.middleware);

      await expect(api.getDeskSupportFile(c, id)).rejects.toMatchObject({
        status: 403,
        code: "ORIGIN_INVALID",
      });
      await expect(api.getDeskSupportFile(c, id)).rejects.toMatchObject({
        status: 403,
        code: undefined,
      });
      expect(pulls).toBe(0);
      expect(cancels).toBe(1);
      expect(declaredOversized.locked).toBe(false);
    }
  });
});
