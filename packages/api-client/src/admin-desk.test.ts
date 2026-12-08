import { describe, expect, it } from "vitest";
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
});
