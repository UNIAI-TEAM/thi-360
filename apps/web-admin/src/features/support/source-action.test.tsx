import {afterEach, expect, it, vi} from "vitest";
import {fireEvent,screen,within} from "@testing-library/react";
import * as api from "@thi360/api-client";
import userEvent from "@testing-library/user-event";
import {renderWithProviders} from "@/test/render";
import {Detail} from "./detail";

const id="05d69396-9182-43ce-bb90-815947b821b1";
const attempt="a10848a9-30fe-4cd7-9eb5-541c9d2c01cc";
const operator={id:"operator",realm:"APP",permissions:["SUPPORT.VIEW"]};
vi.mock("@/features/session/session-provider",()=>({useSession:()=>({status:"ready",session:operator})}));
vi.mock("next/navigation",()=>({useSearchParams:()=>new URLSearchParams("category=ORDER&cursor=next&draft=private")}));
afterEach(()=>vi.restoreAllMocks());

it.each([
  {category:"ORDER",kind:"ORDER",key:"DH20261206",permission:"ORDER.VIEW",route:"/orders/DH20261206"},
  {category:"RESULT",kind:"ATTEMPT",key:attempt,permission:"ATTEMPT.VIEW",route:"/attempts/"+attempt},
] as const)("opens only the verified $category destination and keeps the queue on return",async row=>{
  operator.permissions=["SUPPORT.VIEW",row.permission];
  const ticket={ticketId:id,category:row.category,state:"IN_PROGRESS" as const,receivedAt:"2026-12-02T10:00:00Z"};
  vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({version:2,ownerId:"owner",queueId:"team",ticket,destination:{kind:row.kind,key:row.key}});
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  const view=renderWithProviders(<Detail id={id}/>);
  const link=await screen.findByRole("link",{name:row.kind==="ORDER"?"Mở đơn hàng liên quan":"Mở lượt thi liên quan"});
  const url=new URL(link.getAttribute("href")!,"http://localhost");
  expect(url.pathname).toBe(row.route);
  expect(Object.fromEntries(url.searchParams)).toEqual({supportTicket:id,queue:"category=ORDER&cursor=next"});
  operator.permissions=["SUPPORT.VIEW"];
  view.rerender(<Detail id={id}/>);
  expect(screen.queryByRole("link",{name:/Mở (đơn hàng|lượt thi) liên quan/})).toBeNull();
  expect(await screen.findByText("Chưa có đích nghiệp vụ đã xác minh.")).toBeVisible();
});

it("shows the frozen purchase deadline only while the operator can open the order",async()=>{
  operator.permissions=["SUPPORT.VIEW","ORDER.VIEW"];
  vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({version:3,ownerId:"owner",queueId:"team",
    ticket:{ticketId:id,category:"ORDER",state:"NEW",receivedAt:"2027-01-04T10:00:00Z"},
    destination:{kind:"ORDER",key:"DH1",grantClock:{state:"DUE_UNGRANTED",receivedAt:"2026-12-31T09:30:00Z",
      dueAt:"2027-01-08T10:00:00Z",ruleVersion:"VERIFIED_PAYMENT_48H_V1",calendars:{"2027":{version:"v7",source:"official"}}}}});
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  const view=renderWithProviders(<Detail id={id}/>);
  expect(await screen.findByText("Đến hạn chưa cấp đủ bài, cần đối soát")).toBeVisible();
  const due=screen.getByText("Hạn cấp bài",{selector:"dt"}).nextElementSibling!;
  expect(due).toHaveTextContent("17:00");expect(due.querySelector("time")).toHaveAttribute("datetime","2027-01-08T10:00:00Z");
  expect(screen.getByText("Cấp bài trong 48 giờ làm việc kể từ khi xác nhận thanh toán hợp lệ")).toBeVisible();
  const calendar=screen.getByText("2027",{selector:"summary"});
  expect(calendar).toBeVisible();expect(screen.getByText("v7")).not.toBeVisible();
  fireEvent.click(calendar);
  expect(screen.getByText("v7")).toBeVisible();expect(screen.getByText("official")).toBeVisible();
  operator.permissions=["SUPPORT.VIEW"];view.rerender(<Detail id={id}/>);
  expect(screen.queryByText("Thời hạn cấp bài")).toBeNull();expect(screen.queryByText("2027")).toBeNull();expect(screen.queryByText("official")).toBeNull();
});

it("never builds a destination from the ticket or owner when the source does not resolve",async()=>{
  operator.permissions=["SUPPORT.VIEW","ORDER.VIEW","ATTEMPT.VIEW"];
  vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({version:4,ownerId:attempt,queueId:"team",
    ticket:{ticketId:id,category:"AI",state:"NEW",receivedAt:"2026-12-02T10:00:00Z"}});
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  renderWithProviders(<Detail id={id}/>);
  expect(await screen.findByText("Chưa có đích nghiệp vụ đã xác minh.")).toBeVisible();
  for(const link of screen.getAllByRole("link")) expect(link.getAttribute("href")).not.toMatch(/\/(orders|attempts|grading)\//);
});

it("assigns the ticket to the selected platform admin from the searchable dropdown without typing UUIDs",async()=>{
  operator.permissions=["SUPPORT.VIEW","SUPPORT.MODIFY"];
  const staff="8b0d3c1e-5f2a-4c7d-9e1b-2a3c4d5e6f70";
  vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({version:5,ownerId:"owner",ownerName:"Nguyễn Văn An",queueId:"team",
    ticket:{ticketId:id,code:"HT261210ABC123",category:"OTHER",state:"IN_PROGRESS",receivedAt:"2026-12-02T10:00:00Z"}});
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  vi.spyOn(api,"getSupportTicketHistory").mockResolvedValue({items:[]});
  vi.spyOn(api,"listSupportTicketAssignees").mockResolvedValue([
    {realm:"MASTER",id:staff,displayName:"platform.root",username:"platform.root",platformAdmin:true},
  ]);
  const assign=vi.spyOn(api,"assignSupportTicket").mockResolvedValue({transitionId:"t1",version:6});
  renderWithProviders(<Detail id={id}/>);
  const user=userEvent.setup();
  await user.click(await screen.findByRole("button",{name:"Giao cho nhân viên"}));
  const dialog=await screen.findByRole("dialog");
  expect(dialog).toHaveTextContent("HT261210ABC123");
  expect(dialog).toHaveTextContent("Nguyễn Văn An");
  expect(dialog).not.toHaveTextContent(id);
  expect(within(dialog).getByRole("button",{name:"Xác nhận"})).toBeDisabled();
  await user.click(within(dialog).getByRole("combobox",{name:"Chọn nhân viên phụ trách"}));
  await user.click(await screen.findByRole("option",{name:/platform\.root/}));
  await user.click(within(dialog).getByRole("button",{name:"Xác nhận"}));
  await vi.waitFor(()=>expect(assign).toHaveBeenCalledWith(expect.anything(),id,{expectedVersion:5,recipient:{realm:"MASTER",id:staff}}));
});

it("keeps the open case and its inline reply draft when a background read fails",async()=>{
  operator.permissions=["SUPPORT.VIEW","SUPPORT.MODIFY"];
  const ticket=vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({version:6,ownerId:"owner",queueId:"team",
    ticket:{ticketId:id,category:"OTHER",state:"IN_PROGRESS",receivedAt:"2026-12-02T10:00:00Z"}});
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  vi.spyOn(api,"getSupportTicketHistory").mockResolvedValue({items:[]});
  const {client}=renderWithProviders(<Detail id={id}/>);
  const draft=await screen.findByLabelText("Phản hồi công khai");
  fireEvent.change(draft,{target:{value:"typed draft"}});
  ticket.mockRejectedValue(new api.DeskHttpError(500));
  await client.refetchQueries({queryKey:["desk-ticket"]});
  expect(await screen.findByText("Không tải được dữ liệu.",{exact:false})).toBeVisible();
  expect(screen.getByLabelText("Phản hồi công khai")).toHaveValue("typed draft");
});

it("opens the AI source drawer for an IOS AI feedback ticket with stem, options, outcome and AI content",async()=>{
  const outputId="20000000-0000-4000-8000-000000001101";
  const questionId="20000000-0000-4000-8000-000000000104";
  operator.permissions=["SUPPORT.VIEW"];
  vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({
    version:2,ownerId:"student-ios",queueId:"team",channel:"IOS",
    destination:{kind:"AI_OUTPUT",key:outputId},
    ticket:{ticketId:id,category:"AI",state:"IN_PROGRESS",receivedAt:"2026-12-09T01:15:00Z"},
  });
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  const readAi=vi.spyOn(api,"getSupportDeskAiSource").mockResolvedValue({
    outputId,feature:"EXPLANATION",locale:"vi",schemaVersion:1,promptVersion:1,
    createdAt:"2026-12-09T01:10:00Z",publishedAt:"2026-12-09T01:10:05Z",
    content:{
      outcome:"WRONG",
      whyCorrect:"Từ \\(u_1\\) đến \\(u_5\\) có bốn khoảng cách. Đáp án B bằng 14.",
      whyChosenWrong:"17 là \\(u_6\\). <script>alert(1)</script> https://example.com",
      parts:[],
      contentConflict:{present:false,description:"   "},
    },
    question:{
      questionId,versionNo:3,questionCode:"HSA-Q104",
      stem:"Dãy số có \\(u_1 = 2\\), công sai d = 3. Số hạng thứ năm bằng bao nhiêu?",
      outcome:"WRONG",learnerAnswer:"C",correctAnswer:"B",
      options:[
        {label:"A",text:"11",correct:false,chosen:false},
        {label:"B",text:"14",correct:true,chosen:false},
        {label:"C",text:"17",correct:false,chosen:true},
        {label:"D",text:"20",correct:false,chosen:false},
      ],
    },
  });

  renderWithProviders(<Detail id={id}/>);
  expect(await screen.findByText("IOS")).toBeVisible();
  fireEvent.click(screen.getByRole("button",{name:"Mở nguồn"}));
  const drawer=await screen.findByRole("dialog");
  expect(readAi).toHaveBeenCalledWith(expect.anything(),id);
  expect(within(drawer).getByText("Nguồn nội dung AI")).toBeVisible();
  expect(await within(drawer).findByText("HSA-Q104")).toBeVisible();
  expect(within(drawer).getByText("Số hạng thứ năm bằng bao nhiêu?",{exact:false})).toBeVisible();
  expect(within(drawer).getByText("Đáp án đúng",{selector:"span"})).toBeVisible();
  expect(within(drawer).getByText("Học viên chọn",{selector:"span"})).toBeVisible();
  expect(within(drawer).getAllByText("Sai").length).toBeGreaterThanOrEqual(2);
  expect(within(drawer).getByText("Vì sao đáp án đúng")).toBeVisible();
  expect(within(drawer).getByText("Phương án đã chọn sai ở đâu")).toBeVisible();
  expect(within(drawer).getByText("Phát hiện xung đột")).toBeVisible();
  expect(within(drawer).queryByText("Chi tiết từng ý")).toBeNull();
  expect(within(drawer).queryByText("Mô tả")).toBeNull();
  expect(within(drawer).queryByText("whyChosenWrong")).toBeNull();
  expect(within(drawer).getByText("Đáp án B bằng 14.",{exact:false})).toBeVisible();
  expect(drawer.querySelector("script")).toBeNull();
  expect(drawer.querySelector("a")).toBeNull();
});

it("covers loading, error with retry, and empty states inside the AI source drawer",async()=>{
  const outputId="20000000-0000-4000-8000-000000001102";
  operator.permissions=["SUPPORT.VIEW"];
  vi.spyOn(api,"getSupportDeskTicket").mockResolvedValue({
    version:2,ownerId:"student-ios",queueId:"team",channel:"IOS",
    destination:{kind:"AI_OUTPUT",key:outputId},
    ticket:{ticketId:id,category:"AI",state:"IN_PROGRESS",receivedAt:"2026-12-09T01:15:00Z"},
  });
  vi.spyOn(api,"listSupportDeskMessages").mockResolvedValue({publicMessages:[],internalNotes:[],nextCursor:undefined});
  let rejectPending!: (error: unknown) => void;
  const readAi=vi.spyOn(api,"getSupportDeskAiSource")
    .mockImplementationOnce(()=>new Promise((_,reject)=>{rejectPending=reject;}))
    .mockResolvedValueOnce({outputId,feature:"EXPLANATION",locale:"vi",content:{}});

  renderWithProviders(<Detail id={id}/>);
  fireEvent.click(await screen.findByRole("button",{name:"Mở nguồn"}));
  const drawer=await screen.findByRole("dialog");
  expect(within(drawer).getByRole("status")).toHaveAttribute("aria-busy","true");

  rejectPending(new api.DeskHttpError(500));
  expect(await within(drawer).findByText("Không tải được nguồn AI")).toBeVisible();

  fireEvent.click(within(drawer).getByRole("button",{name:"Tải lại"}));
  expect(await within(drawer).findByText("Chưa có nội dung nguồn AI")).toBeVisible();
  expect(readAi).toHaveBeenCalledTimes(2);
});
