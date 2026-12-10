import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { supportApi } from "./submission";
import { SupportThread } from "./thread";

it("announces the first public reply after an empty read and does not announce a repeat read", async () => {
  const api = supportApi(null), id = crypto.randomUUID(), at = "2026-12-01T02:00:00Z";
  vi.spyOn(api,"getMySupportTicket").mockResolvedValue({ticketId:id,receivedAt:at,category:"OTHER",state:"NEW",relatedTicketId:null,source:null});
  const messages = vi.spyOn(api,"listMySupportMessages").mockResolvedValue({items:[],nextCursor:null});
  const {client,container} = renderWithProviders(<SupportThread owner="a" id={id} api={api}
    from="/account/support#request-a" verify={async()=>{}} supplement={()=>null}/>);
  await screen.findByText("Chưa có tin nhắn công khai.");
  const live = container.querySelector('[aria-live="polite"]')!;
  expect(live).toBeEmptyDOMElement();
  const received = (text:string) => ({messageId:crypto.randomUUID(),receivedAt:at,author:"STAFF" as const,text,files:[]});
  const one = received("Nội dung chỉ hiện trong trao đổi"), two = received("Phản hồi tiếp theo");
  const refresh = () => act(async()=>{await client.invalidateQueries({queryKey:["support","a","messages",id]});});
  messages.mockResolvedValue({items:[one],nextCursor:null});
  await refresh();
  await waitFor(()=>expect(live).toHaveTextContent("Có tin nhắn mới."));
  const changes:string[]=[];
  const observer=new MutationObserver(()=>changes.push(live.textContent??""));
  observer.observe(live,{childList:true,subtree:true,characterData:true});
  try {
    await refresh();
    expect(changes).toHaveLength(0);
    messages.mockResolvedValue({items:[two,one],nextCursor:null});
    await refresh();
    await waitFor(()=>expect(changes).toContain("Có tin nhắn mới."));
    expect(changes.filter(Boolean)).toEqual(["Có tin nhắn mới."]);
    expect(live).not.toHaveTextContent(one.text);
  } finally {observer.disconnect();}
});

it.each([
  ["keeps the recorded history filters", (a:string)=>`/history?status=GRADED&page=2#support-${a}`, (a:string)=>`/history?status=GRADED&page=2#support-${a}`],
  ["falls back to the attempt row without filters", ()=>"/account/support", (a:string)=>`/history#support-${a}`],
  ["ignores a recorded history row of another attempt", ()=>`/history?page=2#support-${crypto.randomUUID()}`, (a:string)=>`/history#support-${a}`],
])("ATTEMPT source link %s", async (_, from, expected) => {
  const api = supportApi(null), id = crypto.randomUUID(), attempt = crypto.randomUUID();
  vi.spyOn(api,"getMySupportTicket").mockResolvedValue({ticketId:id,receivedAt:"2026-12-01T02:00:00Z",category:"ATTEMPT",state:"NEW",
    relatedTicketId:null,source:{kind:"ATTEMPT",id:attempt}});
  vi.spyOn(api,"listMySupportMessages").mockResolvedValue({items:[],nextCursor:null});
  renderWithProviders(<SupportThread owner="a" id={id} api={api} from={from(attempt)} verify={async()=>{}} supplement={()=>null}/>);
  expect(await screen.findByRole("link",{name:"Trở về đối tượng liên quan"})).toHaveAttribute("href", expected(attempt));
});

it("renders the conversation using the shared chat thread with self/other sides and summary header", async () => {
  const api = supportApi(null), id = crypto.randomUUID();
  vi.spyOn(api, "getMySupportTicket").mockResolvedValue({
    ticketId: id,
    code: "HT261210ABC123",
    shortTitle: "Không mở được đề thi",
    receivedAt: "2026-12-10T02:00:00Z",
    category: "ORDER",
    state: "IN_PROGRESS",
    relatedTicketId: null,
    source: null,
  });
  vi.spyOn(api, "listMySupportMessages").mockResolvedValue({
    items: [
      { messageId: "m2", receivedAt: "2026-12-10T02:05:00Z", author: "STAFF", text: "Đội ngũ đang kiểm tra giúp bạn.", files: [] },
      { messageId: "m1", receivedAt: "2026-12-10T02:00:00Z", author: "LEARNER", text: "Em đã thanh toán xong.", files: [] },
    ],
    nextCursor: null,
  });
  const { container } = renderWithProviders(
    <SupportThread owner="a" id={id} api={api} from="/account/support" verify={async () => {}} supplement={() => null} />,
  );
  expect(await screen.findByRole("heading", { level: 1, name: "Không mở được đề thi" })).toBeVisible();
  expect(screen.getByText("HT261210ABC123")).toBeVisible();
  expect(screen.getByText("Đang xử lý")).toBeVisible();
  expect(await screen.findByRole("log", { name: "Trao đổi" })).toBeVisible();

  const selfBubble = container.querySelector('[data-side="self"]');
  const otherBubble = container.querySelector('[data-side="other"]');
  expect(selfBubble).toHaveTextContent("Bạn");
  expect(selfBubble).toHaveTextContent("Em đã thanh toán xong.");
  expect(otherBubble).toHaveTextContent("Bộ phận hỗ trợ");
  expect(otherBubble).toHaveTextContent("Đội ngũ đang kiểm tra giúp bạn.");
});

it("opens the attachment preview lightbox in student chat via the verified Blob loader", async () => {
  vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:student-pdf");
  const revokeUrl = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => {});
  const api = supportApi(null), id = crypto.randomUUID();
  vi.spyOn(api, "getMySupportTicket").mockResolvedValue({
    ticketId: id,
    code: "HT261210PDF001",
    receivedAt: "2026-12-10T02:00:00Z",
    category: "ORDER",
    state: "IN_PROGRESS",
    relatedTicketId: null,
    source: null,
  });
  vi.spyOn(api, "listMySupportMessages").mockResolvedValue({
    items: [
      {
        messageId: "m1",
        receivedAt: "2026-12-10T02:00:00Z",
        author: "LEARNER",
        text: "Gửi minh chứng.",
        files: [{ id: "file-1", name: "minh-chung.pdf" }],
      },
    ],
    nextCursor: null,
  });
  const head = vi.spyOn(api, "headMySupportFile").mockResolvedValue({ mime: "application/pdf", contentLength: 4 });
  const get = vi.spyOn(api, "getMySupportFile").mockResolvedValue(new Blob(["%PDF"], { type: "application/pdf" }));
  const verify = vi.fn(async () => {});

  renderWithProviders(
    <SupportThread owner="a" id={id} api={api} from="/account/support" verify={verify} supplement={() => null} />,
  );

  fireEvent.click(await screen.findByRole("button", { name: "minh-chung.pdf" }));
  expect(await screen.findByRole("dialog", { name: "minh-chung.pdf" })).toBeVisible();
  await waitFor(() => expect(document.querySelector('iframe[title="minh-chung.pdf"]')).toHaveAttribute("src", "blob:student-pdf"));
  expect(head).toHaveBeenCalledWith("file-1");
  expect(get).toHaveBeenCalledWith("file-1");
  expect(verify).toHaveBeenCalledTimes(2);

  fireEvent.click(screen.getByRole("button", { name: "Đóng" }));
  await waitFor(() => expect(revokeUrl).toHaveBeenCalledWith("blob:student-pdf"));
  vi.restoreAllMocks();
});
