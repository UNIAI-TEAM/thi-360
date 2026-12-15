import {afterEach,expect,it,vi} from "vitest";
import {fireEvent,screen,within,waitFor,act} from "@testing-library/react";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { clearReturnSource, useReturnPath } from "@/features/audit/return-link";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { renderWithProviders } from "@/test/render";
import { Detail } from "./detail";
import { listHref, queueQuery } from "./filters";
import { ProfileSupportEntry } from "./profile-entry";
import { TicketReturn } from "./ticket-return";

const user={id:"staff",realm:"APP",username:"desk-staff",homeUrl:"/",permissions:["SUPPORT.VIEW","SUPPORT.MODIFY","AUDIT.VIEW"]};
const mockSearch = { current: "" };
vi.mock("@/features/session/session-provider",()=>({useSession:()=>({status:"ready",session:user})}));
vi.mock("next/navigation",()=>({useSearchParams:()=>new URLSearchParams(mockSearch.current)}));
const id="8e012faf-b142-4eeb-bc41-d3a440da894d";
afterEach(()=>{
 vi.restoreAllMocks();
 clearReturnSource();
 history.replaceState(null,"","/");
 sessionStorage.clear();
 mockSearch.current = "";
 user.permissions = ["SUPPORT.VIEW","SUPPORT.MODIFY","AUDIT.VIEW"];
});
function fixture(){
 const row={version:4,queueId:"team",ownerId:"student",ticket:{ticketId:id,state:"IN_PROGRESS" as const,category:"OTHER" as const,receivedAt:"2026-12-01T00:12:00Z"}};
 const ticket=vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue(row);
 vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[{kind:"INITIAL",messageId:"m",text:"Original visible message"}],internalNotes:[],nextCursor:undefined});
 vi.spyOn(api,"getSupportTicketHistory").mockResolvedValue({items:[]});
 return {row,ticket,...renderWithProviders(<Detail id={id}/>)};
}
it("does not copy a public draft into an internal note; sends only the confirmed note",async()=>{
 const send=vi.spyOn(api,"addInternalSupportNote").mockImplementation(async(_c,tid,d)=>({ticketId:tid,messageKey:d.messageKey,result:"RECORDED",messageId:"recorded",fileIds:[]}));
 const reply=vi.spyOn(api,"replyToSupportTicket");
 fixture();
 const publicBox = await screen.findByLabelText("Phản hồi công khai");
 fireEvent.change(publicBox,{target:{value:"public draft"}});
 const noteBox = screen.getByLabelText("Viết ghi chú nội bộ");
 expect(noteBox).toHaveValue("");
 fireEvent.change(noteBox,{target:{value:"staff only"}});
 fireEvent.click(screen.getByRole("button",{name:"Lưu ghi chú"}));
 await waitFor(()=>expect(send).toHaveBeenCalledTimes(1));expect(send.mock.calls[0]?.[2]).toMatchObject({internalText:"staff only",expectedVersion:4});
 expect(reply).not.toHaveBeenCalled();
 expect(screen.getByLabelText("Phản hồi công khai")).toHaveValue("public draft");
});
it("removes messages, draft and journal destination when a refetch loses the ticket",async()=>{
 const {client,ticket}=fixture();
 fireEvent.change(await screen.findByLabelText("Phản hồi công khai"),{target:{value:"sensitive draft"}});
 ticket.mockRejectedValue(new api.DeskHttpError(403));
 await act(async()=>{await client.invalidateQueries({queryKey:["desk-ticket"]});});
 expect(await screen.findByRole("heading",{name:"Bạn không có quyền vào trang này"})).toBeVisible();
 expect(screen.queryByText("Original visible message")).toBeNull();expect(screen.queryByDisplayValue("sensitive draft")).toBeNull();
 expect(screen.queryByRole("link",{name:"Tra nhật ký của phiếu"})).toBeNull();
});
it("shows the existing not-found page when a ticket is outside the staff queue (404)",async()=>{
 vi.spyOn(api,"getSupportDeskTicket").mockRejectedValue(new api.DeskHttpError(404));
 renderWithProviders(<Detail id={id}/>);
 expect(await screen.findByRole("heading",{name:"Không tìm thấy trang"})).toBeVisible();
 expect(screen.getByRole("link",{name:"Về hàng chờ"})).toHaveAttribute("href","/support#ticket-"+id);
 expect(screen.queryByText("Trao đổi với học viên")).toBeNull();
});
it("shows the existing forbidden page when the API rejects with 403",async()=>{
 vi.spyOn(api,"getSupportDeskTicket").mockRejectedValue(new api.DeskHttpError(403));
 renderWithProviders(<Detail id={id}/>);
 expect(await screen.findByRole("heading",{name:"Bạn không có quyền vào trang này"})).toBeVisible();
 expect(screen.queryByText("Trao đổi với học viên")).toBeNull();
});
it("does not submit stale versions while an agent is reviewing a closure",async()=>{
 const close=vi.spyOn(api,"closeSupportTicket");
 const {client,row,ticket}=fixture();
 fireEvent.click(await screen.findByRole("button",{name:"Đóng phiếu"}));
 const modal=within(screen.getByRole("dialog"));
 expect(modal.getByRole("button",{name:"Xác nhận"})).toBeDisabled();
 fireEvent.change(modal.getByLabelText("Phản hồi công khai"),{target:{value:"public"}});
 fireEvent.change(modal.getByLabelText("Kết luận"),{target:{value:"resolved"}});
 expect(modal.getByRole("button",{name:"Xác nhận"})).toBeEnabled();
 ticket.mockResolvedValue({...row,version:5});
 await act(async()=>{await client.invalidateQueries({queryKey:["desk-ticket"]});});
 await waitFor(()=>expect(modal.getByRole("button",{name:"Xác nhận"})).toBeDisabled());
 fireEvent.click(modal.getByRole("button",{name:"Xác nhận"}));expect(close).not.toHaveBeenCalled();
});
it("restores queue context without adding unrecognized fields to a return link",()=>{
 const p=new URLSearchParams("from=2027-01-08&until=2027-01-08&unassigned=1&cursor=page2&draft=private");
 expect(queueQuery(p)).toMatchObject({from:"2027-01-07T17:00:00.000Z",until:"2027-01-08T17:00:00.000Z",unassigned:true});
 expect(listHref(p.toString(),id)).toBe("/support?from=2027-01-08&until=2027-01-08&unassigned=1&cursor=page2#ticket-"+id);
});
it("records the ticket return source when clicking Tra nhật ký của phiếu via Link",async()=>{
 const ref=vi.spyOn(document,"referrer","get").mockReturnValue("");
 function Probe({path}:{path:string}){
  const verified=useReturnPath(path,"staff-scope");
  return verified?<a href={verified}>Quay lại</a>:null;
 }
 try {
  const view=fixture();
  const auditLink=await screen.findByRole("link",{name:"Tra nhật ký của phiếu"});
  const returnTo=new URL(auditLink.getAttribute("href")!,location.origin).searchParams.get("returnTo")!;
  expect(returnTo).toBe("/support/"+id);
  fireEvent.click(auditLink);
  view.unmount();
  renderWithProviders(<Probe path={returnTo}/>);
  expect(screen.getByRole("link",{name:"Quay lại"})).toHaveAttribute("href","/support/"+id);
 } finally {ref.mockRestore();}
});
it("renders learner, staff, and conclusion messages in the shared chat thread and submits with Ctrl+Enter",async()=>{
 const reply=vi.spyOn(api,"replyToSupportTicket").mockImplementation(async(_c,tid,d)=>({ticketId:tid,messageKey:d.messageKey,result:"RECORDED",messageId:"r1",fileIds:[]}));
 const row={version:4,queueId:"team",ownerId:"student",ownerName:"Nguyễn Văn An",ticket:{ticketId:id,code:"HT261210CHAT01",state:"IN_PROGRESS" as const,category:"ORDER" as const,receivedAt:"2026-12-10T02:00:00Z"}};
 vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue(row);
 vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({
  publicMessages:[
   {kind:"CONCLUSION",messageId:"m3",receivedAt:"2026-12-10T02:10:00Z",text:"Đã mở bài thi cho học viên."},
   {kind:"REPLY",messageId:"m2",receivedAt:"2026-12-10T02:05:00Z",text:"Đang kiểm tra đơn hàng."},
   {kind:"INITIAL",messageId:"m1",receivedAt:"2026-12-10T02:00:00Z",text:"Em chưa thấy bài thi."},
  ],
  internalNotes:[],
  nextCursor:undefined,
 });
 vi.spyOn(api,"getSupportTicketHistory").mockResolvedValue({items:[]});
 const {container}=renderWithProviders(<Detail id={id}/>);
 const log=await screen.findByRole("log",{name:"Trao đổi với học viên"});
 expect(log).toHaveAttribute("aria-live","polite");
 const other=container.querySelector('[data-side="other"]');
 const self=container.querySelector('[data-side="self"][data-tone="default"]');
 const conclusion=container.querySelector('[data-tone="conclusion"]');
 expect(other).toHaveTextContent("Nguyễn Văn An");
 expect(other).toHaveTextContent("Em chưa thấy bài thi.");
 expect(self).toHaveTextContent("Nhân viên hỗ trợ");
 expect(self).toHaveTextContent("Đang kiểm tra đơn hàng.");
 expect(conclusion).toHaveTextContent("Kết luận");
 expect(conclusion).toHaveTextContent("Đã mở bài thi cho học viên.");

 const box=screen.getByLabelText("Phản hồi công khai");
 fireEvent.change(box,{target:{value:"Gửi nhanh bằng phím tắt"}});
 fireEvent.keyDown(box,{key:"Enter",ctrlKey:true});
 await waitFor(()=>expect(reply).toHaveBeenCalledTimes(1));
 expect(reply.mock.calls[0]?.[2]).toMatchObject({publicText:"Gửi nhanh bằng phím tắt",expectedVersion:4});
});
it("opens the attachment preview lightbox in admin chat using the shared authenticated Blob loader",async()=>{
 const createUrl=vi.spyOn(URL,"createObjectURL").mockReturnValue("blob:admin-pdf");
 const revokeUrl=vi.spyOn(URL,"revokeObjectURL").mockImplementation(()=>{});
 const getFile=vi.spyOn(api,"getDeskSupportFile").mockResolvedValue(new Blob(["%PDF"],{type:"application/pdf"}));
 const row={version:4,queueId:"team",ownerId:"student",ownerName:"Nguyễn Văn An",ticket:{ticketId:id,code:"HT261210FILE01",state:"IN_PROGRESS" as const,category:"ORDER" as const,receivedAt:"2026-12-10T02:00:00Z"}};
 vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue(row);
 vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({
  publicMessages:[
   {kind:"INITIAL",messageId:"m1",receivedAt:"2026-12-10T02:00:00Z",text:"Đính kèm biên lai.",files:[{id:"f-pdf-1",name:"bien-lai.pdf"}]},
  ],
  internalNotes:[],
  nextCursor:undefined,
 });
 vi.spyOn(api,"getSupportTicketHistory").mockResolvedValue({items:[]});
 renderWithProviders(<Detail id={id}/>);
 fireEvent.click(await screen.findByRole("button",{name:"bien-lai.pdf"}));
 expect(await screen.findByRole("dialog",{name:"bien-lai.pdf"})).toBeVisible();
 await waitFor(()=>expect(getFile).toHaveBeenCalledWith(expect.anything(),"f-pdf-1"));
 await waitFor(()=>expect(document.querySelector('iframe[title="bien-lai.pdf"]')).toHaveAttribute("src","blob:admin-pdf"));
 fireEvent.click(screen.getByRole("button",{name:"Đóng"}));
 await waitFor(()=>expect(revokeUrl).toHaveBeenCalledWith("blob:admin-pdf"));
 expect(createUrl).toHaveBeenCalledTimes(1);
});

it("AC-1: ProfileSupportEntry dùng 60s khi hub healthy + refetch theo desk.tickets, chuyển 4s khi unhealthy", async () => {
 user.permissions = ["SUPPORT.VIEW", "USER.LEARNING_VIEW"];
 const hub = createControllableRealtimeHub("healthy");
 const searchSpy = vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
  total: 2,
  items: [{ ticketId: id, state: "NEW", category: "OTHER", receivedAt: "2026-12-14T00:00:00Z" }],
 });

 const { client } = renderWithProviders(
  <RealtimeProvider hub={hub}>
   <ProfileSupportEntry accountId="acc-1" />
  </RealtimeProvider>,
 );

 expect(await screen.findByRole("link", { name: /\(2\)/ })).toBeVisible();
 expect(hub.listenerCount("desk.tickets")).toBe(1);
 const query = client
  .getQueryCache()
  .findAll({ queryKey: ["desk-profile"] })
  .find((q) => q.observers.length > 0);
 expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

 searchSpy.mockResolvedValue({
  total: 5,
  items: [{ ticketId: id, state: "NEW", category: "OTHER", receivedAt: "2026-12-14T00:00:00Z" }],
 });
 act(() => {
  hub.emit("desk.tickets");
 });
 expect(await screen.findByRole("link", { name: /\(5\)/ })).toBeVisible();

 act(() => {
  hub.setHealth("unhealthy");
 });
 await waitFor(() => {
  expect(query?.observers[0]?.options.refetchInterval).toBe(4_000);
 });
});

it("AC-1: TicketReturn dùng 60s khi hub healthy + refetch theo desk.tickets, chuyển 4s khi unhealthy", async () => {
 user.permissions = ["SUPPORT.VIEW", "ORDER.VIEW"];
 mockSearch.current = `supportTicket=${id}`;
 const hub = createControllableRealtimeHub("healthy");
 const getSpy = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
  version: 1,
  queueId: "q-1",
  ownerId: "s-1",
  destination: { kind: "ORDER", key: "DH-001" },
  ticket: { ticketId: id, state: "IN_PROGRESS", category: "ORDER", receivedAt: "2026-12-14T00:00:00Z" },
 });

 const { client } = renderWithProviders(
  <RealtimeProvider hub={hub}>
   <TicketReturn kind="ORDER" sourceKey="DH-001" />
  </RealtimeProvider>,
 );

 expect(await screen.findByRole("link")).toHaveAttribute("href", `/support/${id}`);
 expect(hub.listenerCount("desk.tickets")).toBe(1);
 const query = client
  .getQueryCache()
  .findAll({ queryKey: ["desk-return"] })
  .find((q) => q.observers.length > 0);
 expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

 getSpy.mockRejectedValueOnce(new api.DeskHttpError(404));
 act(() => {
  hub.emit("desk.tickets");
 });
 await waitFor(() => expect(screen.queryByRole("link")).toBeNull());

 act(() => {
  hub.setHealth("unhealthy");
 });
 await waitFor(() => {
  expect(query?.observers[0]?.options.refetchInterval).toBe(4_000);
 });
});

it("R1-8 (red-first): ProfileSupportEntry và TicketReturn giữ liên kết đã tải khi lượt sau gặp lỗi tạm 503", async () => {
 user.permissions = ["SUPPORT.VIEW", "USER.LEARNING_VIEW", "ORDER.VIEW"];
 mockSearch.current = `supportTicket=${id}`;
 const searchSpy = vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
  total: 3,
  items: [{ ticketId: id, state: "NEW", category: "OTHER", receivedAt: "2026-12-14T00:00:00Z" }],
 });
 const getSpy = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
  version: 1,
  queueId: "q-1",
  ownerId: "s-1",
  destination: { kind: "ORDER", key: "DH-503" },
  ticket: { ticketId: id, state: "IN_PROGRESS", category: "ORDER", receivedAt: "2026-12-14T00:00:00Z" },
 });

 const { client } = renderWithProviders(
  <>
   <ProfileSupportEntry accountId="acc-503" />
   <TicketReturn kind="ORDER" sourceKey="DH-503" />
  </>,
 );

 expect(await screen.findByRole("link", { name: /\(3\)/ })).toBeVisible();
 expect(await screen.findByRole("link", { name: "Hồ sơ hỗ trợ" })).toBeVisible();

 searchSpy.mockRejectedValue(new api.DeskHttpError(503));
 getSpy.mockRejectedValue(new api.DeskHttpError(503));
 await act(async () => {
  await client.refetchQueries({ queryKey: ["desk-profile"] });
  await client.refetchQueries({ queryKey: ["desk-return"] });
  await new Promise((resolve) => setTimeout(resolve, 0));
 });

 expect(searchSpy).toHaveBeenCalledTimes(2);
 expect(getSpy).toHaveBeenCalledTimes(2);
 expect(screen.getByRole("link", { name: /\(3\)/ })).toBeVisible();
 expect(screen.getByRole("link", { name: "Hồ sơ hỗ trợ" })).toBeVisible();
});

it("R1-4: ProfileSupportEntry và TicketReturn 200 -> 403 -> 503 ẩn liên kết đến khi 200 mới", async () => {
 user.permissions = ["SUPPORT.VIEW", "USER.LEARNING_VIEW", "ORDER.VIEW"];
 mockSearch.current = `supportTicket=${id}`;
 const searchSpy = vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
  total: 2,
  items: [{ ticketId: id, state: "NEW", category: "OTHER", receivedAt: "2026-12-14T00:00:00Z" }],
 });
 const getSpy = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
  version: 1,
  queueId: "q-1",
  ownerId: "s-1",
  destination: { kind: "ORDER", key: "DH-403" },
  ticket: { ticketId: id, state: "IN_PROGRESS", category: "ORDER", receivedAt: "2026-12-14T00:00:00Z" },
 });

 const { client } = renderWithProviders(
  <>
   <ProfileSupportEntry accountId="acc-403" />
   <TicketReturn kind="ORDER" sourceKey="DH-403" />
  </>,
 );

 expect(await screen.findByRole("link", { name: /\(2\)/ })).toBeVisible();
 expect(await screen.findByRole("link", { name: "Hồ sơ hỗ trợ" })).toBeVisible();

 searchSpy.mockRejectedValueOnce(new api.DeskHttpError(403));
 getSpy.mockRejectedValueOnce(new api.DeskHttpError(403));
 await act(async () => {
  await client.refetchQueries({ queryKey: ["desk-profile"] });
  await client.refetchQueries({ queryKey: ["desk-return"] });
 });
 await waitFor(() => expect(screen.queryByRole("link", { name: /\(2\)/ })).toBeNull());
 expect(screen.queryByRole("link", { name: "Hồ sơ hỗ trợ" })).toBeNull();

 searchSpy.mockRejectedValueOnce(new api.DeskHttpError(503));
 getSpy.mockRejectedValueOnce(new api.DeskHttpError(503));
 await act(async () => {
  await client.refetchQueries({ queryKey: ["desk-profile"] });
  await client.refetchQueries({ queryKey: ["desk-return"] });
 });
 expect(screen.queryByRole("link", { name: /\(2\)/ })).toBeNull();
 expect(screen.queryByRole("link", { name: "Hồ sơ hỗ trợ" })).toBeNull();

 searchSpy.mockResolvedValue({
  total: 4,
  items: [{ ticketId: id, state: "NEW", category: "OTHER", receivedAt: "2026-12-14T00:00:00Z" }],
 });
 getSpy.mockResolvedValue({
  version: 2,
  queueId: "q-1",
  ownerId: "s-1",
  destination: { kind: "ORDER", key: "DH-403" },
  ticket: { ticketId: id, state: "IN_PROGRESS", category: "ORDER", receivedAt: "2026-12-14T00:00:00Z" },
 });
 await act(async () => {
  await client.refetchQueries({ queryKey: ["desk-profile"] });
  await client.refetchQueries({ queryKey: ["desk-return"] });
 });
 expect(await screen.findByRole("link", { name: /\(4\)/ })).toBeVisible();
 expect(await screen.findByRole("link", { name: "Hồ sơ hỗ trợ" })).toBeVisible();
});
