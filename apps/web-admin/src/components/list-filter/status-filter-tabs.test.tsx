import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { StatusFilterTabs } from "./status-filter-tabs";

const OPTIONS = [
  { value: null, label: "Tất cả", count: 1200 },
  { value: "DRAFT", label: "Nháp", count: 3 },
  { value: "PUBLISHED", label: "Đang bán" },
] as const;

describe("StatusFilterTabs (UNI-3056)", () => {
  it("là nhóm radio có legend, hiện số đếm khi có và báo giá trị khi chọn", async () => {
    const onChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(
      <StatusFilterTabs legend="Trạng thái" options={OPTIONS} value={null} onChange={onChange} />,
    );

    const group = screen.getByRole("group", { name: "Trạng thái" });
    const radios = within(group).getAllByRole("radio");
    expect(radios).toHaveLength(3);
    expect(new Set(radios.map((radio) => radio.getAttribute("name"))).size).toBe(1);
    expect(within(group).getByRole("radio", { name: /^Tất cả\s*1\.200$/ })).toBeChecked();
    expect(within(group).getByRole("radio", { name: /^Nháp\s*3$/ })).not.toBeChecked();
    expect(within(group).getByRole("radio", { name: "Đang bán" })).not.toBeChecked();

    await user.click(within(group).getByRole("radio", { name: /^Nháp/ }));
    expect(onChange).toHaveBeenLastCalledWith("DRAFT");
  });
});
