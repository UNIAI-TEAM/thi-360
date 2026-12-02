import { cleanup, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { mathSection, openRow, renderMath } from "./tsa-math-harness";
import { diffTsaWire, openTsaRowsAndSaveUnchanged, patchTsaReference, type TsaTemplateCode } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") =>
    patchTsaReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

beforeEach(() => {
  routerMock.push.mockReset();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("T13 AC-7 (TSA AC 47): mở và lưu không sửa giữ nguyên thân PUT, bàn phím và nhãn ô", () => {
  it.each<TsaTemplateCode>(["TSA_FULL", "TSA_PART_MATH", "TSA_SUBJECT_TOAN"])(
    "%s · môn TOAN: mở và lưu không sửa cho thân PUT khớp bản nạp (diffTsaWire rỗng)",
    async (templateCode) => {
      const { loadedParts, sentParts } = await openTsaRowsAndSaveUnchanged({ templateCode, subjectCode: "TOAN" });
      expect(diffTsaWire(loadedParts, sentParts)).toEqual([]);
    },
  );

  it("bảng 40 dòng đi được bằng bàn phím và mọi điều khiển nhập có nhãn truy cập", async () => {
    const user = userEvent.setup();
    const posSection = mathSection("TSA_PART_MATH");
    renderMath(posSection);

    const setupRadios = screen.getAllByRole("radio", { name: /Theo vị trí của mẫu|Theo phân bổ tùy chỉnh/ });
    expect(setupRadios).toHaveLength(2);
    expect(setupRadios[1]).toHaveAttribute("name", setupRadios[0]!.getAttribute("name"));
    // jsdom không tự chuyển radio gốc khi bấm phím mũi tên; kiểm cùng name và kích hoạt bằng phím cách.
    setupRadios[1]!.focus();
    expect(setupRadios[1]).toHaveFocus();
    await user.keyboard(" ");
    const confirmDialog = await screen.findByRole("dialog");
    await user.keyboard("{Escape}");
    expect(confirmDialog).not.toBeInTheDocument();

    for (const block of posSection.blocks) {
      const button = openRow(block.id);
      expect(button).toBeEnabled();
      expect(button.tabIndex).toBeGreaterThanOrEqual(0);
      expect(button).toHaveAccessibleName();
    }

    const firstBtn = openRow(posSection.blocks[0]!.id);
    firstBtn.focus();
    expect(firstBtn).toHaveFocus();
    await user.keyboard("{Enter}");
    const posEditor = document.querySelector<HTMLElement>(`[data-form-row-editor="${posSection.blocks[0]!.id}"]`)!;
    expect(posEditor).toBeInTheDocument();
    for (const control of [
      ...within(posEditor).queryAllByRole("textbox"),
      ...within(posEditor).queryAllByRole("radio"),
      ...within(posEditor).queryAllByRole("combobox"),
    ]) {
      expect(control).toHaveAccessibleName();
    }
    cleanup();

    const customSection = mathSection("TSA_SUBJECT_TOAN");
    renderMath(customSection);
    await user.click(openRow(customSection.blocks[0]!.id));
    const customEditor = document.querySelector<HTMLElement>(`[data-form-row-editor="${customSection.blocks[0]!.id}"]`)!;
    for (const control of [
      ...within(customEditor).queryAllByRole("textbox"),
      ...within(customEditor).queryAllByRole("radio"),
      ...within(customEditor).queryAllByRole("combobox"),
    ]) {
      expect(control).toHaveAccessibleName();
    }
  });
});
