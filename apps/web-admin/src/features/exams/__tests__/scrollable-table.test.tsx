import { act, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import { ScrollableTable } from "../components/scrollable-table";
import { MatrixDistributionBlock } from "../subject-forms/matrix-distribution-block";
import { subjectFormFor } from "../subject-forms/registry";
import type { ExamSection } from "../types";

/** UNI-3007: dòng nhắc cuộn theo việc bảng có tràn khung hay không, không theo bề rộng màn hình (bảng 10 vị trí ở 1280). */

const CUE = "Bảng cuộn ngang: vuốt để xem các cột còn lại.";
const CUE_EN = "The table scrolls sideways: swipe to see the other columns.";

afterEach(() => {
  vi.unstubAllGlobals();
});

function installResizeObserver() {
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
  const trigger = (region: HTMLElement, clientWidth: number, scrollWidth: number) => {
    Object.defineProperty(region, "clientWidth", { configurable: true, value: clientWidth });
    Object.defineProperty(region, "scrollWidth", { configurable: true, value: scrollWidth });
    act(() => {
      for (const callback of callbacks) callback([], {} as ResizeObserver);
    });
  };
  return trigger;
}

/** jsdom không tính bố cục: đặt tay bề rộng khung và bề rộng nội dung, rồi báo cho `ResizeObserver`. */
function renderFrame() {
  const trigger = installResizeObserver();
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
  const resize = (clientWidth: number, scrollWidth: number) => trigger(region, clientWidth, scrollWidth);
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

describe("MatrixDistributionBlock vùng cuộn bảng truy cập được", () => {
  const section: ExamSection = {
    id: "sec-1",
    subjectCode: "TOAN",
    questionCount: 40,
    knowledgeScope: null,
    answerQuotas: null,
    matrix: null,
    choiceGroup: null,
    blocks: [],
  };
  const axes = {
    grades: reference.grades.map((grade) => grade.code),
    difficulties: reference.difficulties.map((item) => item.code),
  };
  const labels = {
    grade: (code: string) => code,
    difficulty: (code: string) => code,
  };
  const raw = {
    get: () => null,
    hasPrefix: () => false,
    set: () => {},
    clear: () => {},
  };

  it.each([
    ["vi", "Bảng khối lớp", "Bảng độ khó", CUE],
    ["en", "Grade table", "Difficulty table", CUE_EN],
  ] as const)(
    "%s: cả hai bảng Khối lớp và Độ khó đều bọc trong vùng cuộn có tên, vào được bằng bàn phím và hiện nhắc khi tràn",
    (locale, gradeTableLabel, difficultyTableLabel, cueText) => {
      const trigger = installResizeObserver();
      const { container } = renderWithProviders(
        <MatrixDistributionBlock
          section={section}
          entry={subjectFormFor("TSA", "TOAN")!}
          kindCode="TSA"
          subjectName="Toán"
          total={40}
          axes={axes}
          labels={labels}
          reference={reference as unknown as ContentReference}
          onChange={() => {}}
          raw={raw}
        />,
        locale === "en" ? { locale: "en", messages: en } : undefined,
      );

      for (const label of [gradeTableLabel, difficultyTableLabel]) {
        const region = screen.getByRole("region", { name: label });
        expect(region).toHaveAttribute("tabindex", "0");
        expect(region).toHaveClass("overflow-x-auto");
        expect(within(region).getByRole("table")).toBeInTheDocument();
      }

      // Không còn div.overflow-x-auto trần thiếu thuộc tính vùng cuộn truy cập được.
      for (const scroller of container.querySelectorAll<HTMLElement>(".overflow-x-auto")) {
        expect(scroller).toHaveAttribute("role", "region");
        expect(scroller.tabIndex).toBeGreaterThanOrEqual(0);
        expect(scroller.getAttribute("aria-label") || scroller.getAttribute("aria-labelledby")).toBeTruthy();
      }

      const difficultyRegion = screen.getByRole("region", { name: difficultyTableLabel });
      const hint = within(difficultyRegion.parentElement!).getByText(cueText);
      expect(hint).toHaveClass("hidden");
      trigger(difficultyRegion, 310, 348);
      expect(hint).not.toHaveClass("hidden");
    },
  );

  it.each([
    ["vi", "Độ khó", "Bảng độ khó"],
    ["en", "Difficulty", "Difficulty table"],
  ] as const)(
    "%s: khi ẩn Khối lớp, vùng thẻ Độ khó và vùng cuộn bảng Độ khó có tên tách biệt không trùng nhau",
    (locale, sectionLabel, tableLabel) => {
      renderWithProviders(
        <MatrixDistributionBlock
          section={{ ...section, subjectCode: "ANH" }}
          entry={subjectFormFor("BCA", "ANH")!}
          kindCode="BCA"
          subjectName="Tiếng Anh"
          total={30}
          axes={axes}
          labels={labels}
          reference={reference as unknown as ContentReference}
          onChange={() => {}}
          raw={raw}
        />,
        locale === "en" ? { locale: "en", messages: en } : undefined,
      );

      const cardRegion = screen.getByRole("region", { name: sectionLabel });
      const tableRegion = screen.getByRole("region", { name: tableLabel });
      expect(cardRegion).toContainElement(tableRegion);
      expect(tableRegion).toHaveAttribute("tabindex", "0");
      expect(tableRegion).toHaveClass("overflow-x-auto");
    },
  );
});
