import {readFileSync} from 'node:fs';
export function check(ok,msg){if(!ok)throw Error("JOURNAL fixture: "+msg)}
export function uuid(v){check(typeof v==="string"&&/^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(v),"expected receipt/object UUID");return v}
function shape(o,keys){check(o && !Array.isArray(o) && typeof o==="object" && Object.keys(o).sort().join()===keys.slice().sort().join(),"wrong relay fields")}
const root="/api/v1/admin/audit-events";
const labels=JSON.parse(readFileSync(new URL('../../../../apps/web-admin/src/messages/vi.json',import.meta.url))).journal;
export const plans={
  correctionForward:["FORWARD","REFUND_CONFIRMED",["AUDIT_EVENT"]],
  correctionReverse:["REVERSE","REFUND_REVERSED",["AUDIT_EVENT"]],
  compensationForward:["FORWARD","ATTEMPT_COMPENSATED",["COMPENSATION","GRANT"]],
  compensationReverse:["REVERSE","ATTEMPT_FAULT_MARKED",["GRANT","COMPENSATION","ATTEMPT"]]
};
const terminals={NOT_APPLICABLE:["REVERSE","GRANT","ORDER"],NOT_YET:["FORWARD","PAYMENT","GRANT"],RESTRICTED:["FORWARD","GRANT","ATTEMPT"],MISSING_SOURCE:["REVERSE","ATTEMPT","GRANT"]};
const unique=(values,n)=>check(values.length===n&&new Set(values).size===n,"missing or duplicate coordinates");
const bounded=(v,n)=>{check(Array.isArray(v)&&v.length===n,"wrong number of fixture cases");return v};
function flatten(node,depth=0){check(depth<9,"overdeep chain");if(!node.branches)return [node,...(node.unavailable??[])];check(node.branches.length<=32,"oversize branches");return node.branches.flatMap(v=>flatten(v,depth+1))}
export async function read(api,path,params){
 const resp=await api.get(path+(params?"?"+params:""),{maxRedirects:0,timeout:10000});check(resp.status()===200,"reader status "+resp.status());
 const body=await resp.body();check(body.length<=512000,"oversize response");return JSON.parse(body.toString());
}
async function receipt(api,id){const r=await read(api,root+"/"+uuid(id));check(r.id===id,"receipt identity");return r}
export async function verifyCommon(api,limited,seed){
 const q=seed.question;uuid(q.id);uuid(q.before);uuid(q.after);check(q.before!==q.after,"question revision collision");
 const historical=await receipt(api,q.eventId);check(historical.targetId===q.id&&historical.action==="QUESTION.UPDATE","question receipt");
 const filter=new URLSearchParams({targetType:"QUESTION",targetId:q.id,actorId:uuid(historical.actorId),action:historical.action,from:historical.occurredAt,to:historical.occurredAt});
 const cut=await read(api,root,filter);
 check(cut.totalItems===1&&cut.items[0].id===q.eventId&&cut.items[0].before?.versionId===q.before&&cut.items[0].after?.versionId===q.after,"historical edit cut");
 bounded(seed.payments,2);unique(seed.payments.map(v=>uuid(v.eventId)),2);unique(seed.payments.map(v=>uuid(v.paymentId)),2);unique(seed.payments.map(v=>v.code),2);
 for(const [index,p] of seed.payments.entries()){
   check(/^TT-[0-9A-F]{16}$/.test(p.code),"payment lookup code");const query=new URLSearchParams({targetType:"PAYMENT",targetId:p.code});
   if(index===0){check((await read(api,root,query)).totalItems===0,"archived receipt in hot store");check(Date.parse(p.from)<=Date.parse(p.to),"invalid archive interval");query.set("from",p.from);query.set("to",p.to)}
   const rows=await read(api,root,query), detail=await receipt(api,p.eventId);
   check(rows.totalItems===1&&rows.items.length===1&&rows.items[0].id===p.eventId&&detail.targetId===p.paymentId&&detail.action==="PAYMENT_CONFIRMED","payment cut");
 }
 const rev=await receipt(limited,q.eventId);check(typeof rev.traceId==="string"&&rev.traceId.length>0&&rev.traceId.length<=128,"revocation traceId");return rev.traceId;
}
export async function verifyTrace(admin,restricted,relay){
 shape(relay,["version","chain","terminal"]);check(relay?.version===1,"unsupported relay version");bounded(relay.chain,4);bounded(relay.terminal,4);
 unique(relay.chain.map(v=>v.case),4);unique(relay.terminal.map(v=>v.state),4);
 const verified=await verifyPaths(admin,relay.chain);
 const result=await verifyTerminals(admin,restricted,relay.terminal);
 return {chain:verified,terminal:result};
}
export async function verifyPaths(admin,rows){
 bounded(rows,4);unique(rows.map(v=>v.case),4);
 const verified=[];
 for(const r of rows){
   shape(r,["case","eventId","targets"]);check(Object.hasOwn(plans,r.case),"unexpected path");const [direction,action,kinds]=plans[r.case];
   const origin=await receipt(admin,r.eventId);check(origin.action===action,"wrong producer action");bounded(r.targets,kinds.length);
   const via=[],steps=[];let previous=r.eventId;
   for(const [i,kind] of kinds.entries()){
     const target=uuid(r.targets[i]);const query=new URLSearchParams({direction});for(const v of via)query.append("via",v);
     const raw=await read(admin,root+"/"+r.eventId+"/chain",query);
     query.set("requestedKind",kind);const exact=await read(admin,root+"/"+r.eventId+"/chain",query);
     const matches=exact.edges?.filter(e=>e.to?.kind===kind&&e.to.id===target)??[];check(matches.length===1,"expected single readable edge");
     const e=matches[0];uuid(e.evidenceId);check(e.from?.id===(i?previous:kind==="AUDIT_EVENT"?r.eventId:origin.targetId),"wrong edge origin");
     check(flatten(raw).some(b=>b.edges?.some(v=>v.evidenceId===e.evidenceId&&v.to?.id===target&&v.relation===e.relation)),"branch not available to browser");
     if(kind==="AUDIT_EVENT")check(e.relation===(direction==="FORWARD"?"CORRECTED_BY":"CORRECTS"),"wrong correction relation");
      // A historical edge must match its own receipt, including when traversed backwards.
      // IDs for structural hops identify a binding and do not establish a time.
      const timed=kind==="AUDIT_EVENT" || kind==="COMPENSATION";
      if(timed){
        const evidence=await receipt(admin,e.evidenceId);
        check(typeof e.evidenceOccurredAt==="string" && e.evidenceOccurredAt===evidence.occurredAt,"edge receipt time");
      }else check(e.evidenceOccurredAt===undefined,"unexpected time on structural hop");
      via.push([kind,e.evidenceId,target].join(":"));steps.push({target,relation:e.relation,evidenceOccurredAt:e.evidenceOccurredAt});previous=target;
   }
   verified.push({case:r.case,eventId:r.eventId,direction,steps,...steps.at(-1)});
 }
 const cf=verified.find(v=>v.case==="correctionForward"),cr=verified.find(v=>v.case==="correctionReverse");
 check(cf.target===cr.eventId&&cr.target===cf.eventId,"receipt pair differs");
 const af=verified.find(v=>v.case==="compensationForward"),ar=verified.find(v=>v.case==="compensationReverse");
 check(af.steps[0].target===ar.steps[1].target&&af.steps[1].target===ar.steps[0].target,"compensation path differs");
 return verified;
}
export async function verifyTerminals(admin,restricted,rows){
 bounded(rows,4);unique(rows.map(v=>v.state),4);
 const result=[];
 for(const row of rows){
   shape(row,["eventId","state","concealed",...(row.state==="RESTRICTED"?[]:["negativeControlReceipt"])]);check(Object.hasOwn(terminals,row.state),"unknown terminal");const [direction,type,requestedKind]=terminals[row.state];
   const api=row.state==="RESTRICTED"?restricted:admin;const event=await receipt(api,row.eventId);check(event.targetType===type,"wrong terminal origin");
   const query=new URLSearchParams({direction,requestedKind});const cut=await read(api,root+"/"+row.eventId+"/chain",query);
   check(Object.keys(cut).length===1&&cut.state===row.state,"terminal is not the exact neutral cut");
   const whole=await read(api,root+"/"+row.eventId+"/chain",new URLSearchParams({direction}));check(flatten(whole).some(v=>v.state===row.state),"terminal not visible at browser root");
   const concealed=uuid(row.concealed);check(!JSON.stringify(whole).includes(concealed),"identifier under neutral cut");
   if(row.state==="RESTRICTED"){
     const full=await read(admin,root+"/"+row.eventId+"/chain",query);
     check(full.targets?.some(v=>v.kind===requestedKind&&v.id===concealed),"restricted negative control lacks its positive pair");
   }
   if(row.state!=="RESTRICTED"){const witness=await receipt(admin,row.negativeControlReceipt);check(witness.id===concealed||witness.targetId===concealed,"absent identifier has no reader-visible control");}
   result.push({eventId:row.eventId,direction,label:labels[row.state],state:row.state,concealed});
 }
 return result;
}
