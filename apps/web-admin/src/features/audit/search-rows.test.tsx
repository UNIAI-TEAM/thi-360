import { afterEach, expect, it, vi } from "vitest";
import { act, screen, within } from "@testing-library/react";
import type { ReactNode } from "react";
import * as api from "@thi360/api-client";
import { renderWithProviders } from "@/test/render";
import { Search } from "./search";

vi.mock("./shared", async (original) => ({
  ...await original<typeof import("./shared")>(),
  Gate:({children}:{children:(scope:string)=>ReactNode})=>children("reader"),
}));
afterEach(()=>{vi.restoreAllMocks();history.replaceState(null,"","/");});
it.each([320,1280])("keeps each direct event with its own target, outcome and return link at %i",async width=>{
  vi.spyOn(HTMLElement.prototype,"getBoundingClientRect").mockReturnValue(new DOMRect(0,0,width,600));
  const items=["first-event","second-event"].map((id,i)=>({
    id,action:"REVIEWED",module:"GRADING",actorRoles:[],actorType:"SYSTEM" as const,targetId:"result-"+i,
    targetType:"RESULT",occurredAt:"2026-12-04T04:05:00Z",outcome:i===0?"SUCCESS" as const:"FAILURE" as const,
  }));
  const response={items,totalItems:2,totalPages:1,page:0,size:20};
  const read=vi.spyOn(api,"listAuditEvents").mockResolvedValue(response);
  history.replaceState({journalRow:{scope:"reader",id:"event-second-event"}},"","/audit?action=REVIEWED");
  const {client}=renderWithProviders(<Search search="action=REVIEWED"/>);
  const results=await screen.findByRole(width===320?"list":"table",{name:"Nhật ký"});
  const links=within(results).getAllByRole("link",{name:"REVIEWED"});expect(links).toHaveLength(2);
  for(const [i,link] of links.entries()){
    const row=link.closest(width===320?"li":"tr")!;
    expect(row).toHaveTextContent(items[i]!.targetId);
    expect(row).not.toHaveTextContent(items[1-i]!.targetId);
    expect(row).toHaveTextContent(i===0?"Thành công":"Thất bại");
    expect(row.querySelector("time")).toHaveAttribute("datetime",items[i]!.occurredAt);
    const url=new URL(link.getAttribute("href")!,location.origin);
    expect(url.pathname).toBe("/audit/events/"+items[i]!.id);
    expect(url.searchParams.get("action")).toBe("REVIEWED");
  }
  expect(links[1]).toHaveFocus();
  const filter=screen.getByRole("textbox",{name:"Mã đối tượng"});filter.focus();
  read.mockResolvedValue({...response,items:[items[1]!]});
  await act(async()=>{await client.invalidateQueries({queryKey:["journal","reader","list"]});});
  expect(filter).toHaveFocus();
});
