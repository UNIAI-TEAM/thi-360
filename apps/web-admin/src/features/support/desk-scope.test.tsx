import {afterEach,expect,it,vi} from "vitest";
import {fireEvent,screen,within,waitFor,act} from "@testing-library/react";
import * as api from "@thi360/api-client";
import {renderWithProviders} from "@/test/render";
import {Detail} from "./detail";
import {listHref,queueQuery} from "./filters";

const user={id:"staff",realm:"APP",permissions:["SUPPORT.VIEW","SUPPORT.MODIFY","AUDIT.VIEW"]};
vi.mock("@/features/session/session-provider",()=>({useSession:()=>({status:"ready",session:user})}));
vi.mock("next/navigation",()=>({useSearchParams:()=>new URLSearchParams()}));
const id="8e012faf-b142-4eeb-bc41-d3a440da894d";
afterEach(()=>vi.restoreAllMocks());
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
 fireEvent.click(await screen.findByRole("button",{name:"Phản hồi công khai"}));
 fireEvent.change(within(screen.getByRole("dialog")).getByRole("textbox"),{target:{value:"public draft"}});
 fireEvent.click(screen.getByRole("button",{name:"Hủy"}));
 fireEvent.click(screen.getByRole("button",{name:"Viết ghi chú nội bộ"}));
 const note=within(screen.getByRole("dialog")).getByRole("textbox");expect(note).toHaveValue("");
 fireEvent.change(note,{target:{value:"staff only"}});
 fireEvent.click(screen.getByRole("button",{name:"Xác nhận"}));
 await waitFor(()=>expect(send).toHaveBeenCalledTimes(1));expect(send.mock.calls[0]?.[2]).toMatchObject({internalText:"staff only",expectedVersion:4});
 expect(reply).not.toHaveBeenCalled();
 fireEvent.click(await screen.findByRole("button",{name:"Phản hồi công khai"}));
 expect(within(screen.getByRole("dialog")).getByRole("textbox")).toHaveValue("public draft");
});
it("removes messages, draft and journal destination when a refetch loses the ticket",async()=>{
 const {client,ticket}=fixture();
 fireEvent.click(await screen.findByRole("button",{name:"Phản hồi công khai"}));
 fireEvent.change(within(screen.getByRole("dialog")).getByRole("textbox"),{target:{value:"sensitive draft"}});
 ticket.mockRejectedValue(new api.DeskHttpError(403));
 await act(async()=>{await client.invalidateQueries({queryKey:["desk-ticket"]});});
 expect(await screen.findByRole("alert")).toHaveTextContent("Không còn quyền");
 expect(screen.queryByText("Original visible message")).toBeNull();expect(screen.queryByDisplayValue("sensitive draft")).toBeNull();
 expect(screen.queryByRole("link",{name:"Tra nhật ký của phiếu"})).toBeNull();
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
