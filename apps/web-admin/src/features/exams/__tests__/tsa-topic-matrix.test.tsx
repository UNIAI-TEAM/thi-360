import { screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { focusFormTarget, topicMatrixField } from "../subject-forms/navigation";
import type { TopicMatrixRow } from "../types";
import {
  fillInput,
  findSectionWire,
  openScience,
  pressSave,
  scienceParts,
  selectOption,
  tsaScienceReference,
} from "./tsa-science-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => tsaScienceReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));
beforeEach(() => routerMock.push.mockReset());

function padRows(rows: TopicMatrixRow[], target: number): TopicMatrixRow[] {
  const copy = [...rows];
  for (let i = copy.length; i < target; i++) {
    copy.push({
      id: `extra-row-${i + 1}`,
      name: `Chuyên đề thêm ${i + 1}`,
      gradeCode: "G10",
      nodeIds: ["kn-2H1"],
      cells: [{ difficultyCode: "NB", count: 1 }],
      enforcement: "REQUIRED",
    });
  }
  return copy;
}

describe("AC-3 (TSA AC 27, 84, 93 phần form): bảng chuyên đề Khoa học TSA", () => {
  it("Vật lí từ mẫu: chuyển Động lượng sang Chỉ đối chiếu lưu được, PUT giữ số ô và enforcement = REFERENCE", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY" });
    await selectOption(user, screen.getByRole("combobox", { name: "Mức của Động lượng" }), "Chỉ đối chiếu");

    const saved = await pressSave(server, user, sectionId, true);
    const momentum = (saved.topicMatrix as TopicMatrixRow[]).find((row) => row.name === "Động lượng");
    expect(momentum).toMatchObject({
      name: "Động lượng",
      enforcement: "REFERENCE",
      cells: [{ difficultyCode: "VD", count: 1 }],
    });
  });

  it("Vật lí từ mẫu: sửa ô Nhận biết của Động học 1 → 0 (ô trống, PUT bỏ ô NB) và gõ '0' cũng bỏ ô sau lưu", async () => {
    const { user, server, sectionId, reload } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY" });
    const kinematicsName = "Động học (chuyển động thẳng, ném)";
    const nbInput = screen.getByRole("textbox", { name: `Nhận biết của ${kinematicsName}` });
    expect(nbInput).toHaveValue("1");

    await user.clear(nbInput);
    expect(nbInput).toHaveValue("");

    const dynamicsName = "Động lực học, các lực cơ học";
    const thDynamics = screen.getByRole("textbox", { name: `Thông hiểu của ${dynamicsName}` });
    expect(thDynamics).toHaveValue("1");
    await fillInput(user, thDynamics, "0");

    const saved = await pressSave(server, user, sectionId, true);
    const matrix = saved.topicMatrix as TopicMatrixRow[];
    const kinematics = matrix.find((row) => row.name === kinematicsName)!;
    const dynamics = matrix.find((row) => row.name === dynamicsName)!;
    expect(kinematics.cells).toEqual([{ difficultyCode: "TH", count: 1 }]);
    expect(dynamics.cells).toEqual([]);

    await reload();
    expect(screen.getByRole("textbox", { name: `Nhận biết của ${kinematicsName}` })).toHaveValue("");
    expect(screen.getByRole("textbox", { name: `Thông hiểu của ${dynamicsName}` })).toHaveValue("");
  });

  it("Hóa 13 dòng Bắt buộc với mapidMode = MATRIX lưu được; chuyển cả 13 dòng về Chỉ đối chiếu lưu được", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      findSectionWire(allParts, "HOA").mapidMode = "MATRIX";
    });
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });
    const topicRoot = within(document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!);
    const rows = document.querySelectorAll<HTMLElement>("tbody tr[data-topic-row]");
    expect(rows).toHaveLength(13);
    expect(topicRoot.getByText("13/20 dòng")).toBeInTheDocument();

    const firstName = topicRoot.getByRole("textbox", { name: "Tên chuyên đề ở dòng 1" }) as HTMLInputElement;
    const originalFirstName = firstName.value;
    await user.type(firstName, " X");
    const savedRequired = await pressSave(server, user, sectionId, true);
    expect(savedRequired.mapidMode).toBe("MATRIX");
    const savedRequiredRows = savedRequired.topicMatrix as TopicMatrixRow[];
    expect(savedRequiredRows).toHaveLength(13);
    expect(savedRequiredRows.every((row) => (row.enforcement ?? "REQUIRED") === "REQUIRED")).toBe(true);

    await fillInput(user, firstName, originalFirstName);
    for (const [index, tr] of [...document.querySelectorAll<HTMLElement>("tbody tr[data-topic-row]")].entries()) {
      const nameInput = within(tr).getByRole("textbox", { name: `Tên chuyên đề ở dòng ${index + 1}` }) as HTMLInputElement;
      await selectOption(user, within(tr).getByRole("combobox", { name: `Mức của ${nameInput.value}` }), "Chỉ đối chiếu");
    }

    const savedReference = await pressSave(server, user, sectionId, true);
    const savedRefRows = savedReference.topicMatrix as TopicMatrixRow[];
    expect(savedRefRows).toHaveLength(13);
    expect(savedRefRows.every((row) => row.enforcement === "REFERENCE")).toBe(true);
  });

  it("TSA AC 93: dòng Chờ mapping (1/2 mã) giữ số; Chọn nút thay mở cây, chọn nút bỏ mã, giữ nodeIds và số ô sau lưu và tải lại", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const ly = findSectionWire(allParts, "LY");
      const matrix = ly.topicMatrix as unknown as TopicMatrixRow[];
      const target = matrix.find((row) => row.name === "Vật lí nhiệt, khí lí tưởng")!;
      target.nodeIds = ["kn-2L1"];
      target.unresolved = [{ code: "LY12-851", name: "Vật lí nhiệt, khí lí tưởng" }];
    });
    const { user, server, sectionId, reload } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY", parts });

    const targetRow = document.querySelector<HTMLElement>('[data-pending-code="LY12-851"]')!.closest<HTMLElement>("tr[data-topic-row]")!;
    const rowId = targetRow.dataset.topicRow!;
    const rowView = within(targetRow);
    expect(targetRow.querySelector(`[data-topic-pending="${rowId}"]`)).toHaveTextContent("Chờ mapping (1/2 mã)");
    expect(targetRow).toHaveTextContent("Dao động cơ");
    expect(rowView.getByRole("textbox", { name: "Nhận biết của Vật lí nhiệt, khí lí tưởng" })).toHaveValue("1");
    expect(rowView.getByRole("textbox", { name: "Vận dụng của Vật lí nhiệt, khí lí tưởng" })).toHaveValue("1");

    await user.click(rowView.getByRole("button", { name: "Chọn nút thay cho mã LY12-851" }));
    const dialog = await screen.findByRole("dialog", { name: /Chọn kiến thức/i });
    await user.type(within(dialog).getByRole("searchbox"), "1L2");
    await user.click(await within(dialog).findByRole("checkbox", { name: /^1L2 / }));
    await user.click(within(dialog).getByRole("button", { name: /^Áp dụng/ }));

    await waitFor(() => expect(targetRow.querySelector(`[data-topic-pending="${rowId}"]`)).toBeNull());
    expect(targetRow.querySelector('li[data-pending-code="LY12-851"]')).toBeNull();
    expect(targetRow).toHaveTextContent("Dao động cơ, Điện trường");
    expect(rowView.getByRole("textbox", { name: "Nhận biết của Vật lí nhiệt, khí lí tưởng" })).toHaveValue("1");
    expect(rowView.getByRole("textbox", { name: "Vận dụng của Vật lí nhiệt, khí lí tưởng" })).toHaveValue("1");

    const saved = await pressSave(server, user, sectionId, true);
    const savedRow = (saved.topicMatrix as TopicMatrixRow[]).find((row) => row.id === rowId)!;
    expect(savedRow.nodeIds).toEqual(["kn-2L1", "kn-1L2"]);
    expect(savedRow.unresolved).toBeUndefined();
    expect(savedRow.cells).toEqual([
      { difficultyCode: "NB", count: 1 },
      { difficultyCode: "VD", count: 1 },
    ]);

    await reload();
    const reloadedRow = document.querySelector<HTMLElement>(`tr[data-topic-row="${rowId}"]`)!;
    expect(reloadedRow.querySelector(`[data-topic-pending="${rowId}"]`)).toBeNull();
    expect(reloadedRow).toHaveTextContent("Dao động cơ, Điện trường");
    const reloadedView = within(reloadedRow);
    expect(reloadedView.getByRole("textbox", { name: "Nhận biết của Vật lí nhiệt, khí lí tưởng" })).toHaveValue("1");
    expect(reloadedView.getByRole("textbox", { name: "Vận dụng của Vật lí nhiệt, khí lí tưởng" })).toHaveValue("1");
  });

  it("20 dòng: tắt nút Thêm dòng chuyên đề và lưu được; 21 dòng nạp sẵn: báo lỗi và chặn PUT", async () => {
    const parts20 = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.topicMatrix = padRows(hoa.topicMatrix as unknown as TopicMatrixRow[], 20) as unknown as typeof hoa.topicMatrix;
    });
    const run20 = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts: parts20 });
    const root20 = within(document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!);
    expect(root20.getByText("20/20 dòng")).toBeInTheDocument();
    expect(root20.getByRole("button", { name: "Thêm dòng chuyên đề" })).toBeDisabled();
    expect(root20.queryByRole("alert")).toBeNull();
    await run20.user.type(root20.getByRole("textbox", { name: "Tên chuyên đề ở dòng 1" }), " X");
    const saved20 = await pressSave(run20.server, run20.user, run20.sectionId, true);
    expect((saved20.topicMatrix as unknown[])).toHaveLength(20);
    run20.view.unmount();

    const parts21 = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.topicMatrix = padRows(hoa.topicMatrix as unknown as TopicMatrixRow[], 21) as unknown as typeof hoa.topicMatrix;
    });
    const run21 = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts: parts21 });
    const root21 = within(document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!);
    expect(root21.getByText("21/20 dòng")).toBeInTheDocument();
    expect(root21.getByRole("button", { name: "Thêm dòng chuyên đề" })).toBeDisabled();
    expect(root21.getByRole("alert")).toHaveTextContent("Bảng chuyên đề có tối đa 20 dòng");
    await run21.user.type(root21.getByRole("textbox", { name: "Tên chuyên đề ở dòng 1" }), " X");
    await pressSave(run21.server, run21.user, run21.sectionId, false);
  });

  it("D-118: mỗi dòng có data-form-field='topicMatrix:<rowId>'; đích lỗi của dòng đặt tiêu điểm vào ô đầu của đúng dòng", async () => {
    await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY" });
    const rows = [...document.querySelectorAll<HTMLElement>("tbody tr[data-topic-row]")];
    expect(rows).toHaveLength(11);
    for (const tr of rows) {
      const rowId = tr.dataset.topicRow!;
      expect(tr).toHaveAttribute("data-form-field", topicMatrixField(rowId));
      expect(focusFormTarget(document, { kind: "SECTION_FIELD", field: topicMatrixField(rowId) })).toBe(true);
      expect(tr.contains(document.activeElement)).toBe(true);
      expect(document.activeElement).toHaveAccessibleName(/^Tên chuyên đề ở dòng/);
    }
  });

  it("Xóa mã cuối của dòng không còn nodeIds → báo 'Dòng chuyên đề cần ít nhất một MAPID', chuyển Chỉ đối chiếu → hết; lưu được cả hai trạng thái", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const ly = findSectionWire(allParts, "LY");
      const matrix = ly.topicMatrix as unknown as TopicMatrixRow[];
      const target = matrix.find((row) => row.name === "Vật lí nhiệt, khí lí tưởng")!;
      target.nodeIds = [];
      target.unresolved = [{ code: "LY12-851", name: "Vật lí nhiệt, khí lí tưởng" }];
    });
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY", parts });

    const targetRow = document.querySelector<HTMLElement>('[data-pending-code="LY12-851"]')!.closest<HTMLElement>("tr[data-topic-row]")!;
    const rowId = targetRow.dataset.topicRow!;
    const rowView = within(targetRow);
    expect(targetRow.querySelector(`[data-topic-pending="${rowId}"]`)).toHaveTextContent("Chờ mapping (1/1 mã)");

    await user.click(rowView.getByRole("button", { name: "Xóa mã LY12-851 khỏi dòng chuyên đề" }));
    expect(targetRow.querySelector(`[data-topic-pending="${rowId}"]`)).toBeNull();
    const mapidError = targetRow.querySelector('[data-topic-row-error="mapid"]');
    expect(mapidError).toHaveAttribute("role", "alert");
    expect(mapidError).toHaveTextContent("Dòng chuyên đề cần ít nhất một MAPID");

    const savedRequired = await pressSave(server, user, sectionId, true);
    const savedRowRequired = (savedRequired.topicMatrix as TopicMatrixRow[]).find((row) => row.id === rowId)!;
    expect(savedRowRequired).toMatchObject({ id: rowId, nodeIds: [], enforcement: "REQUIRED" });
    expect(savedRowRequired.unresolved).toBeUndefined();

    await selectOption(user, rowView.getByRole("combobox", { name: "Mức của Vật lí nhiệt, khí lí tưởng" }), "Chỉ đối chiếu");
    expect(targetRow.querySelector('[data-topic-row-error="mapid"]')).toBeNull();

    const savedReference = await pressSave(server, user, sectionId, true);
    const savedRowReference = (savedReference.topicMatrix as TopicMatrixRow[]).find((row) => row.id === rowId)!;
    expect(savedRowReference).toMatchObject({ id: rowId, nodeIds: [], enforcement: "REFERENCE" });
  });

  it("Thêm dòng chuyên đề đưa dòng mới vào thân PUT và Xóa dòng bỏ đúng dòng khỏi thân PUT", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY" });
    const topicRoot = within(document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!);
    expect(topicRoot.getByText("11/20 dòng")).toBeInTheDocument();

    await user.click(topicRoot.getByRole("button", { name: "Thêm dòng chuyên đề" }));
    expect(topicRoot.getByText("12/20 dòng")).toBeInTheDocument();

    const addedNameInput = topicRoot.getByRole("textbox", { name: "Tên chuyên đề ở dòng 12" });
    await fillInput(user, addedNameInput, "Quang hình học");
    await fillInput(user, topicRoot.getByRole("textbox", { name: "Nhận biết của Quang hình học" }), "1");

    const savedAfterAdd = await pressSave(server, user, sectionId, true);
    const rowsAfterAdd = savedAfterAdd.topicMatrix as TopicMatrixRow[];
    expect(rowsAfterAdd).toHaveLength(12);
    expect(rowsAfterAdd.at(-1)).toMatchObject({
      name: "Quang hình học",
      cells: [{ difficultyCode: "NB", count: 1 }],
      enforcement: "REQUIRED",
    });

    await user.click(topicRoot.getByRole("button", { name: "Xóa dòng Động lượng" }));
    expect(topicRoot.getByText("11/20 dòng")).toBeInTheDocument();
    expect(topicRoot.queryByRole("combobox", { name: "Mức của Động lượng" })).toBeNull();

    const savedAfterRemove = await pressSave(server, user, sectionId, true);
    const rowsAfterRemove = savedAfterRemove.topicMatrix as TopicMatrixRow[];
    expect(rowsAfterRemove).toHaveLength(11);
    expect(rowsAfterRemove.some((row) => row.name === "Động lượng")).toBe(false);
  });
});
