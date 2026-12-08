import {afterEach, expect, it, vi} from "vitest";
import {act, screen, within} from "@testing-library/react";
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
