import { readFileSync } from "node:fs";
import path from "node:path";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import axe from "axe-core";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { UiStringsProvider } from "../ui-strings";
import { ImagePositionEditor } from "./image-position-editor";
import {
  getAvatarFrameSpec,
  getAvatarPreviewSpecs,
  getCoverFrameSpec,
  getCoverPreviewSpecs,
  IMAGE_POSITION_MESSAGES_EN,
  IMAGE_POSITION_MESSAGES_VI,
} from "./messages";
import type { FocusPoint } from "./position-math";

function mockImageAndFrameSizes(
  dialog: HTMLElement,
  natural: { width: number; height: number },
  frameSizes: Record<string, { width: number; height: number }>,
) {
  for (const [id, size] of Object.entries(frameSizes)) {
    const frame = dialog.querySelector(`[data-focus-frame="${id}"]`) as HTMLElement | null;
    if (!frame) continue;
    const rect = {
      x: 0,
      y: 0,
      top: 0,
      left: 0,
      right: size.width,
      bottom: size.height,
      width: size.width,
      height: size.height,
      toJSON: () => ({}),
    } as DOMRect;
    frame.getBoundingClientRect = () => rect;
    const img = frame.querySelector("img") as HTMLImageElement | null;
    if (img) {
      Object.defineProperty(img, "naturalWidth", { value: natural.width, configurable: true });
      Object.defineProperty(img, "naturalHeight", { value: natural.height, configurable: true });
      img.getBoundingClientRect = () => rect;
      fireEvent.load(img);
    }
  }
}

const COVER_FRAME_SIZES = {
  "cover-main": { width: 320, height: 180 },
  storefront: { width: 205, height: 100 },
  detail: { width: 320, height: 120 },
  myExams: { width: 160, height: 90 },
};

describe("ImagePositionEditor", () => {
  it("opens with focus on main frame, drags within 0..1, updates all 3 cover previews, and keeps x/y on 2:1 image", async () => {
    const onSave = vi.fn();
    const onCancel = vi.fn();
    render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={null}
          onSave={onSave}
          onCancel={onCancel}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
    expect(dialog).toHaveClass("max-w-[720px]");

    const mainFrame = dialog.querySelector('[data-focus-frame="cover-main"]') as HTMLElement;
    await waitFor(() => expect(mainFrame).toHaveFocus());

    mockImageAndFrameSizes(dialog, { width: 2000, height: 1000 }, COVER_FRAME_SIZES);

    expect(screen.getByText("Thẻ cửa hàng")).toBeInTheDocument();
    expect(screen.getByText("Đầu trang chi tiết")).toBeInTheDocument();
    expect(screen.getByText("Bài thi của tôi")).toBeInTheDocument();

    fireEvent.pointerDown(mainFrame, { pointerId: 1, clientX: 100, clientY: 50 });
    fireEvent.pointerMove(mainFrame, { pointerId: 1, clientX: 84, clientY: 80 });
    fireEvent.pointerUp(mainFrame, { pointerId: 1 });

    const previewImgs = dialog.querySelectorAll('[data-preview-frame] img');
    expect(previewImgs).toHaveLength(3);
    for (const img of previewImgs) {
      expect(img).toHaveStyle({ objectPosition: "90% 50%" });
    }

    const detailFrame = dialog.querySelector('[data-focus-frame="detail"]') as HTMLElement;
    fireEvent.pointerDown(detailFrame, { pointerId: 2, clientX: 100, clientY: 60 });
    fireEvent.pointerMove(detailFrame, { pointerId: 2, clientX: 140, clientY: 70 });
    fireEvent.pointerUp(detailFrame, { pointerId: 2 });

    expect(mainFrame.querySelector("img")).toHaveStyle({ objectPosition: "90% 25%" });
    for (const img of previewImgs) {
      expect(img).toHaveStyle({ objectPosition: "90% 25%" });
    }

    fireEvent.pointerDown(mainFrame, { pointerId: 3, clientX: 100, clientY: 50 });
    fireEvent.pointerMove(mainFrame, { pointerId: 3, clientX: 500, clientY: 50 });
    fireEvent.pointerUp(mainFrame, { pointerId: 3 });
    expect(mainFrame.querySelector("img")).toHaveStyle({ objectPosition: "0% 25%" });
  });

  it("16:9 cover image does not drift when dragged in main frame and only exposes vertical slider", async () => {
    render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-16-9.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.15 }}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog");
    mockImageAndFrameSizes(dialog, { width: 1600, height: 900 }, COVER_FRAME_SIZES);

    expect(screen.queryByRole("slider", { name: "Vị trí ngang" })).toBeNull();
    expect(screen.getByRole("slider", { name: "Vị trí dọc" })).toBeInTheDocument();

    const mainFrame = dialog.querySelector('[data-focus-frame="cover-main"]') as HTMLElement;
    fireEvent.pointerDown(mainFrame, { pointerId: 1, clientX: 50, clientY: 50 });
    fireEvent.pointerMove(mainFrame, { pointerId: 1, clientX: 120, clientY: 120 });
    fireEvent.pointerUp(mainFrame, { pointerId: 1 });

    expect(mainFrame.querySelector("img")).toHaveStyle({ objectPosition: "50% 15%" });
  });

  it("avatar mode renders circular main frame with 112 px and 32 px previews", async () => {
    render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/avatar-portrait.jpg"
          frame={getAvatarFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getAvatarPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.2 }}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockImageAndFrameSizes(
      dialog,
      { width: 600, height: 1200 },
      { "avatar-main": { width: 300, height: 300 } },
    );

    const cardPreview = dialog.querySelector('[data-preview-frame="profileCard"]') as HTMLElement;
    const headerPreview = dialog.querySelector('[data-preview-frame="header"]') as HTMLElement;
    expect(cardPreview).toHaveStyle({ width: "112px", height: "112px" });
    expect(headerPreview).toHaveStyle({ width: "32px", height: "32px" });
    expect(cardPreview.querySelector("img")).toHaveStyle({ objectPosition: "50% 20%" });
    expect(headerPreview.querySelector("img")).toHaveStyle({ objectPosition: "50% 20%" });

    expect(screen.queryByRole("slider", { name: "Vị trí ngang" })).toBeNull();
    expect(screen.getByRole("slider", { name: "Vị trí dọc" })).toBeInTheDocument();
  });

  it("keyboard controls sliders (Arrow, PageUp/PageDown, Home/End), frame arrows, Center, live status, and zero-overflow fit state", async () => {
    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.3, y: 0.5 }}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog");
    mockImageAndFrameSizes(dialog, { width: 2000, height: 1000 }, COVER_FRAME_SIZES);

    const sliderX = screen.getByRole("slider", { name: "Vị trí ngang" });
    expect(sliderX).toHaveAttribute("aria-valuemin", "0");
    expect(sliderX).toHaveAttribute("aria-valuemax", "100");
    expect(sliderX).toHaveAttribute("aria-valuenow", "30");
    expect(sliderX).toHaveAttribute("aria-valuetext", "Ngang 30%");
    expect(sliderX.className).toContain("pointer-coarse:min-h-11");

    fireEvent.keyDown(sliderX, { key: "ArrowRight" });
    expect(sliderX).toHaveAttribute("aria-valuenow", "31");
    expect(sliderX).toHaveAttribute("aria-valuetext", "Ngang 31%");

    fireEvent.keyDown(sliderX, { key: "PageUp" });
    expect(sliderX).toHaveAttribute("aria-valuenow", "41");

    fireEvent.keyDown(sliderX, { key: "PageDown" });
    expect(sliderX).toHaveAttribute("aria-valuenow", "31");

    fireEvent.keyDown(sliderX, { key: "Home" });
    expect(sliderX).toHaveAttribute("aria-valuenow", "0");

    fireEvent.keyDown(sliderX, { key: "End" });
    expect(sliderX).toHaveAttribute("aria-valuenow", "100");

    const mainFrame = dialog.querySelector('[data-focus-frame="cover-main"]') as HTMLElement;
    fireEvent.keyDown(mainFrame, { key: "ArrowRight" });
    expect(sliderX).toHaveAttribute("aria-valuenow", "99");

    const status = dialog.querySelector('[role="status"]') as HTMLElement;
    expect(status.textContent).toContain("99%");

    await userEvent.click(screen.getByRole("button", { name: "Căn giữa" }));
    expect(sliderX).toHaveAttribute("aria-valuenow", "50");
    expect(status.textContent).toContain("Đã căn giữa");

    rerender(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/avatar-square.jpg"
          frame={getAvatarFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getAvatarPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={null}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const avatarDialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    mockImageAndFrameSizes(
      avatarDialog,
      { width: 512, height: 512 },
      { "avatar-main": { width: 300, height: 300 } },
    );

    expect(screen.queryByRole("slider")).toBeNull();
    expect(screen.queryByRole("button", { name: "Căn giữa" })).toBeNull();
    expect(screen.getAllByText("Ảnh đã vừa khung, không cần chỉnh thêm.").length).toBeGreaterThan(0);
    expect(screen.queryByText("Kéo để đổi vị trí")).toBeNull();
  });

  it("save cancel rounds focus to 3 decimals, restores focus to Adjust on cancel/Esc, and locks while saving", async () => {
    const onSave = vi.fn();
    function Harness() {
      const [open, setOpen] = useState(false);
      const [focus, setFocus] = useState<FocusPoint | null>({ x: 0.33333, y: 0.66667 });
      return (
        <UiStringsProvider locale="vi">
          <button type="button" onClick={() => setOpen(true)}>
            Điều chỉnh
          </button>
          <ImagePositionEditor
            open={open}
            src="/cover-wide.jpg"
            frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
            previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
            value={focus}
            onSave={(next) => {
              onSave(next);
              setFocus(next);
              setOpen(false);
            }}
            onCancel={() => setOpen(false)}
          />
        </UiStringsProvider>
      );
    }

    render(<Harness />);
    const adjustButton = screen.getByRole("button", { name: "Điều chỉnh" });
    await userEvent.click(adjustButton);
    const dialog = await screen.findByRole("dialog");
    mockImageAndFrameSizes(dialog, { width: 2000, height: 1000 }, COVER_FRAME_SIZES);

    await userEvent.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(onSave).not.toHaveBeenCalled();
    await waitFor(() => expect(adjustButton).toHaveFocus());

    await userEvent.click(adjustButton);
    await screen.findByRole("dialog");
    await userEvent.click(screen.getByRole("button", { name: "Hủy" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(onSave).not.toHaveBeenCalled();
    await waitFor(() => expect(adjustButton).toHaveFocus());

    await userEvent.click(adjustButton);
    await screen.findByRole("dialog");
    const overlay = document.querySelector('[data-state="open"].bg-overlay') as HTMLElement;
    expect(overlay).not.toBeNull();
    await userEvent.click(overlay);
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(onSave).not.toHaveBeenCalled();
    await waitFor(() => expect(adjustButton).toHaveFocus());

    await userEvent.click(adjustButton);
    await screen.findByRole("dialog");
    await userEvent.click(screen.getByRole("button", { name: "Lưu" }));
    expect(onSave).toHaveBeenCalledWith({ x: 0.333, y: 0.667 });
    await waitFor(() => expect(adjustButton).toHaveFocus());
  });

  it("save cancel blocks Esc, Cancel, and duplicate Save clicks while saving", async () => {
    let resolveSave!: () => void;
    const onSave = vi.fn(
      () =>
        new Promise<void>((resolve) => {
          resolveSave = resolve;
        }),
    );
    const onCancel = vi.fn();

    render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/avatar-portrait.jpg"
          frame={getAvatarFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getAvatarPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.25 }}
          onSave={onSave}
          onCancel={onCancel}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog");
    mockImageAndFrameSizes(
      dialog,
      { width: 600, height: 1200 },
      { "avatar-main": { width: 300, height: 300 } },
    );

    const saveBtn = screen.getByRole("button", { name: "Lưu" });
    await userEvent.click(saveBtn);
    expect(onSave).toHaveBeenCalledTimes(1);
    expect(saveBtn).toHaveAttribute("aria-busy", "true");
    expect(screen.getByText("Đang lưu vị trí ảnh…")).toBeInTheDocument();

    fireEvent.click(saveBtn);
    expect(onSave).toHaveBeenCalledTimes(1);

    await userEvent.keyboard("{Escape}");
    expect(onCancel).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Hủy" })).toBeDisabled();

    resolveSave();
    await waitFor(() => expect(saveBtn).not.toHaveAttribute("aria-busy", "true"));
  });

  it("lazy loads real editor body module only when opened for the first time (R1-6)", async () => {
    vi.resetModules();
    const bodyModuleEvaluated = vi.fn();
    vi.doMock("./image-position-editor-body", async (importOriginal) => {
      bodyModuleEvaluated();
      return await importOriginal<typeof import("./image-position-editor-body")>();
    });

    try {
      const [{ ImagePositionEditor: FreshImagePositionEditor }, { UiStringsProvider: FreshUiStringsProvider }] =
        await Promise.all([import("./image-position-editor"), import("../ui-strings")]);

      function LazyHarness() {
        const [open, setOpen] = useState(false);
        return (
          <FreshUiStringsProvider locale="vi">
            <button type="button" onClick={() => setOpen((v) => !v)}>
              Toggle
            </button>
            <FreshImagePositionEditor
              open={open}
              src="/cover-wide.jpg"
              frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
              previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
              value={null}
              onSave={vi.fn()}
              onCancel={() => setOpen(false)}
            />
          </FreshUiStringsProvider>
        );
      }

      render(<LazyHarness />);
      expect(bodyModuleEvaluated).toHaveBeenCalledTimes(0);
      expect(screen.queryByRole("dialog")).toBeNull();

      await userEvent.click(screen.getByRole("button", { name: "Toggle" }));
      await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
      expect(bodyModuleEvaluated).toHaveBeenCalledTimes(1);

      await userEvent.keyboard("{Escape}");
      expect(screen.queryByRole("dialog")).toBeNull();

      await userEvent.click(screen.getByRole("button", { name: "Toggle" }));
      await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
      expect(bodyModuleEvaluated).toHaveBeenCalledTimes(1);
    } finally {
      vi.doUnmock("./image-position-editor-body");
      vi.resetModules();
    }
  });

  it("renders cleanly in English locale and passes axe accessibility audit", async () => {
    render(
      <UiStringsProvider locale="en">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_EN)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_EN)}
          value={{ x: 0.4, y: 0.5 }}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog", { name: "Adjust cover image" });
    mockImageAndFrameSizes(dialog, { width: 2000, height: 1000 }, COVER_FRAME_SIZES);

    expect(screen.getByRole("slider", { name: "Horizontal position" })).toHaveAttribute(
      "aria-valuetext",
      "Horizontal 40%",
    );
    expect(screen.getByRole("button", { name: "Center" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save" })).toBeInTheDocument();

    const results = await axe.run(dialog);
    expect(results.violations).toEqual([]);
  });

  it("supports inline error retry, lockedNotice state, coarse touch targets, and reduced motion classes", async () => {
    const onCancel = vi.fn();
    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/avatar-portrait.jpg"
          frame={getAvatarFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getAvatarPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.3 }}
          error="Chưa lưu được vị trí ảnh."
          onSave={vi.fn()}
          onCancel={onCancel}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog");
    mockImageAndFrameSizes(
      dialog,
      { width: 600, height: 1200 },
      { "avatar-main": { width: 300, height: 300 } },
    );
    expect(screen.getByRole("alert")).toHaveTextContent("Chưa lưu được vị trí ảnh.");
    expect(screen.getByRole("button", { name: "Lưu" }).className).toContain("pointer-coarse:min-h-11");
    expect(dialog.className).toContain("motion-safe:data-[state=open]:animate-dialog-in");

    rerender(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/avatar-portrait.jpg"
          frame={getAvatarFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getAvatarPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.3 }}
          lockedNotice="Ảnh đại diện vừa được đổi ở nơi khác."
          onSave={vi.fn()}
          onCancel={onCancel}
        />
      </UiStringsProvider>,
    );

    expect(screen.getByRole("alert")).toHaveTextContent("Ảnh đại diện vừa được đổi ở nơi khác.");
    expect(screen.queryByRole("button", { name: "Lưu" })).toBeNull();
    expect(screen.queryByRole("slider")).toBeNull();
    const closeBtns = screen.getAllByRole("button", { name: "Đóng" });
    await userEvent.click(closeBtns[closeBtns.length - 1]!);
    expect(onCancel).toHaveBeenCalledTimes(1);
  });

  it("keeps edited x and y draft across equivalent value rerender and error retry (R1-1)", async () => {
    const onSave = vi.fn();
    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.5 }}
          onSave={onSave}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
    mockImageAndFrameSizes(dialog, { width: 2000, height: 1000 }, COVER_FRAME_SIZES);

    const mainFrame = dialog.querySelector('[data-focus-frame="cover-main"]') as HTMLElement;
    const detailFrame = dialog.querySelector('[data-focus-frame="detail"]') as HTMLElement;

    fireEvent.pointerDown(mainFrame, { pointerId: 1, clientX: 100, clientY: 50 });
    fireEvent.pointerMove(mainFrame, { pointerId: 1, clientX: 84, clientY: 50 });
    fireEvent.pointerUp(mainFrame, { pointerId: 1 });

    fireEvent.pointerDown(detailFrame, { pointerId: 2, clientX: 100, clientY: 60 });
    fireEvent.pointerMove(detailFrame, { pointerId: 2, clientX: 100, clientY: 70 });
    fireEvent.pointerUp(detailFrame, { pointerId: 2 });

    expect(mainFrame.querySelector("img")).toHaveStyle({ objectPosition: "90% 25%" });

    rerender(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.5 }}
          error="Chưa lưu được vị trí ảnh."
          onSave={onSave}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    expect(screen.getByRole("alert")).toHaveTextContent("Chưa lưu được vị trí ảnh.");
    expect(mainFrame.querySelector("img")).toHaveStyle({ objectPosition: "90% 25%" });

    await userEvent.click(screen.getByRole("button", { name: "Lưu" }));
    expect(onSave).toHaveBeenCalledWith({ x: 0.9, y: 0.25 });
  });

  it("cancels drag while saving, requires fresh drag after unlock, and ignores secondary pointerId (R1-2)", async () => {
    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.5 }}
          saving={false}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
    mockImageAndFrameSizes(dialog, { width: 2000, height: 1000 }, COVER_FRAME_SIZES);

    const mainFrame = dialog.querySelector('[data-focus-frame="cover-main"]') as HTMLElement;
    const mainImg = mainFrame.querySelector("img") as HTMLImageElement;

    fireEvent.pointerDown(mainFrame, { pointerId: 1, clientX: 100, clientY: 50 });

    rerender(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.5 }}
          saving
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    fireEvent.pointerMove(mainFrame, { pointerId: 1, clientX: 84, clientY: 50 });
    expect(mainImg).toHaveStyle({ objectPosition: "50% 50%" });

    rerender(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={{ x: 0.5, y: 0.5 }}
          saving={false}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    fireEvent.pointerMove(mainFrame, { pointerId: 1, clientX: 84, clientY: 50 });
    expect(mainImg).toHaveStyle({ objectPosition: "50% 50%" });

    fireEvent.pointerDown(mainFrame, { pointerId: 1, clientX: 100, clientY: 50 });
    fireEvent.pointerDown(mainFrame, { pointerId: 2, clientX: 200, clientY: 50 });
    fireEvent.pointerMove(mainFrame, { pointerId: 2, clientX: 180, clientY: 50 });
    fireEvent.pointerUp(mainFrame, { pointerId: 2 });
    expect(mainImg).toHaveStyle({ objectPosition: "50% 50%" });

    fireEvent.pointerMove(mainFrame, { pointerId: 1, clientX: 84, clientY: 50 });
    fireEvent.pointerUp(mainFrame, { pointerId: 1 });
    expect(mainImg).toHaveStyle({ objectPosition: "90% 50%" });
  });

  it("overlay badges use opaque DESIGN.md token pairs meeting WCAG AA 4.5:1 on white and black photos in light and dark themes (R1-4)", async () => {
    const tokensCss = readFileSync(
      path.resolve(import.meta.dirname, "../../styles/tokens.css"),
      "utf8",
    );

    function parseCssBlock(selector: string): Map<string, string> {
      const start = tokensCss.indexOf(selector);
      expect(start).toBeGreaterThanOrEqual(0);
      const open = tokensCss.indexOf("{", start);
      const close = tokensCss.indexOf("}", open);
      const vars = new Map<string, string>();
      for (const match of tokensCss.slice(open + 1, close).matchAll(/(--[\w-]+)\s*:\s*([^;]+);/g)) {
        vars.set(match[1]!, match[2]!.trim());
      }
      return vars;
    }

    const lightVars = parseCssBlock("@theme static");
    const darkVars = parseCssBlock('[data-theme="dark"]');

    function resolveToken(name: string, theme: "light" | "dark"): string {
      const val = (theme === "dark" ? darkVars.get(name) : lightVars.get(name)) ?? lightVars.get(name);
      expect(val, `missing token ${name}`).toBeDefined();
      return val!;
    }

    function parseRgba(raw: string): [number, number, number, number] {
      const hex = /^#([0-9a-f]{6})$/i.exec(raw);
      if (hex) {
        const h = hex[1]!;
        return [
          parseInt(h.slice(0, 2), 16),
          parseInt(h.slice(2, 4), 16),
          parseInt(h.slice(4, 6), 16),
          1,
        ];
      }
      const rgb = /^rgb\(\s*(\d+)\s+(\d+)\s+(\d+)(?:\s*\/\s*([\d.]+))?\s*\)$/i.exec(raw);
      if (rgb) {
        return [Number(rgb[1]), Number(rgb[2]), Number(rgb[3]), rgb[4] ? Number(rgb[4]) : 1];
      }
      throw new Error(`Unsupported token color format: ${raw}`);
    }

    function luminance([r, g, b]: [number, number, number]): number {
      const [rl, gl, bl] = [r, g, b].map((channel) => {
        const s = channel / 255;
        return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
      }) as [number, number, number];
      return 0.2126 * rl + 0.7152 * gl + 0.0722 * bl;
    }

    function composite(
      [r, g, b, a]: [number, number, number, number],
      [pr, pg, pb]: [number, number, number],
    ): [number, number, number] {
      return [r * a + pr * (1 - a), g * a + pg * (1 - a), b * a + pb * (1 - a)];
    }

    function contrast(a: [number, number, number], b: [number, number, number]): number {
      const [l1, l2] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
      return (l1 + 0.05) / (l2 + 0.05);
    }

    render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={null}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
    mockImageAndFrameSizes(dialog, { width: 2000, height: 1000 }, COVER_FRAME_SIZES);

    const badges = [
      { name: "standardFrameBadge", el: screen.getByText("Khung chuẩn 16 : 9") },
      { name: "dragHint", el: screen.getByText("Kéo để đổi vị trí") },
    ];

    const photos: Array<{ name: string; rgb: [number, number, number] }> = [
      { name: "black", rgb: [0, 0, 0] },
      { name: "white", rgb: [255, 255, 255] },
    ];

    for (const badge of badges) {
      const tokens = badge.el.className.split(/\s+/);
      const bgToken = tokens
        .filter((cls) => cls.startsWith("bg-"))
        .map((cls) => `--color-${cls.slice(3)}`)
        .find((varName) => lightVars.has(varName));
      const fgToken = tokens
        .filter((cls) => cls.startsWith("text-"))
        .map((cls) => `--color-${cls.slice(5)}`)
        .find((varName) => lightVars.has(varName));

      expect(bgToken, `${badge.name} must use a DESIGN.md bg-* color token`).toBeDefined();
      expect(fgToken, `${badge.name} must use a DESIGN.md text-* color token`).toBeDefined();

      for (const theme of ["light", "dark"] as const) {
        const bgRgba = parseRgba(resolveToken(bgToken!, theme));
        const fgRgba = parseRgba(resolveToken(fgToken!, theme));

        for (const photo of photos) {
          const effectiveBg = composite(bgRgba, photo.rgb);
          const ratio = contrast([fgRgba[0], fgRgba[1], fgRgba[2]], effectiveBg);
          expect(
            ratio,
            `${badge.name} (${theme} on ${photo.name}): ${fgToken} on ${bgToken} = ${ratio.toFixed(2)}:1`,
          ).toBeGreaterThanOrEqual(4.5);
        }

        expect(bgRgba[3], `${badge.name} (${theme}) background must be opaque`).toBe(1);
        expect(fgRgba[3], `${badge.name} (${theme}) text must be opaque`).toBe(1);
      }
    }
  });

  it("editor close button reaches 44x44 minimum target size on coarse pointers without changing shared Dialog (R1-5)", async () => {
    render(
      <UiStringsProvider locale="vi">
        <ImagePositionEditor
          open
          src="/cover-wide.jpg"
          frame={getCoverFrameSpec(IMAGE_POSITION_MESSAGES_VI)}
          previews={getCoverPreviewSpecs(IMAGE_POSITION_MESSAGES_VI)}
          value={null}
          onSave={vi.fn()}
          onCancel={vi.fn()}
        />
      </UiStringsProvider>,
    );

    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
    const closeBtn = screen.getByRole("button", { name: "Đóng" });

    expect(dialog.querySelector(":scope > button[aria-label]")).toBe(closeBtn);
    expect(dialog.className).toContain("pointer-coarse:[&>button[aria-label]]:min-h-11");
    expect(dialog.className).toContain("pointer-coarse:[&>button[aria-label]]:min-w-11");
  });
});
