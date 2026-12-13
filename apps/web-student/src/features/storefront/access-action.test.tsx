import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { accessRow, FULL_CARD } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import { AccessAction, AccessStatus, isOwnedAccess } from "./access-action";
import { ProductCard } from "./product-card";
import type { AccessView } from "./exam-access";

const PRODUCT = { code: "HSA-FULL-01", versionNo: 3, price: 199000 };
const CHECKOUT = "/checkout/HSA-FULL-01";

function renderAction(
  view: AccessView,
  variant: "card" | "detail" = "detail",
  onReload = vi.fn(),
  options?: Parameters<typeof renderWithProviders>[1],
) {
  const action = <AccessAction product={PRODUCT} view={view} variant={variant} onReload={onReload} />;
  const status = isOwnedAccess(view) ? <AccessStatus view={view} /> : undefined;
  const rendered = renderWithProviders(
    variant === "card" ? <ProductCard product={FULL_CARD} status={status} action={action} /> : action,
    options,
  );
  return { onReload, ...rendered };
}

const ready = (overrides: Parameters<typeof accessRow>[0]): AccessView => ({ kind: "ready", row: accessRow(overrides) });

describe("AccessAction · bảng nút TM 11.3", () => {
  it("khách: Mua bài thi dẫn tới /login kèm callbackUrl là /checkout/<code> không có v, p (AC-9)", () => {
    renderAction({ kind: "guest" });

    const href = screen.getByRole("link", { name: "Mua bài thi" }).getAttribute("href")!;
    expect(href).toBe(`/login?callbackUrl=${encodeURIComponent(CHECKOUT)}`);
    const callbackUrl = new URL(href, "http://x").searchParams.get("callbackUrl")!;
    expect(callbackUrl).toBe(CHECKOUT);
    expect(callbackUrl).not.toContain("?");
  });

  it("đang tải quyền: giữ chỗ cố định, chưa có nút Mua (AC-5)", () => {
    renderAction({ kind: "loading" });

    expect(screen.getByRole("status", { name: "Đang tải quyền" })).toHaveAttribute("aria-busy", "true");
    expect(screen.queryByRole("link", { name: /Mua/ })).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
  });

  it("lỗi tải quyền: báo lỗi và có nút Tải lại quyền, vẫn chưa có nút Mua (AC-5)", async () => {
    const { onReload } = renderAction({ kind: "error" });

    expect(screen.getByRole("alert")).toHaveTextContent("Chưa xác định được quyền của tài khoản.");
    expect(screen.queryByRole("link", { name: /Mua/ })).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: "Tải lại quyền" }));
    expect(onReload).toHaveBeenCalledTimes(1);
  });

  it("quản trị viên: không có nút chính, ở trang chi tiết có ghi chú", () => {
    renderAction({ kind: "admin" });

    expect(screen.queryByRole("link")).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
    expect(screen.getByText(/không có nút mua hay vào bài thi/)).toBeInTheDocument();
  });

  it("NONE: Mua bài thi tới /checkout/<code> không có v, p (AC-9)", () => {
    renderAction(ready({ state: "NONE" }));

    expect(screen.getByRole("link", { name: "Mua bài thi" })).toHaveAttribute("href", CHECKOUT);
  });

  it("CAN_START: Vào bài thi dùng primary tới /prepare/<entitlementId>, kèm Mua thêm lượt và số lượt còn lại", () => {
    renderAction(ready({ state: "CAN_START", attemptsLeft: 2, entitlementId: "ent-1" }));

    const enter = screen.getByRole("link", { name: "Vào bài thi" });
    expect(enter).toHaveAttribute("href", "/prepare/ent-1");
    expect(enter).toHaveClass("bg-primary-fill", "text-on-primary");
    expect(enter).not.toHaveClass("bg-accent-500");
    expect(screen.getByRole("link", { name: "Mua thêm lượt" })).toHaveAttribute("href", CHECKOUT);
    expect(screen.getByText("Còn 2 lượt")).toBeInTheDocument();
  });

  it("IN_PROGRESS: Tiếp tục dùng primary tới lượt đang làm, vẫn có Mua thêm lượt kể cả khi hết lượt", () => {
    renderAction(ready({ state: "IN_PROGRESS", attemptsLeft: 0, activeAttemptId: "att-1" }));

    const cont = screen.getByRole("link", { name: "Tiếp tục" });
    expect(cont).toHaveAttribute("href", "/attempts/att-1");
    expect(cont).toHaveClass("bg-primary-fill", "text-on-primary");
    expect(cont).not.toHaveClass("bg-accent-500");
    expect(screen.getByRole("link", { name: "Mua thêm lượt" })).toBeInTheDocument();
  });

  it("EXHAUSTED: Mua lại", () => {
    renderAction(ready({ state: "EXHAUSTED" }));

    expect(screen.getByRole("link", { name: "Mua lại" })).toHaveAttribute("href", CHECKOUT);
    expect(screen.getByText("Bạn đã dùng hết lượt của bài thi này.")).toBeInTheDocument();
  });

  it("CHECKING: nút Đang kiểm tra không bấm được, hiện mã đơn, không đề nghị mua", () => {
    renderAction(ready({ state: "CHECKING", pendingOrderCode: "DH261117AB12CD" }));

    expect(screen.getByRole("button", { name: "Đang kiểm tra" })).toBeDisabled();
    expect(screen.getByText(/DH261117AB12CD/)).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /Mua/ })).toBeNull();
  });

  it("CAN_START kèm hasPendingFulfillment: hiện đang kiểm tra kèm mã đơn, không đề nghị thanh toán lại (AC-7)", () => {
    renderAction(
      ready({
        state: "CAN_START",
        attemptsLeft: 1,
        entitlementId: "ent-1",
        hasPendingFulfillment: true,
        pendingOrderCode: "DH261117Q4N8T2",
      }),
    );

    expect(screen.getByRole("link", { name: "Vào bài thi" })).toHaveAttribute("href", "/prepare/ent-1");
    expect(screen.getByText(/DH261117Q4N8T2/)).toHaveTextContent("đang được kiểm tra");
    expect(screen.queryByRole("link", { name: "Mua thêm lượt" })).toBeNull();
    expect(screen.queryByRole("link", { name: /Mua/ })).toBeNull();
  });

  it.each<[string, AccessView]>([
    ["khách", { kind: "guest" }],
    ["quản trị viên", { kind: "admin" }],
    ["NONE", ready({ state: "NONE" })],
    ["CHECKING", ready({ state: "CHECKING", pendingOrderCode: "DH1" })],
    ["EXHAUSTED", ready({ state: "EXHAUSTED" })],
  ])("thẻ ở danh mục có thêm nút phụ Xem chi tiết ở mọi trạng thái: %s", (_name, view) => {
    renderAction(view, "card");

    expect(screen.getByRole("link", { name: "Xem chi tiết" })).toHaveAttribute("href", "/exams/HSA-FULL-01");
  });

  it("trang chi tiết không lặp nút Xem chi tiết", () => {
    renderAction({ kind: "guest" }, "detail");

    expect(screen.queryByRole("link", { name: "Xem chi tiết" })).toBeNull();
  });

  // Trong khung chi tiết và thẻ danh mục (flex-col) nút chỉ được căng ngang (w-full), không mang flex-1 (UNI-2797).
  it.each<[string, AccessView]>([
    ["khách", { kind: "guest" }],
    ["lỗi tải", { kind: "error" }],
    ["NONE", ready({ state: "NONE" })],
    ["CAN_START", ready({ state: "CAN_START", attemptsLeft: 2 })],
    ["IN_PROGRESS", ready({ state: "IN_PROGRESS", activeAttemptId: "att-1" })],
    ["EXHAUSTED", ready({ state: "EXHAUSTED" })],
    ["CHECKING", ready({ state: "CHECKING", pendingOrderCode: "DH1" })],
  ])("khung chi tiết: nút không mang flex-1 (xẹp chiều cao): %s", (_name, view) => {
    renderAction(view, "detail");

    const actions = [...screen.queryAllByRole("link"), ...screen.queryAllByRole("button")];
    expect(actions.length).toBeGreaterThan(0);
    for (const el of actions) {
      expect(el).not.toHaveClass("flex-1");
      expect(el).toHaveClass("w-full");
    }
  });

  it("thẻ hết lượt giữ thứ tự liên kết chi tiết và mua đúng phiên bản/giá, không hiện Mua lại", () => {
    renderAction(ready({ state: "EXHAUSTED" }), "card");

    const links = screen.getAllByRole("link");
    expect(links.map((el) => el.textContent?.trim())).toEqual([FULL_CARD.name, "Xem chi tiết", "Mua bài thi"]);
    expect(links[1]).toHaveAttribute("href", "/exams/HSA-FULL-01");
    expect(links[2]).toHaveAttribute("href", CHECKOUT);
    expect(links[2]).toHaveClass("w-full");
    expect(links[2]).not.toHaveClass("flex-1");
    expect(screen.queryByText(/dùng hết lượt/)).toBeNull();
    expect(screen.queryByRole("link", { name: "Mua lại" })).toBeNull();
  });

  it("thẻ còn lượt: nhãn Đã mua · Còn N lượt nằm trên hàng thông tin, nút Vào bài thi dùng primary và cùng hàng Mua thêm lượt", () => {
    renderAction(ready({ state: "CAN_START", attemptsLeft: 3, entitlementId: "ent-1" }), "card");

    const links = screen.getAllByRole("link");
    expect(links.map((el) => el.textContent?.trim())).toEqual([
      FULL_CARD.name,
      "Xem chi tiết",
      "Vào bài thi",
      "Mua thêm lượt",
    ]);
    expect(links[1]).toHaveAttribute("href", "/exams/HSA-FULL-01");
    expect(links[2]).toHaveAttribute("href", "/prepare/ent-1");
    expect(links[2]).toHaveClass("bg-primary-fill", "text-on-primary", "w-full");
    expect(links[2]).not.toHaveClass("bg-accent-500", "flex-1");
    expect(links[3]).toHaveAttribute("href", CHECKOUT);
    expect(links[3]).toHaveClass("border-primary-200", "w-full");
    expect(links[3]).not.toHaveClass("flex-1");
    expect(links[3]!.parentElement!.parentElement).toBe(links[2]!.parentElement);
    expect(links[2]!.parentElement).toHaveClass("grid");
    const cartBtn = screen.getByRole("button", { name: "Thêm vào giỏ" });
    expect(cartBtn.parentElement).toBe(links[3]!.parentElement);
    expect(cartBtn).toHaveClass("min-h-11", "min-w-11");

    const chip = screen.getByText("Đã mua · Còn 3 lượt");
    expect(chip).toHaveAttribute("data-tone", "success");
    expect(links[2]).not.toHaveTextContent(/Còn 3 lượt/);
    expect(screen.queryByText("Còn 3 lượt", { selector: "p" })).toBeNull();
  });

  it("thẻ đang thi: nhãn Đang làm dở (kèm số lượt khi còn), nút Tiếp tục dùng primary cùng hàng Mua thêm lượt", () => {
    const first = renderAction(ready({ state: "IN_PROGRESS", attemptsLeft: 0, activeAttemptId: "att-1" }), "card");

    const links = screen.getAllByRole("link");
    expect(links.map((el) => el.textContent?.trim())).toEqual([
      FULL_CARD.name,
      "Xem chi tiết",
      "Tiếp tục",
      "Mua thêm lượt",
    ]);
    expect(links[1]).toHaveAttribute("href", "/exams/HSA-FULL-01");
    expect(links[2]).toHaveAttribute("href", "/attempts/att-1");
    expect(links[2]).toHaveClass("bg-primary-fill", "text-on-primary", "w-full");
    expect(links[2]).not.toHaveClass("bg-accent-500", "flex-1");
    expect(links[3]).toHaveAttribute("href", CHECKOUT);
    expect(links[3]).toHaveClass("w-full");
    expect(links[3]).not.toHaveClass("flex-1");
    expect(screen.getByText("Đang làm dở")).toHaveAttribute("data-tone", "info");
    expect(screen.queryByText("Bạn có một lượt đang làm dở.")).toBeNull();
    first.unmount();

    renderAction(ready({ state: "IN_PROGRESS", attemptsLeft: 2, activeAttemptId: "att-1" }), "card");
    expect(screen.getByText("Đang làm dở · Còn 2 lượt")).toHaveAttribute("data-tone", "info");
  });

  it("thẻ còn lượt kèm đơn mua thêm đang kiểm tra: giữ nhãn và nút Vào bài thi, ẩn Mua thêm lượt", () => {
    renderAction(
      ready({
        state: "CAN_START",
        attemptsLeft: 4,
        entitlementId: "ent-1",
        hasPendingFulfillment: true,
        pendingOrderCode: "DH261208ABCD",
      }),
      "card",
    );

    expect(screen.getByText("Đã mua · Còn 4 lượt")).toHaveAttribute("data-tone", "success");
    expect(screen.getByRole("link", { name: "Vào bài thi" })).toHaveAttribute("href", "/prepare/ent-1");
    expect(screen.queryByRole("link", { name: "Mua thêm lượt" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Thêm vào giỏ" })).toBeNull();
    expect(screen.getByText(/DH261208ABCD/)).toBeInTheDocument();
  });

  it("UNI-3291: thẻ sản phẩm hiện nút icon Thêm vào giỏ cạnh nút mua cho khách/NONE/EXHAUSTED/CAN_START/IN_PROGRESS và ẩn cho CHECKING/admin/loading/error", () => {
    for (const view of [
      { kind: "guest" } as AccessView,
      ready({ state: "NONE" }),
      ready({ state: "EXHAUSTED" }),
      ready({ state: "CAN_START", attemptsLeft: 2, entitlementId: "ent-1" }),
      ready({ state: "IN_PROGRESS", attemptsLeft: 1, activeAttemptId: "att-1" }),
    ]) {
      const rendered = renderAction(view, "card");
      const btn = screen.getByRole("button", { name: "Thêm vào giỏ" });
      expect(btn).toHaveClass("min-h-11", "min-w-11");
      rendered.unmount();
    }

    for (const view of [
      ready({ state: "CHECKING", pendingOrderCode: "DH1" }),
      ready({ state: "IN_PROGRESS", activeAttemptId: "att-1", hasPendingFulfillment: true, pendingOrderCode: "DH2" }),
      { kind: "admin" } as AccessView,
      { kind: "loading" } as AccessView,
      { kind: "error" } as AccessView,
    ]) {
      const rendered = renderAction(view, "card");
      expect(screen.queryByRole("button", { name: "Thêm vào giỏ" })).toBeNull();
      rendered.unmount();
    }
  });

  it("thẻ đã mua giao diện tiếng Anh: đúng số ít/số nhiều, không lẫn tiếng Việt ngoài nội dung đề", () => {
    const single = renderAction(
      ready({ state: "CAN_START", attemptsLeft: 1, entitlementId: "ent-1" }),
      "card",
      vi.fn(),
      { locale: "en", messages: enMessages },
    );
    expect(screen.getByText("Owned · 1 attempt left")).toHaveAttribute("data-tone", "success");
    expect(screen.getByRole("link", { name: "View details" })).toHaveAttribute("href", "/exams/HSA-FULL-01");
    expect(screen.getByRole("link", { name: "Start exam" })).toHaveAttribute("href", "/prepare/ent-1");
    expect(screen.getByRole("link", { name: "Buy more attempts" })).toHaveAttribute("href", CHECKOUT);
    expect(screen.getByRole("button", { name: "Add to cart" })).toBeInTheDocument();
    const clone = single.container.cloneNode(true) as HTMLElement;
    clone.querySelectorAll("[data-exam-content]").forEach((node) => node.remove());
    expect(clone.textContent).not.toMatch(/[ăâđêôơưàáạảãèéẹẻẽìíịỉĩòóọỏõùúụủũỳýỵỷỹ]/i);
    single.unmount();

    const multi = renderAction(
      ready({ state: "IN_PROGRESS", attemptsLeft: 5, activeAttemptId: "att-2" }),
      "card",
      vi.fn(),
      { locale: "en", messages: enMessages },
    );
    expect(screen.getByText("In progress · 5 attempts left")).toHaveAttribute("data-tone", "info");
    expect(screen.getByRole("link", { name: "Continue" })).toHaveAttribute("href", "/attempts/att-2");
    multi.unmount();
  });
});
