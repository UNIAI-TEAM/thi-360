import {afterEach, expect, it, vi} from "vitest";
import {act, fireEvent, screen, waitFor, within} from "@testing-library/react";
import * as api from "@thi360/api-client";
import {renderWithProviders} from "@/test/render";
import {Queue} from "./queue";

const nav = vi.hoisted(() => ({search: "",replace:vi.fn()}));
vi.mock("next/navigation", () => ({useSearchParams: () => new URLSearchParams(nav.search),useRouter:()=>({replace:nav.replace})}));
vi.mock("@/features/session/session-provider", () => ({
  useSession: () => ({status: "ready", session: {realm: "APP", id: "agent", permissions: ["SUPPORT.VIEW"]}}),
}));
afterEach(() => { vi.restoreAllMocks(); history.replaceState(null, "", "/"); });

it("switches status from a paged filtered queue without carrying its old cursor",async()=>{
  nav.search="category=ORDER&state=NEW&cursor=old-page";
  vi.spyOn(api,"searchSupportQueue").mockResolvedValue({items:[],total:0});
  renderWithProviders(<Queue/>);
  expect(await screen.findByRole("radio",{name:"Mới"})).toBeChecked();
  fireEvent.click(screen.getByRole("radio",{name:"Đang xử lý"}));
  expect(nav.replace).toHaveBeenCalledWith("/support?category=ORDER&state=IN_PROGRESS",{scroll:false});
});

it("applies the filter form on the client without a full page load and without empty fields",async()=>{
  nav.search="state=NEW&cursor=old-page";
  nav.replace.mockClear();
  vi.spyOn(api,"searchSupportQueue").mockResolvedValue({items:[],total:0});
  renderWithProviders(<Queue/>);
  fireEvent.change(await screen.findByLabelText("Mã phiếu"),{target:{value:" T-42 "}});
  fireEvent.click(screen.getByRole("button",{name:"Áp dụng"}));
  expect(nav.replace).toHaveBeenCalledWith("/support?code=T-42&state=NEW&assigneeRealm=APP",{scroll:false});
});

it.each([320,1100])("shows who owns and handles each ticket at a container width of %i", async width => {
  nav.search="";
  vi.spyOn(HTMLElement.prototype,"getBoundingClientRect").mockReturnValue(new DOMRect(0,0,width,100));
  const id=crypto.randomUUID(), student=crypto.randomUUID(), staff=crypto.randomUUID(), nextId=crypto.randomUUID();
  vi.spyOn(api,"searchSupportQueue").mockResolvedValue({total:2,items:[
    {ticketId:id,accountId:student,state:"IN_PROGRESS",category:"OTHER",assignee:{realm:"MASTER",id:staff},receivedAt:"2026-12-01T11:00:00Z"},
    {ticketId:nextId,accountId:student,state:"NEW",category:"OTHER"},
  ]});
  renderWithProviders(<Queue/>);
  const link=await screen.findByRole("link",{name:id});
  const area=screen.getByRole(width===320?"list":"table",{name:"Hàng chờ hỗ trợ"});
  expect(area).toContainElement(link);
  const row=link.closest(width===320?"li":"tr")!;
  expect(row).toHaveTextContent(student);
  expect(row).toHaveTextContent(staff);
  expect(row).toHaveTextContent("Nền tảng");
  const other=within(area).getByRole("link",{name:nextId}).closest(width===320?"li":"tr")!;
  expect(other).toHaveTextContent("Chưa giao");
  expect(other).not.toHaveTextContent(staff);
  if(width>640)expect(within(area).getByRole("columnheader",{name:"Mã người phụ trách"})).toBeVisible();
});

it.each([
  ["state=NEW&cursor=page2", "Mới cập nhật trước"],
  ["state=NEW&oldestFirst=1&cursor=page2", "Tiếp nhận cũ nhất trước"],
])("clears the whole queue URL and preserves the current row on return: %s", async (search, order) => {
  nav.search = search;
  const id = "c480a389-e0b7-4dbe-9fdd-2c21b8892e15";
  history.replaceState(null, "", "/support?" + search + "#ticket-" + id);
  const read=vi.spyOn(api, "searchSupportQueue").mockResolvedValue({items: [{ticketId: id}], total: 1});
  const {client}=renderWithProviders(<Queue/>);
  const row = await screen.findByRole("link", {name: id});
  expect(row).toHaveFocus();
  expect(row).toHaveAttribute("href", "/support/" + id + "?" + search);
  expect(screen.getByRole("status")).toHaveTextContent(order);
  expect(screen.getByRole("link", {name: "Xóa lọc"})).toHaveAttribute("href", "/support");
  const filter=screen.getByRole("textbox",{name:"Mã phiếu"});
  filter.focus();
  read.mockResolvedValue({items:[{ticketId:id,state:"IN_PROGRESS"}],total:1});
  await act(async()=>{await client.invalidateQueries({queryKey:["desk-queue"]});});
  expect(filter).toHaveFocus();
});

it("keeps the listed tickets when one background read fails and drops them on lost access",async()=>{
  nav.search="";
  const id=crypto.randomUUID();
  const read=vi.spyOn(api,"searchSupportQueue").mockResolvedValue({items:[{ticketId:id}],total:1});
  const {client}=renderWithProviders(<Queue/>);
  await screen.findByRole("link",{name:id});
  read.mockRejectedValue(new api.DeskHttpError(500));
  await act(async()=>{await client.refetchQueries({queryKey:["desk-queue"]});});
  expect(await screen.findByRole("alert")).toHaveTextContent("Không tải được dữ liệu.");
  expect(screen.getByRole("link",{name:id})).toBeVisible();
  read.mockRejectedValue(new api.DeskHttpError(403));
  await act(async()=>{await client.refetchQueries({queryKey:["desk-queue"]});});
  await waitFor(()=>expect(screen.queryByRole("link",{name:id})).toBeNull());
});

it.each([
  ["", "Phiếu mới sẽ xuất hiện tại đây khi có yêu cầu hỗ trợ."],
  ["state=NEW", "Thử đổi trạng thái hoặc xóa bộ lọc để tìm lại."],
])("explains the empty queue for query %s", async (search, message) => {
  nav.search = search;
  vi.spyOn(api, "searchSupportQueue").mockResolvedValue({items: [], total: 0});
  renderWithProviders(<Queue/>);
  const results = await screen.findByRole("region", {name: "Danh sách phiếu"});
  expect(within(results).getByText(message)).toBeVisible();
});
