import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { PromotionCartPreviewCard } from "../components/promotion-cart-preview";
import { PromotionForm } from "../components/promotion-form";
import {
  BUNDLE_ID_1,
  BUNDLES_PATH,
  EXAM_ID_1,
  EXAM_ID_2,
  EXAM_KINDS_PATH,
  EXAMS_PATH,
  OPS_PROMO_PERMISSIONS,
  PROMO_CART_PREVIEW_PATH,
  PROMO_ID_1,
  cartQuoteFixture,
  promotionDetailFixture,
  renderWithPermissions,
} from "./promotion-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => `/promotions/${PROMO_ID_1}/edit`,
  useSearchParams: () => new URLSearchParams(),
}));

withRealApi();

const EXAM_ID_3 = "33333333-3333-4333-8333-333333333333";
const EXAM_ID_4 = "44444444-4444-4444-8444-444444444444";
const EXAM_ID_5 = "55555555-5555-4555-8555-555555555555";
const EXAM_ID_BEYOND_PAGE1 = "77777777-7777-4777-8777-777777777777";
const BUNDLE_ID_BEYOND_PAGE1 = "88888888-8888-4888-8888-888888888888";

const UUID_REGEX = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;

beforeEach(() => {
  fakeApi.get(EXAM_KINDS_PATH, ok([]));
  fakeApi.get(EXAMS_PATH, ok({ items: [], page: 0, size: 100, totalItems: 0, totalPages: 0 }));
  fakeApi.get(BUNDLES_PATH, ok({ items: [], page: 0, size: 100, totalItems: 0, totalPages: 0 }));
});

afterEach(() => {
  vi.restoreAllMocks();
});

async function pickProduct(user: ReturnType<typeof userEvent.setup>, optionPattern: RegExp, search?: string) {
  const trigger = await screen.findByRole("combobox", {
    name: /Thêm sản phẩm vào giỏ thử|Add product to preview cart/i,
  });
  await user.click(trigger);
  if (search) {
    const filterInput = screen.getByRole("combobox", { name: /Tìm sản phẩm|Search products/i });
    await user.type(filterInput, search);
  }
  const option = await screen.findByRole("option", { name: optionPattern });
  await user.click(option);
}

describe("PromotionCartPreviewCard (AC-1, AC-4, AC-5)", () => {
  it("AC-1 (ĐT 53): chọn A × 2 + B × 1 gọi POST /cart-preview và hiện giảm 92.000 đ, tổng 368.000 đ cùng phân bổ từng đơn vị", async () => {
    fakeApi.get(
      EXAMS_PATH,
      ok({
        items: [{ id: EXAM_ID_1, code: "EXAM-A", name: "Đề A", kind: "HSA", scope: "FULL", status: "PUBLISHED" }],
        page: 0,
        size: 100,
        totalItems: 1,
        totalPages: 1,
      }),
    );
    fakeApi.get(
      BUNDLES_PATH,
      ok({
        items: [{ id: BUNDLE_ID_1, code: "BUNDLE-B", name: "Bộ đề B", status: "PUBLISHED" }],
        page: 0,
        size: 100,
        totalItems: 1,
        totalPages: 1,
      }),
    );
    fakeApi.post(PROMO_CART_PREVIEW_PATH, () => ok(cartQuoteFixture()));

    const user = userEvent.setup();
    renderWithPermissions(<PromotionCartPreviewCard promotionId={PROMO_ID_1} />);

    // Trạng thái rỗng trước khi chọn sản phẩm
    expect(await screen.findByText(/Chưa chọn sản phẩm nào/)).toBeInTheDocument();

    await pickProduct(user, /EXAM-A - Đề A/);
    await user.click(screen.getByRole("button", { name: /Tăng số lượng EXAM-A - Đề A/ }));
    await pickProduct(user, /BUNDLE-B - Bộ đề B/, "Bộ đề B");

    await waitFor(() => {
      const lastCall = fakeApi.calls.filter((c) => c.path === PROMO_CART_PREVIEW_PATH).at(-1);
      expect(lastCall?.options?.body).toEqual({
        promotionId: PROMO_ID_1,
        lines: [
          { productType: "EXAM", productId: EXAM_ID_1, quantity: 2 },
          { productType: "BUNDLE", productId: BUNDLE_ID_1, quantity: 1 },
        ],
      });
    });

    expect(await screen.findByText("-92.000 đ")).toBeInTheDocument();
    expect(screen.getByText("368.000 đ")).toBeInTheDocument();
    expect(screen.getByText("500.000 đ")).toBeInTheDocument();
    expect(screen.getByText("-40.000 đ")).toBeInTheDocument();
    expect(screen.getByText(/Đã áp mã SALE20/)).toBeInTheDocument();
    expect(screen.getAllByText(/Phân bổ mã -16\.000 đ/)).toHaveLength(2);
    expect(screen.getByText(/Phân bổ mã -60\.000 đ/)).toBeInTheDocument();
  });

  it("#picker: chọn 1–5 sản phẩm bằng ô tìm kiếm gửi q lên máy chủ (tìm được sản phẩm ngoài trang đầu, giữ scopeItems), khoá khi đủ 5, không có ô nhập id và không lộ UUID", async () => {
    const page1Exams = [
      { id: EXAM_ID_1, code: "EX-01", name: "Đề Toán 01", kind: "HSA", scope: "FULL", status: "PUBLISHED" },
      { id: EXAM_ID_2, code: "EX-02", name: "Đề Lý 02", kind: "HSA", scope: "FULL", status: "PUBLISHED" },
      { id: EXAM_ID_3, code: "EX-03", name: "Đề Hóa 03", kind: "HSA", scope: "FULL", status: "PUBLISHED" },
      { id: EXAM_ID_4, code: "EX-04", name: "Đề Sinh 04", kind: "HSA", scope: "FULL", status: "PUBLISHED" },
    ];
    const beyondPage1Exam = {
      id: EXAM_ID_BEYOND_PAGE1,
      code: "EX-101",
      name: "Đề Ngoài Trang Đầu 101",
      kind: "HSA",
      scope: "FULL",
      status: "PUBLISHED",
    };
    const beyondPage1Bundle = {
      id: BUNDLE_ID_BEYOND_PAGE1,
      code: "BND-101",
      name: "Bộ đề Ngoài Trang Đầu 101",
      status: "PUBLISHED",
    };

    fakeApi.get(EXAMS_PATH, (call) => {
      const q = (call.options?.params as { query?: { q?: string } })?.query?.q;
      if (q && q.includes("101")) {
        return ok({ items: [beyondPage1Exam], page: 0, size: 100, totalItems: 1, totalPages: 1 });
      }
      return ok({ items: page1Exams, page: 0, size: 100, totalItems: 101, totalPages: 2 });
    });
    fakeApi.get(BUNDLES_PATH, (call) => {
      const q = (call.options?.params as { query?: { q?: string } })?.query?.q;
      if (q && q.includes("BND-101")) {
        return ok({ items: [beyondPage1Bundle], page: 0, size: 100, totalItems: 1, totalPages: 1 });
      }
      return ok({ items: [], page: 0, size: 100, totalItems: 101, totalPages: 2 });
    });
    fakeApi.post(PROMO_CART_PREVIEW_PATH, () => ok(cartQuoteFixture()));

    const user = userEvent.setup();
    const { container } = renderWithPermissions(
      <PromotionCartPreviewCard
        promotionId={PROMO_ID_1}
        scopeItems={[{ id: EXAM_ID_5, code: "EX-SCOPE", name: "Đề Trong Phạm Vi", type: "EXAM" }]}
      />,
    );

    expect(screen.queryByPlaceholderText(/uuid|productId|examId/i)).not.toBeInTheDocument();

    await pickProduct(user, /EX-SCOPE - Đề Trong Phạm Vi/, "EX-SCOPE");
    await pickProduct(user, /EX-101 - Đề Ngoài Trang Đầu 101/, "EX-101");
    expect(
      fakeApi.calls.some(
        (c) =>
          c.path === EXAMS_PATH &&
          (c.options?.params as { query?: { q?: string } })?.query?.q === "EX-101",
      ),
    ).toBe(true);
    await pickProduct(user, /BND-101 - Bộ đề Ngoài Trang Đầu 101/, "BND-101");
    expect(
      fakeApi.calls.some(
        (c) =>
          c.path === BUNDLES_PATH &&
          (c.options?.params as { query?: { q?: string } })?.query?.q === "BND-101",
      ),
    ).toBe(true);
    await pickProduct(user, /EX-01/, "Toan 01");
    await pickProduct(user, /EX-02/);

    expect(screen.getByText("5/5 sản phẩm")).toBeInTheDocument();
    expect(screen.getByText("Đã đạt tối đa 5 sản phẩm trong giỏ thử.")).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Thêm sản phẩm vào giỏ thử" })).toBeDisabled();

    expect(container.textContent).not.toMatch(UUID_REGEX);

    await user.click(screen.getByRole("button", { name: /Bỏ EX-02/ }));
    expect(screen.getByText("4/5 sản phẩm")).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Thêm sản phẩm vào giỏ thử" })).toBeEnabled();
  });

  it("#savedVersionNotice: tạo mới khoá khung thử kèm giải thích; sửa form có thay đổi chưa lưu thì hiện 'Đang thử bản đã lưu'", async () => {
    const { unmount } = renderWithPermissions(<PromotionCartPreviewCard />);

    const picker = screen.getByRole("combobox", { name: "Thêm sản phẩm vào giỏ thử" });
    expect(picker).toBeDisabled();
    const describedBy = picker.getAttribute("aria-describedby");
    expect(describedBy).toBeTruthy();
    expect(document.getElementById(describedBy!)).toHaveTextContent(/lưu khuyến mãi trước/i);
    expect(fakeApi.calls).toHaveLength(0);
    unmount();

    const user = userEvent.setup();
    renderWithPermissions(
      <PromotionForm
        mode="edit"
        initialDetail={promotionDetailFixture({ id: PROMO_ID_1, name: "Voucher Goc" })}
      />,
    );

    expect(screen.queryByText(/Đang thử bản đã lưu/)).not.toBeInTheDocument();

    const nameInput = screen.getByLabelText(/Tên khuyến mãi/);
    await user.type(nameInput, " moi");

    expect(await screen.findByText(/Đang thử bản đã lưu/)).toBeInTheDocument();
  });

  it("AC-5: đủ 4 trạng thái (đang tải, rỗng, lỗi kèm thử lại, có dữ liệu gồm MIN_SUBTOTAL) và en-GB không rò tiếng Việt", async () => {
    // 1) Đang tải danh sách sản phẩm
    fakeApi.pending(EXAMS_PATH, "GET");
    fakeApi.pending(BUNDLES_PATH, "GET");
    const loadingView = renderWithPermissions(<PromotionCartPreviewCard promotionId={PROMO_ID_1} />);
    await waitFor(() => {
      expect(document.querySelector('[aria-busy="true"]')).not.toBeNull();
    });
    loadingView.unmount();

    // 2) Lỗi tải danh sách -> Thử lại -> Lỗi cart-preview -> Thử lại -> Hiện MIN_SUBTOTAL
    fakeApi.reset();
    let examFails = true;
    let previewFails = true;
    fakeApi.get(EXAMS_PATH, () => {
      if (examFails) return fail(500, { code: "INTERNAL_ERROR", message: "Raw DB boom" });
      return ok({
        items: [{ id: EXAM_ID_1, code: "HSA-01", name: "Đề HSA số 1", kind: "HSA", scope: "FULL", status: "PUBLISHED" }],
        page: 0,
        size: 100,
        totalItems: 1,
        totalPages: 1,
      });
    });
    fakeApi.get(BUNDLES_PATH, () => {
      if (examFails) return fail(500, { code: "INTERNAL_ERROR" });
      return ok({ items: [], page: 0, size: 100, totalItems: 0, totalPages: 0 });
    });
    fakeApi.post(PROMO_CART_PREVIEW_PATH, () => {
      if (previewFails) return fail(500, { code: "INTERNAL_ERROR", message: "Raw preview fail" });
      return ok(
        cartQuoteFixture({
          voucher: {
            code: "SALE20",
            state: "MIN_SUBTOTAL",
            discountVnd: 0,
            shortfallVnd: 120000,
          },
          totals: {
            listVnd: 100000,
            promotionVnd: 20000,
            voucherVnd: 0,
            amountDueVnd: 80000,
          },
        }),
      );
    });

    const user = userEvent.setup();
    const { unmount } = renderWithPermissions(<PromotionCartPreviewCard promotionId={PROMO_ID_1} />);

    const loadAlert = await screen.findByRole("alert");
    expect(loadAlert).toHaveTextContent(/lỗi hệ thống/i);
    expect(screen.queryByText("Raw DB boom")).not.toBeInTheDocument();

    examFails = false;
    await user.click(within(loadAlert).getByRole("button", { name: "Thử lại" }));

    await pickProduct(user, /HSA-01/);
    const quoteAlert = await screen.findByRole("alert");
    expect(screen.queryByText("Raw preview fail")).not.toBeInTheDocument();

    previewFails = false;
    await user.click(within(quoteAlert).getByRole("button", { name: "Thử lại" }));

    expect(await screen.findByText(/còn thiếu 120\.000 đ/)).toBeInTheDocument();
    expect(screen.getByText("80.000 đ")).toBeInTheDocument();
    expect(screen.queryByText(/-0\s*đ/)).not.toBeInTheDocument();
    expect(screen.queryByText("Giảm mã ưu đãi")).not.toBeInTheDocument();
    unmount();

    // 3) Locale en-GB không rò chữ tiếng Việt ngoài [data-exam-content]
    const enView = renderWithPermissions(
      <PromotionCartPreviewCard promotionId={PROMO_ID_1} hasUnsavedChanges />,
      { locale: "en-GB" },
    );

    expect(await screen.findByText(/Testing saved version/)).toBeInTheDocument();
    await pickProduct(user, /HSA-01/);
    expect(await screen.findByText("80,000 VND")).toBeInTheDocument();
    expect(screen.getByText(/120,000 VND short/)).toBeInTheDocument();
    expect(screen.queryByText(/-0\s*VND/)).not.toBeInTheDocument();
    expect(screen.queryByText("Voucher discount")).not.toBeInTheDocument();

    const leakedVietnamese = Array.from(enView.container.querySelectorAll("*"))
      .filter((el) => !el.closest("[data-exam-content]") && el.children.length === 0)
      .map((el) => el.textContent ?? "")
      .filter((txt) => /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i.test(txt));
    expect(leakedVietnamese).toEqual([]);
  });

  it("ops.admin thiếu EXAM.VIEW không gọi /exams hay /bundles nhưng vẫn thử được từ scopeItems", async () => {
    fakeApi.post(PROMO_CART_PREVIEW_PATH, () => ok(cartQuoteFixture()));

    const user = userEvent.setup();
    renderWithPermissions(
      <PromotionCartPreviewCard
        promotionId={PROMO_ID_1}
        scopeItems={[{ id: EXAM_ID_1, code: "E1", name: "Scoped Exam", type: "EXAM" }]}
      />,
      { permissions: OPS_PROMO_PERMISSIONS },
    );

    await pickProduct(user, /E1 - Scoped Exam/);
    expect(await screen.findByText("368.000 đ")).toBeInTheDocument();
    expect(fakeApi.calls.some((c) => c.path === EXAMS_PATH || c.path === BUNDLES_PATH)).toBe(false);
  });

  it("super admin (realm MASTER, không có vai trò nào) vượt cổng EXAM.VIEW và thử với giỏ đầy đủ", async () => {
    fakeApi.get(
      EXAMS_PATH,
      ok({
        items: [{ id: EXAM_ID_1, code: "EXAM-A", name: "Đề A", kind: "HSA", scope: "FULL", status: "PUBLISHED" }],
        page: 0,
        size: 100,
        totalItems: 1,
        totalPages: 1,
      }),
    );
    fakeApi.post(PROMO_CART_PREVIEW_PATH, () => ok(cartQuoteFixture()));

    const user = userEvent.setup();
    renderWithPermissions(<PromotionCartPreviewCard promotionId={PROMO_ID_1} />, {
      realm: "MASTER",
      permissions: [],
    });

    await pickProduct(user, /EXAM-A - Đề A/);
    expect(await screen.findByText("368.000 đ")).toBeInTheDocument();
    expect(fakeApi.calls.some((c) => c.path === EXAMS_PATH)).toBe(true);
    expect(fakeApi.calls.some((c) => c.path === BUNDLES_PATH)).toBe(true);
  });
});
