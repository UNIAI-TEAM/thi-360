import type { operations } from "@thi360/api-client";

type Filter = NonNullable<operations["searchSupportQueue"]["parameters"]["query"]>;
export const states = ["NEW", "IN_PROGRESS", "RESOLVED"] as const;
export const categories = ["ORDER", "ATTEMPT", "RESULT", "AI", "QUESTION", "OTHER"] as const;
const filterKeys = [
  "q",
  "code",
  "accountId",
  "category",
  "state",
  "from",
  "until",
  "assigneeId",
  "assigneeRealm",
  "unassigned",
  "oldestFirst",
  "cursor",
] as const;

export function cleanFilter(params: URLSearchParams) {
  const out = new URLSearchParams();
  for (const key of filterKeys) {
    const value = params.get(key)?.trim();
    if (value) out.set(key, value);
  }
  return out;
}

/** A YYYY-MM-DD business day in Vietnam time as an ISO instant: its start, or the next day's start when `end`. */
export function vietnamDay(value: string, end: boolean) {
  if(!/^\d{4}-\d{2}-\d{2}$/.test(value)) return null;
  const ms=Date.parse(value+"T00:00:00+07:00");
  // Date.parse dồn ngày không có thật (31/02 → 02/03); so lại để từ chối.
  if(!Number.isFinite(ms) || vietnamDate(new Date(ms).toISOString())!==value) return null;
  return new Date(ms+(end?86400000:0)).toISOString();
}

/** Ngày (YYYY-MM-DD) theo giờ Việt Nam của một mốc ISO; giữ nguyên nếu đã là ngày. */
export function vietnamDate(value: string) {
  if(/^\d{4}-\d{2}-\d{2}$/.test(value)) return value;
  const ms=Date.parse(value);
  return Number.isFinite(ms) ? new Date(ms+7*3600000).toISOString().slice(0,10) : "";
}

export function queueQuery(params: URLSearchParams): Filter {
  const q: Filter = { filterVersion: 1, size: 20 };
  const selected = cleanFilter(params);
  for (const key of ["q", "code", "accountId", "assigneeId", "cursor"] as const) {
    const value = selected.get(key);
    if (value) q[key] = value;
  }
  if (q.assigneeId) q.assigneeRealm=selected.get("assigneeRealm")==="MASTER"?"MASTER":"APP";
  const state=states.find(v=>v===selected.get("state")), category=categories.find(v=>v===selected.get("category"));
  if(state) q.state=state;
  if(category) q.category=category;
  for (const key of ["from","until"] as const) {
    const value=selected.get(key);
    if(value) {
      const instant=vietnamDay(value,key==="until");
      if(!instant) throw new Error("Invalid date");
      q[key]=instant;
    }
  }
  if(selected.get("unassigned")==="1") q.unassigned=true;
  if(selected.get("oldestFirst")==="1") q.oldestFirst=true;
  return q;
}
export function listHref(search: string,row?:string) {
  const p=cleanFilter(new URLSearchParams(search)).toString();
  return "/support"+(p?"?"+p:"")+(row?"#ticket-"+encodeURIComponent(row):"");
}

// Only a ticket and its queue filters can accompany a business page back from the journal.
export function ticketContext(search: Pick<URLSearchParams, "get"> | null) {
  const id = search?.get("supportTicket");
  if (!id || !/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id)) return "";
  const params = new URLSearchParams({supportTicket:id});
  const queue = cleanFilter(new URLSearchParams(search?.get("queue") ?? "")).toString();
  if (queue) params.set("queue",queue);
  return "?" + params.toString();
}
