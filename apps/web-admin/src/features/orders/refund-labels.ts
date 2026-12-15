import { formatDateTime } from "@thi360/ui";

import { formatVnd } from "./format";
import type {
  AdminOrderLineView,
  RefundClaim,
  RefundDecision,
  RefundResponse,
} from "./types";

const KNOWN_CLAIM_SOURCE_TYPES = new Set([
  "EXCESS_COLLECTION",
  "VERIFIED_SYSTEM_FAULT",
  "LINE_RETURN",
]);

export function normalizeRefundRef(
  refund: Pick<RefundResponse, "vnpRequestId" | "externalRef">,
): string | null {
  return refund.vnpRequestId?.trim() || refund.externalRef?.trim() || null;
}

export function indexDecisionsById(
  decisions: readonly RefundDecision[],
): Map<string, number> {
  const map = new Map<string, number>();
  decisions.forEach((decision, index) => {
    if (decision.id && !map.has(decision.id)) {
      map.set(decision.id, index + 1);
    }
  });
  return map;
}

export function sortByRequestedAtAsc<T>(
  items: readonly T[],
  pick: (item: T) => Pick<RefundResponse, "id" | "requestedAt">,
): T[] {
  return [...items].sort((a, b) => {
    const ra = pick(a);
    const rb = pick(b);
    const ta = Date.parse(ra.requestedAt);
    const tb = Date.parse(rb.requestedAt);
    const aValid = !Number.isNaN(ta);
    const bValid = !Number.isNaN(tb);
    if (aValid !== bValid) return aValid ? -1 : 1;
    if (aValid && bValid && ta !== tb) return ta - tb;
    return ra.id.localeCompare(rb.id);
  });
}

export function sortRefundsChronologically(
  refunds: readonly RefundResponse[],
): RefundResponse[] {
  return sortByRequestedAtAsc(refunds, (refund) => refund);
}

export function resolveClaimSourceLabel(
  sourceType: string | undefined,
  tClaimSources: (key: string) => string,
): string {
  if (sourceType && KNOWN_CLAIM_SOURCE_TYPES.has(sourceType)) {
    return tClaimSources(sourceType);
  }
  return tClaimSources("unknown");
}

function resolveLineReturnSummary(
  sourceCaseId: string | undefined,
  orderLines: readonly AdminOrderLineView[],
): string | null {
  if (!sourceCaseId) return null;
  for (const line of orderLines) {
    const matched = (line.returns ?? []).find((lr) => lr.id === sourceCaseId);
    if (!matched) continue;
    const ordinals = matched.ordinals.map((n) => `#${n}`).join(", ");
    return ordinals ? `${line.productName} (${ordinals})` : line.productName;
  }
  return null;
}

export function formatClaimOptionLabel({
  claim,
  claimIndex,
  orderLines,
  locale,
  tClaimSources,
  decisionLabel,
}: {
  claim: RefundClaim;
  claimIndex: number;
  orderLines: readonly AdminOrderLineView[];
  locale: string;
  tClaimSources: (key: string) => string;
  decisionLabel?: string;
}): string {
  const sourceLabel = resolveClaimSourceLabel(claim.sourceType, tClaimSources);
  const lineSummary =
    claim.sourceType === "LINE_RETURN"
      ? resolveLineReturnSummary(claim.sourceCaseId, orderLines)
      : null;

  return [
    `#${claimIndex}`,
    sourceLabel,
    lineSummary,
    formatVnd(claim.ceilingVnd ?? 0, locale),
    decisionLabel,
  ]
    .filter((part): part is string => Boolean(part))
    .join(" · ");
}

export function formatCreditRefundLabel({
  refund,
  index,
  total,
  locale,
}: {
  refund: RefundResponse;
  index: number;
  total: number;
  locale: string;
}): string {
  const amount = formatVnd(refund.amountVnd, locale);
  if (total <= 1) return amount;
  const refCode = normalizeRefundRef(refund) ?? refund.paymentTxnRef;
  return `#${index} · ${amount} · ${refCode} · ${formatDateTime(refund.requestedAt)}`;
}
