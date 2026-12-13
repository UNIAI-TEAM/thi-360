import { Toaster, toast } from "@thi360/ui";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { StudentHeader } from "@/components/student-header";
import type * as SessionApi from "@/features/session/api";
import { BundleBuyPanel } from "@/features/storefront/bundle-buy-panel";
import { BuyPanel } from "@/features/storefront/buy-panel";
import type { ExamAccessResult } from "@/features/storefront/exam-access";
import { renderWithProviders } from "@/test/render";
import { accessRow, ADMIN_SESSION, FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
import enMessages from "@/messages/en.json";
import { AddToCartButton } from "../add-to-cart-button";
import { addLineToCart, CART_MAX_LINES, CART_MAX_QUANTITY, emptyCart, readCart, writeCart } from "../cart-store";

const mocks = vi.hoisted(() => ({
  session: { current: null as unknown },
  access: vi.fn<(codes: readonly string[]) => Promise<ExamAccessResult>>(),
}));

vi.mock("next/navigation", () => ({ usePathname: () => "/exams/HSA-FULL-01" }));
vi.mock("@/features/session/api", async () => {
  const actual = await vi.importActual<typeof SessionApi>("@/features/session/api");
  return { ...actual, loadOptionalSession: async () => mocks.session.current };
});

async function stubbedFetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  const request = input instanceof Request ? input : new Request(input, init);
  if (new URL(request.url).pathname === "/api/v1/me/exam-access/query") {
    const body: { codes: string[] } = await request.json();
    const result = await mocks.access(body.codes);
    if (result.kind === "forbidden") return new Response("{}", { status: 403 });
    return new Response(JSON.stringify({ items: result.rows }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  }
  return new Response("{}", { status: 404 });
}

beforeEach(() => {
  window.localStorage.clear();
  toast.dismiss();
  mocks.session.current = STUDENT_SESSION;
  mocks.access.mockReset();
  mocks.access.mockResolvedValue({ kind: "rows", rows: [accessRow({ state: "NONE" })] });
  vi.stubGlobal("fetch", vi.fn(stubbedFetch));
});

afterEach(() => {
  toast.dismiss();
  window.localStorage.clear();
  vi.unstubAllGlobals();
});

describe("Thêm vào giỏ trên BuyPanel và BundleBuyPanel (AC-1, AC-2)", () => {
  it("AC-1 (ĐT 1): bấm Thêm vào giỏ ở đề còn bán thêm dòng số lượng 1, biểu tượng giỏ hiện 1, toast có liên kết Xem giỏ", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <>
        <StudentHeader account={{ kind: "user", session: STUDENT_SESSION }} />
        <BuyPanel product={FULL_DETAIL} />
        <Toaster />
      </>,
    );

    const addButton = await screen.findByRole("button", { name: "Thêm vào giỏ" });
    await user.click(addButton);

    await waitFor(() => {
      const stored = readCart(STUDENT_SESSION.id);
      expect(stored.lines).toHaveLength(1);
      expect(stored.lines[0]!.code).toBe("HSA-FULL-01");
      expect(stored.lines[0]!.quantity).toBe(1);
    });

    const banner = screen.getByRole("banner");
    const cartLink = within(banner).getByRole("link", { name: "Giỏ hàng (1 sản phẩm)" });
    expect(cartLink).toHaveAttribute("href", "/cart");
    expect(cartLink.querySelector("[data-cart-count]")).toHaveTextContent("1");

    const viewCartLink = await screen.findByRole("link", { name: "Xem giỏ" });
    expect(viewCartLink).toHaveAttribute("href", "/cart");
  });

  it("AC-2 (ĐT 2, 4): thêm lần nữa tăng số lượng; ở 10 giữ 10 và báo 'Tối đa 10'; dòng thứ 21 bị từ chối 'Giỏ tối đa 20 sản phẩm'", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <>
        <BuyPanel product={FULL_DETAIL} />
        <Toaster />
      </>,
    );

    const addButton = await screen.findByRole("button", { name: "Thêm vào giỏ" });
    await user.click(addButton);
    await user.click(addButton);

    await waitFor(() => {
      expect(readCart(STUDENT_SESSION.id).lines[0]!.quantity).toBe(2);
    });

    // Đưa lên 10 rồi bấm thêm lần nữa -> giữ 10 và báo "Tối đa 10".
    let fullQty = emptyCart(STUDENT_SESSION.id);
    for (let i = 0; i < CART_MAX_QUANTITY; i += 1) {
      fullQty = addLineToCart(fullQty, FULL_DETAIL.code).state;
    }
    writeCart(fullQty);

    await user.click(addButton);
    expect(await screen.findByText("Tối đa 10")).toBeInTheDocument();
    expect(readCart(STUDENT_SESSION.id).lines[0]!.quantity).toBe(CART_MAX_QUANTITY);

    // Đưa lên 20 sản phẩm khác rồi bấm thêm sản phẩm thứ 21 -> giữ 20 và báo "Giỏ tối đa 20 sản phẩm".
    let fullLines = emptyCart(STUDENT_SESSION.id);
    for (let i = 1; i <= CART_MAX_LINES; i += 1) {
      fullLines = addLineToCart(fullLines, `OTHER-${i}`).state;
    }
    writeCart(fullLines);

    await user.click(addButton);
    expect(await screen.findByText("Giỏ tối đa 20 sản phẩm")).toBeInTheDocument();
    expect(readCart(STUDENT_SESSION.id).lines).toHaveLength(CART_MAX_LINES);
  });

  it("bộ đề còn bán có nút Thêm vào giỏ; bộ đề ngừng bán và quản trị viên không có nút Thêm vào giỏ", async () => {
    const user = userEvent.setup();
    const bundle = { ...FULL_DETAIL, code: "BO-HSA-01", productType: "BUNDLE" as const, format: "BUNDLE" as const };
    const view = renderWithProviders(
      <>
        <BundleBuyPanel product={bundle} />
        <Toaster />
      </>,
    );

    const addBtn = await screen.findByRole("button", { name: "Thêm vào giỏ" });
    await user.click(addBtn);
    await waitFor(() => {
      expect(readCart(STUDENT_SESSION.id).lines.map((l) => l.code)).toEqual(["BO-HSA-01"]);
    });
    view.unmount();

    const unavailView = renderWithProviders(<BundleBuyPanel product={bundle} unavailable />);
    expect(screen.queryByRole("button", { name: "Thêm vào giỏ" })).toBeNull();
    unavailView.unmount();

    mocks.session.current = ADMIN_SESSION;
    renderWithProviders(<BuyPanel product={FULL_DETAIL} />);
    await screen.findByText(/không có nút mua hay vào bài thi/);
    expect(screen.queryByRole("button", { name: "Thêm vào giỏ" })).toBeNull();
  });

  it("UNI-3291: khách chưa đăng nhập vẫn thấy nút Thêm vào giỏ ở BuyPanel và BundleBuyPanel; bấm chuyển tới /login mang callbackUrl tự thêm", async () => {
    const user = userEvent.setup();
    const navigate = vi.fn();
    mocks.session.current = null;

    const buyPanelView = renderWithProviders(<BuyPanel product={FULL_DETAIL} />);
    expect(await screen.findByRole("button", { name: "Thêm vào giỏ" })).toBeInTheDocument();
    buyPanelView.unmount();

    const bundle = { ...FULL_DETAIL, code: "BO-HSA-01", productType: "BUNDLE" as const, format: "BUNDLE" as const };
    const bundleView = renderWithProviders(<BundleBuyPanel product={bundle} />);
    expect(await screen.findByRole("button", { name: "Thêm vào giỏ" })).toBeInTheDocument();
    bundleView.unmount();

    window.history.replaceState(null, "", "/exams?kind=HSA");
    renderWithProviders(
      <AddToCartButton code="HSA-FULL-01" quantity={2} iconOnly viewer="guest" navigate={navigate} />,
      { locale: "en", messages: enMessages },
    );
    const iconBtn = screen.getByRole("button", { name: "Add to cart" });
    expect(iconBtn).toHaveClass("min-h-11", "min-w-11");
    await user.click(iconBtn);

    expect(navigate).toHaveBeenCalledTimes(1);
    const target = new URL(navigate.mock.calls[0]![0] as string, "http://localhost:3000");
    expect(target.pathname).toBe("/login");
    const callbackUrl = target.searchParams.get("callbackUrl")!;
    const cb = new URL(callbackUrl, "http://localhost:3000");
    expect(cb.pathname).toBe("/exams");
    expect(cb.searchParams.get("kind")).toBe("HSA");
    expect(cb.searchParams.get("addToCart")).toBe("HSA-FULL-01");
    expect(cb.searchParams.get("addQty")).toBe("2");
    expect(cb.searchParams.get("addToken")).toBeTruthy();

    // Khi truyền guestReturnPath="/exams" (luồng Xác nhận mua), khách sau đăng nhập về đúng /exams.
    navigate.mockClear();
    const customReturnView = renderWithProviders(
      <AddToCartButton
        code="HSA-FULL-01"
        quantity={3}
        label="Chọn thêm bài thi khác"
        guestReturnPath="/exams"
        viewer="guest"
        navigate={navigate}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Chọn thêm bài thi khác" }));
    const customTarget = new URL(navigate.mock.calls[0]![0] as string, "http://localhost:3000");
    const customCb = new URL(customTarget.searchParams.get("callbackUrl")!, "http://localhost:3000");
    expect(customCb.pathname).toBe("/exams");
    expect(customCb.searchParams.get("kind")).toBeNull();
    expect(customCb.searchParams.get("addToCart")).toBe("HSA-FULL-01");
    expect(customCb.searchParams.get("addQty")).toBe("3");
    customReturnView.unmount();
    window.history.replaceState(null, "", "/");
  });
});
