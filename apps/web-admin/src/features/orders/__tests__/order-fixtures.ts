import {
  type ComponentType,
  createElement,
  type ReactElement,
  type ReactNode,
  useMemo,
  useSyncExternalStore,
} from "react";

import { SessionProvider } from "@/features/session/session-provider";
import en from "@/messages/en.json";
import vi from "@/messages/vi.json";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";

import type {
  AdminOrderDetailResponse,
  AdminOrderLineView,
  AdminOrderListResponse,
  AdminOrderSummary,
  AdminOrderUnitView,
  ExamBuyerRow,
  ExamBuyersResponse,
  GrantView,
  LatestReconciliationReportResponse,
  LineReturnView,
  OrderAttentionSummary,
  PaymentDetailView,
  RefundResponse,
} from "../types";

export const DEFAULT_ADMIN_PERMISSIONS = [
  "ORDER.VIEW",
  "ORDER.RECOVER",
  "ORDER.REFUND",
  "EXAM.VIEW",
] as const;

export function makeAttentionSummary(
  overrides: Partial<OrderAttentionSummary> = {},
): OrderAttentionSummary {
  return {
    lateSuccessPending: 0,
    paidUnfulfilled: 0,
    paymentUnknownOver24h: 0,
    duplicateUnrefunded: 0,
    needsReview: 0,
    refundUnknown: 0,
    totalAttentionOrders: 0,
    ...overrides,
  };
}

export function makeOrderSummary(overrides: Partial<AdminOrderSummary> = {}): AdminOrderSummary {
  return {
    orderId: "019a0000-0000-7000-8000-000000000001",
    code: "DH-261121-0001",
    buyerUserId: "019a0000-0000-7000-8000-000000000101",
    buyerUsername: "an.nguyen",
    buyerFullName: "Nguyen Van An",
    productType: "EXAM",
    examId: "019a0000-0000-7000-8000-000000000201",
    productCode: "IELTS-AC-01",
    productName: "IELTS Academic Practice Test 01",
    listPriceVnd: 350000,
    amountDueVnd: 299000,
    paymentMethod: "VNPAY",
    orderState: "FULFILLED",
    paymentStatus: "SUCCEEDED",
    refundStatus: "NONE",
    needsReview: false,
    attentionTypes: [],
    createdAt: "2026-11-21T02:00:00Z",
    paidAt: "2026-11-21T02:05:00Z",
    fulfilledAt: "2026-11-21T02:05:05Z",
    lineCount: 1,
    ...overrides,
  };
}

export function makeOrderListResponse(
  items: AdminOrderSummary[],
  overrides: Partial<AdminOrderListResponse> = {},
): AdminOrderListResponse {
  return {
    items,
    attention: makeAttentionSummary(),
    page: 0,
    size: 20,
    totalItems: items.length,
    totalPages: Math.max(1, Math.ceil(items.length / 20)),
    ...overrides,
  };
}

export function makeRefund(overrides: Partial<RefundResponse> = {}): RefundResponse {
  return {
    id: "019a0000-0000-7000-8000-000000000401",
    orderId: "019a0000-0000-7000-8000-000000000001",
    orderCode: "DH-261121-0001",
    paymentId: "019a0000-0000-7000-8000-000000000301",
    paymentTxnRef: "TXN-261121-0001-01",
    kind: "API",
    state: "SUCCEEDED",
    amountVnd: 299000,
    reason: "Double charge on replaced order",
    requestedBy: "admin.finance",
    requestedAt: "2026-11-21T03:00:00Z",
    finishedAt: "2026-11-21T03:00:02Z",
    createdAt: "2026-11-21T03:00:00Z",
    updatedAt: "2026-11-21T03:00:02Z",
    ...overrides,
  };
}

export function makePayment(overrides: Partial<PaymentDetailView> = {}): PaymentDetailView {
  return {
    id: "019a0000-0000-7000-8000-000000000301",
    attemptSeq: 1,
    txnRef: "TXN-261121-0001-01",
    vnpTransactionNo: "14550001",
    amountVnd: 299000,
    state: "SUCCEEDED",
    bankCode: "NCB",
    cardType: "ATM",
    payDate: "20261121090500",
    responseCode: "00",
    transactionStatus: "00",
    duplicate: false,
    refundableAmountVnd: 299000,
    refundedAmountVnd: 0,
    inProgressRefundAmountVnd: 0,
    refunds: [],
    createdAt: "2026-11-21T02:01:00Z",
    ...overrides,
  };
}

export function makeGrant(overrides: Partial<GrantView> = {}): GrantView {
  return {
    grantId: "019a0000-0000-7000-8000-000000000501",
    entitlementId: "019a0000-0000-7000-8000-000000000502",
    examId: "019a0000-0000-7000-8000-000000000201",
    attempts: 3,
    attemptsLeft: 2,
    attemptsUsed: 1,
    attemptsReserved: 0,
    attemptsRevoked: 0,
    grantedBy: "SYSTEM",
    grantedAt: "2026-11-21T02:05:05Z",
    ...overrides,
  };
}

export function makeOrderUnit(
  overrides: Partial<AdminOrderUnitView> = {},
): AdminOrderUnitView {
  return {
    ordinal: 1,
    listPriceVnd: 350000,
    promotionDiscountVnd: 51000,
    voucherDiscountVnd: 0,
    amountDueVnd: 299000,
    balanceVnd: 299000,
    ...overrides,
  };
}

export function makeLineReturn(
  overrides: Partial<LineReturnView> = {},
): LineReturnView {
  return {
    id: "019a0000-0000-7000-8000-000000000801",
    lineId: "019a0000-0000-7000-8000-000000000701",
    ordinals: [2],
    amountVnd: 80000,
    state: "COMPLETED",
    createdAt: "2026-11-21T04:00:00Z",
    ...overrides,
  };
}

export function makeOrderLine(
  overrides: Partial<AdminOrderLineView> = {},
): AdminOrderLineView {
  const units = overrides.units ?? [makeOrderUnit()];
  const lineTotalVnd =
    overrides.lineTotalVnd ?? units.reduce((sum, u) => sum + u.amountDueVnd, 0);
  return {
    id: "019a0000-0000-7000-8000-000000000701",
    position: 1,
    productType: "EXAM",
    examId: "019a0000-0000-7000-8000-000000000201",
    productCode: "IELTS-AC-01",
    productName: "IELTS Academic Practice Test 01",
    versionNo: 1,
    quantity: units.length,
    attemptsPerUnit: 3,
    benefits: {},
    optionCodes: [],
    unitGroups: [
      {
        count: units.length,
        listPriceVnd: units[0]?.listPriceVnd ?? 350000,
        promotionDiscountVnd: units[0]?.promotionDiscountVnd ?? 51000,
        voucherDiscountVnd: units[0]?.voucherDiscountVnd ?? 0,
        amountDueVnd: units[0]?.amountDueVnd ?? 299000,
      },
    ],
    returnedUnits: 0,
    lineTotalVnd,
    items: [
      {
        id: "019a0000-0000-7000-8000-000000000751",
        examId: "019a0000-0000-7000-8000-000000000201",
        examVersionNo: 1,
        examCode: "IELTS-AC-01",
        examName: "IELTS Academic Practice Test 01",
        optionCodes: [],
        attemptsGranted: 3,
        benefits: {},
        position: 1,
      },
    ],
    units,
    maxReturnableUnits: units.length,
    returns: [],
    ...overrides,
  };
}

export function makeOrderDetail(
  overrides: Partial<AdminOrderDetailResponse> = {},
): AdminOrderDetailResponse {
  const productType = overrides.productType ?? "EXAM";
  const productCode = overrides.productCode ?? "IELTS-AC-01";
  const productName = overrides.productName ?? "IELTS Academic Practice Test 01";
  const listPriceVnd = overrides.listPriceVnd ?? 350000;
  const promotionDiscountVnd = overrides.promotionDiscountVnd ?? 51000;
  const voucherDiscountVnd = overrides.voucherDiscountVnd ?? 0;
  const amountDueVnd = overrides.amountDueVnd ?? 299000;
  const attemptsGranted = overrides.attemptsGranted ?? 3;
  const versionNo =
    productType === "BUNDLE" ? overrides.bundleVersionNo : (overrides.examVersionNo ?? 1);
  const defaultLine = makeOrderLine({
    productType,
    examId: productType === "EXAM" ? (overrides.examId ?? "019a0000-0000-7000-8000-000000000201") : undefined,
    bundleId: productType === "BUNDLE" ? overrides.bundleId : undefined,
    productCode,
    productName,
    versionNo,
    quantity: 1,
    attemptsPerUnit: attemptsGranted,
    lineTotalVnd: amountDueVnd,
    items: overrides.items ?? [],
    unitGroups: [
      {
        count: 1,
        listPriceVnd,
        promotionDiscountVnd,
        voucherDiscountVnd,
        amountDueVnd,
      },
    ],
    units: [
      makeOrderUnit({
        ordinal: 1,
        listPriceVnd,
        promotionDiscountVnd,
        voucherDiscountVnd,
        amountDueVnd,
        balanceVnd: amountDueVnd,
      }),
    ],
  });

  return {
    orderId: "019a0000-0000-7000-8000-000000000001",
    code: "DH-261121-0001",
    buyer: {
      userId: "019a0000-0000-7000-8000-000000000101",
      username: "an.nguyen",
      fullName: "Nguyen Van An",
    },
    productType,
    examId: "019a0000-0000-7000-8000-000000000201",
    examVersionNo: 1,
    productCode,
    productName,
    optionCodes: [],
    listPriceVnd,
    promotionDiscountVnd,
    voucherDiscountVnd,
    discountApplied: "PROMOTION_ONLY",
    amountDueVnd,
    attemptsGranted,
    benefits: {},
    paymentMethod: "VNPAY",
    state: "FULFILLED",
    paymentStatus: "SUCCEEDED",
    refundStatus: "NONE",
    needsReview: false,
    attentionTypes: [],
    expiresAt: "2026-11-21T02:15:00Z",
    paidAt: "2026-11-21T02:05:00Z",
    fulfilledAt: "2026-11-21T02:05:05Z",
    fulfillmentTries: 1,
    createdAt: "2026-11-21T02:00:00Z",
    updatedAt: "2026-11-21T02:05:05Z",
    items: [],
    payments: [makePayment()],
    grants: [makeGrant()],
    orderHistory: [
      {
        id: "019a0000-0000-7000-8000-000000000601",
        fromState: "PENDING_PAYMENT",
        toState: "FULFILLED",
        reason: "FULFILLED:TXN-261121-0001-01",
        actor: "SYSTEM",
        at: "2026-11-21T02:05:05Z",
      },
    ],
    auditEvents: [],
    lines: [defaultLine],
    ...overrides,
  };
}

export function makeMultiLineOrderDetail(
  overrides: Partial<AdminOrderDetailResponse> = {},
): AdminOrderDetailResponse {
  const lineA = makeOrderLine({
    id: "019a0000-0000-7000-8000-000000000711",
    position: 1,
    productType: "EXAM",
    examId: "019a0000-0000-7000-8000-000000000211",
    productCode: "HSA-TOAN-01",
    productName: "Đề HSA Toán 01",
    versionNo: 1,
    quantity: 2,
    attemptsPerUnit: 2,
    returnedUnits: 1,
    lineTotalVnd: 149565,
    maxReturnableUnits: 1,
    unitGroups: [
      {
        count: 1,
        listPriceVnd: 100000,
        promotionDiscountVnd: 20000,
        voucherDiscountVnd: 5218,
        amountDueVnd: 74782,
      },
      {
        count: 1,
        listPriceVnd: 100000,
        promotionDiscountVnd: 20000,
        voucherDiscountVnd: 5217,
        amountDueVnd: 74783,
      },
    ],
    units: [
      makeOrderUnit({
        ordinal: 1,
        listPriceVnd: 100000,
        promotionName: "Giảm tự động 20%",
        promotionDiscountVnd: 20000,
        voucherDiscountVnd: 5218,
        amountDueVnd: 74782,
        balanceVnd: 74782,
      }),
      makeOrderUnit({
        ordinal: 2,
        listPriceVnd: 100000,
        promotionName: "Giảm tự động 20%",
        promotionDiscountVnd: 20000,
        voucherDiscountVnd: 5217,
        amountDueVnd: 74783,
        balanceVnd: 0,
        returnState: "COMPLETED",
      }),
    ],
    items: [
      {
        id: "019a0000-0000-7000-8000-000000000761",
        examId: "019a0000-0000-7000-8000-000000000211",
        examVersionNo: 1,
        examCode: "HSA-TOAN-01",
        examName: "Đề HSA Toán 01",
        optionCodes: [],
        attemptsGranted: 4,
        benefits: {},
        position: 1,
      },
    ],
    returns: [
      makeLineReturn({
        id: "019a0000-0000-7000-8000-000000000811",
        lineId: "019a0000-0000-7000-8000-000000000711",
        ordinals: [2],
        amountVnd: 74783,
        state: "COMPLETED",
      }),
    ],
  });

  const lineB = makeOrderLine({
    id: "019a0000-0000-7000-8000-000000000712",
    position: 2,
    productType: "BUNDLE",
    examId: undefined,
    bundleId: "019a0000-0000-7000-8000-000000000222",
    productCode: "BO-HSA-01",
    productName: "Bộ đề HSA tổng hợp",
    versionNo: 2,
    quantity: 1,
    attemptsPerUnit: 1,
    returnedUnits: 0,
    lineTotalVnd: 280435,
    maxReturnableUnits: 1,
    unitGroups: [
      {
        count: 1,
        listPriceVnd: 300000,
        promotionDiscountVnd: 0,
        voucherDiscountVnd: 19565,
        amountDueVnd: 280435,
      },
    ],
    units: [
      makeOrderUnit({
        ordinal: 1,
        listPriceVnd: 300000,
        promotionDiscountVnd: 0,
        voucherDiscountVnd: 19565,
        amountDueVnd: 280435,
        balanceVnd: 280435,
      }),
    ],
    items: [
      {
        id: "019a0000-0000-7000-8000-000000000762",
        examId: "019a0000-0000-7000-8000-000000000223",
        examVersionNo: 1,
        examCode: "HSA-LY-01",
        examName: "Đề HSA Vật lí 01",
        optionCodes: [],
        attemptsGranted: 1,
        benefits: {},
        position: 2,
      },
      {
        id: "019a0000-0000-7000-8000-000000000763",
        examId: "019a0000-0000-7000-8000-000000000224",
        examVersionNo: 2,
        examCode: "HSA-HOA-01",
        examName: "Đề HSA Hóa học 01",
        optionCodes: [],
        attemptsGranted: 1,
        benefits: {},
        position: 3,
      },
    ],
    returns: [],
  });

  return makeOrderDetail({
    productName: "Đề HSA Toán 01 +1",
    productCode: "HSA-TOAN-01",
    listPriceVnd: 500000,
    promotionDiscountVnd: 40000,
    voucherCode: "SALE30K",
    voucherDiscountVnd: 30000,
    discountApplied: "COMBINED",
    amountDueVnd: 430000,
    attemptsGranted: 6,
    items: [...lineA.items, ...lineB.items],
    lines: [lineA, lineB],
    payments: [makePayment({ amountVnd: 430000, refundableAmountVnd: 355217, refundedAmountVnd: 74783 })],
    ...overrides,
  });
}

export function makeReconciliationLatest(
  overrides: Partial<LatestReconciliationReportResponse> = {},
): LatestReconciliationReportResponse {
  return {
    available: true,
    report: {
      id: "019a0000-0000-7000-8000-000000000701",
      reportDate: "2026-11-20",
      generatedAt: "2026-11-20T17:05:00Z",
      createdAt: "2026-11-20T17:05:00Z",
      paidUnfulfilledCount: 1,
      unknownPaymentCount: 2,
      unrefundedExcessCount: 3,
      pendingLateSuccessCount: 4,
      details: {},
    },
    ...overrides,
  };
}

export function makeBuyerRow(overrides: Partial<ExamBuyerRow> = {}): ExamBuyerRow {
  return {
    userId: "019a0000-0000-7000-8000-000000000101",
    username: "an.nguyen",
    fullName: "Nguyen Van An",
    purchaseCount: 2,
    attemptsTotal: 6,
    attemptsUsed: 1,
    attemptsRemaining: 5,
    attemptsReserved: 0,
    attemptsRevoked: 0,
    lastPaidAt: "2026-11-21T02:05:00Z",
    orders: [
      {
        orderId: "019a0000-0000-7000-8000-000000000002",
        orderCode: "DH-261121-0002",
        amountDueVnd: 299000,
        state: "FULFILLED",
        createdAt: "2026-11-21T02:00:00Z",
        paidAt: "2026-11-21T02:05:00Z",
      },
      {
        orderId: "019a0000-0000-7000-8000-000000000001",
        orderCode: "DH-261120-0001",
        amountDueVnd: 299000,
        state: "FULFILLED",
        createdAt: "2026-11-20T02:00:00Z",
        paidAt: "2026-11-20T02:05:00Z",
      },
    ],
    ...overrides,
  };
}

export function makeBuyersResponse(
  items: ExamBuyerRow[],
  overrides: Partial<ExamBuyersResponse> = {},
): ExamBuyersResponse {
  return {
    items,
    page: 0,
    size: 20,
    totalBuyers: items.length,
    totalItems: items.length,
    totalPages: Math.max(1, Math.ceil(items.length / 20)),
    ...overrides,
  };
}

let mockNavPathname = "/orders";
let mockNavSearch = "";
const mockNavListeners = new Set<() => void>();

export function resetMockNavigation(pathname = "/orders", search = "") {
  mockNavPathname = pathname;
  mockNavSearch = search.startsWith("?") ? search.slice(1) : search;
  if (typeof window !== "undefined") {
    window.history.replaceState(
      null,
      "",
      mockNavSearch ? `${mockNavPathname}?${mockNavSearch}` : mockNavPathname,
    );
  }
  for (const listener of mockNavListeners) listener();
}

function navigateMock(href: string) {
  const qIndex = href.indexOf("?");
  mockNavPathname = qIndex === -1 ? href : href.slice(0, qIndex);
  mockNavSearch = qIndex === -1 ? "" : href.slice(qIndex + 1);
  if (typeof window !== "undefined") {
    window.history.replaceState(null, "", href);
  }
  for (const listener of mockNavListeners) listener();
}

export function createNextNavigationMock() {
  return {
    usePathname: () =>
      useSyncExternalStore(
        (listener) => {
          mockNavListeners.add(listener);
          return () => mockNavListeners.delete(listener);
        },
        () => mockNavPathname,
        () => mockNavPathname,
      ),
    useSearchParams: () => {
      const raw = useSyncExternalStore(
        (listener) => {
          mockNavListeners.add(listener);
          return () => mockNavListeners.delete(listener);
        },
        () => mockNavSearch,
        () => mockNavSearch,
      );
      return useMemo(() => new URLSearchParams(raw), [raw]);
    },
    useRouter: () => ({
      push: navigateMock,
      replace: navigateMock,
      prefetch: () => Promise.resolve(),
      back: () => {},
      forward: () => {},
      refresh: () => {},
    }),
  };
}

export function renderOrdersUi(
  ui: ReactElement,
  options?: { permissions?: string[]; locale?: "vi" | "en"; realm?: "MASTER" | "APP" },
) {
  const perms = options?.permissions ?? [...DEFAULT_ADMIN_PERMISSIONS];
  const locale = options?.locale ?? "vi";
  const realm = options?.realm ?? TEST_ADMIN_SESSION.realm;
  const messages = locale === "en" ? en : vi;
  const SessionWrapper = SessionProvider as ComponentType<{
    loadSession?: () => Promise<typeof TEST_ADMIN_SESSION>;
    children?: ReactNode;
  }>;
  return renderWithProviders(
    createElement(
      SessionWrapper,
      {
        loadSession: async () => ({
          ...TEST_ADMIN_SESSION,
          realm,
          permissions: perms,
        }),
      },
      ui,
    ),
    { locale, messages },
  );
}
