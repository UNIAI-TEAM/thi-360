import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { Attachments, type Attachment } from "./attachments";
import type { SupportApi } from "./submission";

function stubReducedMotion(reduced: boolean) {
  vi.stubGlobal(
    "matchMedia",
    vi.fn((query: string) => ({
      matches: query === "(prefers-reduced-motion: reduce)" ? reduced : false,
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  );
}

function makeApi(): SupportApi {
  return {
    removeMySupportUpload: vi.fn().mockResolvedValue(undefined),
    putMySupportUpload: vi.fn(),
    getMySupportUpload: vi.fn(),
  } as unknown as SupportApi;
}

describe("Attachments · chuyển động dồn chỗ khi xóa (UNI-3089)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("bọc con trực tiếp trơn trong .student-list-item và gắn data-removing trước khi xóa", async () => {
    stubReducedMotion(false);
    const user = userEvent.setup();
    const api = makeApi();
    const update = vi.fn();
    const files: Attachment[] = [{ key: "k1", name: "bien-lai.pdf", state: "READY", fileId: "f1" }];

    const { container } = renderWithProviders(
      <Attachments
        api={api}
        intentKey="intent-1"
        files={files}
        update={update}
        authorize={async () => {}}
        disabled={false}
        onBusy={() => {}}
        denied={() => {}}
      />,
    );

    const item = container.querySelector("li.student-list-item");
    expect(item).not.toBeNull();
    // Con trực tiếp của .student-list-item không mang border/padding để grid-template-rows: 0fr co về 0px.
    const directChild = item?.firstElementChild;
    expect(directChild?.tagName).toBe("DIV");
    expect(directChild?.className).toBe("");

    await user.click(screen.getByRole("button", { name: "Bỏ tệp" }));
    await waitFor(() => expect(item).toHaveAttribute("data-removing", "true"));
    await waitFor(() => expect(update).toHaveBeenCalledWith([]));
  });

  it("bỏ qua độ trễ thu gọn khi prefers-reduced-motion: reduce bật", async () => {
    stubReducedMotion(true);
    const user = userEvent.setup();
    const api = makeApi();
    const update = vi.fn();
    const files: Attachment[] = [{ key: "k1", name: "anh.png", state: "READY", fileId: "f1" }];

    const { container } = renderWithProviders(
      <Attachments
        api={api}
        intentKey="intent-1"
        files={files}
        update={update}
        authorize={async () => {}}
        disabled={false}
        onBusy={() => {}}
        denied={() => {}}
      />,
    );

    const item = container.querySelector("li.student-list-item");
    const timeoutSpy = vi.spyOn(window, "setTimeout");
    await user.click(screen.getByRole("button", { name: "Bỏ tệp" }));
    await waitFor(() => expect(update).toHaveBeenCalledWith([]));
    expect(item).not.toHaveAttribute("data-removing", "true");
    expect(timeoutSpy.mock.calls.some(([, delay]) => delay === 150)).toBe(false);
  });
});

describe("Attachments · bố cục dòng gợi ý đính kèm (UNI-3379)", () => {
  it("đặt bề rộng tối thiểu để dòng gợi ý xuống hàng gọn dưới nút trên màn hẹp mà vẫn giãn ngang trên màn rộng", () => {
    const { container } = renderWithProviders(
      <Attachments
        api={makeApi()}
        intentKey="intent-1"
        files={[]}
        update={() => {}}
        authorize={async () => {}}
        disabled={false}
        onBusy={() => {}}
        denied={() => {}}
      />,
    );

    const hint = container.querySelector("#support-file-hint");
    expect(hint).not.toBeNull();
    expect(hint).toHaveClass("min-w-[min(100%,14rem)]", "flex-1");
    expect(hint).not.toHaveClass("min-w-0");
  });

  it("giữ dòng gợi ý ở sr-only khi dùng dạng khung chat có children", () => {
    const { container } = renderWithProviders(
      <Attachments
        api={makeApi()}
        intentKey="intent-1"
        files={[]}
        update={() => {}}
        authorize={async () => {}}
        disabled={false}
        onBusy={() => {}}
        denied={() => {}}
      >
        <textarea aria-label="Nội dung bổ sung" />
      </Attachments>,
    );

    const hint = container.querySelector("#support-file-hint");
    expect(hint).toHaveClass("sr-only");
  });
});
