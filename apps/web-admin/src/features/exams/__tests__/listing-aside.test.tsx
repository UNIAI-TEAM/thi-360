import { COVER_ASPECT, COVER_PREVIEW_ASPECTS } from "@thi360/ui";
import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { mapExamDetail } from "../api-mapping";
import { mapListing } from "../listing/api";
import { ListingCardPreview } from "../listing/listing-aside";
import { EXAM_ID, examDetailWire } from "./fake-exams-server";
import { COVER_URL, listingServer, listingWire, renderListingTab } from "./listing-fixtures";

vi.mock("next/navigation", () => ({
  usePathname: () => `/exams/${EXAM_ID}/listing`,
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}));

beforeEach(() => {
  window.history.replaceState(null, "", `/exams/${EXAM_ID}/listing`);
});

function mockEditorSizes(dialog: HTMLElement) {
  const sizes: Record<string, { width: number; height: number }> = {
    "cover-main": { width: 320, height: 180 },
    storefront: { width: 205, height: 100 },
    detail: { width: 320, height: 120 },
    myExams: { width: 160, height: 90 },
  };
  for (const [id, size] of Object.entries(sizes)) {
    const frame = dialog.querySelector(`[data-focus-frame="${id}"]`) as HTMLElement | null;
    if (!frame) continue;
    const rect = {
      x: 0,
      y: 0,
      top: 0,
      left: 0,
      right: size.width,
      bottom: size.height,
      width: size.width,
      height: size.height,
      toJSON: () => ({}),
    } as DOMRect;
    frame.getBoundingClientRect = () => rect;
    const img = frame.querySelector("img") as HTMLImageElement | null;
    if (img) {
      Object.defineProperty(img, "naturalWidth", { value: 2000, configurable: true });
      Object.defineProperty(img, "naturalHeight", { value: 1000, configurable: true });
      img.getBoundingClientRect = () => rect;
      fireEvent.load(img);
    }
  }
}

function parseAspectRatio(raw: string): number {
  const parts = raw.split("/").map((part) => Number(part.trim()));
  if (parts.length === 1) return parts[0]!;
  if (parts.length === 2 && parts[1]) return parts[0]! / parts[1]!;
  return Number.NaN;
}

describe("ListingCardPreview (AC-4 · ĐT-A 19, 47)", () => {
  it("nhánh có ảnh: khung xem trước dùng tỉ lệ 2,05 : 1 và áp đúng object-position theo coverFocus", () => {
    const exam = mapExamDetail(examDetailWire());
    const listing = mapListing(listingWire({ coverFocus: { x: 0.85, y: 0.2 } }));

    renderWithProviders(
      <ListingCardPreview exam={exam} terms={listing} coverUrl={COVER_URL} listing={listing} />,
    );

    const card = screen.getByTestId("listing-card-preview");
    const img = card.querySelector("img") as HTMLImageElement;
    expect(img).not.toBeNull();
    expect(parseAspectRatio(img.style.aspectRatio)).toBeCloseTo(COVER_PREVIEW_ASPECTS.storefront, 5);
    expect(img.className).not.toContain("aspect-video");
    expect(img).toHaveStyle({ objectPosition: "85% 20%" });
  });

  it("nhánh chưa có ảnh (mặc định): khung fallback cũng dùng tỉ lệ 2,05 : 1", () => {
    const exam = mapExamDetail(examDetailWire());
    const listing = mapListing(listingWire({ coverAssetId: undefined, coverUrl: undefined, coverFocus: null }));

    renderWithProviders(
      <ListingCardPreview exam={exam} terms={listing} coverUrl={null} listing={listing} />,
    );

    const card = screen.getByTestId("listing-card-preview");
    expect(card.querySelector("img")).toBeNull();
    const fallbackText = within(card).getByText(exam.code);
    const fallbackBox = fallbackText.parentElement as HTMLElement;
    expect(parseAspectRatio(fallbackBox.style.aspectRatio)).toBeCloseTo(COVER_PREVIEW_ASPECTS.storefront, 5);
    expect(fallbackBox.className).not.toContain("aspect-video");
  });

  it("trên màn Thông tin bán thật: ô tải giữ khung 16:9, cột xem trước dùng 2,05 : 1 và cập nhật ngay theo vị trí đang chỉnh", async () => {
    listingServer(listingWire({ coverFocus: null })).install();
    const user = userEvent.setup();
    renderListingTab();

    const uploadImg = await screen.findByRole("img", { name: "Ảnh bìa bài thi" });
    const uploadFrame = uploadImg.parentElement as HTMLElement;
    expect(parseAspectRatio(uploadFrame.style.aspectRatio)).toBeCloseTo(COVER_ASPECT, 5);

    const previewCard = screen.getByTestId("listing-card-preview");
    const previewImg = previewCard.querySelector("img") as HTMLImageElement;
    expect(parseAspectRatio(previewImg.style.aspectRatio)).toBeCloseTo(COVER_PREVIEW_ASPECTS.storefront, 5);
    expect(uploadImg).toHaveStyle({ objectPosition: "50% 50%" });
    expect(previewImg).toHaveStyle({ objectPosition: "50% 50%" });

    await user.click(screen.getByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
    mockEditorSizes(dialog);

    const mainFrame = dialog.querySelector('[data-focus-frame="cover-main"]') as HTMLElement;
    fireEvent.pointerDown(mainFrame, { pointerId: 1, clientX: 100, clientY: 50 });
    fireEvent.pointerMove(mainFrame, { pointerId: 1, clientX: 84, clientY: 50 });
    fireEvent.pointerUp(mainFrame, { pointerId: 1 });

    await user.click(within(dialog).getByRole("button", { name: "Lưu" }));

    expect(uploadImg).toHaveStyle({ objectPosition: "90% 50%" });
    expect(previewImg).toHaveStyle({ objectPosition: "90% 50%" });
  });
});
