import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { UI_STRINGS_VI } from "../../messages/ui-strings";
import { Live, matching } from "./fixtures";

const t = UI_STRINGS_VI.question;

describe("Câu Ghép đôi (AC-12)", () => {
  it("chọn mục cột phải bằng danh sách chọn, bỏ cặp về null, không cần kéo thả", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<Live question={matching} onValue={onValue} />);
    const first = screen.getByRole("combobox", { name: t.matchPickLeft(1) });
    await user.click(first);
    await user.click(await screen.findByRole("option", { name: /Áp suất/ }));
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { l1: "r1" } });
    await user.click(screen.getByRole("button", { name: t.matchClear(1) }));
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { l1: null } });
  });

  it("mục cột phải đã ghép với mục khác bị khóa khi không cho dùng lại", async () => {
    const user = userEvent.setup();
    render(<Live question={matching} initial={{ pairs: { l1: "r1" } }} />);
    await user.click(screen.getByRole("combobox", { name: t.matchPickLeft(2) }));
    const listbox = await screen.findByRole("listbox");
    expect(within(listbox).getByRole("option", { name: /Áp suất/ })).toHaveAttribute("aria-disabled", "true");
    expect(within(listbox).getByRole("option", { name: /Năng lượng/ })).not.toHaveAttribute("aria-disabled", "true");
  });

  it("kéo thả (bấm hai lượt) cũng ra cặp đúng định dạng", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<Live question={matching} matchUi="drag" onValue={onValue} />);
    await screen.findByRole("region", { name: t.drag.trayLabel });
    await user.click(document.querySelector('[data-matching-card="r2"]')!);
    await user.click(document.querySelector('[data-matching-slot-button="l2"]')!);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { l1: null, l2: "r2" } });
  });

  // R1-4: AC-12 "bỏ cặp về null" cũng phải làm được ở chế độ kéo thả.
  it("kéo thả: bỏ ghép một cặp về null và mục phải dùng lại được", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<Live question={matching} matchUi="drag" initial={{ pairs: { l1: "r1", l2: "r2" } }} onValue={onValue} />);
    await screen.findByRole("region", { name: t.drag.trayLabel });
    await user.click(screen.getByRole("button", { name: t.matchClear(2) }));
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { l1: "r1", l2: null } });
    expect(screen.queryByRole("button", { name: t.matchClear(2) })).toBeNull();
    // r2 trở về khay: chọn lại r2 rồi đặt vào mục 2.
    await user.click(document.querySelector('[data-matching-card="r2"]')!);
    await user.click(document.querySelector('[data-matching-slot-button="l2"]')!);
    expect(onValue).toHaveBeenLastCalledWith({ pairs: { l1: "r1", l2: "r2" } });
  });

  // R1-5: các thẻ lựa chọn ở khay phải có tên truy cập riêng biệt, không trùng tên.
  it("kéo thả: các thẻ ở khay có tên truy cập khác nhau", async () => {
    render(<Live question={matching} matchUi="drag" />);
    const tray = await screen.findByRole("region", { name: t.drag.trayLabel });
    const cards = within(tray).getAllByRole("button");
    expect(cards).toHaveLength(3);
    expect(cards[0]).toHaveAccessibleName(`${t.drag.choicePrefix} a. Áp suất`);
    expect(cards[1]).toHaveAccessibleName(`${t.drag.choicePrefix} b. Năng lượng`);
    expect(cards[2]).toHaveAccessibleName(`${t.drag.choicePrefix} c. Công suất`);
  });
});
