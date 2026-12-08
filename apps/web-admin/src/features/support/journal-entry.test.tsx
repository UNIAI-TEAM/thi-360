import {expect,it,vi} from "vitest";
import {render,screen} from "@testing-library/react";
import {SourceJournalEntry} from "./journal-entry";
const rights=vi.hoisted(()=>new Set(["AUDIT.VIEW","ORDER.VIEW","ATTEMPT.VIEW"]));
const current=vi.hoisted(()=>({search:""}));
vi.mock("next/navigation",()=>({useSearchParams:()=>new URLSearchParams(current.search)}));
vi.mock("@/features/session/session-provider",()=>({usePermissions:()=>({can:(p:string)=>rights.has(p)})}));
vi.mock("next-intl",()=>({useTranslations:()=>()=>"Journal"}));
it("preserves the exact permitted source, and drops the anchor on loss of either permission",()=>{
 const {rerender}=render(<SourceJournalEntry source={{kind:"order",code:"DH-42"}}/>);
 const link=()=>new URL(screen.getByRole("link").getAttribute("href")!,location.origin);
 expect(link().searchParams.get("orderCode")).toBe("DH-42");expect(link().searchParams.get("returnTo")).toBe("/orders/DH-42");
 rerender(<SourceJournalEntry source={{kind:"attempt",id:"attempt-71"}}/>);
 expect(link().searchParams.get("targetType")).toBe("ATTEMPT");expect(link().searchParams.get("targetId")).toBe("attempt-71");expect(link().searchParams.get("returnTo")).toBe("/attempts/attempt-71");
 rights.delete("AUDIT.VIEW");rerender(<SourceJournalEntry source={{kind:"attempt",id:"attempt-71"}}/>);expect(screen.queryByRole("link")).toBeNull();
 rights.add("AUDIT.VIEW");rights.delete("ORDER.VIEW");rerender(<SourceJournalEntry source={{kind:"order",code:"DH-42"}}/>);expect(screen.queryByRole("link")).toBeNull();
 rights.add("ORDER.VIEW");
});

it("retains the ticket and queue filters on both business pages only for a support reader",()=>{
 const ticket="a2345678-1234-4567-8901-112233445566";
 const context=new URLSearchParams({supportTicket:ticket,queue:"code="+ticket});
 current.search=context.toString()+"&extra=ignored";
 rights.add("SUPPORT.VIEW");
 try {
  const {rerender}=render(<SourceJournalEntry source={{kind:"order",code:"DH-42"}}/>);
  const back=()=>new URL(screen.getByRole("link").getAttribute("href")!,location.origin).searchParams.get("returnTo");
  expect(back()).toBe("/orders/DH-42?"+context);
  rerender(<SourceJournalEntry source={{kind:"attempt",id:"attempt-71"}}/>);
  expect(back()).toBe("/attempts/attempt-71?"+context);
  rights.delete("SUPPORT.VIEW");
  rerender(<SourceJournalEntry source={{kind:"attempt",id:"attempt-71"}}/>);
  expect(back()).toBe("/attempts/attempt-71");
 } finally {current.search="";rights.delete("SUPPORT.VIEW");}
});
