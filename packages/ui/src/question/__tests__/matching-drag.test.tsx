import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import axe from "axe-core";
import { describe, expect, it, vi } from "vitest";
import { UiStringsProvider } from "../../components/ui-strings";
import { UI_STRINGS_BY_LOCALE, UI_STRINGS_VI } from "../../messages/ui-strings";
import type { KitQuestion } from "../types";
import { Live, matching } from "./fixtures";

const t = UI_STRINGS_VI.question;

const tsaMatching: KitQuestion = {
  id: "q-tsa-match",
  displayNo: 10,
  points: 1,
  stem: "<p>Ghép mỗi thuật ngữ với định nghĩa phù hợp.</p>",
  body: {
    type: "MATCHING",
    left: [
      { id: "m1", content: "<p>Mục một</p>" },
      { id: "m2", content: "<p>Mục hai</p>" },
      { id: "m3", content: "<p>Mục ba</p>" },
    ],
    right: [
      { id: "a", content: "<p>Phương án A</p>" },
      { id: "b", content: "<p>Phương án B</p>" },
      { id: "c", content: "<p>Phương án C</p>" },
      { id: "d", content: "<p>Phương án D</p>" },
    ],
    reuseRight: false,
  },
};

const tsaReusable: KitQuestion = {
  ...tsaMatching,
  id: "q-tsa-match-reuse",
  body: { ...tsaMatching.body, type: "MATCHING", reuseRight: true } as KitQuestion["body"],
};

function trayCard(optionId: string): HTMLButtonElement {
  const el = document.querySelector(`[data-matching-card="${optionId}"]`);
  if (!(el instanceof HTMLButtonElement)) throw new Error(`Missing tray card ${optionId}`);
  return el;
}

function slotButton(leftId: string): HTMLButtonElement {
  const el = document.querySelector(`[data-matching-slot-button="${leftId}"]`);
  if (!(el instanceof HTMLButtonElement)) throw new Error(`Missing slot button ${leftId}`);
  return el;
}

function slotBox(leftId: string): HTMLElement {
  const el = document.querySelector(`[data-matching-slot="${leftId}"]`);
  if (!(el instanceof HTMLElement)) throw new Error(`Missing slot ${leftId}`);
  return el;
}

function makeRect(left: number, top: number, width: number, height: number): DOMRect {
  return {
    x: left,
    y: top,
    left,
    top,
    right: left + width,
    bottom: top + height,
    width,
    height,
    toJSON: () => ({}),
  };
}

function mockDragGeometry() {
  const tray = document.querySelector("[data-matching-tray]");
  if (!(tray instanceof HTMLElement)) throw new Error("Missing tray");
  vi.spyOn(tray, "getBoundingClientRect").mockReturnValue(makeRect(200, 0, 120, 160));
  vi.spyOn(trayCard("a"), "getBoundingClientRect").mockReturnValue(makeRect(208, 16, 104, 44));
  vi.spyOn(slotBox("m2"), "getBoundingClientRect").mockReturnValue(makeRect(10, 0, 100, 50));
}

async function waitForDragBoard() {
  await screen.findByRole("region", { name: t.drag.trayLabel });
}

describe("Ghép đôi chế độ kéo thả (T3)", () => {
  it("mặc định không truyền matchUi vẫn ra giao diện ô chọn, không dựng ô thả (AC-7)", () => {
    render(<Live question={matching} />);
    expect(screen.getByRole("combobox", { name: t.matchPickLeft(1) })).toBeInTheDocument();
    expect(document.querySelector("[data-matching-slot]")).toBeNull();
  });

  it("AC-1 (TSA AC 64, 65): đặt thẻ, thay thế thẻ trả cũ về khay, đổi chỗ giữa hai ô, mỗi lần một onChange", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<Live question={tsaMatching} matchUi="drag" onValue={onValue} />);
    await waitForDragBoard();

    const expectedNameB = `${t.drag.choicePrefix} b. Phương án B`;
    expect(trayCard("b")).toHaveAccessibleName(expectedNameB);
    await user.click(trayCard("b"));
    expect(trayCard("b")).toHaveAttribute("aria-pressed", "true");
    expect(trayCard("b")).toHaveAccessibleName(expectedNameB);
    await user.click(slotButton("m1"));

    expect(within(slotBox("m1")).getByText("b.")).toBeInTheDocument();
    expect(document.querySelectorAll("[data-matching-card]")).toHaveLength(3);
    expect(document.querySelector('[data-matching-tray-empty="b"]')).toBeInTheDocument();
    expect(screen.getByText(t.matchDone(1, 3))).toBeInTheDocument();
    expect(onValue).toHaveBeenCalledTimes(1);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "b", m2: null, m3: null } });

    await user.click(trayCard("c"));
    await user.click(slotButton("m1"));
    expect(within(slotBox("m1")).getByText("c.")).toBeInTheDocument();
    expect(trayCard("b")).toBeInTheDocument();
    expect(onValue).toHaveBeenCalledTimes(2);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "c", m2: null, m3: null } });

    await user.click(trayCard("b"));
    await user.click(slotButton("m2"));
    expect(onValue).toHaveBeenCalledTimes(3);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "c", m2: "b", m3: null } });

    await user.click(slotButton("m1"));
    await user.click(slotButton("m2"));
    expect(within(slotBox("m1")).getByText("b.")).toBeInTheDocument();
    expect(within(slotBox("m2")).getByText("c.")).toBeInTheDocument();
    expect(onValue).toHaveBeenCalledTimes(4);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "b", m2: "c", m3: null } });
  });

  it("AC-1 (TSA AC 95): đổi chỗ giữa hai ô bằng bàn phím và bằng bấm hai lượt trong một thay đổi", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(
      <Live
        question={tsaMatching}
        matchUi="drag"
        initial={{ pairs: { m1: "b", m2: "c", m3: null } }}
        onValue={onValue}
      />,
    );
    await waitForDragBoard();

    slotButton("m1").focus();
    await user.keyboard("{Enter}");
    expect(slotButton("m1")).toHaveAttribute("aria-pressed", "true");
    await user.keyboard("{ArrowDown}");
    expect(slotButton("m2")).toHaveFocus();
    await user.keyboard("{Enter}");

    expect(within(slotBox("m1")).getByText("c.")).toBeInTheDocument();
    expect(within(slotBox("m2")).getByText("b.")).toBeInTheDocument();
    expect(onValue).toHaveBeenCalledTimes(1);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "c", m2: "b", m3: null } });

    await user.click(slotButton("m1"));
    await user.click(slotButton("m2"));
    expect(within(slotBox("m1")).getByText("b.")).toBeInTheDocument();
    expect(within(slotBox("m2")).getByText("c.")).toBeInTheDocument();
    expect(onValue).toHaveBeenCalledTimes(2);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "b", m2: "c", m3: null } });
  });

  it("AC-1 (TSA AC 66): reuseRight = true giữ thẻ ở khay và đặt được vào nhiều ô", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<Live question={tsaReusable} matchUi="drag" onValue={onValue} />);
    await waitForDragBoard();

    await user.click(trayCard("b"));
    await user.click(slotButton("m1"));
    expect(document.querySelectorAll("[data-matching-card]")).toHaveLength(4);

    await user.click(trayCard("b"));
    await user.click(slotButton("m2"));
    expect(document.querySelectorAll("[data-matching-card]")).toHaveLength(4);
    expect(within(slotBox("m1")).getByText("b.")).toBeInTheDocument();
    expect(within(slotBox("m2")).getByText("b.")).toBeInTheDocument();
    expect(onValue).toHaveBeenCalledTimes(2);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "b", m2: "b", m3: null } });
  });

  it("AC-1 (TSA AC 67): bỏ ghép bằng nút X, Delete, Backspace và Trả về khay", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(
      <Live
        question={tsaMatching}
        matchUi="drag"
        initial={{ pairs: { m1: "a", m2: "b", m3: null } }}
        onValue={onValue}
      />,
    );
    await waitForDragBoard();

    await user.click(screen.getByRole("button", { name: t.matchClear(1) }));
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: null, m2: "b", m3: null } });
    expect(screen.getByText(t.matchDone(1, 3))).toBeInTheDocument();

    slotButton("m2").focus();
    await user.keyboard("{Delete}");
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: null, m2: null, m3: null } });
    expect(screen.getByText(t.matchDone(0, 3))).toBeInTheDocument();

    await user.click(trayCard("a"));
    await user.click(slotButton("m1"));
    slotButton("m1").focus();
    await user.keyboard("{Backspace}");
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: null, m2: null, m3: null } });

    await user.click(trayCard("a"));
    await user.click(slotButton("m1"));
    await user.click(slotButton("m1"));
    await user.click(screen.getByRole("button", { name: t.drag.returnToTray }));
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: null, m2: null, m3: null } });
    expect(trayCard("a")).toBeInTheDocument();
  });

  it("AC-2 (TSA AC 68, 69): bàn phím, Esc hủy, bấm hai lượt và vùng thông báo vi/en", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <Live key="vi" question={tsaMatching} matchUi="drag" onValue={onValue} />
      </UiStringsProvider>,
    );
    await waitForDragBoard();

    await user.tab();
    expect(trayCard("a")).toHaveFocus();
    await user.keyboard("{Enter}");
    expect(screen.getByTestId("matching-drag-live")).toHaveTextContent(t.drag.announcedLifted("a"));

    await user.tab();
    await user.tab();
    await user.tab();
    await user.tab();
    expect(slotButton("m1")).toHaveFocus();
    await user.tab();
    expect(slotButton("m2")).toHaveFocus();
    await user.keyboard("{Enter}");

    expect(within(slotBox("m2")).getByText("a.")).toBeInTheDocument();
    const live = screen.getByTestId("matching-drag-live");
    expect(live).toHaveAttribute("aria-live", "polite");
    expect(live).toHaveTextContent("Đã đặt a vào mục 2");

    trayCard("b").focus();
    await user.keyboard("{Enter}");
    await user.keyboard("{Escape}");
    expect(trayCard("b")).toHaveAttribute("aria-pressed", "false");
    expect(onValue).toHaveBeenCalledTimes(1);
    expect(live).toHaveTextContent(t.drag.announcedCancelled);

    await user.click(trayCard("c"));
    await user.click(trayCard("c"));
    expect(trayCard("c")).toHaveAttribute("aria-pressed", "false");
    expect(onValue).toHaveBeenCalledTimes(1);

    await user.click(trayCard("d"));
    await user.click(slotButton("m3"));
    expect(within(slotBox("m3")).getByText("d.")).toBeInTheDocument();

    const en = UI_STRINGS_BY_LOCALE.en.question;
    rerender(
      <UiStringsProvider locale="en">
        <Live key="en" question={tsaMatching} matchUi="drag" />
      </UiStringsProvider>,
    );
    await screen.findByRole("region", { name: en.drag.trayLabel });
    trayCard("a").focus();
    await user.keyboard("{Enter}");
    slotButton("m2").focus();
    await user.keyboard("{Enter}");
    expect(screen.getByTestId("matching-drag-live")).toHaveTextContent("Placed a in item 2");
  });

  it("AC-2: kiểm trợ năng axe-core không có lỗi ở các trạng thái trống, đang cầm, đã ghép và khóa", async () => {
    const user = userEvent.setup();
    const { container, rerender } = render(<Live question={tsaMatching} matchUi="drag" />);
    await waitForDragBoard();

    const runAxe = () => axe.run(container, { rules: { "color-contrast": { enabled: false } } });

    expect((await runAxe()).violations).toEqual([]);

    await user.click(trayCard("a"));
    expect((await runAxe()).violations).toEqual([]);

    await user.click(slotButton("m2"));
    expect((await runAxe()).violations).toEqual([]);

    rerender(<Live question={tsaMatching} matchUi="drag" locked />);
    await waitFor(() => expect(trayCard("b")).toBeDisabled());
    expect((await runAxe()).violations).toEqual([]);
  });

  it("AC-3 (TSA AC 72, 96): khóa khi đang cầm bằng bấm, Enter, đang kéo con trỏ và khóa từ đầu", async () => {
    const user = userEvent.setup();

    const onValueClick = vi.fn();
    const view1 = render(<Live question={tsaMatching} matchUi="drag" onValue={onValueClick} />);
    await waitForDragBoard();
    await user.click(trayCard("a"));
    expect(trayCard("a")).toHaveAttribute("aria-pressed", "true");
    view1.rerender(<Live question={tsaMatching} matchUi="drag" locked onValue={onValueClick} />);
    expect(trayCard("a")).toBeDisabled();
    expect(trayCard("a")).toHaveAttribute("aria-pressed", "false");
    await user.click(slotButton("m2"));
    expect(onValueClick).not.toHaveBeenCalled();
    expect(within(slotBox("m2")).queryByText("a.")).toBeNull();
    view1.unmount();

    const onValueKey = vi.fn();
    const view2 = render(<Live question={tsaMatching} matchUi="drag" onValue={onValueKey} />);
    await waitForDragBoard();
    trayCard("a").focus();
    await user.keyboard("{Enter}");
    view2.rerender(<Live question={tsaMatching} matchUi="drag" locked onValue={onValueKey} />);
    slotButton("m2").focus();
    await user.keyboard("{Enter}");
    expect(onValueKey).not.toHaveBeenCalled();
    expect(within(slotBox("m2")).queryByText("a.")).toBeNull();
    view2.unmount();

    const onValueDragControl = vi.fn();
    const view3Control = render(<Live question={tsaMatching} matchUi="drag" onValue={onValueDragControl} />);
    await waitForDragBoard();
    mockDragGeometry();
    fireEvent.mouseDown(trayCard("a"), { button: 0, clientX: 220, clientY: 20 });
    fireEvent.mouseMove(document, { clientX: 230, clientY: 20 });
    await waitFor(() => expect(document.querySelector("[data-matching-drag-overlay]")).toBeInTheDocument());
    fireEvent.mouseMove(document, { clientX: 30, clientY: 10 });
    fireEvent.mouseUp(document, { clientX: 30, clientY: 10 });
    expect(onValueDragControl).toHaveBeenCalledTimes(1);
    expect(onValueDragControl).toHaveBeenLastCalledWith({ pairs: { m1: null, m2: "a", m3: null } });
    view3Control.unmount();

    const onValueDrag = vi.fn();
    const view3 = render(<Live question={tsaMatching} matchUi="drag" onValue={onValueDrag} />);
    await waitForDragBoard();
    mockDragGeometry();
    fireEvent.mouseDown(trayCard("a"), { button: 0, clientX: 220, clientY: 20 });
    fireEvent.mouseMove(document, { clientX: 230, clientY: 20 });
    await waitFor(() => expect(document.querySelector("[data-matching-drag-overlay]")).toBeInTheDocument());
    fireEvent.mouseMove(document, { clientX: 30, clientY: 10 });

    view3.rerender(<Live question={tsaMatching} matchUi="drag" locked onValue={onValueDrag} />);
    expect(document.querySelector("[data-matching-drag-overlay]")).toBeNull();
    fireEvent.mouseUp(document, { clientX: 30, clientY: 10 });
    expect(onValueDrag).not.toHaveBeenCalled();
    expect(within(slotBox("m2")).queryByText("a.")).toBeNull();
    view3.unmount();

    const onValueLocked = vi.fn();
    render(
      <Live
        question={tsaMatching}
        matchUi="drag"
        locked
        initial={{ pairs: { m1: "a", m2: null, m3: null } }}
        onValue={onValueLocked}
      />,
    );
    await waitForDragBoard();
    expect(within(slotBox("m1")).getByText("a.")).toBeInTheDocument();
    expect(trayCard("b")).toBeDisabled();
    expect(slotButton("m1")).toBeDisabled();
    expect(screen.getByRole("button", { name: t.matchClear(1) })).toBeDisabled();
    await user.click(trayCard("b"));
    await user.click(screen.getByRole("button", { name: t.matchClear(1) }));
    fireEvent.keyDown(slotButton("m1"), { key: "Delete" });
    expect(onValueLocked).not.toHaveBeenCalled();
  });

  it("QuestionSet chuyển matchUi='drag' và locked cho câu con Ghép đôi", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    const parentSet: KitQuestion = {
      id: "q-set-match",
      displayNo: 11,
      points: 1,
      body: {
        type: "QUESTION_SET",
        passage: "<p>Ngữ liệu chung.</p>",
        childIds: [tsaMatching.id],
      },
    };
    const { rerender } = render(
      <Live question={parentSet} children={[tsaMatching]} matchUi="drag" onValue={onValue} />,
    );
    await waitForDragBoard();

    await user.click(trayCard("a"));
    await user.click(slotButton("m1"));
    expect(onValue).toHaveBeenCalledTimes(1);
    expect(onValue).toHaveBeenLastCalledWith({
      children: { [tsaMatching.id]: { pairs: { m1: "a", m2: null, m3: null } } },
    });

    rerender(<Live question={parentSet} children={[tsaMatching]} matchUi="drag" locked onValue={onValue} />);
    await user.click(trayCard("b"));
    expect(onValue).toHaveBeenCalledTimes(1);
  });

  it("AC-3 (TSA AC 72, 96): khóa khi đang giữ hoặc kéo bằng cảm ứng (ngón tay) hủy thao tác", async () => {
    const onValueControl = vi.fn();
    const controlView = render(<Live question={tsaMatching} matchUi="drag" onValue={onValueControl} />);
    await waitForDragBoard();

    vi.useFakeTimers();
    try {
      mockDragGeometry();
      const cardControl = trayCard("a");
      fireEvent.touchStart(cardControl, { touches: [{ clientX: 220, clientY: 20, identifier: 1 }] });
      act(() => {
        vi.advanceTimersByTime(160);
      });
      fireEvent.touchMove(cardControl, { touches: [{ clientX: 30, clientY: 10, identifier: 1 }] });
      expect(document.querySelector("[data-matching-drag-overlay]")).toBeInTheDocument();
      fireEvent.touchEnd(cardControl, { changedTouches: [{ clientX: 30, clientY: 10, identifier: 1 }], touches: [] });
      act(() => {
        vi.runOnlyPendingTimers();
      });
      expect(onValueControl).toHaveBeenCalledTimes(1);
      expect(onValueControl).toHaveBeenLastCalledWith({ pairs: { m1: null, m2: "a", m3: null } });
      controlView.unmount();

      const onValueLockedDrag = vi.fn();
      const dragView = render(<Live question={tsaMatching} matchUi="drag" onValue={onValueLockedDrag} />);
      mockDragGeometry();
      const cardDrag = trayCard("a");
      fireEvent.touchStart(cardDrag, { touches: [{ clientX: 220, clientY: 20, identifier: 1 }] });
      act(() => {
        vi.advanceTimersByTime(160);
      });
      fireEvent.touchMove(cardDrag, { touches: [{ clientX: 30, clientY: 10, identifier: 1 }] });
      expect(document.querySelector("[data-matching-drag-overlay]")).toBeInTheDocument();

      dragView.rerender(<Live question={tsaMatching} matchUi="drag" locked onValue={onValueLockedDrag} />);
      expect(document.querySelector("[data-matching-drag-overlay]")).toBeNull();
      fireEvent.touchEnd(cardDrag, { changedTouches: [{ clientX: 30, clientY: 10, identifier: 1 }], touches: [] });
      act(() => {
        vi.runOnlyPendingTimers();
      });
      expect(onValueLockedDrag).not.toHaveBeenCalled();
      expect(within(slotBox("m2")).queryByText("a.")).toBeNull();
      dragView.unmount();

      const onValueDelayLocked = vi.fn();
      const delayView = render(<Live question={tsaMatching} matchUi="drag" onValue={onValueDelayLocked} />);
      mockDragGeometry();
      const cardDelay = trayCard("a");
      fireEvent.touchStart(cardDelay, { touches: [{ clientX: 220, clientY: 20, identifier: 1 }] });
      act(() => {
        vi.advanceTimersByTime(50);
      });
      delayView.rerender(<Live question={tsaMatching} matchUi="drag" locked onValue={onValueDelayLocked} />);
      act(() => {
        vi.advanceTimersByTime(150);
      });
      fireEvent.touchMove(cardDelay, { touches: [{ clientX: 30, clientY: 10, identifier: 1 }] });
      expect(document.querySelector("[data-matching-drag-overlay]")).toBeNull();
      fireEvent.touchEnd(cardDelay, { changedTouches: [{ clientX: 30, clientY: 10, identifier: 1 }], touches: [] });
      act(() => {
        vi.runOnlyPendingTimers();
      });
      expect(onValueDelayLocked).not.toHaveBeenCalled();
      expect(within(slotBox("m2")).queryByText("a.")).toBeNull();
      delayView.unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it("R1-6: đổi câu hỏi tại chỗ đặt lại trạng thái đang cầm và thông báo", async () => {
    const user = userEvent.setup();
    const nextQuestion: KitQuestion = { ...tsaMatching, id: "q-tsa-match-next" };
    const { rerender } = render(<Live question={tsaMatching} matchUi="drag" />);
    await waitForDragBoard();

    await user.click(trayCard("a"));
    expect(trayCard("a")).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByTestId("matching-drag-live")).not.toHaveTextContent(/^$/);

    rerender(<Live question={nextQuestion} matchUi="drag" />);
    await waitForDragBoard();
    expect(trayCard("a")).toHaveAttribute("aria-pressed", "false");
    expect(screen.getByTestId("matching-drag-live")).toHaveTextContent(/^$/);
  });

  it("tự cuộn lên khi đang kéo thả đúng vào ô mới lộ thay vì dính khay ghim ảo", async () => {
    const onValue = vi.fn();
    render(<Live question={tsaMatching} matchUi="drag" onValue={onValue} />);
    await waitForDragBoard();

    const tray = document.querySelector("[data-matching-tray]");
    if (!(tray instanceof HTMLElement)) throw new Error("Missing tray");
    const m1 = slotBox("m1");

    document.documentElement.scrollTop = 300;
    try {
      const traySpy = vi.spyOn(tray, "getBoundingClientRect").mockReturnValue(makeRect(0, 8, 390, 300));
      vi.spyOn(trayCard("a"), "getBoundingClientRect").mockReturnValue(makeRect(16, 60, 358, 44));
      const m1Spy = vi.spyOn(m1, "getBoundingClientRect").mockReturnValue(makeRect(0, 100, 390, 80));

      fireEvent.mouseDown(trayCard("a"), { button: 0, clientX: 100, clientY: 80 });
      fireEvent.mouseMove(document, { clientX: 100, clientY: 20 });
      await waitFor(() => expect(document.querySelector("[data-matching-drag-overlay]")).toBeInTheDocument());

      document.documentElement.scrollTop = 0;
      traySpy.mockReturnValue(makeRect(0, 8, 390, 300));
      m1Spy.mockReturnValue(makeRect(0, 360, 390, 80));
      act(() => {
        window.dispatchEvent(new Event("scroll"));
      });

      fireEvent.mouseMove(document, { clientX: 100, clientY: 400 });
      fireEvent.mouseUp(document, { clientX: 100, clientY: 400 });

      expect(onValue).toHaveBeenCalledTimes(1);
      expect(onValue).toHaveBeenLastCalledWith({ pairs: { m1: "a", m2: null, m3: null } });
    } finally {
      document.documentElement.scrollTop = 0;
    }
  });
});
