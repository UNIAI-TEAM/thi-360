import {afterEach, expect, it, vi} from "vitest";
import {act, fireEvent, screen, waitFor, within} from "@testing-library/react";
import * as api from "@thi360/api-client";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import {renderWithProviders} from "@/test/render";
import {Detail} from "./detail";

const id="05d69396-9182-43ce-bb90-815947b821b1";
const user={id:"agent",realm:"APP",permissions:["SUPPORT.VIEW","SUPPORT.MODIFY"]};
vi.mock("@/features/session/session-provider",()=>({useSession:()=>({status:"ready",session:user})}));
vi.mock("next/navigation",()=>({useSearchParams:()=>new URLSearchParams()}));
afterEach(()=>vi.restoreAllMocks());

type Clock=Awaited<ReturnType<typeof api.getRefundCorrespondenceClock>>;
type Rows=NonNullable<Awaited<ReturnType<typeof api.getSupportTicketHistory>>["items"]>;
function setup(clock:Clock,locale="vi",rows:Rows=[]){
  vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({version:5,queueId:"queue",ownerId:"owner",
    ticket:{ticketId:id,state:"IN_PROGRESS",category:"ORDER",receivedAt:"2026-12-10T02:00:00Z"}});
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  vi.spyOn(api,"getSupportTicketHistory").mockResolvedValue({items:[{transitionId:id,action:"CHANNEL_RECEIPT",
    occurredAt:"2026-12-04T09:40:00Z",originalReceipt:"2026-12-04T09:30:00Z",receiptChannel:"EMAIL",
    technicalDueAt:"2026-12-09T05:00:00Z",ruleVersion:"TECHNICAL_24_WEEKDAY_V1"},...rows]});
  const request=vi.spyOn(api,"getRefundCorrespondenceClock").mockResolvedValue(clock);
  return {request,...renderWithProviders(<Detail id={id}/>,{locale,messages:locale==="en"?en:viMessages})};
}
const evidence=(effectiveAt:string)=>({effectiveAt,recordedAt:"2026-12-16T02:00:00Z"});
it("distinguishes a late human reply from an out-of-window email in English",async()=>{
  setup({window:"OUTSIDE_WINDOW",response:"LATE",humanResponse:evidence("2026-12-16T05:25:00Z"),
    firstSupplementRequest:evidence("2026-12-11T08:10:00Z"),calendars:{"2026":{version:"v3",source:"sample"}}},"en");
  expect(await screen.findByText("Email answered late")).toBeVisible();
  expect(field("Email submission status")).toHaveTextContent("Complete email received outside the window");
  expect(field("Staff email response").querySelector("time")).toHaveAttribute("datetime","2026-12-16T05:25:00Z");
  expect(field("First request for missing information").querySelector("time")).toHaveAttribute("datetime","2026-12-11T08:10:00Z");
  const provenance=within(field("Business calendar"));
  expect(provenance.getByText("2026",{selector:"summary"})).toBeVisible();
  expect(provenance.getByText("v3")).not.toBeVisible();
  await act(async()=>provenance.getByText("2026",{selector:"summary"}).click());
  expect(provenance.getByText("v3")).toBeVisible();
  expect(provenance.getByText("sample")).toBeVisible();
});
function field(label:string){const term=screen.getByText(label,{selector:"dt"});return term.nextElementSibling as HTMLElement;}
it.each([
  ["vi","Đã chuyển nhóm phụ trách","Đã giao người xử lý","Đã ghi nhận mốc thời gian xử lý hoàn tiền","Thư điện tử","Phản hồi kỹ thuật trong 24 giờ làm việc, tính từ thứ Hai đến thứ Sáu","Đã cập nhật hồ sơ","Chưa có mô tả cho quy tắc này"],
  ["en","Ticket transferred to another team","Handler assigned","Refund processing milestone recorded","Email","Respond within 24 working hours, counted Monday to Friday","Ticket updated","No description available for this rule"],
])("explains history, receipt channel and deadlines to the %s operator",async(locale,moved,assigned,refund,email,rule,unknownAction,unknownRule)=>{
  setup({ruleVersion:"UNANNOUNCED_RULE"},locale,[
    {transitionId:"transfer",action:"TRANSFER",reason:"Second queue will investigate"},
    {transitionId:"assign",action:"ASSIGN"},{transitionId:"refund",action:"REFUND_CLOCK"},
    {transitionId:"new",action:"NEW_EVENT" as Rows[number]["action"]},
  ]);
  const move=await screen.findByText(moved);
  expect(within(move.closest("li")!).getByText(/Second queue will investigate/)).toBeVisible();
  for(const text of [assigned,refund,email,rule,unknownAction,unknownRule])expect(await screen.findByText(text)).toBeVisible();
  expect(document.body).not.toHaveTextContent(/CHANNEL_RECEIPT|TECHNICAL_24_WEEKDAY_V1|REFUND_CLOCK|TRANSFER|ASSIGN|NEW_EVENT|UNANNOUNCED_RULE|\bEMAIL\b/);
});
it("shows each business deadline in Vietnam time, independent of the operator's time zone",async()=>{
  setup({firstEmail:evidence("2026-12-10T02:00:00Z"),validEmail:evidence("2026-12-10T03:00:00Z"),
    responseDueAt:"2026-12-15T10:30:00Z",submissionClosesExclusive:"2026-12-17T17:00:00Z",
    window:"WITHIN_WINDOW",response:"DUE_UNANSWERED",ruleVersion:"VALID_EMAIL_3D_V1"});
  expect(await screen.findByText("Đến hạn, chưa phản hồi email")).toBeVisible();
  expect(field("Hạn phản hồi")).toHaveTextContent("17:30");
  expect(field("Email hợp lệ")).toHaveTextContent("10:00");
  expect(field("Email đầu tiên")).toHaveTextContent("09:00");
  expect(field("Hạn phản hồi kỹ thuật")).toHaveTextContent("12:00");
  expect(field("Hạn phản hồi kỹ thuật").querySelector("time")).toHaveAttribute("datetime","2026-12-09T05:00:00Z");
  expect(field("Tiếp nhận kỹ thuật").querySelector("time")).toHaveAttribute("datetime","2026-12-04T09:30:00Z");
  expect(field("Phản hồi email của nhân viên")).toHaveTextContent("Chưa xác định");
});
it("keeps an unknown calendar distinct from a late response, and removes old facts after loss of scope",async()=>{
  const {client,request}=setup({response:"UNKNOWN",window:"UNKNOWN",missingCalendarYear:2027});
  expect(await screen.findByText("Thiếu lịch làm việc năm 2027")).toBeVisible();
  expect(within(field("Hạn phản hồi")).queryByRole("time")).toBeNull();
  expect(field("Hạn phản hồi")).toHaveTextContent("Chưa xác định");
  expect(screen.queryByText("Đến hạn, chưa phản hồi email")).toBeNull();
  request.mockRejectedValue(new api.DeskHttpError(403));
  await act(async()=>{await client.invalidateQueries({queryKey:["desk-refund-clock"]});});
  expect(await screen.findByRole("alert")).toBeVisible();
  expect(screen.queryByText("Thiếu lịch làm việc năm 2027")).toBeNull();
});

it("shortens emailDue label with exclusive hint, stacks sidebar refund rows, and keeps history dl grid",async()=>{
  setup({submissionClosesExclusive:"2026-12-17T17:00:00Z",window:"WITHIN_WINDOW"},"vi");
  const term=await screen.findByText("Hạn nhận email",{selector:"dt"});
  expect(term.textContent).toBe("Hạn nhận email");
  expect(term.nextElementSibling).toHaveTextContent("Không bao gồm thời điểm kết thúc");
  expect(term.closest("dl")?.className).not.toContain("max-content");
  const historyTerm=screen.getByText("Tiếp nhận kỹ thuật",{selector:"dt"});
  expect(historyTerm.closest("dl")?.className).toContain("max-content");
});

it("records channel receipt via dialog and blocks future timestamps",async()=>{
  vi.spyOn(Date,"now").mockReturnValue(Date.parse("2026-12-14T07:00:00Z"));
  const recordSpy=vi.spyOn(api,"recordChannelReceiptSupportTicket").mockResolvedValue({
    transitionId:"11111111-1111-4111-8111-111111111111",
    version:6,
  });
  setup({window:"UNKNOWN",response:"UNKNOWN"},"vi");
  const trigger=await screen.findByRole("button",{name:"Ghi nhận kênh email/hotline"});
  await act(async()=>trigger.click());

  const dialog=await screen.findByRole("dialog");
  const timeInput=within(dialog).getByLabelText(/Thời điểm tiếp nhận/i);
  const sourceInput=within(dialog).getByLabelText(/Mã tham chiếu|Nguồn/i);
  const confirmBtn=within(dialog).getByRole("button",{name:"Xác nhận"});

  fireEvent.change(sourceInput,{target:{value:"MAIL-2026-001"}});
  fireEvent.change(timeInput,{target:{value:"15/12/2026 10:00"}});
  fireEvent.blur(timeInput);
  expect(confirmBtn).toBeDisabled();
  expect(recordSpy).not.toHaveBeenCalled();

  fireEvent.change(timeInput,{target:{value:"14/12/2026 09:30"}});
  fireEvent.blur(timeInput);
  expect(confirmBtn).toBeEnabled();
  await act(async()=>confirmBtn.click());

  expect(recordSpy).toHaveBeenCalledWith(expect.anything(),id,{
    expectedVersion:5,
    channel:"EMAIL",
    receivedAt:"2026-12-14T02:30:00.000Z",
    sourceReference:"MAIL-2026-001",
  });
});

it("records refund correspondence email via dialog with email fields and blocks future timestamps",async()=>{
  vi.spyOn(Date,"now").mockReturnValue(Date.parse("2026-12-14T07:00:00Z"));
  const attestSpy=vi.spyOn(api,"attestRefundCorrespondence").mockResolvedValue({
    transitionId:"22222222-2222-4222-8222-222222222222",
    version:6,
  });
  setup({window:"UNKNOWN",response:"UNKNOWN"},"vi");
  const trigger=await screen.findByRole("button",{name:"Ghi nhận email hoàn tiền"});
  await act(async()=>trigger.click());

  const dialog=await screen.findByRole("dialog");
  const timeInput=within(dialog).getByLabelText(/Thời điểm mốc/i);
  const confirmBtn=within(dialog).getByRole("button",{name:"Xác nhận"});

  fireEvent.change(timeInput,{target:{value:"20/12/2026 10:00"}});
  fireEvent.blur(timeInput);
  expect(confirmBtn).toBeDisabled();

  fireEvent.change(timeInput,{target:{value:"14/12/2026 10:15"}});
  fireEvent.blur(timeInput);
  await act(async()=>within(dialog).getByRole("checkbox",{name:"Mã đơn hàng"}).click());
  await act(async()=>within(dialog).getByRole("checkbox",{name:"Tên đăng nhập"}).click());
  await act(async()=>within(dialog).getByRole("checkbox",{name:"Mô tả yêu cầu"}).click());
  expect(confirmBtn).toBeEnabled();
  await act(async()=>confirmBtn.click());

  expect(attestSpy).toHaveBeenCalledWith(expect.anything(),id,expect.objectContaining({
    expectedVersion:5,
    kind:"EMAIL",
    effectiveAt:"2026-12-14T03:15:00.000Z",
    emailFields:["ORDER_CODE","LOGIN_NAME","DESCRIPTION"],
  }));
  const payload=attestSpy.mock.calls[0]![2];
  expect(payload.evidenceId).toMatch(/^[0-9a-f-]{36}$/i);
  expect(payload.relatedEmail).toBeUndefined();
});

it("shortens English emailDue label and attaches relatedEmail when recording HUMAN_RESPONSE",async()=>{
  vi.spyOn(Date,"now").mockReturnValue(Date.parse("2026-12-14T07:00:00Z"));
  const validChangeId="33333333-3333-4333-8333-333333333333";
  const attestSpy=vi.spyOn(api,"attestRefundCorrespondence").mockResolvedValue({
    transitionId:"44444444-4444-4444-8444-444444444444",
    version:6,
  });
  setup({
    submissionClosesExclusive:"2026-12-17T17:00:00Z",
    window:"WITHIN_WINDOW",
    validEmail:{changeId:validChangeId,effectiveAt:"2026-12-12T02:00:00Z",recordedAt:"2026-12-12T02:05:00Z"},
  },"en");
  const term=await screen.findByText("Email submission deadline",{selector:"dt"});
  expect(term.nextElementSibling).toHaveTextContent("Exclusive of the end timestamp");

  const trigger=screen.getByRole("button",{name:"Record refund email"});
  await act(async()=>trigger.click());
  const dialog=await screen.findByRole("dialog");

  const kindSelect=within(dialog).getByRole("combobox",{name:/Milestone type/i});
  await act(async()=>kindSelect.click());
  await act(async()=>(await screen.findByRole("option",{name:"Staff email response"})).click());

  const timeInput=within(dialog).getByLabelText(/Effective timestamp/i);
  const confirmBtn=within(dialog).getByRole("button",{name:"Confirm"});

  fireEvent.change(timeInput,{target:{value:"11/12/2026 08:00"}});
  fireEvent.blur(timeInput);
  expect(confirmBtn).toBeDisabled();

  fireEvent.change(timeInput,{target:{value:"13/12/2026 10:00"}});
  fireEvent.blur(timeInput);
  expect(confirmBtn).toBeEnabled();
  await act(async()=>confirmBtn.click());

  expect(attestSpy).toHaveBeenCalledWith(expect.anything(),id,expect.objectContaining({
    expectedVersion:5,
    kind:"HUMAN_RESPONSE",
    effectiveAt:"2026-12-13T03:00:00.000Z",
    relatedEmail:validChangeId,
  }));
  expect(attestSpy.mock.calls[0]![2].emailFields).toBeUndefined();
});

it("refreshes nowMs after opening dialog so elapsed time is not wrongly rejected as future",async()=>{
  let currentNow=Date.parse("2026-12-14T03:00:00Z"); // 10:00 giờ VN
  vi.spyOn(Date,"now").mockImplementation(()=>currentNow);
  const recordSpy=vi.spyOn(api,"recordChannelReceiptSupportTicket").mockResolvedValue({
    transitionId:"55555555-5555-4555-8555-555555555555",
    version:6,
  });
  setup({window:"UNKNOWN",response:"UNKNOWN"},"vi");
  await act(async()=>(await screen.findByRole("button",{name:"Ghi nhận kênh email/hotline"})).click());

  const dialog=await screen.findByRole("dialog");
  const timeInput=within(dialog).getByLabelText(/Thời điểm tiếp nhận/i);
  const sourceInput=within(dialog).getByLabelText(/Mã tham chiếu|Nguồn/i);
  const confirmBtn=within(dialog).getByRole("button",{name:"Xác nhận"});

  currentNow=Date.parse("2026-12-14T03:02:00Z"); // 10:02 giờ VN
  fireEvent.change(sourceInput,{target:{value:"MAIL-1002"}});
  fireEvent.change(timeInput,{target:{value:"14/12/2026 10:02"}});
  fireEvent.blur(timeInput);

  expect(within(dialog).queryByText("Không được chọn thời điểm trong tương lai.")).toBeNull();
  expect(confirmBtn).toBeEnabled();
  await act(async()=>confirmBtn.click());
  expect(recordSpy).toHaveBeenCalledWith(expect.anything(),id,expect.objectContaining({
    receivedAt:"2026-12-14T03:02:00.000Z",
    sourceReference:"MAIL-1002",
  }));
});

it("shows a dedicated duplicate message for 409 SUPPORT_INTENT_CONFLICT without claiming ticket drift",async()=>{
  vi.spyOn(Date,"now").mockReturnValue(Date.parse("2026-12-14T07:00:00Z"));
  const recordSpy=vi.spyOn(api,"recordChannelReceiptSupportTicket")
    .mockRejectedValueOnce(new api.DeskHttpError(409,"SUPPORT_INTENT_CONFLICT"));
  setup({window:"UNKNOWN",response:"UNKNOWN"},"vi");
  await act(async()=>(await screen.findByRole("button",{name:"Ghi nhận kênh email/hotline"})).click());

  const dialog=await screen.findByRole("dialog");
  const timeInput=within(dialog).getByLabelText(/Thời điểm tiếp nhận/i);
  const sourceInput=within(dialog).getByLabelText(/Mã tham chiếu|Nguồn/i);
  const confirmBtn=within(dialog).getByRole("button",{name:"Xác nhận"});

  fireEvent.change(sourceInput,{target:{value:"MAIL-DUP-1"}});
  fireEvent.change(timeInput,{target:{value:"14/12/2026 09:30"}});
  fireEvent.blur(timeInput);
  await act(async()=>confirmBtn.click());

  const alert=await within(dialog).findByRole("alert");
  expect(alert).toHaveTextContent("Mốc này đã được ghi nhận trước đó.");
  expect(alert).not.toHaveTextContent("Phiếu đã thay đổi");
  expect(within(alert).queryByRole("button")).toBeNull();
  expect(confirmBtn).toBeDisabled();

  fireEvent.change(sourceInput,{target:{value:"MAIL-DUP-2"}});
  expect(within(dialog).queryByRole("alert")).toBeNull();
  expect(confirmBtn).toBeEnabled();
  expect(recordSpy).toHaveBeenCalledTimes(1);
});

it("visibly shows future error when submit re-checks against Date.now()",async()=>{
  let currentNow=Date.parse("2026-12-14T03:05:00Z"); // 10:05 giờ VN
  vi.spyOn(Date,"now").mockImplementation(()=>currentNow);
  const recordSpy=vi.spyOn(api,"recordChannelReceiptSupportTicket").mockResolvedValue({
    transitionId:"66666666-6666-4666-8666-666666666666",
    version:6,
  });
  setup({window:"UNKNOWN",response:"UNKNOWN"},"vi");
  await act(async()=>(await screen.findByRole("button",{name:"Ghi nhận kênh email/hotline"})).click());

  const dialog=await screen.findByRole("dialog");
  const timeInput=within(dialog).getByLabelText(/Thời điểm tiếp nhận/i);
  const sourceInput=within(dialog).getByLabelText(/Mã tham chiếu|Nguồn/i);
  const confirmBtn=within(dialog).getByRole("button",{name:"Xác nhận"});

  fireEvent.change(sourceInput,{target:{value:"MAIL-SKEW"}});
  fireEvent.change(timeInput,{target:{value:"14/12/2026 10:04"}});
  fireEvent.blur(timeInput);
  expect(confirmBtn).toBeEnabled();

  currentNow=Date.parse("2026-12-14T03:02:00Z"); // 10:02 giờ VN
  await act(async()=>confirmBtn.click());

  expect(recordSpy).not.toHaveBeenCalled();
  expect(await within(dialog).findByText("Không được chọn thời điểm trong tương lai.")).toBeVisible();
  expect(confirmBtn).toBeDisabled();
});

it("R1-4: RefundDeadlines (deskRefundClock) 200 -> 403 -> 503 ẩn đồng hồ hoàn tiền cũ đến khi 200 mới; đối chứng 200 -> 503 giữ dữ liệu", async () => {
  const { request, client } = setup({ window: "OUTSIDE_WINDOW", response: "LATE" }, "en");
  expect(await screen.findByText("Email answered late")).toBeVisible();

  // Đối chứng 200 -> 503 giữ dữ liệu đồng hồ.
  request.mockRejectedValueOnce(new api.DeskHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-refund-clock"] });
  });
  expect(screen.getByText("Email answered late")).toBeVisible();

  // 403 ẩn đồng hồ hoàn tiền cũ.
  request.mockRejectedValueOnce(new api.DeskHttpError(403));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-refund-clock"] });
  });
  await waitFor(() => expect(screen.queryByText("Email answered late")).toBeNull());

  // 503 kế tiếp vẫn giữ ẩn.
  request.mockRejectedValueOnce(new api.DeskHttpError(503));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-refund-clock"] });
  });
  expect(screen.queryByText("Email answered late")).toBeNull();

  // 200 mới mở lại đồng hồ.
  request.mockResolvedValue({ window: "WITHIN_WINDOW", response: "ON_TIME" });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-refund-clock"] });
  });
  expect(await screen.findByText(/on time/i)).toBeVisible();
});
