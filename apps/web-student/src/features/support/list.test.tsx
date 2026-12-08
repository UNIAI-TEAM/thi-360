import { fireEvent, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { SupportList } from "./list";
import { supportApi } from "./submission";

vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(location.search),
  useRouter: () => ({ replace: (url: string) => history.replaceState(null, "", url) }),
}));
afterEach(() => { history.replaceState(null, "", "/"); vi.unstubAllGlobals(); });

it("names each ticket link with the visible subject and its code, with a code-only fallback", async () => {
  const id=crypto.randomUUID(), old=crypto.randomUUID(), title="Cần kiểm tra <đơn> đã trả tiền";
  const meta={category:"ORDER",state:"NEW",receivedAt:"2026-12-01T02:00:00Z"};
  vi.stubGlobal("fetch", async () => Response.json({items:[{...meta,ticketId:id,shortTitle:title},{...meta,ticketId:old}],nextCursor:null}));
  renderWithProviders(<SupportList owner="learner" api={supportApi(null)} intake={true}/>);
  const link=await screen.findByRole("link",{name:title+" · "+id});
  expect(link.getAttribute("href")).toContain("/account/support/"+id+"?");
  expect(screen.getByRole("link",{name:old})).toBeVisible();
});

it("starts a separate filtered timeline, pages that state, and clears a confirmed empty result", async () => {
  const [recent, older, oldest] = Array.from({length: 3}, () => crypto.randomUUID());
  const calls: string[][] = [];
  const row = (ticketId: string, state: string) => ({ticketId, category:"OTHER", state,
    receivedAt:"2026-12-01T02:00:00Z", relatedTicketId:null, source:null});
  vi.stubGlobal("fetch", async (req: Request) => {
    const url = new URL(req.url);
    expect(url.pathname).toBe("/api/v1/me/support/tickets");
    const state = url.searchParams.get("state") ?? "", cursor = url.searchParams.get("cursor") ?? "";
    calls.push([state, cursor]);
    if (!state) return Response.json({items:[row(recent!, "NEW")], nextCursor:"all-next"});
    if (state === "IN_PROGRESS") return Response.json({items:[], nextCursor:null});
    return Response.json({items:[row(cursor ? oldest! : older!, "RESOLVED")], nextCursor:cursor ? null : "resolved-next"});
  });
  const api = supportApi(null);
  history.replaceState(null, "", "/account/support");
  const list = <SupportList owner="learner" api={api} intake={true}/>;
  const page = renderWithProviders(list);
  await screen.findByRole("link", {name: recent});
  async function filter(value: string) {
    fireEvent.click(screen.getByRole("button",{name:value==="RESOLVED"?"Đã xử lý":"Đang xử lý"}));
    page.rerender(<SupportList owner="learner" api={api} intake={true}/>);
  }
  await filter("RESOLVED");
  await screen.findByRole("link", {name: older});
  expect(screen.queryByRole("link", {name: recent})).toBeNull();
  fireEvent.click(screen.getByRole("button", {name: /thêm/i}));
  await screen.findByRole("link", {name: oldest});
  await filter("IN_PROGRESS");
  expect(await screen.findByText("Không có yêu cầu nào ở trạng thái này.")).toBeVisible();
  expect(screen.getByRole("link", {name:"Xóa bộ lọc"})).toHaveAttribute("href","/account/support");
  expect(screen.queryByRole("link", {name: older})).toBeNull();
  expect(calls).toEqual([["",""],["RESOLVED",""],["RESOLVED","resolved-next"],["IN_PROGRESS",""]]);
});
