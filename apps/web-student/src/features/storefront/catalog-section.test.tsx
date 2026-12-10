import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type * as SessionApi from "@/features/session/api";
import enMessages from "@/messages/en.json";
import { FULL_CARD, PART_CARD } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import { CATALOG_PREVIEW_SIZE } from "./catalog-query";
import { CatalogSection } from "./catalog-section";
import styles from "./catalog-section.module.css";
import { DEFAULT_EXAM_KINDS, HeroSection } from "./landing-sections";
import type { Loaded, ProductPage } from "./types";

const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/" }));
vi.mock("@/features/session/api", async () => {
  const actual = await vi.importActual<typeof SessionApi>("@/features/session/api");
  return { ...actual, loadOptionalSession: async () => null };
});

function page(overrides: Partial<ProductPage> = {}): Loaded<ProductPage> {
  return {
    status: "ok",
    data: { items: [FULL_CARD, PART_CARD], page: 0, size: CATALOG_PREVIEW_SIZE, totalItems: 30, totalPages: 4, ...overrides },
  };
}

beforeEach(() => {
  router.push.mockReset();
  router.replace.mockReset();
  router.refresh.mockReset();
});

describe("CatalogSection · khối xem trước ở trang giới thiệu (UNI-3163)", () => {
  it("hiện dải thẻ xem trước, không còn thanh lọc trên landing, có nút Xem tất cả bài thi dẫn sang /exams", () => {
    renderWithProviders(<CatalogSection products={page()} />);

    expect(screen.getByRole("heading", { level: 2, name: "Chọn bài thi" })).toBeInTheDocument();
    const viewAll = screen.getByRole("link", { name: "Xem tất cả bài thi" });
    expect(viewAll).toHaveAttribute("href", "/exams");
    expect(screen.queryByRole("search")).toBeNull();
    expect(screen.getByText("Hiển thị 1–2 trong 30 bài thi đang mở bán")).toBeInTheDocument();

    const carousel = screen.getByRole("region", { name: "Danh sách bài thi" });
    expect(carousel).toHaveAttribute("tabindex", "0");
    expect(within(carousel).getAllByRole("article")).toHaveLength(2);
  });

  it("giới hạn tối đa CATALOG_PREVIEW_SIZE thẻ dù máy chủ trả nhiều hơn", () => {
    const many = Array.from({ length: CATALOG_PREVIEW_SIZE + 4 }, (_, index) => ({
      ...FULL_CARD,
      code: `HSA-${index + 1}`,
      name: `Đề HSA số ${index + 1}`,
    }));
    renderWithProviders(<CatalogSection products={page({ items: many, totalItems: 20 })} />);

    const carousel = screen.getByRole("region", { name: "Danh sách bài thi" });
    expect(within(carousel).getAllByRole("article")).toHaveLength(CATALOG_PREVIEW_SIZE);
    expect(screen.getByText(`Hiển thị 1–${CATALOG_PREVIEW_SIZE} trong 20 bài thi đang mở bán`)).toBeInTheDocument();
  });

  it("chưa có bài nào: hiện trạng thái rỗng và ẩn nút Xem tất cả bài thi", () => {
    renderWithProviders(<CatalogSection products={page({ items: [], totalItems: 0, totalPages: 0 })} />);

    expect(screen.getByRole("heading", { name: "Hiện chưa có bài thi nào đang mở bán" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Xem tất cả bài thi" })).toBeNull();
  });

  it("lỗi tải: báo lỗi và Thử lại làm mới trang", async () => {
    renderWithProviders(<CatalogSection products={{ status: "error" }} />);

    expect(screen.getByRole("alert")).toHaveTextContent("Chưa tải được danh sách bài thi. Vui lòng thử lại.");
    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(router.refresh).toHaveBeenCalledTimes(1);
  });

  it("tiếng Anh: hiện nhãn View all exams dẫn tới /exams", () => {
    renderWithProviders(<CatalogSection products={page()} />, { locale: "en", messages: enMessages });

    expect(screen.getByRole("heading", { level: 2, name: "Choose an exam" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "View all exams" })).toHaveAttribute("href", "/exams");
  });

  it("cuộn vòng: → ở cuối dải vòng về thẻ đầu, ← ở đầu dải nhảy tới cuối", async () => {
    const width = vi.spyOn(HTMLElement.prototype, "scrollWidth", "get").mockReturnValue(2000);
    const client = vi.spyOn(HTMLElement.prototype, "clientWidth", "get").mockReturnValue(600);
    const scrollTo = vi.fn();
    try {
      renderWithProviders(<CatalogSection products={page({ totalItems: 2, totalPages: 1 })} />);
      const carousel = screen.getByRole("region", { name: "Danh sách bài thi" });
      carousel.scrollTo = scrollTo as unknown as typeof carousel.scrollTo;
      const next = await screen.findByRole("button", { name: "Cuộn danh sách sang phải" });
      await waitFor(() => expect(next).toBeEnabled());

      carousel.scrollLeft = 1400;
      await userEvent.click(next);
      expect(scrollTo).toHaveBeenLastCalledWith({ left: 0, behavior: "smooth" });

      carousel.scrollLeft = 0;
      await userEvent.click(screen.getByRole("button", { name: "Cuộn danh sách sang trái" }));
      expect(scrollTo).toHaveBeenLastCalledWith({ left: 1400, behavior: "smooth" });
    } finally {
      width.mockRestore();
      client.mockRestore();
    }
  });

  function renderScrollableRail() {
    renderWithProviders(<CatalogSection products={page({ totalItems: 2, totalPages: 1 })} />);
    const rail = screen.getByRole("region", { name: "Danh sách bài thi" });
    Object.defineProperties(rail, { scrollWidth: { value: 1000 }, clientWidth: { value: 400 } });
    fireEvent.resize(window);
    const link = within(rail).getByRole("link", { name: FULL_CARD.name });
    return { rail, link };
  }

  it("chỉ khóa chọn chữ trong lúc kéo ngang và giữ nguyên vùng chọn ngoài danh mục", () => {
    const { rail } = renderScrollableRail();
    const stats = within(rail).getAllByRole("article")[0]!.querySelector("p")!;
    const outside = screen.getByRole("heading", { name: "Chọn bài thi" });
    const selection = window.getSelection()!;
    const sheet = document.createElement("style");
    sheet.textContent = readFileSync("src/features/storefront/catalog-section.module.css", "utf8")
      .replaceAll(".rail", `.${styles.rail}`);
    document.head.append(sheet);
    const mouse = { pointerId: 1, pointerType: "mouse", isPrimary: true, button: 0, buttons: 1, clientX: 200 };
    try {
      expect(rail).toHaveAttribute("data-scrollable");
      expect(getComputedStyle(rail).userSelect).not.toBe("none");
      fireEvent.pointerDown(stats, mouse);
      fireEvent.pointerMove(stats, { ...mouse, clientX: 198 });
      selection.selectAllChildren(stats);
      expect(getComputedStyle(rail).userSelect).not.toBe("none");
      expect(selection.toString()).toBe(stats.textContent);
      fireEvent.pointerMove(stats, { ...mouse, clientX: 180 });
      expect(getComputedStyle(rail).userSelect).toBe("none");
      expect(selection.toString()).toBe("");
      fireEvent.pointerUp(stats, { ...mouse, buttons: 0, clientX: 180 });
      expect(getComputedStyle(rail).userSelect).not.toBe("none");

      selection.selectAllChildren(outside);
      fireEvent.pointerDown(stats, mouse);
      fireEvent.pointerMove(stats, { ...mouse, clientX: 180 });
      fireEvent.pointerCancel(stats, mouse);
      expect(selection.toString()).toBe(outside.textContent);
      expect(getComputedStyle(rail).userSelect).not.toBe("none");
    } finally {
      selection.removeAllRanges();
      sheet.remove();
    }
  });

  it("rê dọc khỏi hành động thì hủy click kể cả khi quay lại, không cuộn ngang", () => {
    const { rail, link } = renderScrollableRail();
    const click = vi.fn((event: Event) => event.preventDefault());
    link.addEventListener("click", click);
    const mouse = { pointerId: 1, pointerType: "mouse", isPrimary: true, button: 0, buttons: 1, clientX: 250, clientY: 40 };
    fireEvent.pointerDown(link, mouse);
    fireEvent.pointerMove(link, { ...mouse, clientY: 140 });
    fireEvent.pointerMove(link, mouse);
    fireEvent.pointerUp(link, { ...mouse, buttons: 0 });
    fireEvent.click(link, { detail: 1 });
    expect(click).not.toHaveBeenCalled();
    expect(rail.scrollLeft).toBe(0);

    fireEvent.pointerDown(link, mouse);
    fireEvent.pointerUp(link, { ...mouse, clientY: 140, buttons: 0 });
    fireEvent.click(link, { detail: 1 });
    expect(click).not.toHaveBeenCalled();
    fireEvent.pointerDown(link, mouse);
    fireEvent.pointerUp(link, { ...mouse, clientY: 42, buttons: 0 });
    fireEvent.click(link, { detail: 1 });
    expect(click).toHaveBeenCalledTimes(1);
  });

  it("kéo ngang từ hành động trên thẻ cuộn trước khi thả, chỉ hủy đúng cú nhấp sau kéo", async () => {
    const { rail, link } = renderScrollableRail();
    const click = vi.fn((event: Event) => event.preventDefault());
    link.addEventListener("click", click);
    const mouse = { pointerId: 1, pointerType: "mouse", isPrimary: true, button: 0, buttons: 1 };
    const down = () => fireEvent.pointerDown(link, { ...mouse, clientX: 250 });
    const move = (x: number) => fireEvent.pointerMove(link, { ...mouse, clientX: x });
    const up = (x: number) => fireEvent.pointerUp(link, { ...mouse, buttons: 0, clientX: x });
    down();
    move(248);
    expect(rail.scrollLeft).toBe(0);
    up(248);
    fireEvent.click(link, { detail: 1 });
    expect(click).toHaveBeenCalledTimes(1);

    down();
    move(225);
    move(180);
    await waitFor(() => expect(rail.scrollLeft).toBe(70));
    move(205);
    await waitFor(() => expect(rail.scrollLeft).toBe(45));
    up(205);
    fireEvent.click(link, { detail: 1 });
    expect(click).toHaveBeenCalledTimes(1);
    fireEvent.click(link, { detail: 0 });
    expect(click).toHaveBeenCalledTimes(2);
    down();
    up(250);
    fireEvent.click(link, { detail: 1 });
    expect(click).toHaveBeenCalledTimes(3);
  });

  it("để trình duyệt xử lý vuốt cảm ứng và bỏ khung cuộn đang chờ khi chuột bị hủy", async () => {
    const { rail } = renderScrollableRail();
    for (const pointerType of ["touch", "mouse"]) {
      const pointer = { pointerId: 2, pointerType, isPrimary: true, button: 0, buttons: 1 };
      fireEvent.pointerDown(rail, { ...pointer, clientX: 200 });
      fireEvent.pointerMove(rail, { ...pointer, clientX: 120 });
      if (pointerType === "mouse") fireEvent.pointerCancel(rail, pointer);
      await act(() => new Promise<void>((resolve) => requestAnimationFrame(() => resolve())));
      expect(rail.scrollLeft).toBe(0);
      fireEvent.pointerUp(rail, { ...pointer, buttons: 0, clientX: 120 });
    }
  });

  it("phím mũi tên đi một thẻ theo kích thước thật và tôn trọng giảm chuyển động", async () => {
    const width = vi.spyOn(HTMLElement.prototype, "scrollWidth", "get").mockReturnValue(1200);
    const client = vi.spyOn(HTMLElement.prototype, "clientWidth", "get").mockReturnValue(320);
    const media = window.matchMedia;
    const motion = vi.spyOn(window, "matchMedia").mockImplementation((query) => ({
      ...media(query), matches: query === "(prefers-reduced-motion: reduce)",
    }));
    try {
      renderWithProviders(<CatalogSection products={page({ totalItems: 2, totalPages: 1 })} />);
      const rail = screen.getByRole("region", { name: "Danh sách bài thi" });
      const next = await screen.findByRole("button", { name: "Cuộn danh sách sang phải" });
      const target = within(rail).getAllByRole("article")[1]!.parentElement!;
      Object.defineProperty(target, "offsetLeft", { configurable: true, value: 273 });
      rail.scrollBy = vi.fn();
      rail.scrollTo = vi.fn();
      rail.focus();
      fireEvent.keyDown(rail, { key: "ArrowRight" });
      expect(rail.scrollBy).toHaveBeenCalledWith({ left: 273, behavior: "instant" });
      fireEvent.keyDown(within(rail).getByRole("link", { name: FULL_CARD.name }), { key: "ArrowRight" });
      expect(rail.scrollBy).toHaveBeenCalledTimes(1);
      rail.scrollLeft = 880;
      await userEvent.click(next);
      expect(rail.scrollTo).toHaveBeenCalledWith({ left: 0, behavior: "instant" });
    } finally {
      motion.mockRestore();
      width.mockRestore();
      client.mockRestore();
    }
  });
});

describe("HeroSection · TSA (AC-1)", () => {
  it("danh sách dự phòng có 10 mã với TSA sau VSAT và HeroSection không truyền examKinds vẫn có liên kết TSA tới /exams?kind=TSA", () => {
    expect(DEFAULT_EXAM_KINDS).toHaveLength(10);
    expect(DEFAULT_EXAM_KINDS.indexOf("TSA")).toBe(DEFAULT_EXAM_KINDS.indexOf("VSAT") + 1);

    renderWithProviders(<HeroSection />);
    const tsaLink = screen.getByRole("link", { name: "TSA" });
    expect(tsaLink).toHaveAttribute("href", "/exams?kind=TSA");
  });
});
