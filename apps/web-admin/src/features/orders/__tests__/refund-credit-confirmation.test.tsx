import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";
import { fakeApi, fail, ok, withRealApi } from "@/test/fake-api";
import { RefundCreditConfirmation } from "../components/refund-credit-confirmation";
import { renderOrdersUi } from "./order-fixtures";

vi.mock("@/lib/api/client", async () => ({createBrowserApiClient:(await import("@/test/fake-api")).fakeBrowserApiClient}));
withRealApi();
const route = "/api/v1/admin/orders/{order}/payments/{payment}/refund-decisions/{decision}/refunds/{refund}/credit-evidence";
const props = {orderId:"order-1",paymentId:"payment-1",decisionId:"decision-1",refundId:"refund-1"};
const evidenceId = "aaaa0000-1111-2222-3333-444455556666";
const pending = {status:"DUE_UNCONFIRMED",canConfirm:true,approvedAt:"2026-12-15T05:00:00Z",
  dueAt:"2026-12-24T10:30:00Z",recordedAt:"2026-12-15T05:30:00Z",verification:null};
const posted = () => fakeApi.calls.filter(c => c.method === "POST");

it("records only an official document reference, then shows the separate effective and verification times", async () => {
  fakeApi.get(route, () => ok(pending));
  fakeApi.post(route, () => ok({...pending,status:"VERIFIED",canConfirm:false,verification:{
    documentId:evidenceId,effectiveAt:"2026-12-24T10:20:00Z",verifiedAt:"2026-12-24T11:05:00Z",verifierId:"finance-1"}}));
  renderOrdersUi(<RefundCreditConfirmation {...props} />, {locale:"en"});
  const user = userEvent.setup();
  await user.click(screen.getByText(/Credit to the original payment method/));
  expect(await screen.findByText("Due, with no credit confirmation")).toBeVisible();
  const input = screen.getByLabelText(/Reconciliation document ID/);
  await user.type(input,"incomplete");
  await user.click(screen.getByRole("button",{name:"Confirm credit"}));
  expect(posted()).toHaveLength(0);
  expect(input).toHaveAttribute("aria-invalid","true");
  await user.clear(input); await user.type(input,evidenceId);
  await user.click(screen.getByRole("button",{name:"Confirm credit"}));
  expect(await screen.findByText("Credit verified")).toBeVisible();
  expect(posted()).toHaveLength(1);
  expect(posted()[0]?.options).toMatchObject({params:{path:{order:"order-1",payment:"payment-1",decision:"decision-1",refund:"refund-1"}},body:{documentId:evidenceId}});
  expect(screen.getByText(/17:20/)).toBeVisible();
  expect(screen.getByText(/18:05/)).toBeVisible();
  expect(screen.queryByRole("button",{name:"Confirm credit"})).toBeNull();
});

it("removes the form without sending a confirmation after the assignment is withdrawn", async () => {
  let assigned = true;
  fakeApi.get(route, () => assigned ? ok(pending) : fail(403, {code:"FORBIDDEN"}));
  renderOrdersUi(<RefundCreditConfirmation {...props} />, {locale:"en"});
  const user = userEvent.setup();
  await user.click(screen.getByText(/Credit to the original payment method/));
  await user.type(await screen.findByLabelText(/Reconciliation document ID/),evidenceId);
  assigned = false;
  await user.click(screen.getByRole("button",{name:"Confirm credit"}));
  await waitFor(() => expect(screen.getByText("Credit confirmation is unavailable for this refund.")).toBeVisible());
  expect(screen.queryByLabelText(/Reconciliation document ID/)).toBeNull();
  expect(posted()).toHaveLength(0);
});
