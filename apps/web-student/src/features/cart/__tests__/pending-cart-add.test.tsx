import { Toaster, toast } from "@thi360/ui";
import { screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ProductCheckoutLookup } from "@/features/checkout/api";
import type { ExamAccessResult } from "@/features/storefront/exam-access";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { accessRow, ADMIN_SESSION, FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
import { readCart } from "../cart-store";
import {
  buildGuestAddToCartLoginUrl,
  parsePendingCartAdd,
  resetPendingCartAddMemoryForTests,
  stripPendingCartAddFromUrl,
} from "../pending-cart-add";
import { PendingCartAddHandler } from "../pending-cart-add-handler";

const navMocks = vi.hoisted(() => ({
  pathname: "/exams/HSA-FULL-01",
  search: "",
  replace: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  usePathname: () => navMocks.pathname,
  useSearchParams: () => new URLSearchParams(navMocks.search),
  useRouter: () => ({ replace: navMocks.replace, push: vi.fn(), refresh: vi.fn() }),
}));

beforeEach(() => {
  window.localStorage.clear();
  window.sessionStorage.clear();
  resetPendingCartAddMemoryForTests();
  toast.dismiss();
  navMocks.pathname = "/exams/HSA-FULL-01";
  navMocks.search = "";
  navMocks.replace.mockReset();
});

afterEach(() => {
  toast.dismiss();
  window.localStorage.clear();
  window.sessionStorage.clear();
  resetPendingCartAddMemoryForTests();
});

describe("pending-cart-add helpers", () => {
  it("buildGuestAddToCartLoginUrl giữ nguyên bộ lọc cũ, bỏ qua addQty khi = 1 và strip giữ lại các tham số khác", () => {
    const loginUrl = buildGuestAddToCartLoginUrl("/exams", "?kind=HSA&q=toan", "HSA-FULL-01", 1, () => "tok-1");
    const parsed = new URL(loginUrl, "http://localhost:3000");
    expect(parsed.pathname).toBe("/login");

    const callback = new URL(parsed.searchParams.get("callbackUrl")!, "http://localhost:3000");
    expect(callback.pathname).toBe("/exams");
    expect(callback.searchParams.get("kind")).toBe("HSA");
    expect(callback.searchParams.get("q")).toBe("toan");
    expect(callback.searchParams.get("addToCart")).toBe("HSA-FULL-01");
    expect(callback.searchParams.get("addQty")).toBeNull();
    expect(callback.searchParams.get("addToken")).toBe("tok-1");

    expect(parsePendingCartAdd(callback.searchParams)).toEqual({
      code: "HSA-FULL-01",
      quantity: 1,
      token: "tok-1",
    });
    expect(stripPendingCartAddFromUrl(callback.pathname, callback.searchParams)).toBe("/exams?kind=HSA&q=toan");
  });

  it("buildGuestAddToCartLoginUrl rơi về đường dẫn sạch nếu query gốc chứa mã hoá kép", () => {
    const loginUrl = buildGuestAddToCartLoginUrl("/exams", "?q=100%2520", "HSA-FULL-01", 3, () => "tok-2");
    const parsed = new URL(loginUrl, "http://localhost:3000");
    const callback = new URL(parsed.searchParams.get("callbackUrl")!, "http://localhost:3000");
    expect(callback.pathname).toBe("/exams");
    expect(callback.searchParams.get("q")).toBeNull();
    expect(callback.searchParams.get("addToCart")).toBe("HSA-FULL-01");
    expect(callback.searchParams.get("addQty")).toBe("3");
    expect(callback.searchParams.get("addToken")).toBe("tok-2");
  });
});

describe("PendingCartAddHandler · luồng khách đăng nhập rồi tự thêm (UNI-3291)", () => {
  it("tự thêm đúng sản phẩm (kèm số lượng) vào giỏ sau khi đăng nhập, hiện toast kèm Xem giỏ và gỡ tham số URL; tải lại / bấm Back không thêm lần hai", async () => {
    navMocks.pathname = "/exams";
    navMocks.search = "kind=HSA&addToCart=HSA-FULL-01&addQty=3&addToken=once-abc";

    const loadProduct = vi.fn<() => Promise<ProductCheckoutLookup>>(async () => ({
      status: "ok",
      product: FULL_DETAIL,
    }));
    const loadAccess = vi.fn<() => Promise<ExamAccessResult>>(async () => ({
      kind: "rows",
      rows: [accessRow({ state: "NONE" })],
    }));

    const first = renderWithProviders(
      <>
        <PendingCartAddHandler
          loadCurrentSession={async () => STUDENT_SESSION}
          loadProduct={loadProduct}
          loadAccess={loadAccess}
        />
        <Toaster />
      </>,
    );

    await waitFor(() => {
      const cart = readCart(STUDENT_SESSION.id);
      expect(cart.lines).toHaveLength(1);
      expect(cart.lines[0]!.code).toBe("HSA-FULL-01");
      expect(cart.lines[0]!.quantity).toBe(3);
    });

    expect(await screen.findByText("Đã thêm vào giỏ hàng.")).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "Xem giỏ" })).toHaveAttribute("href", "/cart");
    await waitFor(() =>
      expect(navMocks.replace).toHaveBeenCalledWith("/exams?kind=HSA", { scroll: false }),
    );
    first.unmount();

    // Mô phỏng tải lại trang hoặc bấm Back quay lại URL cũ mang cùng addToken: không gọi lại API, không thêm lần 2.
    navMocks.replace.mockClear();
    loadProduct.mockClear();
    loadAccess.mockClear();
    resetPendingCartAddMemoryForTests(); // Chỉ giữ sessionStorage như khi tải lại trang thật.

    renderWithProviders(
      <>
        <PendingCartAddHandler
          loadCurrentSession={async () => STUDENT_SESSION}
          loadProduct={loadProduct}
          loadAccess={loadAccess}
        />
        <Toaster />
      </>,
    );

    await waitFor(() =>
      expect(navMocks.replace).toHaveBeenCalledWith("/exams?kind=HSA", { scroll: false }),
    );
    expect(loadProduct).not.toHaveBeenCalled();
    expect(loadAccess).not.toHaveBeenCalled();
    expect(readCart(STUDENT_SESSION.id).lines[0]!.quantity).toBe(3);
  });

  it("tài khoản quản trị: không thêm vào giỏ, gỡ tham số URL và báo câu thân thiện (vi & en)", async () => {
    navMocks.pathname = "/exams/HSA-FULL-01";
    navMocks.search = "addToCart=HSA-FULL-01&addToken=admin-1";
    const loadProduct = vi.fn();
    const loadAccess = vi.fn();

    const viView = renderWithProviders(
      <>
        <PendingCartAddHandler
          loadCurrentSession={async () => ADMIN_SESSION}
          loadProduct={loadProduct}
          loadAccess={loadAccess}
        />
        <Toaster />
      </>,
    );

    expect(await screen.findByText("Tài khoản quản trị không thể thêm sản phẩm vào giỏ hàng.")).toBeInTheDocument();
    expect(navMocks.replace).toHaveBeenCalledWith("/exams/HSA-FULL-01", { scroll: false });
    expect(loadProduct).not.toHaveBeenCalled();
    expect(readCart(ADMIN_SESSION.id).lines).toHaveLength(0);
    viView.unmount();

    toast.dismiss();
    navMocks.replace.mockClear();
    navMocks.search = "addToCart=HSA-FULL-01&addToken=admin-2";
    renderWithProviders(
      <>
        <PendingCartAddHandler
          loadCurrentSession={async () => ADMIN_SESSION}
          loadProduct={loadProduct}
          loadAccess={loadAccess}
        />
        <Toaster />
      </>,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByText("Admin accounts cannot add items to the cart.")).toBeInTheDocument();
    expect(navMocks.replace).toHaveBeenCalledWith("/exams/HSA-FULL-01", { scroll: false });
  });

  it("sản phẩm đã ngừng bán hoặc tạm không bán: không thêm, gỡ tham số URL và báo thân thiện", async () => {
    navMocks.pathname = "/exams";
    navMocks.search = "addToCart=OLD-01&addToken=gone-1";

    renderWithProviders(
      <>
        <PendingCartAddHandler
          loadCurrentSession={async () => STUDENT_SESSION}
          loadProduct={async () => ({ status: "gone", product: { code: "OLD-01", name: "Đề cũ" } })}
          loadAccess={async () => ({ kind: "rows", rows: [] })}
        />
        <Toaster />
      </>,
    );

    expect(
      await screen.findByText("Sản phẩm hiện không còn bán nên chưa thể thêm vào giỏ hàng."),
    ).toBeInTheDocument();
    await waitFor(() => expect(navMocks.replace).toHaveBeenCalledWith("/exams", { scroll: false }));
    expect(readCart(STUDENT_SESSION.id).lines).toHaveLength(0);
  });

  it("sản phẩm đang có đơn chờ xử lý (CHECKING hoặc hasPendingFulfillment): không thêm và báo thân thiện", async () => {
    navMocks.pathname = "/exams/HSA-FULL-01";
    navMocks.search = "addToCart=HSA-FULL-01&addToken=checking-1";

    renderWithProviders(
      <>
        <PendingCartAddHandler
          loadCurrentSession={async () => STUDENT_SESSION}
          loadProduct={async () => ({ status: "ok", product: FULL_DETAIL })}
          loadAccess={async () => ({
            kind: "rows",
            rows: [accessRow({ state: "CHECKING", pendingOrderCode: "DH-1" })],
          })}
        />
        <Toaster />
      </>,
    );

    expect(
      await screen.findByText("Bạn đang có đơn hàng đang xử lý cho sản phẩm này nên chưa thể thêm vào giỏ."),
    ).toBeInTheDocument();
    await waitFor(() => expect(navMocks.replace).toHaveBeenCalledWith("/exams/HSA-FULL-01", { scroll: false }));
    expect(readCart(STUDENT_SESSION.id).lines).toHaveLength(0);
  });

  it("khách mở thẳng link có ?addToCart mà chưa đăng nhập: chỉ gỡ tham số, không thêm và không báo lỗi", async () => {
    navMocks.pathname = "/exams";
    navMocks.search = "kind=HSA&addToCart=HSA-FULL-01&addToken=guest-1";
    const loadProduct = vi.fn();

    renderWithProviders(
      <>
        <PendingCartAddHandler
          loadCurrentSession={async () => null}
          loadProduct={loadProduct}
        />
        <Toaster />
      </>,
    );

    await waitFor(() => expect(navMocks.replace).toHaveBeenCalledWith("/exams?kind=HSA", { scroll: false }));
    expect(loadProduct).not.toHaveBeenCalled();
  });
});
