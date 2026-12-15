import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { UiStringsProvider } from "../ui-strings";
import {
  getCoverFrameSpec,
  getCoverPreviewSpecs,
  IMAGE_POSITION_MESSAGES_EN,
  IMAGE_POSITION_MESSAGES_VI,
} from "./messages";

describe("ImagePositionEditor lazy loading", () => {
  it("lazy loads real editor body module only when opened for the first time and shares UiStringsProvider context (R1-6, R2-1)", async () => {
    const bodyModuleEvaluated = vi.fn();
    vi.doMock("./image-position-editor-body", async (importOriginal) => {
      bodyModuleEvaluated();
      return await importOriginal<typeof import("./image-position-editor-body")>();
    });

    const { ImagePositionEditor } = await import("./image-position-editor");
    expect(bodyModuleEvaluated).toHaveBeenCalledTimes(0);

    function LazyHarness() {
      const [open, setOpen] = useState(false);
      const [locale, setLocale] = useState<"vi" | "en">("vi");
      const messages = locale === "en" ? IMAGE_POSITION_MESSAGES_EN : IMAGE_POSITION_MESSAGES_VI;
      return (
        <UiStringsProvider locale={locale}>
          <button type="button" onClick={() => setOpen((v) => !v)}>
            Toggle
          </button>
          <button type="button" onClick={() => setLocale((l) => (l === "vi" ? "en" : "vi"))}>
            Switch locale
          </button>
          <ImagePositionEditor
            open={open}
            src="/cover-wide.jpg"
            frame={getCoverFrameSpec(messages)}
            previews={getCoverPreviewSpecs(messages)}
            value={null}
            onSave={vi.fn()}
            onCancel={() => setOpen(false)}
          />
        </UiStringsProvider>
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

    await userEvent.click(screen.getByRole("button", { name: "Switch locale" }));
    await userEvent.click(screen.getByRole("button", { name: "Toggle" }));
    await screen.findByRole("dialog", { name: "Adjust cover image" });
    expect(bodyModuleEvaluated).toHaveBeenCalledTimes(1);
  });
});
