import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import type { CatalogApi, CatalogGroupResponse } from "../api";
import { ExcelImportDialog } from "./excel-import-dialog";

const GROUP: CatalogGroupResponse = {
  id: "grp-subject",
  code: "SUBJECT",
  nameVi: "Môn học",
  nameEn: "Subject",
  description: "Danh mục môn học",
  status: "ACTIVE",
  type: "SYSTEM",
  system: true,
  kind: "SIMPLE",
  refGroups: [],
  itemCount: 3,
  createdAt: "2026-11-14T00:00:00Z",
  updatedAt: "2026-11-14T00:00:00Z",
  version: 1,
};

function makeApi(): CatalogApi {
  return {
    listGroups: vi.fn(),
    createGroup: vi.fn(),
    updateGroup: vi.fn(),
    deleteGroup: vi.fn(),
    listItems: vi.fn(),
    getItemTree: vi.fn(),
    createItem: vi.fn(),
    updateItem: vi.fn(),
    toggleItemStatus: vi.fn(),
    reorderItems: vi.fn(),
    moveItem: vi.fn(),
    deleteItem: vi.fn(),
    downloadTemplate: vi.fn(),
    previewImport: vi.fn(),
    confirmImport: vi.fn(),
  } as unknown as CatalogApi;
}

describe("ExcelImportDialog file dropzone", () => {
  it("uses localized accessible dropzone instead of raw browser file input in vi and en", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ExcelImportDialog
        open
        group={GROUP}
        api={makeApi()}
        onOpenChange={vi.fn()}
        onImported={vi.fn()}
        onDownloadTemplate={vi.fn()}
      />,
      { locale: "vi", messages: viMessages },
    );

    const dialog = await screen.findByRole("dialog");
    const fileInput = within(dialog).getByLabelText(/Tệp Excel/) as HTMLInputElement;
    expect(fileInput.className).toContain("sr-only");
    expect(within(dialog).getByText("Chọn tệp")).toBeVisible();

    const validFile = new File([new Uint8Array([0x50, 0x4b, 0x03, 0x04])], "mon-hoc.xlsx", {
      type: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    });
    await user.upload(fileInput, validFile);

    expect(within(dialog).getByText("mon-hoc.xlsx")).toBeVisible();
    expect(within(dialog).getByText("Chọn tệp khác")).toBeVisible();

    const removeButton = within(dialog).getByRole("button", { name: /Bỏ tệp mon-hoc\.xlsx/ });
    await user.click(removeButton);
    expect(within(dialog).queryByText("mon-hoc.xlsx")).not.toBeInTheDocument();

    const dropzoneLabel = within(dialog)
      .getByText("Kéo thả tệp Excel vào đây hoặc chọn từ máy")
      .closest("label") as HTMLLabelElement;
    fireEvent.drop(dropzoneLabel, { dataTransfer: { files: [validFile] } });
    expect(within(dialog).getByText("mon-hoc.xlsx")).toBeVisible();
  });

  it("renders English dropzone labels in en locale", async () => {
    renderWithProviders(
      <ExcelImportDialog
        open
        group={GROUP}
        api={makeApi()}
        onOpenChange={vi.fn()}
        onImported={vi.fn()}
        onDownloadTemplate={vi.fn()}
      />,
      { locale: "en", messages: en },
    );

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Choose file")).toBeVisible();
  });
});
