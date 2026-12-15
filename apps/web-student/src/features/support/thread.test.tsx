import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { SupportHttpError } from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { expect, it, vi } from "vitest";
import { studentPrincipalGuard } from "@/lib/api/client";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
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

it("AC-1 (#20): kênh khỏe giãn nhịp 5s sang 60s và tải ngay khi có tín hiệu support.thread; kênh không khỏe giữ 5s", async () => {
  vi.useFakeTimers();
  try {
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    const api = supportApi(null);
    const id = crypto.randomUUID();
    let replyArrived = false;
    const getTicket = vi.spyOn(api, "getMySupportTicket").mockResolvedValue({
      ticketId: id,
      code: "HT-SSE-01",
      shortTitle: "Phiếu nghe tín hiệu SSE",
      receivedAt: "2026-12-10T02:00:00Z",
      category: "ORDER",
      state: "IN_PROGRESS",
      relatedTicketId: null,
      source: null,
    });
    const listMessages = vi.spyOn(api, "listMySupportMessages").mockImplementation(async () => ({
      items: replyArrived
        ? [{ messageId: "m-sse", receivedAt: "2026-12-10T02:05:00Z", author: "STAFF", text: "Phản hồi vừa tới qua SSE", files: [] }]
        : [],
      nextCursor: null,
    }));

    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <SupportThread owner="a" id={id} api={api} from="/account/support" verify={async () => {}} supplement={() => null} />
      </RealtimeProvider>,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(getTicket).toHaveBeenCalledTimes(1);
    expect(listMessages).toHaveBeenCalledTimes(1);

    // 10s while healthy: would have polled twice at 5s, stays stretched to 60s
    await act(async () => {
      await vi.advanceTimersByTimeAsync(10_000);
    });
    expect(getTicket).toHaveBeenCalledTimes(1);
    expect(listMessages).toHaveBeenCalledTimes(1);

    // Matching support.thread signal triggers immediate reload
    replyArrived = true;
    await act(async () => {
      hub.emit("support.thread", id);
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(screen.getByText("Phản hồi vừa tới qua SSE")).toBeVisible();
    expect(listMessages).toHaveBeenCalledTimes(2);

    // Unhealthy fallback resumes 5s polling
    await act(async () => {
      hub.setHealth({ kind: "unhealthy", reason: "eof" });
      await vi.advanceTimersByTimeAsync(20);
    });
    const callsAfterFallback = listMessages.mock.calls.length;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(5_000);
    });
    expect(listMessages.mock.calls.length).toBeGreaterThan(callsAfterFallback);
    view.unmount();
  } finally {
    vi.useRealTimers();
    vi.restoreAllMocks();
  }
});

it("AC-4 (#20 cặp phụ thuộc): ticket 200 -> messages 404 ẩn toàn bộ -> ticket 200 cũ bị bỏ -> 503 giữ ẩn -> ticket 200 mới chỉ mở phần đầu -> messages 200 mới mở lại", async () => {
  const api = supportApi(null);
  const id = crypto.randomUUID();
  const ticketBody = {
    ticketId: id,
    code: "HT-GATE-01",
    shortTitle: "Phiếu kiểm tra nhóm cổng",
    receivedAt: "2026-12-10T02:00:00Z",
    category: "ORDER" as const,
    state: "IN_PROGRESS" as const,
    relatedTicketId: null,
    source: null,
  };
  const messageItem = {
    messageId: "m-gate-1",
    receivedAt: "2026-12-10T02:01:00Z",
    author: "STAFF" as const,
    text: "Tin nhắn cần che khi bị 404",
    files: [],
  };

  let resolveStaleTicket!: (value: typeof ticketBody) => void;
  let ticketCall = 0;
  let messagesMode: "ok" | "404" | "503" = "ok";
  vi.spyOn(api, "getMySupportTicket").mockImplementation(() => {
    ticketCall += 1;
    if (ticketCall === 1) return Promise.resolve(ticketBody);
    if (ticketCall === 2) {
      return new Promise((resolve) => {
        resolveStaleTicket = resolve;
      });
    }
    if (ticketCall === 3) return Promise.reject(new SupportHttpError(503, undefined));
    return Promise.resolve(ticketBody);
  });
  vi.spyOn(api, "listMySupportMessages").mockImplementation(() => {
    if (messagesMode === "404") return Promise.reject(new SupportHttpError(404, undefined));
    if (messagesMode === "503") return Promise.reject(new SupportHttpError(503, undefined));
    return Promise.resolve({ items: [messageItem], nextCursor: null });
  });

  try {
    const { client } = renderWithProviders(
      <SupportThread
        owner="user-gate"
        id={id}
        api={api}
        from="/account/support"
        verify={async () => {}}
        supplement={() => <div data-testid="composer-box">Khung nhập bổ sung</div>}
      />,
    );

    expect(await screen.findByText("HT-GATE-01")).toBeVisible();
    expect(screen.getByText("Phiếu kiểm tra nhóm cổng")).toBeVisible();
    expect(await screen.findByText("Tin nhắn cần che khi bị 404")).toBeVisible();
    expect(screen.getByTestId("composer-box")).toBeVisible();

    // Start stale ticket GET (#2) BEFORE messages 404 arrives
    const staleTicketRefetch = client.refetchQueries({ queryKey: ["support", "user-gate", "ticket", id] });
    await waitFor(() => expect(ticketCall).toBe(2));

    // Messages returns 404 -> hides ticket header (code/title/actions), messages AND composer immediately
    messagesMode = "404";
    await act(async () => {
      await client.refetchQueries({ queryKey: ["support", "user-gate", "messages", id] });
    });

    await waitFor(() => {
      expect(screen.queryByText("HT-GATE-01")).toBeNull();
      expect(screen.queryByText("Phiếu kiểm tra nhóm cổng")).toBeNull();
      expect(screen.queryByText("Tin nhắn cần che khi bị 404")).toBeNull();
      expect(screen.queryByTestId("composer-box")).toBeNull();
      expect(screen.queryByRole("button", { name: "Đăng nhập bằng tài khoản khác" })).toBeNull();
    });

    // Stale ticket 200 started before the 404 finishes -> MUST stay hidden
    await act(async () => {
      resolveStaleTicket(ticketBody);
      await staleTicketRefetch;
    });
    expect(screen.queryByText("HT-GATE-01")).toBeNull();
    expect(screen.queryByText("Tin nhắn cần che khi bị 404")).toBeNull();

    // Subsequent 503 on ticket -> MUST stay hidden
    await act(async () => {
      await client.refetchQueries({ queryKey: ["support", "user-gate", "ticket", id] });
    });
    expect(screen.queryByText("HT-GATE-01")).toBeNull();
    expect(screen.queryByTestId("composer-box")).toBeNull();

    // New ticket 200 started AFTER the 404 -> opens ticket header, while messages returns 503 & stays hidden with composer hidden
    messagesMode = "503";
    await act(async () => {
      await client.refetchQueries({ queryKey: ["support", "user-gate", "ticket", id] });
    });
    expect(await screen.findByText("HT-GATE-01")).toBeVisible();
    expect(screen.getByText("Phiếu kiểm tra nhóm cổng")).toBeVisible();
    expect(screen.queryByText("Tin nhắn cần che khi bị 404")).toBeNull();
    expect(screen.queryByTestId("composer-box")).toBeNull();

    // Explicit messages 503 refetch still stays hidden
    await act(async () => {
      await client.refetchQueries({ queryKey: ["support", "user-gate", "messages", id] });
    });
    expect(screen.queryByText("Tin nhắn cần che khi bị 404")).toBeNull();
    expect(screen.queryByTestId("composer-box")).toBeNull();

    // New messages 200 restores messages & composer
    messagesMode = "ok";
    await act(async () => {
      await client.refetchQueries({ queryKey: ["support", "user-gate", "messages", id] });
    });
    expect(await screen.findByText("Tin nhắn cần che khi bị 404")).toBeVisible();
    expect(screen.getByTestId("composer-box")).toBeVisible();
  } finally {
    vi.restoreAllMocks();
  }
});

it("AC-4 (#20): đổi tài khoản A -> B trên cùng mã phiếu không mang vết từ chối cũ, và đối chứng 200 -> 503 giữ nội dung", async () => {
  studentPrincipalGuard.reset();
  studentPrincipalGuard.bind("principal-a");
  const api = supportApi(null);
  const id = crypto.randomUUID();
  const ticketBody = {
    ticketId: id,
    code: "HT-CTRL-01",
    shortTitle: "Phiếu đối chứng",
    receivedAt: "2026-12-10T02:00:00Z",
    category: "OTHER" as const,
    state: "IN_PROGRESS" as const,
    relatedTicketId: null,
    source: null,
  };
  const messageItem = {
    messageId: "m-ctrl-1",
    receivedAt: "2026-12-10T02:01:00Z",
    author: "STAFF" as const,
    text: "Tin nhắn đối chứng",
    files: [],
  };

  let failWith: 503 | 403 | null = null;
  vi.spyOn(api, "getMySupportTicket").mockImplementation(async () => {
    if (failWith) throw new SupportHttpError(failWith, undefined);
    return ticketBody;
  });
  vi.spyOn(api, "listMySupportMessages").mockImplementation(async () => {
    if (failWith) throw new SupportHttpError(failWith, undefined);
    return { items: [messageItem], nextCursor: null };
  });

  try {
    const view = renderWithProviders(
      <SupportThread owner="user-a" id={id} api={api} from="/account/support" verify={async () => {}} supplement={() => null} />,
    );

    expect(await screen.findByText("Tin nhắn đối chứng")).toBeVisible();

    // Control: 200 -> 503 keeps existing ticket and messages visible
    failWith = 503;
    await act(async () => {
      await view.client.refetchQueries({ queryKey: ["support", "user-a"] });
    });
    expect(screen.getByText("HT-CTRL-01")).toBeVisible();
    expect(screen.getByText("Tin nhắn đối chứng")).toBeVisible();

    // 403 for user A denies the group
    failWith = 403;
    await act(async () => {
      await view.client.refetchQueries({ queryKey: ["support", "user-a"] });
    });
    await waitFor(() => expect(screen.queryByText("Tin nhắn đối chứng")).toBeNull());

    // Switch account A -> B on the same ticket ID: epoch advances & B sees fresh ticket without A's denial
    failWith = null;
    studentPrincipalGuard.bind("principal-b");
    view.rerender(
      <SupportThread owner="user-b" id={id} api={api} from="/account/support" verify={async () => {}} supplement={() => null} />,
    );
    expect(await screen.findByText("Tin nhắn đối chứng")).toBeVisible();
    expect(screen.getByText("HT-CTRL-01")).toBeVisible();
  } finally {
    studentPrincipalGuard.reset();
    vi.restoreAllMocks();
  }
});
