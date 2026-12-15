import { describe, expect, it } from "vitest";

import {
  formatClaimOptionLabel,
  formatCreditRefundLabel,
  indexDecisionsById,
  normalizeRefundRef,
  sortRefundsChronologically,
} from "../refund-labels";
import { makeMultiLineOrderDetail, makeRefund } from "./order-fixtures";

describe("refund-labels shared helpers (UNI-3380-R1)", () => {
  it("indexDecisionsById giữ số thứ tự 1-based theo thứ tự gốc kể cả khi có phần tử thiếu id", () => {
    const id1 = "019a0000-0000-7000-8000-000000000001";
    const id3 = "019a0000-0000-7000-8000-000000000003";
    const map = indexDecisionsById([
      { id: id1, amountVnd: 100000 },
      { amountVnd: 50000 },
      { id: id3, amountVnd: 100000 },
    ]);
    expect(map.get(id1)).toBe(1);
    expect(map.get(id3)).toBe(3);
    expect(map.size).toBe(2);
  });

  it("sortRefundsChronologically sắp tăng dần theo requestedAt và ổn định theo id khi cùng thời điểm", () => {
    const rB = makeRefund({ id: "019a0000-0000-7000-8000-000000000002", requestedAt: "2026-11-21T03:00:00Z" });
    const rA = makeRefund({ id: "019a0000-0000-7000-8000-000000000001", requestedAt: "2026-11-21T03:00:00Z" });
    const rC = makeRefund({ id: "019a0000-0000-7000-8000-000000000003", requestedAt: "2026-11-21T02:00:00Z" });
    const sorted = sortRefundsChronologically([rB, rA, rC]);
    expect(sorted.map((r) => r.id)).toEqual([rC.id, rA.id, rB.id]);
  });

  it("normalizeRefundRef bỏ chuỗi rỗng/khoảng trắng và ưu tiên vnpRequestId trước externalRef", () => {
    expect(normalizeRefundRef({ vnpRequestId: "  ", externalRef: "" })).toBeNull();
    expect(normalizeRefundRef({ vnpRequestId: "  ", externalRef: " VCB-01 " })).toBe("VCB-01");
    expect(normalizeRefundRef({ vnpRequestId: " VNP-01 ", externalRef: "VCB-01" })).toBe("VNP-01");
  });

  it("formatClaimOptionLabel dùng nhánh dự phòng thân thiện cho sourceType lạ và không lộ sourceCaseId UUID", () => {
    const tSources = (key: string) =>
      ({
        EXCESS_COLLECTION: "Thu thừa",
        LINE_RETURN: "Trả lại theo số lượng",
        VERIFIED_SYSTEM_FAULT: "Lỗi hệ thống đã xác minh",
        unknown: "Căn cứ đã xác minh",
      })[key] ?? key;

    const order = makeMultiLineOrderDetail();
    const uuidCase = "019a0000-0000-7000-8000-000000000999";
    const unknownLabel = formatClaimOptionLabel({
      claim: { id: "019a0000-0000-7000-8000-000000000998", sourceType: "FUTURE_SOURCE", sourceCaseId: uuidCase, ceilingVnd: 50000 },
      claimIndex: 2,
      orderLines: order.lines,
      locale: "vi",
      tClaimSources: tSources,
    });
    expect(unknownLabel).toContain("#2 · Căn cứ đã xác minh");
    expect(unknownLabel).not.toContain(uuidCase);
    expect(unknownLabel).not.toContain("FUTURE_SOURCE");
  });

  it("formatCreditRefundLabel chỉ đánh số và kèm mã/thời gian khi có nhiều hơn 1 lần hoàn", () => {
    const refund = makeRefund({ amountVnd: 100000, externalRef: "VCB-99", requestedAt: "2026-11-21T03:00:00Z" });
    expect(formatCreditRefundLabel({ refund, index: 1, total: 1, locale: "vi" })).toBe("100.000 đ");
    const multiLabel = formatCreditRefundLabel({ refund, index: 2, total: 2, locale: "vi" });
    expect(multiLabel).toContain("#2");
    expect(multiLabel).toContain("100.000 đ");
    expect(multiLabel).toContain("VCB-99");
  });
});
