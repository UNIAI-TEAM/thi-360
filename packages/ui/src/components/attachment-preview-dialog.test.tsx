import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  AttachmentPreviewDialog,
  type AttachmentPreviewItem,
} from "./attachment-preview-dialog";
import { UiStringsProvider } from "./ui-strings";

let urlCounter = 0;
let createUrlSpy: ReturnType<typeof vi.spyOn>;
let revokeUrlSpy: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  urlCounter = 0;
  createUrlSpy = vi
    .spyOn(URL, "createObjectURL")
    .mockImplementation(() => `blob:test-${++urlCounter}`);
  revokeUrlSpy = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => {});
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("AttachmentPreviewDialog", () => {
  it("mở xem ảnh: hiển thị tiêu đề, zoom, xoay, không đóng khi bấm ảnh, thu hồi URL khi đóng", async () => {
    const onOpenChange = vi.fn();
    const blob = new Blob(["fake-png-bytes"], { type: "image/png" });
    const load = vi.fn().mockResolvedValue(blob);

    const { rerender } = render(
      <AttachmentPreviewDialog
        open
        onOpenChange={onOpenChange}
        name="bien-lai.png"
        mimeType="image/png"
        load={load}
      />,
    );

    const dialog = screen.getByRole("dialog", { name: "bien-lai.png" });
    expect(dialog).toBeInTheDocument();

    const img = await screen.findByRole("img", { name: "bien-lai.png" });
    expect(img).toHaveAttribute("src", "blob:test-1");
    expect(load).toHaveBeenCalledTimes(1);

    // Clicking the image does NOT dismiss the lightbox
    fireEvent.click(img);
    expect(onOpenChange).not.toHaveBeenCalled();

    // Zoom in via button and keyboard, reset via button, double-click toggles 200% <-> 100%
    fireEvent.click(screen.getByRole("button", { name: "Phóng to" }));
    expect(screen.getByRole("button", { name: /Về vừa khung \(125%\)/ })).toBeInTheDocument();

    fireEvent.keyDown(dialog, { key: "0" });
    expect(screen.getByRole("button", { name: /Về vừa khung \(100%\)/ })).toBeInTheDocument();

    fireEvent.doubleClick(img);
    expect(screen.getByRole("button", { name: /Về vừa khung \(200%\)/ })).toBeInTheDocument();

    fireEvent.doubleClick(img);
    expect(screen.getByRole("button", { name: /Về vừa khung \(100%\)/ })).toBeInTheDocument();

    // Rotate 90°
    fireEvent.click(screen.getByRole("button", { name: "Xoay 90°" }));
    expect(img.style.transform).toContain("rotate(90deg)");

    // Click backdrop closes
    const stage = dialog.querySelector('[data-slot="attachment-preview-stage"]')!;
    fireEvent.click(stage);
    expect(onOpenChange).toHaveBeenCalledWith(false);

    // Closing revokes created blob URL
    rerender(
      <AttachmentPreviewDialog
        open={false}
        onOpenChange={onOpenChange}
        name="bien-lai.png"
        mimeType="image/png"
        load={load}
      />,
    );

    await waitFor(() => expect(revokeUrlSpy).toHaveBeenCalledWith("blob:test-1"));
    expect(createUrlSpy).toHaveBeenCalledTimes(1);
  });

  it("gắn data-ink và lớp nền bg-image-plate cho ảnh PNG mực tối trong suốt trên nền lightbox tối", async () => {
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue({
      drawImage: vi.fn(),
      getImageData: vi.fn(
        () =>
          ({
            data: new Uint8ClampedArray([0, 0, 0, 0, 5, 5, 5, 255]),
          }) as unknown as ImageData,
      ),
    } as unknown as CanvasRenderingContext2D);

    const blob = new Blob(["transparent-dark"], { type: "image/png" });
    render(
      <AttachmentPreviewDialog
        open
        onOpenChange={() => {}}
        name="cong-thuc.png"
        mimeType="image/png"
        load={vi.fn().mockResolvedValue(blob)}
      />,
    );

    const img = (await screen.findByRole("img", { name: "cong-thuc.png" })) as HTMLImageElement;
    Object.defineProperty(img, "complete", { value: true, configurable: true });
    Object.defineProperty(img, "naturalWidth", { value: 40, configurable: true });
    Object.defineProperty(img, "naturalHeight", { value: 20, configurable: true });
    fireEvent.load(img);

    expect(img).toHaveAttribute("data-ink", "dark");
    expect(img.className).toContain("data-[ink=dark]:bg-image-plate");
    expect(img.className).toContain("data-[ink=mixed]:bg-image-plate");
  });

  it("mở xem PDF bằng iframe từ blob URL, hỗ trợ mở tab mới và thu hồi URL khi đóng", async () => {
    const openSpy = vi.spyOn(window, "open").mockImplementation(() => null);
    const pdfBlob = new Blob(["%PDF-1.4"], { type: "application/pdf" });
    const load = vi.fn().mockResolvedValue(pdfBlob);

    const { rerender } = render(
      <AttachmentPreviewDialog
        open
        onOpenChange={() => {}}
        name="hoa-don.pdf"
        mimeType="application/pdf"
        load={load}
      />,
    );

    expect(screen.getByRole("dialog", { name: "hoa-don.pdf" })).toBeInTheDocument();

    await waitFor(() => {
      const iframe = document.querySelector('iframe[title="hoa-don.pdf"]');
      expect(iframe).toBeInTheDocument();
      expect(iframe).toHaveAttribute("src", "blob:test-1");
    });

    // Image-only zoom/rotate controls are hidden for PDF
    expect(screen.queryByRole("button", { name: "Phóng to" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Xoay 90°" })).toBeNull();

    // Open in new tab
    fireEvent.click(screen.getByRole("button", { name: "Mở tab mới" }));
    expect(openSpy).toHaveBeenCalledWith("blob:test-1", "_blank", "noopener,noreferrer");

    rerender(
      <AttachmentPreviewDialog
        open={false}
        onOpenChange={() => {}}
        name="hoa-don.pdf"
        mimeType="application/pdf"
        load={load}
      />,
    );
    await waitFor(() => expect(revokeUrlSpy).toHaveBeenCalledWith("blob:test-1"));
  });

  it("chuyển tệp trước/sau bằng nút, phím mũi tên và dải thumbnail khi có nhiều tệp", async () => {
    const items: AttachmentPreviewItem[] = [
      {
        id: "1",
        name: "anh-1.png",
        mimeType: "image/png",
        load: vi.fn().mockResolvedValue(new Blob(["1"], { type: "image/png" })),
      },
      {
        id: "2",
        name: "tai-lieu.pdf",
        mimeType: "application/pdf",
        load: vi.fn().mockResolvedValue(new Blob(["%PDF"], { type: "application/pdf" })),
      },
      {
        id: "3",
        name: "anh-2.jpg",
        mimeType: "image/jpeg",
        load: vi.fn().mockResolvedValue(new Blob(["3"], { type: "image/jpeg" })),
      },
    ];

    render(
      <AttachmentPreviewDialog open onOpenChange={() => {}} items={items} />,
    );

    const dialog = screen.getByRole("dialog", { name: "anh-1.png" });
    expect(await screen.findByRole("img", { name: "anh-1.png" })).toBeInTheDocument();
    expect(dialog).toHaveTextContent("1 / 3");

    // Navigate with ArrowRight to PDF
    fireEvent.keyDown(dialog, { key: "ArrowRight" });
    await waitFor(() => {
      expect(screen.getByRole("dialog", { name: "tai-lieu.pdf" })).toBeInTheDocument();
    });
    expect(dialog).toHaveTextContent("2 / 3");

    // Navigate via thumbnail strip to 3rd file
    fireEvent.click(screen.getByRole("button", { name: "anh-2.jpg" }));
    expect(await screen.findByRole("img", { name: "anh-2.jpg" })).toBeInTheDocument();
    expect(dialog).toHaveTextContent("3 / 3");

    // Navigate back via Previous button
    fireEvent.click(screen.getByRole("button", { name: "Tệp trước" }));
    await waitFor(() => {
      expect(screen.getByRole("dialog", { name: "tai-lieu.pdf" })).toBeInTheDocument();
    });
  });

  it("hiện lỗi thân thiện không lộ mã lỗi khi tải thất bại và cho phép Thử lại", async () => {
    const load = vi
      .fn<() => Promise<Blob>>()
      .mockRejectedValueOnce(new Error("HTTP 500 internal SQL trace"))
      .mockResolvedValueOnce(new Blob(["ok"], { type: "image/png" }));

    render(
      <UiStringsProvider locale="en">
        <AttachmentPreviewDialog
          open
          onOpenChange={() => {}}
          name="evidence.png"
          mimeType="image/png"
          load={load}
        />
      </UiStringsProvider>,
    );

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Could not open this file.");
    expect(alert).not.toHaveTextContent("500");
    expect(alert).not.toHaveTextContent("SQL");

    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByRole("img", { name: "evidence.png" })).toBeInTheDocument();
    expect(load).toHaveBeenCalledTimes(2);
  });
});
