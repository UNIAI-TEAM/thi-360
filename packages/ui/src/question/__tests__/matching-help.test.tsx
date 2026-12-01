import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { UiStringsProvider } from "../../components/ui-strings";
import { UI_STRINGS_BY_LOCALE, type UiLocale } from "../../messages/ui-strings";
import type { KitQuestion } from "../types";
import { Live, matching } from "./fixtures";

const reusable: KitQuestion = { ...matching, body: { ...matching.body, reuseRight: true } as KitQuestion["body"] };

describe("Hướng dẫn Ghép đôi chỉ nói những gì cách đó đang hiện (R1-21)", () => {
  it.each(["vi", "en"] as UiLocale[])("%s: cách chọn trong danh sách (không nhắc nút Ghép với, nhãn Đã dùng)", (locale) => {
    const t = UI_STRINGS_BY_LOCALE[locale].question;
    render(
      <UiStringsProvider locale={locale}>
        <Live question={matching} />
      </UiStringsProvider>,
    );
    expect(screen.getByText(t.matchExclusive)).toBeInTheDocument();
    // Cách này chỉ làm mờ lựa chọn đã ghép; không có nhãn "Đã dùng" như cách bấm hai lượt.
    expect(t.matchExclusive).not.toContain(t.matchUsedTag("1").split(" ")[0]!);
    expect(t.matchExclusive).not.toContain(t.matchWith);
  });

  it.each(["vi", "en"] as UiLocale[])("%s: chế độ kéo thả nói kéo thả / bấm hai lượt, không nhắc danh sách chọn", async (locale) => {
    const t = UI_STRINGS_BY_LOCALE[locale].question;
    render(
      <UiStringsProvider locale={locale}>
        <Live question={matching} matchUi="drag" />
      </UiStringsProvider>,
    );
    await screen.findByRole("region", { name: t.drag.trayLabel });
    expect(screen.getByText(t.drag.helpExclusive)).toBeInTheDocument();
    expect(t.drag.helpExclusive).not.toMatch(/Danh sách chọn|from the list|its list|Ghép với|Match with/);
  });

  it("cho dùng lại: cả hai cách hiện câu quy tắc dùng lại, không nhắc dùng một lần", async () => {
    const t = UI_STRINGS_BY_LOCALE.vi.question;
    const { rerender } = render(<Live key="select" question={reusable} />);
    expect(screen.getByText(t.matchReusable)).toBeInTheDocument();
    rerender(<Live key="drag" question={reusable} matchUi="drag" />);
    await screen.findByRole("region", { name: t.drag.trayLabel });
    expect(screen.getByText(t.drag.helpReusable)).toBeInTheDocument();
  });
});
