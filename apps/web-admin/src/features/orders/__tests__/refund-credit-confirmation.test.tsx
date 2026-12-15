import { focusManager } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";
import { fakeApi, fail, ok, withRealApi } from "@/test/fake-api";
import { RefundCreditConfirmation } from "../components/refund-credit-confirmation";
import { renderOrdersUi } from "./order-fixtures";

vi.mock("@/lib/api/client", async () => ({
  createBrowserApiClient: (await import("@/test/fake-api")).fakeBrowserApiClient,
}));
withRealApi();

const route = "/api/v1/admin/orders/{order}/payments/{payment}/refund-decisions/{decision}/refunds/{refund}/credit-evidence";
const refundUuid = "11111111-2222-3333-4444-555555555555";
const verifierUuid = "99999999-8888-7777-6666-555555555555";
const props = {
  orderId: "order-1",
  paymentId: "payment-1",
  decisionId: "decision-1",
  refundId: refundUuid,
  refundLabel: "50.000 ₫",
};
const pending = {
  status: "DUE_UNCONFIRMED",
  canConfirm: true,
  approvedAt: "2026-12-15T05:00:00Z",
  dueAt: "2026-12-24T10:30:00Z",
  recordedAt: "2026-12-15T05:30:00Z",
  verification: null,
};
const posted = () => fakeApi.calls.filter((c) => c.method === "POST");

it("confirms manually with bank reference code and Vietnam date via ConfirmDialog, showing verifier name without UUIDs", async () => {
  fakeApi.get(route, () => ok(pending));
  fakeApi.post(route, () =>
    ok({
      ...pending,
      status: "VERIFIED",
      canConfirm: false,
      verification: {
        documentId: "VCB-20261215/001",
        effectiveDate: "2026-12-15",
        verifiedAt: "2026-12-15T11:05:00Z",
        verifierId: verifierUuid,
        verifierRealm: "APP",
        verifierName: "Nguyễn Thu Hà",
      },
    }),
  );

  renderOrdersUi(<RefundCreditConfirmation {...props} />, { locale: "vi" });
  const user = userEvent.setup();

  const summaryEl = screen.getByText(/Xác nhận tiền hoàn về tài khoản gốc · 50\.000 ₫/);
  expect(summaryEl).toBeVisible();
  expect(document.body.textContent).not.toContain(refundUuid);

  await user.click(summaryEl);
  expect(await screen.findByText("Đã đến hạn, chưa xác nhận tiền về")).toBeVisible();

  await user.click(screen.getByRole("button", { name: "Xác nhận tiền đã về" }));
  expect(screen.getByText("Bạn hãy nhập mã chứng từ ngân hàng.")).toBeVisible();
  expect(screen.getByText("Bạn hãy chọn ngày tiền về.")).toBeVisible();
  expect(posted()).toHaveLength(0);

  const docInput = screen.getByLabelText(/Mã chứng từ ngân hàng/);
  const dateInput = screen.getByLabelText(/Ngày tiền về/);
  await user.type(docInput, "  VCB-20261215/001  ");
  await user.type(dateInput, "15/12/2026");

  await user.click(screen.getByRole("button", { name: "Xác nhận tiền đã về" }));
  const dialog = await screen.findByRole("dialog");
  expect(within(dialog).getByText("Xác nhận tiền hoàn đã về?")).toBeVisible();
  expect(within(dialog).getByText("VCB-20261215/001")).toBeVisible();
  expect(within(dialog).getByText("15/12/2026")).toBeVisible();
  expect(posted()).toHaveLength(0);

  await user.click(within(dialog).getByRole("button", { name: "Lưu xác nhận" }));

  expect(await screen.findByText("Đã xác nhận tiền đã về")).toBeVisible();
  expect(posted()).toHaveLength(1);
  expect(posted()[0]?.options).toMatchObject({
    params: { path: { order: "order-1", payment: "payment-1", decision: "decision-1", refund: refundUuid } },
    body: { documentId: "VCB-20261215/001", effectiveDate: "2026-12-15" },
  });
  expect(screen.getByText("VCB-20261215/001")).toBeVisible();
  expect(screen.getByText("15/12/2026")).toBeVisible();
  expect(screen.getByText("Nguyễn Thu Hà")).toBeVisible();
  expect(document.body.textContent).not.toContain(verifierUuid);
  expect(document.body.textContent).not.toContain(refundUuid);
  expect(screen.queryByRole("button", { name: "Xác nhận tiền đã về" })).toBeNull();
});

it("shows unavailable state when permission is missing and supports English locale", async () => {
  fakeApi.get(route, () => fail(403, { code: "FORBIDDEN" }));
  renderOrdersUi(<RefundCreditConfirmation {...props} />, { locale: "en" });
  const user = userEvent.setup();

  await user.click(screen.getByText(/Refund receipt confirmation · 50\.000 ₫/));
  expect(await screen.findByText("Refund receipt confirmation is unavailable for this refund.")).toBeVisible();
  expect(screen.queryByLabelText(/Bank reference code/)).toBeNull();
  expect(posted()).toHaveLength(0);
});

it("displays conflict error inside ConfirmDialog when already verified with different details", async () => {
  fakeApi.get(route, () => ok(pending));
  fakeApi.post(route, () => fail(409, { code: "REFUND_CREDIT_ALREADY_VERIFIED" }));

  renderOrdersUi(<RefundCreditConfirmation {...props} />, { locale: "en" });
  const user = userEvent.setup();

  await user.click(screen.getByText(/Refund receipt confirmation/));
  await user.type(await screen.findByLabelText(/Bank reference code/), "TCB-20261215");
  await user.type(screen.getByLabelText(/Receipt date/), "15/12/2026");
  await user.click(screen.getByRole("button", { name: "Confirm receipt" }));

  const dialog = await screen.findByRole("dialog");
  await user.click(within(dialog).getByRole("button", { name: "Save confirmation" }));

  await waitFor(() => {
    expect(within(dialog).getByRole("alert")).toHaveTextContent(
      "This refund was already confirmed with different details.",
    );
  });
});

it("blocks confirmation and shows format error when DateField text is invalid from start or edited after a valid date", async () => {
  fakeApi.get(route, () => ok(pending));
  renderOrdersUi(<RefundCreditConfirmation {...props} />, { locale: "vi" });
  const user = userEvent.setup();

  await user.click(screen.getByText(/Xác nhận tiền hoàn về tài khoản gốc/));
  const docInput = await screen.findByLabelText(/Mã chứng từ ngân hàng/);
  const dateInput = screen.getByLabelText(/Ngày tiền về/);

  await user.type(docInput, "VCB-20261215/001");
  await user.type(dateInput, "31/02/2026");
  await user.tab();

  expect(screen.getByText("Ngày không hợp lệ (dd/mm/yyyy).")).toBeVisible();
  await user.click(screen.getByRole("button", { name: "Xác nhận tiền đã về" }));
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.queryByText("Bạn hãy chọn ngày tiền về.")).toBeNull();
  expect(posted()).toHaveLength(0);

  await user.clear(dateInput);
  await user.type(dateInput, "15/12/2026");
  await user.type(dateInput, "{backspace}");

  await user.click(screen.getByRole("button", { name: "Xác nhận tiền đã về" }));
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.getByText("Ngày không hợp lệ (dd/mm/yyyy).")).toBeVisible();
  expect(posted()).toHaveLength(0);

  await user.type(dateInput, "6");
  await user.click(screen.getByRole("button", { name: "Xác nhận tiền đã về" }));
  const dialog = await screen.findByRole("dialog");
  expect(within(dialog).getByText("15/12/2026")).toBeVisible();
});

it("keeps form inputs mounted when window regains focus during background refetch", async () => {
  let getCount = 0;
  let releaseSecondGet: (() => void) | undefined;
  fakeApi.get(route, () => {
    getCount += 1;
    if (getCount === 1) return ok(pending);
    return new Promise((resolve) => {
      releaseSecondGet = () => resolve(ok(pending));
    });
  });

  renderOrdersUi(<RefundCreditConfirmation {...props} />, { locale: "vi" });
  const user = userEvent.setup();

  await user.click(screen.getByText(/Xác nhận tiền hoàn về tài khoản gốc/));
  const docInput = await screen.findByLabelText(/Mã chứng từ ngân hàng/);
  const dateInput = screen.getByLabelText(/Ngày tiền về/);

  await user.type(docInput, "VCB-20261215/099");
  await user.type(dateInput, "15/12/202");

  act(() => {
    focusManager.setFocused(false);
    focusManager.setFocused(true);
  });
  await waitFor(() => {
    expect(getCount).toBeGreaterThanOrEqual(1);
  });
  await new Promise((resolve) => setTimeout(resolve, 20));

  expect(screen.queryByText("Đang tải thông tin xác nhận hoàn tiền…")).toBeNull();
  expect(screen.getByLabelText(/Mã chứng từ ngân hàng/)).toHaveValue("VCB-20261215/099");
  expect(screen.getByLabelText(/Ngày tiền về/)).toHaveValue("15/12/202");

  releaseSecondGet?.();
});

it("closes ConfirmDialog and syncs VERIFIED record when 409 conflict refetch returns VERIFIED", async () => {
  let getCount = 0;
  fakeApi.get(route, () => {
    getCount += 1;
    if (getCount === 1) return ok(pending);
    return ok({
      ...pending,
      status: "VERIFIED",
      canConfirm: false,
      verification: {
        documentId: "BIDV-20261215/777",
        effectiveDate: "2026-12-15",
        verifiedAt: "2026-12-15T11:10:00Z",
        verifierId: verifierUuid,
        verifierRealm: "APP",
        verifierName: "Trần Minh Khoa",
      },
    });
  });
  fakeApi.post(route, () => fail(409, { code: "REFUND_CREDIT_ALREADY_VERIFIED" }));

  renderOrdersUi(<RefundCreditConfirmation {...props} />, { locale: "vi" });
  const user = userEvent.setup();

  await user.click(screen.getByText(/Xác nhận tiền hoàn về tài khoản gốc/));
  await user.type(await screen.findByLabelText(/Mã chứng từ ngân hàng/), "VCB-20261215/001");
  await user.type(screen.getByLabelText(/Ngày tiền về/), "15/12/2026");
  await user.click(screen.getByRole("button", { name: "Xác nhận tiền đã về" }));

  const dialog = await screen.findByRole("dialog");
  await user.click(within(dialog).getByRole("button", { name: "Lưu xác nhận" }));

  await waitFor(() => {
    expect(screen.queryByRole("dialog")).toBeNull();
  });
  expect(await screen.findByText("Đã xác nhận tiền đã về")).toBeVisible();
  expect(screen.getByText("BIDV-20261215/777")).toBeVisible();
  expect(screen.getByText("Trần Minh Khoa")).toBeVisible();
  expect(screen.getByRole("alert")).toHaveTextContent(
    "Lần hoàn này đã được xác nhận với nội dung khác.",
  );
  expect(posted()).toHaveLength(1);
});
