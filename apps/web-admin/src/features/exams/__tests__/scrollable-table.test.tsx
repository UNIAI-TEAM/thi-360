import { act, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { ScrollableTable } from "../components/scrollable-table";

/** UNI-3007: dòng nhắc cuộn theo việc bảng có tràn khung hay không, không theo bề rộng màn hình (bảng 10 vị trí ở 1280). */

const CUE = "Bảng cuộn ngang: vuốt để xem các cột còn lại.";

afterEach(() => {
  vi.unstubAllGlobals();
});

/** jsdom không tính bố cục: đặt tay bề rộng khung và bề rộng nội dung, rồi báo cho `ResizeObserver`. */
function renderFrame() {
  const callbacks: ResizeObserverCallback[] = [];
  vi.stubGlobal(
    "ResizeObserver",
    class {
      constructor(callback: ResizeObserverCallback) {
        callbacks.push(callback);
      }
      observe() {}
      unobserve() {}
      disconnect() {}
    },
  );
  renderWithProviders(
    <ScrollableTable label="Bảng vị trí">
      <table>
        <tbody>
          <tr>
            <td>1</td>
          </tr>
        </tbody>
      </table>
    </ScrollableTable>,
  );
  const region = screen.getByRole("region", { name: "Bảng vị trí" });
  const resize = (clientWidth: number, scrollWidth: number) => {
    Object.defineProperty(region, "clientWidth", { configurable: true, value: clientWidth });
    Object.defineProperty(region, "scrollWidth", { configurable: true, value: scrollWidth });
    act(() => {
      for (const callback of callbacks) callback([], {} as ResizeObserver);
    });
  };
  return { region, cue: screen.getByText(CUE), resize };
}

describe("ScrollableTable", () => {
  it("dòng nhắc cuộn hiện khi và chỉ khi bảng rộng hơn khung, ở mọi bề rộng", () => {
    const { cue, resize } = renderFrame();
    resize(640, 832);
    expect(cue).not.toHaveClass("hidden");
    resize(900, 900);
    expect(cue).toHaveClass("hidden");
    resize(300, 302);
    expect(cue).not.toHaveClass("hidden");
  });

  it("ghi bề rộng phần nhìn thấy của khung cho ô trải hết các cột", () => {
    const { region, resize } = renderFrame();
    resize(358, 720);
    expect(region.style.getPropertyValue("--table-frame-width")).toBe("358px");
    resize(640, 720);
    expect(region.style.getPropertyValue("--table-frame-width")).toBe("640px");
  });
});
