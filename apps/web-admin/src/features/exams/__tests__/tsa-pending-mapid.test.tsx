import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { ExamSection } from "../types";
import { mathReference, mathSection, openRow, renderMath, rowOf } from "./tsa-math-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const getContentReference = async () => mathReference();
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

function pendingFixtureSection(): ExamSection {
  const base = mathSection("TSA_PART_MATH");
  const row35Id = base.blocks[34]!.id;
  return {
    ...base,
    mapidRules: (base.mapidRules ?? []).map((rule) =>
      rule.groupId === row35Id
        ? { ...rule, nodeIds: ["kn-2D1"], unresolved: [{ code: "2H5", name: "Hình Oxyz" }] }
        : rule,
    ),
  };
}

describe("T13 AC-6 (TSA AC 31, 85): mã MAPID chờ mapping", () => {
  it("dòng 5 (1/1 mã) và dòng 35 (1/2 mã): hiện nhãn ở bảng và màn sửa dòng; chọn nút thay thì hết nhãn, giữ quy tắc khác và chế độ MAPID", async () => {
    const user = userEvent.setup();
    const initial = pendingFixtureSection();
    const row5 = initial.blocks[4]!;
    const row35 = initial.blocks[34]!;
    const otherRulesBefore = (initial.mapidRules ?? []).filter((r) => r.groupId !== row5.id && r.groupId !== row35.id);
    const view = renderMath(initial);

    expect(within(rowOf(row5.id)).getByTestId("row-pending-mapping")).toHaveTextContent("Chờ mapping (1/1 mã)");
    expect(within(rowOf(row35.id)).getByTestId("row-pending-mapping")).toHaveTextContent("Chờ mapping (1/2 mã)");

    await user.click(openRow(row5.id));
    const box5 = await screen.findByTestId("row-pending-codes");
    expect(box5).toHaveTextContent("0H9");
    await user.click(within(box5).getByRole("button", { name: "Chọn nút thay cho mã 0H9" }));

    const picker5 = await screen.findByRole("dialog", { name: /Chọn kiến thức/i });
    await user.type(within(picker5).getByRole("searchbox"), "0D1");
    await user.click(await within(picker5).findByRole("checkbox", { name: /^0D1 / }));
    await user.click(within(picker5).getByRole("button", { name: /^Áp dụng/ }));

    await waitFor(() => expect(within(rowOf(row5.id)).queryByTestId("row-pending-mapping")).toBeNull());
    expect(screen.queryByTestId("row-pending-codes")).toBeNull();
    expect(view.section().mapidMode).toBe(initial.mapidMode);
    expect(view.section().mapidRules!.find((r) => r.groupId === row5.id)).toMatchObject({
      nodeIds: ["kn-0D1"],
      unresolved: [],
    });

    await user.click(openRow(row35.id));
    const box35 = await screen.findByTestId("row-pending-codes");
    expect(box35).toHaveTextContent("2H5");
    await user.click(within(box35).getByRole("button", { name: "Chọn nút thay cho mã 2H5" }));

    const picker35 = await screen.findByRole("dialog", { name: /Chọn kiến thức/i });
    await user.type(within(picker35).getByRole("searchbox"), "2D3");
    await user.click(await within(picker35).findByRole("checkbox", { name: /^2D3 / }));
    await user.click(within(picker35).getByRole("button", { name: /^Áp dụng/ }));

    await waitFor(() => expect(within(rowOf(row35.id)).queryByTestId("row-pending-mapping")).toBeNull());
    expect(view.section().mapidRules!.find((r) => r.groupId === row35.id)).toMatchObject({
      nodeIds: ["kn-2D1", "kn-2D3"],
      unresolved: [],
    });
    expect(view.section().mapidMode).toBe(initial.mapidMode);
    expect((view.section().mapidRules ?? []).filter((r) => r.groupId !== row5.id && r.groupId !== row35.id)).toEqual(otherRulesBefore);
  });

  it("xóa mã ở dòng 5 bỏ hẳn quy tắc trống; xóa mã 2H5 ở dòng 35 vẫn giữ 2H2; quy tắc khác nguyên", async () => {
    const user = userEvent.setup();
    const initial = pendingFixtureSection();
    const row5 = initial.blocks[4]!;
    const row35 = initial.blocks[34]!;
    const otherRulesBefore = (initial.mapidRules ?? []).filter((r) => r.groupId !== row5.id && r.groupId !== row35.id);
    const view = renderMath(initial);

    await user.click(openRow(row5.id));
    await user.click(await screen.findByRole("button", { name: "Xóa mã 0H9 khỏi quy tắc của dòng" }));
    expect(within(rowOf(row5.id)).queryByTestId("row-pending-mapping")).toBeNull();
    expect(screen.queryByTestId("row-pending-codes")).toBeNull();
    expect(view.section().mapidRules!.some((r) => r.groupId === row5.id)).toBe(false);

    await user.click(openRow(row35.id));
    await user.click(await screen.findByRole("button", { name: "Xóa mã 2H5 khỏi quy tắc của dòng" }));
    expect(within(rowOf(row35.id)).queryByTestId("row-pending-mapping")).toBeNull();
    expect(screen.queryByTestId("row-pending-codes")).toBeNull();
    expect(view.section().mapidRules!.find((r) => r.groupId === row35.id)).toMatchObject({
      nodeIds: ["kn-2D1"],
      unresolved: [],
    });
    expect(view.section().mapidMode).toBe(initial.mapidMode);
    expect((view.section().mapidRules ?? []).filter((r) => r.groupId !== row5.id && r.groupId !== row35.id)).toEqual(otherRulesBefore);
  });
});
