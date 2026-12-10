import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import axe from "axe-core";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SupportChatThread, type SupportChatMessage } from "./support-chat-thread";
import { UiStringsProvider } from "./ui-strings";

const FIXED_NOW = new Date("2026-12-10T10:00:00Z"); // 17:00 ICT on 10/12/2026

afterEach(() => {
  vi.restoreAllMocks();
});

describe("SupportChatThread", () => {
  it("căn trái/phải theo side và chỉ hiện avatar cho phía other", () => {
    const messages: SupportChatMessage[] = [
      {
        id: "m1",
        side: "other",
        authorLabel: "Nguyễn Văn An",
        sentAt: "2026-12-10T03:00:00Z", // 10:00 ICT
        text: "Em đã chuyển khoản nhưng chưa mở đề.",
      },
      {
        id: "m2",
        side: "self",
        authorLabel: "Nhân viên hỗ trợ",
        sentAt: "2026-12-10T03:02:00Z", // 10:02 ICT
        text: "Bộ phận hỗ trợ đang kiểm tra đơn hàng cho bạn.",
      },
    ];

    const { container } = render(
      <SupportChatThread messages={messages} now={FIXED_NOW} />,
    );

    const otherNode = container.querySelector('[data-side="other"]') as HTMLElement;
    const selfNode = container.querySelector('[data-side="self"]') as HTMLElement;
    expect(otherNode).toBeInTheDocument();
    expect(selfNode).toBeInTheDocument();

    // Other aligns left (items-start), self aligns right (items-end)
    expect(within(otherNode).getByRole("article")).toHaveClass("items-start");
    expect(within(selfNode).getByRole("article")).toHaveClass("items-end");

    // Avatar initials shown for other ("NA" for Nguyễn Văn An), not for self
    expect(otherNode).toHaveTextContent("NA");
    expect(selfNode.querySelector('[aria-hidden="true"].rounded-full')).toBeNull();
  });

  it("gộp nhóm tin liên tiếp cùng người gửi trong 5 phút và tách nhóm khi quá 5 phút", () => {
    const messages: SupportChatMessage[] = [
      {
        id: "g1",
        side: "other",
        authorLabel: "Trần Minh",
        sentAt: "2026-12-10T02:00:00Z", // 09:00
        text: "Tin thứ nhất",
      },
      {
        id: "g2",
        side: "other",
        authorLabel: "Trần Minh",
        sentAt: "2026-12-10T02:03:00Z", // 09:03 (within 5 min -> grouped)
        text: "Tin thứ hai",
      },
      {
        id: "g3",
        side: "other",
        authorLabel: "Trần Minh",
        sentAt: "2026-12-10T02:10:00Z", // 09:10 (>5 min -> new group)
        text: "Tin thứ ba",
      },
    ];

    const { container } = render(
      <SupportChatThread messages={messages} now={FIXED_NOW} />,
    );

    const bubbles = Array.from(container.querySelectorAll("[data-grouped]"));
    expect(bubbles).toHaveLength(3);
    expect(bubbles[0]).toHaveAttribute("data-grouped", "false");
    expect(bubbles[1]).toHaveAttribute("data-grouped", "true");
    expect(bubbles[2]).toHaveAttribute("data-grouped", "false");

    // Visible author label only appears on the first message of each group (2 visible labels)
    const visibleLabels = screen
      .getAllByText("Trần Minh")
      .filter((el) => !el.className.includes("sr-only"));
    expect(visibleLabels).toHaveLength(2);

    // Every message still has an accessible article label including author and timestamp
    const articles = screen.getAllByRole("article");
    expect(articles).toHaveLength(3);
    for (const article of articles) {
      expect(article.getAttribute("aria-label")).toContain("Trần Minh");
    }
  });

  it("hiện dải phân cách ngày (Hôm nay, Hôm qua, ngày cụ thể) và hỗ trợ tiếng Anh", () => {
    const messages: SupportChatMessage[] = [
      {
        id: "d1",
        side: "other",
        authorLabel: "Student",
        sentAt: "2026-12-01T02:00:00Z", // 01/12/2026
        text: "Older message",
      },
      {
        id: "d2",
        side: "self",
        authorLabel: "Support",
        sentAt: "2026-12-09T04:15:00Z", // Yesterday (09/12/2026)
        text: "Yesterday message",
      },
      {
        id: "d3",
        side: "other",
        authorLabel: "Student",
        sentAt: "2026-12-10T05:30:00Z", // Today (10/12/2026), 12:30 ICT
        text: "Today message",
      },
    ];

    const { rerender, container } = render(
      <SupportChatThread messages={messages} now={FIXED_NOW} />,
    );

    const dividersVi = Array.from(
      container.querySelectorAll('[data-slot="date-divider"]'),
    ).map((el) => el.textContent);
    expect(dividersVi).toEqual(["01/12/2026", "Hôm qua", "Hôm nay"]);

    // Short HH:mm time with full title & dateTime
    const timeEl = container.querySelector('time[datetime="2026-12-10T05:30:00Z"]')!;
    expect(timeEl).toHaveTextContent("12:30");
    expect(timeEl.getAttribute("title")).toBeTruthy();

    rerender(
      <UiStringsProvider locale="en">
        <SupportChatThread messages={messages} now={FIXED_NOW} />
      </UiStringsProvider>,
    );

    const dividersEn = Array.from(
      container.querySelectorAll('[data-slot="date-divider"]'),
    ).map((el) => el.textContent);
    expect(dividersEn).toEqual(["Dec 1, 2026", "Yesterday", "Today"]);
  });

  it("hiện tệp đính kèm dạng chip bấm được và tin Kết luận nổi bật", () => {
    const onDownload = vi.fn();
    const messages: SupportChatMessage[] = [
      {
        id: "f1",
        side: "other",
        authorLabel: "Học viên",
        sentAt: "2026-12-10T03:00:00Z",
        text: "Đính kèm biên lai.",
        attachments: [
          { id: "a1", name: "bien-lai.pdf", onDownload },
          { id: "a2", name: "man-hinh.png", onDownload },
        ],
      },
      {
        id: "c1",
        side: "self",
        authorLabel: "Nhân viên hỗ trợ",
        sentAt: "2026-12-10T03:01:00Z",
        text: "Đã cấp lại quyền làm bài cho tài khoản của bạn.",
        tone: "conclusion",
      },
    ];

    const { container } = render(
      <SupportChatThread messages={messages} now={FIXED_NOW} />,
    );

    const pdfButton = screen.getByRole("button", { name: "bien-lai.pdf" });
    fireEvent.click(pdfButton);
    expect(onDownload).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "man-hinh.png" })).toHaveAttribute(
      "title",
      "man-hinh.png",
    );

    const conclusion = container.querySelector('[data-tone="conclusion"]') as HTMLElement;
    expect(conclusion).toBeInTheDocument();
    expect(within(conclusion).getByText("Kết luận")).toBeVisible();
    expect(
      within(conclusion).getByText("Đã cấp lại quyền làm bài cho tài khoản của bạn."),
    ).toBeVisible();
  });

  it("hiện trạng thái rỗng gọn, slot composer và đạt tiêu chuẩn trợ năng (role=log + axe)", async () => {
    const { container, rerender } = render(
      <SupportChatThread
        messages={[]}
        composer={<button type="button">Gửi tin</button>}
      />,
    );

    const log = screen.getByRole("log", { name: "Nội dung trao đổi hỗ trợ" });
    expect(log).toHaveAttribute("aria-live", "polite");
    expect(screen.getByText("Chưa có tin nhắn nào")).toBeVisible();
    expect(screen.getByRole("button", { name: "Gửi tin" })).toBeVisible();

    rerender(
      <SupportChatThread
        messages={[
          {
            id: "a11y-1",
            side: "other",
            authorLabel: "Học viên",
            sentAt: "2026-12-10T03:00:00Z",
            text: "Xin chào",
          },
          {
            id: "a11y-2",
            side: "self",
            authorLabel: "Nhân viên hỗ trợ",
            sentAt: "2026-12-10T03:01:00Z",
            text: "Chào bạn",
            tone: "conclusion",
          },
        ]}
        now={FIXED_NOW}
        composer={<button type="button">Gửi tin</button>}
      />,
    );

    const results = await axe.run(container);
    expect(results.violations).toEqual([]);
  });

  it("hiện lưới ảnh 2 cột với +N khi quá 4 ảnh, thẻ PDF, và mở lightbox khi bấm tệp", async () => {
    vi.spyOn(URL, "createObjectURL").mockImplementation(() => "blob:thumb");
    vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => {});

    const imgLoad = vi.fn().mockResolvedValue(new Blob(["img"], { type: "image/png" }));
    const pdfLoad = vi.fn().mockResolvedValue(new Blob(["%PDF"], { type: "application/pdf" }));

    const messages: SupportChatMessage[] = [
      {
        id: "gallery-1",
        side: "other",
        authorLabel: "Học viên",
        sentAt: "2026-12-10T03:00:00Z",
        text: "Gửi 5 ảnh và 1 PDF.",
        attachments: [
          { id: "i1", name: "a1.png", load: imgLoad },
          { id: "i2", name: "a2.png", load: imgLoad },
          { id: "i3", name: "a3.png", load: imgLoad },
          { id: "i4", name: "a4.png", load: imgLoad },
          { id: "i5", name: "a5.png", load: imgLoad },
          { id: "p1", name: "bien-lai.pdf", sizeBytes: 1_258_291, load: pdfLoad },
          { id: "pending-1", name: "dang-quet.pdf", previewable: false, load: pdfLoad },
        ],
      },
    ];

    const { container } = render(
      <SupportChatThread messages={messages} now={FIXED_NOW} />,
    );

    const grid = container.querySelector('[data-slot="chat-image-grid"]')!;
    expect(grid).toHaveClass("grid-cols-2");
    expect(grid).toHaveTextContent("+1");
    expect(screen.queryByRole("button", { name: "a5.png" })).toBeNull();

    // PDF card shows formatted size and opens lightbox on click
    const pdfBtn = screen.getByRole("button", { name: "bien-lai.pdf" });
    expect(pdfBtn).toHaveTextContent("PDF");
    expect(pdfBtn).toHaveTextContent("1,2 MB");

    // Not-ready attachment is disabled and does not open preview
    expect(screen.getByRole("button", { name: "dang-quet.pdf" })).toBeDisabled();

    fireEvent.click(pdfBtn);
    await waitFor(() => {
      expect(screen.getByRole("dialog", { name: "bien-lai.pdf" })).toBeInTheDocument();
    });
    expect(pdfLoad).toHaveBeenCalledTimes(1);
  });
});
