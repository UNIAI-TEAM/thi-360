"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AlertCircle, AlertTriangle, Check, RefreshCw } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { type FormEvent, useEffect, useRef, useState } from "react";

import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  FormField,
  Input,
  QuantityStepper,
  Select,
  Skeleton,
  Tabs,
  TabsList,
  TabsTrigger,
  Textarea,
  cn,
  focusRing,
  formatDateTime,
  notify,
} from "@thi360/ui";

import { ApiStatusError } from "@/lib/api/query-client";

import { approveRefundDecision, readRefundDecisions } from "../api";
import { useSearchParams } from "next/navigation";

import { orderErrorCode, orderFieldErrors, resolveOrderErrorMessage } from "../errors";
import { formatVnd, parseDigits } from "../format";
import { orderKeys } from "../keys";
import {
  formatClaimOptionLabel,
  indexDecisionsById,
  normalizeRefundRef,
  resolveClaimSourceLabel,
  sortRefundsChronologically,
} from "../refund-labels";
import {
  useCreateLineReturnMutation,
  useCreateRefundMutation,
  useLineReturnQuoteQuery,
  useMarkRefundFailedMutation,
  useQueryRefundMutation,
} from "../queries";
import type {
  AdminOrderDetailResponse,
  AdminOrderLineView,
  PaymentDetailView,
  RefundKind,
} from "../types";
import { RefundRowStateChip } from "./order-status-chips";
import { handleRadioGroupKeyDown } from "./radio-group-key";

type Step1FieldName = "amount" | "externalRef" | "source" | "previous" | "reason";
type AmountErrorKey = "amountInvalid" | "amountExceeded" | "amountMismatch";

/** Select cannot hold an empty value; this stands for "nothing chosen". */
const NO_CHOICE = "__none__";

const SOURCE_ERROR_CODES = new Set([
  "REFUND_CLAIM_NOT_VERIFIED",
  "REFUND_SYSTEM_ERROR_NOT_VERIFIED",
]);
const PREVIOUS_ERROR_CODES = new Set([
  "REFUND_PREVIOUS_DECISION_REQUIRED",
  "REFUND_PREVIOUS_DECISION_UNSETTLED",
]);
const KNOWN_REFUND_KINDS = new Set(["API", "MANUAL"]);
const KNOWN_REFUND_ROW_STATUSES = new Set(["PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN"]);

export type RefundDialogMode = "AMOUNT" | "LINE_RETURN";

export interface RefundDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  order: AdminOrderDetailResponse;
  payment?: PaymentDetailView;
  initialMode?: RefundDialogMode;
  initialLineId?: string;
  initialDecisionId?: string;
}

function RefundDialogBody({
  order,
  payment,
  initialDecisionId,
  modeSwitcher,
  onClose,
  onBusyChange,
}: {
  order: AdminOrderDetailResponse;
  payment: PaymentDetailView;
  initialDecisionId?: string;
  modeSwitcher?: React.ReactNode;
  onClose: () => void;
  onBusyChange: (busy: boolean) => void;
}) {
  const t = useTranslations("orders.dialogs.refund");
  const tClaimSources = useTranslations("orders.dialogs.refund.claimSources");
  const tLate = useTranslations("orders.dialogs.lateSuccess");
  const tExcess = useTranslations("orders.excessReasons");
  const tDialogs = useTranslations("orders.dialogs");
  const tErrors = useTranslations("orders.errors");
  const tDetail = useTranslations("orders.detail");
  const tRefundKinds = useTranslations("orders.refundKinds");
  const tRefundRowStatuses = useTranslations("orders.refundRowStatuses");
  const tFallback = useTranslations("orders.statusFallback");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const search = useSearchParams();
  const ticketId = (search?.get("supportTicket") ?? search?.get("ticketId")) || undefined;
  const sourceKey = orderKeys.refundDecisions(order.code, payment.id);
  const sourceQuery = useQuery({
    queryKey: sourceKey, queryFn: ({ signal }) => readRefundDecisions(order.code, payment.id, signal),
    staleTime: 0, retry: false,
  });
  const summary = sourceQuery.data?.paymentId === payment.id && !sourceQuery.isError ? sourceQuery.data : undefined;
  const decisions = summary?.decisions ?? [];
  const claims = summary?.claims ?? [];
  const decisionIndexById = indexDecisionsById(decisions);
  const [claimId, setClaimId] = useState("");
  const [documentId, setDocumentId] = useState("");
  const [previousId, setPreviousId] = useState("");
  // What the approved decision covers; the confirm step submits exactly this, not the live form.
  const [approved, setApproved] = useState<{
    id: string;
    decisionNumber: number;
    kind: RefundKind;
    amountVnd: number;
    trimmedReason: string;
    trimmedExternalRef: string;
  } | null>(null);
  const [linkReason, setLinkReason] = useState("");
  const [linkedId, setLinkedId] = useState("");
  const existing = decisions.find((d) => d.verifiedClaimId === claimId);
  const chosenClaim = claims.find((c) => c.id === claimId);
  const previousShown = !existing && decisions.length > 0;
  const approve = useMutation({ mutationFn: (data: Parameters<typeof approveRefundDecision>[2]) =>
    approveRefundDecision(order.code, payment.id, data) });

  const unknownRefund = payment.refunds.find((r) => r.state === "UNKNOWN");
  const processingRefund = payment.refunds.find((r) => r.state === "PROCESSING");
  const activeRefund = unknownRefund ?? processingRefund;
  const hasFailedApiRefund = payment.refunds.some(
    (r) => r.kind === "API" && r.state === "FAILED" && r.decisionId === existing?.id && Boolean(existing?.id) &&
      r.verifiedGatewayDecline === true && !r.requiresReconciliation,
  );
  const canManual = hasFailedApiRefund && !activeRefund;
  const isExcessPayment = payment.duplicate || Boolean(payment.excessReason);

  const [selectedKind, setSelectedKind] = useState<RefundKind>("API");
  const kind: RefundKind = !canManual && selectedKind === "MANUAL" ? "API" : selectedKind;
  const [amountInput, setAmountInput] = useState(() =>
    String(Math.max(0, payment.refundableAmountVnd)),
  );
  const [externalRef, setExternalRef] = useState("");
  const [reason, setReason] = useState("");

  const [step, setStep] = useState<1 | 2>(1);

  const [showMarkFailedForm, setShowMarkFailedForm] = useState(false);
  const [markFailedEvidence, setMarkFailedEvidence] = useState("");
  const [markFailedReason, setMarkFailedReason] = useState("");
  const [markFailedEvidenceErrorKey, setMarkFailedEvidenceErrorKey] = useState<
    "evidenceRequired" | null
  >(null);
  const [markFailedReasonErrorKey, setMarkFailedReasonErrorKey] = useState<
    "reasonRequired" | null
  >(null);

  const [amountErrorKey, setAmountErrorKey] = useState<AmountErrorKey | null>(null);
  const [externalRefErrorKey, setExternalRefErrorKey] = useState<"externalRefRequired" | null>(
    null,
  );
  const [sourceInvalid, setSourceInvalid] = useState(false);
  const [previousInvalid, setPreviousInvalid] = useState(false);
  const [reasonErrorKey, setReasonErrorKey] = useState<"reasonRequired" | null>(null);
  const [submitError, setSubmitError] = useState<unknown>(null);

  const amountRef = useRef<HTMLInputElement>(null);
  const externalRefInputRef = useRef<HTMLInputElement>(null);
  // The shared Select renders a button trigger; these wrappers locate it for focus.
  const sourceRef = useRef<HTMLDivElement>(null);
  const previousRef = useRef<HTMLDivElement>(null);
  const reasonRef = useRef<HTMLTextAreaElement>(null);
  const markEvidenceRef = useRef<HTMLInputElement>(null);
  const markReasonRef = useRef<HTMLTextAreaElement>(null);
  const openMarkFailedBtnRef = useRef<HTMLButtonElement>(null);
  const step2HeadingRef = useRef<HTMLParagraphElement>(null);
  const amountEditedRef = useRef(false);
  const prevHasActiveRef = useRef(Boolean(activeRefund));
  const prevRefundableRef = useRef(payment.refundableAmountVnd);
  const pendingFocusFieldRef = useRef<Step1FieldName | null>(null);
  const prevStepRef = useRef<1 | 2>(1);
  const prevShowMarkFailedRef = useRef(false);
  const [appliedInitialDecisionId, setAppliedInitialDecisionId] = useState<string | null>(null);
  const idempotencyRef = useRef<{ fingerprint: string; key: string } | null>(null);
  const submittingRef = useRef(false);

  if (initialDecisionId && summary && appliedInitialDecisionId !== initialDecisionId) {
    setAppliedInitialDecisionId(initialDecisionId);
    const matchedDecision = decisions.find((d) => d.id === initialDecisionId);
    if (matchedDecision?.verifiedClaimId) {
      setClaimId(matchedDecision.verifiedClaimId);
      setDocumentId("");
      setSourceInvalid(false);
      if (matchedDecision.amountVnd != null) {
        setAmountInput(String(matchedDecision.amountVnd));
      }
      const matchedFailedApi = payment.refunds.some(
        (r) =>
          r.kind === "API" &&
          r.state === "FAILED" &&
          r.decisionId === matchedDecision.id &&
          r.verifiedGatewayDecline === true &&
          !r.requiresReconciliation,
      );
      if (matchedFailedApi && !activeRefund) {
        setSelectedKind("MANUAL");
      }
    }
  }

  const createMutation = useCreateRefundMutation(order.code);
  const queryMutation = useQueryRefundMutation(order.code);
  const markFailedMutation = useMarkRefundFailedMutation(order.code);

  const isBusy =
    approve.isPending || createMutation.isPending || queryMutation.isPending || markFailedMutation.isPending;

  async function linkRecorded(id: string) {
    const decision = decisions.find((d) => d.id === id);
    if (!decision?.verifiedClaimId || !decision.amountVnd || !ticketId || !linkReason.trim() ||
        isBusy || submittingRef.current || !summary || summary.requiresReconciliation) return;
    submittingRef.current = true;
    onBusyChange(true);
    setSubmitError(null);
    try {
      const linked = await approve.mutateAsync({
        verifiedClaimId: decision.verifiedClaimId, amountVnd: decision.amountVnd,
        previousDecisionId: decision.previousId, ticketId, reason: linkReason.trim(),
      });
      if (linked.id === id) setLinkedId(id);
      void sourceQuery.refetch();
    } catch (error) {
      setSubmitError(error);
    } finally {
      submittingRef.current = false;
      onBusyChange(false);
    }
  }

  useEffect(() => {
    const hadActive = prevHasActiveRef.current;
    const prevRefundable = prevRefundableRef.current;
    const hasActive = Boolean(activeRefund);
    prevHasActiveRef.current = hasActive;
    prevRefundableRef.current = payment.refundableAmountVnd;

    const unlockedFromActive = hadActive && !hasActive && payment.refundableAmountVnd > 0;
    const unlockedFromZero = prevRefundable <= 0 && payment.refundableAmountVnd > 0;
    if (unlockedFromActive || unlockedFromZero || !amountEditedRef.current) {
      setAmountInput(String(Math.max(0, payment.refundableAmountVnd)));
      amountEditedRef.current = false;
    }
  }, [activeRefund, payment.refundableAmountVnd]);

  const refundBlocked = Boolean(summary?.requiresReconciliation) || payment.refundableAmountVnd <= 0;
  const approvalExceeds = approved !== null && approved.amountVnd > payment.refundableAmountVnd;
  // Fresh data that blocks the refund or shrinks what is left voids the approval shown on step 2.
  // Adjusted during render (React "storing information from previous renders"); returning to
  // step 1 focuses the amount field by default.
  if (approved && (refundBlocked || approvalExceeds)) {
    setApproved(null);
    if (approvalExceeds && !refundBlocked) setAmountErrorKey("amountExceeded");
    setStep(1);
  }

  const focusStep1Field = (field: Step1FieldName) => {
    if (field === "amount") amountRef.current?.focus();
    else if (field === "externalRef") externalRefInputRef.current?.focus();
    else if (field === "source") sourceRef.current?.querySelector("button")?.focus();
    else if (field === "previous") previousRef.current?.querySelector("button")?.focus();
    else reasonRef.current?.focus();
  };

  useEffect(() => {
    const prevStep = prevStepRef.current;
    prevStepRef.current = step;
    if (step === 2 && prevStep === 1) {
      step2HeadingRef.current?.focus();
    } else if (step === 1 && prevStep === 2) {
      const target = pendingFocusFieldRef.current ?? "amount";
      pendingFocusFieldRef.current = null;
      focusStep1Field(target);
    }
  }, [step, kind]);

  useEffect(() => {
    const prevOpen = prevShowMarkFailedRef.current;
    prevShowMarkFailedRef.current = showMarkFailedForm;
    if (showMarkFailedForm && !prevOpen) {
      markEvidenceRef.current?.focus();
    } else if (!showMarkFailedForm && prevOpen && unknownRefund) {
      openMarkFailedBtnRef.current?.focus();
    }
  }, [showMarkFailedForm, unknownRefund]);

  const kindOptions: ReadonlyArray<{
    value: RefundKind;
    label: string;
    hint: string;
    disabled: boolean;
  }> = [
    {
      value: "API",
      label: t("kindApi"),
      hint: t("kindApiHint"),
      disabled: false,
    },
    {
      value: "MANUAL",
      label: t("kindManual"),
      hint: canManual ? t("kindManualHint") : t("kindManualDisabledHint"),
      disabled: !canManual,
    },
  ];

  const handleQueryRefund = async (refundId: string) => {
    if (submittingRef.current || isBusy) return;
    setSubmitError(null);
    submittingRef.current = true;
    onBusyChange(true);
    try {
      const updated = await queryMutation.mutateAsync(refundId);
      notify.success(t("querySuccessToast"));
      if (updated.state === "SUCCEEDED") {
        onClose();
      }
    } catch (error) {
      setSubmitError(error);
      if (error instanceof ApiStatusError && error.status === 409) {
        void queryClient.invalidateQueries({ queryKey: orderKeys.detail(order.code) });
        void queryClient.invalidateQueries({ queryKey: orderKeys.lists() });
        void queryClient.invalidateQueries({ queryKey: orderKeys.attention() });
      }
    } finally {
      submittingRef.current = false;
      onBusyChange(false);
    }
  };

  const handleMarkFailedSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (!unknownRefund || submittingRef.current || isBusy) return;

    const trimmedEv = markFailedEvidence.trim();
    const trimmedRe = markFailedReason.trim();
    if (!trimmedEv) {
      setMarkFailedEvidenceErrorKey("evidenceRequired");
      markEvidenceRef.current?.focus();
      return;
    }
    if (!trimmedRe) {
      setMarkFailedReasonErrorKey("reasonRequired");
      markReasonRef.current?.focus();
      return;
    }

    setMarkFailedEvidenceErrorKey(null);
    setMarkFailedReasonErrorKey(null);
    setSubmitError(null);
    submittingRef.current = true;
    onBusyChange(true);

    try {
      await markFailedMutation.mutateAsync({
        refundId: unknownRefund.id,
        body: { evidenceRef: trimmedEv, reason: trimmedRe },
      });
      notify.success(t("markFailedSuccessToast"));
      setShowMarkFailedForm(false);
    } catch (error) {
      setSubmitError(error);
      if (error instanceof ApiStatusError && error.status === 409) {
        void queryClient.invalidateQueries({ queryKey: orderKeys.detail(order.code) });
        void queryClient.invalidateQueries({ queryKey: orderKeys.lists() });
        void queryClient.invalidateQueries({ queryKey: orderKeys.attention() });
      }
    } finally {
      submittingRef.current = false;
      onBusyChange(false);
    }
  };

  const validateStep1 = (): {
    amountVnd: number;
    trimmedReason: string;
    trimmedExternalRef: string;
  } | null => {
    const parsedAmount = parseDigits(amountInput);
    if (parsedAmount === null || parsedAmount < 1) {
      setAmountErrorKey("amountInvalid");
      amountRef.current?.focus();
      return null;
    }
    const mayMatchRecordedDocument =
      !claimId && Boolean(documentId.trim()) && decisions.length > 0;
    const maxAllowed =
      existing || mayMatchRecordedDocument
        ? Math.min(payment.refundableAmountVnd, chosenClaim?.ceilingVnd ?? Infinity)
        : Math.min(
            payment.refundableAmountVnd,
            summary?.availableAmountVnd ?? payment.refundableAmountVnd,
            chosenClaim?.ceilingVnd ?? Infinity,
          );
    if (parsedAmount > maxAllowed) {
      setAmountErrorKey("amountExceeded");
      amountRef.current?.focus();
      return null;
    }
    if (existing && existing.amountVnd !== parsedAmount) {
      setAmountErrorKey("amountMismatch");
      amountRef.current?.focus();
      return null;
    }

    const trimmedExternalRef = externalRef.trim();
    if (kind === "MANUAL" && !trimmedExternalRef) {
      setExternalRefErrorKey("externalRefRequired");
      externalRefInputRef.current?.focus();
      return null;
    }

    if (!summary || summary.requiresReconciliation || (!chosenClaim && !documentId.trim())) {
      setSourceInvalid(true);
      focusStep1Field("source");
      return null;
    }

    const trimmedReason = reason.trim();
    if (!trimmedReason) {
      setReasonErrorKey("reasonRequired");
      reasonRef.current?.focus();
      return null;
    }

    setAmountErrorKey(null);
    setExternalRefErrorKey(null);
    setSourceInvalid(false);
    setPreviousInvalid(false);
    setReasonErrorKey(null);
    return { amountVnd: parsedAmount, trimmedReason, trimmedExternalRef };
  };

  /** Marks the step-1 fields named by a server error and returns the first one to focus. */
  const markServerErrors = (error: unknown): Step1FieldName | null => {
    const code = orderErrorCode(error) ?? "";
    const fields = orderFieldErrors(error);
    let firstInvalid: Step1FieldName | null = null;
    const markInvalid = (field: Step1FieldName) => {
      firstInvalid ??= field;
    };
    if (code === "REFUND_AMOUNT_EXCEEDED" || fields.some((f) => f.field === "amountVnd")) {
      setAmountErrorKey("amountExceeded");
      markInvalid("amount");
    } else if (code === "REFUND_DECISION_MISMATCH") {
      setAmountErrorKey("amountMismatch");
      markInvalid("amount");
    }
    if (code === "REFUND_EXTERNAL_REF_REQUIRED" || fields.some((f) => f.field === "externalRef")) {
      setExternalRefErrorKey("externalRefRequired");
      markInvalid("externalRef");
    }
    if (SOURCE_ERROR_CODES.has(code) || fields.some((f) => f.field === "decisionId")) {
      setSourceInvalid(true);
      markInvalid("source");
    }
    if (PREVIOUS_ERROR_CODES.has(code)) {
      // The select exists only while there is no recorded decision for the chosen claim.
      if (previousShown) {
        setPreviousInvalid(true);
        markInvalid("previous");
      } else {
        setSourceInvalid(true);
        markInvalid("source");
      }
    }
    if (fields.some((f) => f.field === "reason")) {
      setReasonErrorKey("reasonRequired");
      markInvalid("reason");
    }
    return firstInvalid;
  };

  const submitRefund = async () => {
    if (submittingRef.current || isBusy) return;
    const valid = approved;
    if (!valid) return;

    const fingerprint = `${payment.id}|${valid.kind}|${valid.amountVnd}|${valid.trimmedExternalRef}|${valid.trimmedReason}|${valid.id}`;
    if (idempotencyRef.current?.fingerprint !== fingerprint) {
      idempotencyRef.current = { fingerprint, key: crypto.randomUUID() };
    }

    setSubmitError(null);
    submittingRef.current = true;
    onBusyChange(true);

    try {
      await createMutation.mutateAsync({
        paymentId: payment.id,
        body: {
          amountVnd: valid.amountVnd,
          kind: valid.kind,
          reason: valid.trimmedReason,
          decisionId: valid.id,
          confirmManualSettlement: valid.kind === "MANUAL",
          ...(valid.kind === "MANUAL" ? { externalRef: valid.trimmedExternalRef } : {}),
        },
        idempotencyKey: idempotencyRef.current.key,
      });
      notify.success(t("successToast", { txnRef: payment.txnRef }));
      onClose();
    } catch (error) {
      const code = orderErrorCode(error);
      setSubmitError(error);
      const firstInvalid = markServerErrors(error);

      if (error instanceof ApiStatusError && error.status === 409) {
        void queryClient.invalidateQueries({ queryKey: orderKeys.detail(order.code) });
        void queryClient.invalidateQueries({ queryKey: orderKeys.lists() });
        void queryClient.invalidateQueries({ queryKey: orderKeys.attention() });
      }

      // The confirm step has no form fields: go back so the marked field can be fixed.
      if (firstInvalid || code === "VALIDATION_FAILED") {
        pendingFocusFieldRef.current = firstInvalid;
        setStep(1);
      }
    } finally {
      submittingRef.current = false;
      onBusyChange(false);
    }
  };

  const prepareDecision = async (event: FormEvent) => {
    event.preventDefault();
    if (submittingRef.current || isBusy) return;
    const valid = validateStep1();
    if (!valid) return;
    setSubmitError(null);
    submittingRef.current = true;
    onBusyChange(true);
    try {
      const result = await approve.mutateAsync({
        ...(chosenClaim ? { verifiedClaimId: chosenClaim.id } : { sourceCaseId: documentId.trim() }),
        previousDecisionId: existing?.previousId ?? (previousId || undefined),
        ticketId, amountVnd: valid.amountVnd, reason: valid.trimmedReason,
      });
      if (!result.id || result.amountVnd !== valid.amountVnd) throw new Error(t("sourceUnavailable"));
      const decisionNumber = decisionIndexById.get(result.id) ?? decisions.length + 1;
      setApproved({ ...valid, id: result.id, decisionNumber, kind });
      setStep(2);
      void sourceQuery.refetch();
    } catch (error) {
      setSubmitError(error);
      const firstInvalid = markServerErrors(error);
      if (firstInvalid) focusStep1Field(firstInvalid);
      void sourceQuery.refetch();
    } finally {
      submittingRef.current = false;
      onBusyChange(false);
    }
  };

  const amountError = amountErrorKey ? t(amountErrorKey) : undefined;
  const externalRefError = externalRefErrorKey ? t(externalRefErrorKey) : undefined;

  const reasonError = reasonErrorKey ? t(reasonErrorKey) : undefined;
  const markFailedEvidenceError = markFailedEvidenceErrorKey
    ? tLate(markFailedEvidenceErrorKey)
    : undefined;
  const markFailedReasonError = markFailedReasonErrorKey
    ? t(markFailedReasonErrorKey)
    : undefined;
  const submitErrorMessage = submitError
    ? resolveOrderErrorMessage(submitError, tErrors)
    : undefined;

  return (
    <>
      <DialogHeader>
        <DialogTitle>
          {unknownRefund
            ? t("titleResolveUnknown")
            : processingRefund
              ? t("titleProcessing")
              : kind === "MANUAL"
                ? t("titleManual")
                : t("title")}
        </DialogTitle>
        <DialogDescription>
          {unknownRefund
            ? t("descriptionUnknown")
            : processingRefund
              ? t("descriptionProcessing")
              : t("description")}
        </DialogDescription>
      </DialogHeader>

      {modeSwitcher}

      <div className="flex flex-col gap-4">
        <dl className="grid grid-cols-2 gap-3 rounded-lg border border-border bg-subtle p-3 text-xs sm:grid-cols-4">
          <div className="min-w-0">
            <dt className="text-text-secondary">{t("lookupCode")}</dt>
            <dd className="mt-0.5 font-semibold wrap-anywhere text-text tabular-nums">
              {payment.lookupCode ?? t("lookupUnavailable")}
            </dd>
          </div>
          <div className="min-w-0">
            <dt className="text-text-secondary">{t("summaryPaymentAmount")}</dt>
            <dd className="mt-0.5 font-semibold text-text tabular-nums">
              {formatVnd(payment.amountVnd, locale)}
            </dd>
          </div>
          <div className="min-w-0">
            <dt className="text-text-secondary">{t("summaryAlreadyRefunded")}</dt>
            <dd className="mt-0.5 font-semibold text-text tabular-nums">
              {formatVnd(payment.refundedAmountVnd, locale)}
            </dd>
          </div>
          <div className="min-w-0">
            <dt className="text-text-secondary">{t("summaryRemaining")}</dt>
            <dd className="mt-0.5 font-semibold text-primary-text tabular-nums">
              {formatVnd(
                Math.min(
                  payment.refundableAmountVnd,
                  summary?.availableAmountVnd ?? payment.refundableAmountVnd,
                ),
                locale,
              )}
            </dd>
          </div>
        </dl>

        <p className="text-sm text-text-secondary">{t("gatewayNotCredit")}</p>
        {summary && <p className="text-sm">{t("heldAmount", {amount: formatVnd(summary.heldAmountVnd ?? 0, locale)})}</p>}
        {decisions.length > 0 && <section aria-label={t("recordedDecisions")}>
          <h3 className="font-semibold">{t("recordedDecisions")}</h3>
          {ticketId && !summary?.requiresReconciliation && <FormField label={t("linkReason")}>
            {({id, ...a11y}) => <Input {...a11y} id={id} value={linkReason} maxLength={1000}
              onChange={(e) => setLinkReason(e.target.value)} />}
          </FormField>}
          <ul className="text-sm">{decisions.map((d, idx) => {
            const decisionNumber = (d.id ? decisionIndexById.get(d.id) : undefined) ?? idx + 1;
            const decisionRefunds = sortRefundsChronologically(
              payment.refunds.filter((r) => r.decisionId === d.id),
            );
            return (
              <li key={d.id ?? idx}>{t("decisionItem", { index: decisionNumber })} · {formatVnd(d.amountVnd ?? 0, locale)}
                {decisionRefunds.map((r) => {
                  const refCode = normalizeRefundRef(r);
                  const kindLabel = KNOWN_REFUND_KINDS.has(r.kind)
                    ? tRefundKinds(r.kind)
                    : tFallback("unknown");
                  return (
                    <span key={r.id}>
                      {" · "}
                      {kindLabel}
                      {" · "}
                      {refCode ?? formatDateTime(r.requestedAt)}{" "}
                      <RefundRowStateChip state={r.state} />
                    </span>
                  );
                })}
                {ticketId && d.id && !summary?.requiresReconciliation && <Button type="button" variant="secondary"
                  disabled={isBusy || !linkReason.trim() || linkedId === d.id}
                  onClick={() => void linkRecorded(d.id!)}>{t("linkTicket")}</Button>}
                {linkedId && linkedId === d.id && <span role="status">{t("linkedTicket")}</span>}
              </li>
            );
          })}</ul>
        </section>}
        {isExcessPayment ? (
          <div className="rounded-lg border border-warning/40 bg-warning-bg px-3 py-2.5 text-sm text-text">
            <p className="font-semibold">{t("excessNoticeTitle")}</p>
            <p className="mt-1 text-xs text-text-secondary">{t("excessNoticeBody")}</p>
            {payment.excessReason ? (
              <p className="mt-1 text-xs font-medium text-warning">{tExcess(payment.excessReason)}</p>
            ) : null}
          </div>
        ) : null}

        {submitErrorMessage ? (
          <div
            role="alert"
            className="flex items-start gap-2 rounded-lg border border-danger/40 bg-danger-bg px-3 py-2.5 text-sm text-danger"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{submitErrorMessage}</span>
          </div>
        ) : null}

        {unknownRefund ? (
          <div className="flex flex-col gap-4">
            <div
              role="alert"
              className="flex flex-col gap-1.5 rounded-lg border border-danger/40 bg-danger-bg px-3 py-3 text-sm text-danger"
            >
              <div className="flex items-center gap-2 font-semibold">
                <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{t("unknownNoticeTitle")}</span>
              </div>
              <p className="text-xs text-text">{t("unknownNoticeBody")}</p>
              <p className="text-caption wrap-anywhere text-text-secondary tabular-nums">
                {(() => {
                  const refCode = normalizeRefundRef(unknownRefund);
                  return refCode
                    ? t("unknownRefundId", { id: refCode })
                    : t("refundPaymentContext", {
                        txnRef: unknownRefund.paymentTxnRef,
                        requestedAt: formatDateTime(unknownRefund.requestedAt),
                      });
                })()}
              </p>
            </div>

            <div className="flex flex-wrap gap-2">
              {unknownRefund.kind === "API" ? (
                <Button
                  type="button"
                  variant="primary"
                  loading={queryMutation.isPending}
                  disabled={isBusy}
                  onClick={() => void handleQueryRefund(unknownRefund.id)}
                >
                  <RefreshCw className="h-4 w-4" aria-hidden="true" />
                  <span>{t("queryAction")}</span>
                </Button>
              ) : null}
              <Button
                ref={openMarkFailedBtnRef}
                type="button"
                variant="danger"
                disabled={isBusy}
                onClick={() => setShowMarkFailedForm((prev) => !prev)}
              >
                {t("openMarkFailed")}
              </Button>
            </div>

            {showMarkFailedForm ? (
              <form
                onSubmit={(e) => void handleMarkFailedSubmit(e)}
                noValidate
                className="flex flex-col gap-3 rounded-lg border border-border bg-subtle p-3"
              >
                <h3 className="text-sm font-semibold text-text">{t("markFailedTitle")}</h3>
                <FormField label={tLate("evidenceLabel")} required error={markFailedEvidenceError}>
                  {({ id, ...a11y }) => (
                    <Input
                      {...a11y}
                      id={id}
                      ref={markEvidenceRef}
                      maxLength={200}
                      value={markFailedEvidence}
                      onChange={(e) => {
                        setMarkFailedEvidence(e.target.value);
                        if (markFailedEvidenceErrorKey) setMarkFailedEvidenceErrorKey(null);
                      }}
                      placeholder={tLate("evidencePlaceholder")}
                    />
                  )}
                </FormField>

                <FormField
                  label={t("markFailedReasonLabel")}
                  required
                  error={markFailedReasonError}
                >
                  {({ id, ...a11y }) => (
                    <Textarea
                      {...a11y}
                      id={id}
                      ref={markReasonRef}
                      rows={3}
                      maxLength={1000}
                      value={markFailedReason}
                      onChange={(e) => {
                        setMarkFailedReason(e.target.value);
                        if (markFailedReasonErrorKey) setMarkFailedReasonErrorKey(null);
                      }}
                      placeholder={t("markFailedReasonPlaceholder")}
                    />
                  )}
                </FormField>

                <DialogFooter>
                  <Button
                    type="button"
                    variant="secondary"
                    disabled={isBusy}
                    onClick={() => setShowMarkFailedForm(false)}
                  >
                    {tDialogs("cancel")}
                  </Button>
                  <Button type="submit" variant="danger" loading={markFailedMutation.isPending}>
                    {t("markFailedConfirm")}
                  </Button>
                </DialogFooter>
              </form>
            ) : (
              <DialogFooter>
                <Button type="button" variant="secondary" disabled={isBusy} onClick={onClose}>
                  {tDialogs("close")}
                </Button>
              </DialogFooter>
            )}
          </div>
        ) : processingRefund ? (
          <div className="flex flex-col gap-4">
            <div
              role="status"
              className="flex flex-col gap-1.5 rounded-lg border border-info/40 bg-info-bg px-3 py-3 text-sm text-text"
            >
              <div className="flex items-center gap-2 font-semibold text-info">
                <RefreshCw className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{t("processingNoticeTitle")}</span>
              </div>
              <p className="text-xs text-text">{t("processingNoticeBody")}</p>
              <p className="text-caption wrap-anywhere text-text-secondary tabular-nums">
                {(() => {
                  const refCode = normalizeRefundRef(processingRefund);
                  return refCode
                    ? t("processingRefundId", { id: refCode })
                    : t("refundPaymentContext", {
                        txnRef: processingRefund.paymentTxnRef,
                        requestedAt: formatDateTime(processingRefund.requestedAt),
                      });
                })()}
              </p>
            </div>

            <DialogFooter>
              <Button type="button" variant="secondary" disabled={isBusy} onClick={onClose}>
                {tDialogs("close")}
              </Button>
              {processingRefund.kind === "API" ? (
                <Button
                  type="button"
                  variant="primary"
                  loading={queryMutation.isPending}
                  disabled={isBusy}
                  onClick={() => void handleQueryRefund(processingRefund.id)}
                >
                  <RefreshCw className="h-4 w-4" aria-hidden="true" />
                  <span>{t("queryAction")}</span>
                </Button>
              ) : null}
            </DialogFooter>
          </div>
        ) : step === 2 && approved && !refundBlocked && !approvalExceeds ? (
          // A failed re-read after approval keeps the approved decision; fresh data that blocks refunds does not.
          <div className="flex flex-col gap-4">
            <div
              role="alert"
              className="flex flex-col gap-1.5 rounded-lg border border-warning/40 bg-warning-bg px-3 py-3 text-sm text-text"
            >
              <p
                ref={step2HeadingRef}
                tabIndex={-1}
                className="font-semibold focus:outline-hidden"
              >
                {approved.kind === "MANUAL" ? t("manualStep2Title") : t("confirmApiTitle")}
              </p>
              <p className="text-xs text-text-secondary">{approved.kind === "MANUAL" ? t("manualStep2Warning") : t("gatewayNotCredit")}</p>
              <p className="text-caption font-medium wrap-anywhere tabular-nums">
                {t("decisionItem", {
                  index: decisionIndexById.get(approved.id) ?? approved.decisionNumber,
                })}{" "}
                ·{" "}
                {approved.kind === "MANUAL" ? t("manualStep2Summary", {
                  amount: formatVnd(approved.amountVnd, locale),
                  externalRef: approved.trimmedExternalRef,
                }) : formatVnd(approved.amountVnd, locale)}
              </p>
            </div>
            {!summary && (
              <div role="status" className="flex flex-wrap items-center gap-2 text-sm text-text-secondary">
                <span>{t("sourceRereadFailed")}</span>
                <Button type="button" variant="secondary" size="sm" loading={sourceQuery.isFetching}
                  onClick={() => void sourceQuery.refetch()}>
                  <RefreshCw className="h-4 w-4" aria-hidden="true" />
                  <span>{tDetail("retry")}</span>
                </Button>
              </div>
            )}

            <DialogFooter>
              <Button
                type="button"
                variant="secondary"
                disabled={isBusy || !summary}
                onClick={() => {
                  pendingFocusFieldRef.current = "amount";
                  setStep(1);
                }}
              >
                {tDialogs("back")}
              </Button>
              <Button
                type="button"
                variant="danger"
                loading={createMutation.isPending}
                onClick={() => void submitRefund()}
              >
                {approved.kind === "MANUAL" ? t("manualStep2Confirm") : t("submitApi")}
              </Button>
            </DialogFooter>
          </div>
        ) : !summary || summary.requiresReconciliation || payment.refundableAmountVnd <= 0 ? (
          <div className="flex flex-col gap-4">
            <div
              role="status"
              className="flex flex-col gap-1.5 rounded-lg border border-border bg-subtle px-3 py-3 text-sm text-text"
            >
              <p className="font-semibold">{!summary ? t("sourceUnavailable") : summary.requiresReconciliation ? t("sourceReconciliation") : t("noRemainingTitle")}</p>
              {summary && !summary.requiresReconciliation && <p className="text-xs text-text-secondary">{t("noRemainingBody")}</p>}
            </div>

            <DialogFooter>
              <Button type="button" variant="secondary" onClick={onClose}>
                {tDialogs("close")}
              </Button>
            </DialogFooter>
          </div>
        ) : (
          <form onSubmit={(event) => void prepareDecision(event)} noValidate className="flex flex-col gap-4">
            <fieldset className="flex flex-col gap-2">
              <legend className="text-sm font-medium text-text">{t("kindLabel")}</legend>
              <div role="radiogroup" aria-label={t("kindLabel")} className="grid gap-2.5 sm:grid-cols-2">
                {kindOptions.map((opt) => {
                  const selected = kind === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      role="radio"
                      aria-checked={selected}
                      aria-disabled={opt.disabled || undefined}
                      disabled={opt.disabled}
                      tabIndex={selected ? 0 : -1}
                      onClick={() => {
                        if (!opt.disabled) {
                          setSelectedKind(opt.value);
                          setStep(1);
                          setSubmitError(null);
                        }
                      }}
                      onKeyDown={(e) =>
                        handleRadioGroupKeyDown(e, kind, kindOptions, (next) => {
                          setSelectedKind(next);
                          setStep(1);
                        })
                      }
                      className={cn(
                        "flex flex-col items-start gap-1 rounded-lg border p-3 text-left transition-colors disabled:cursor-not-allowed disabled:opacity-55",
                        focusRing,
                        selected
                          ? "border-2 border-primary-600 bg-subtle text-text"
                          : "border-border bg-surface text-text-secondary hover:border-border-strong",
                      )}
                    >
                      <span className="flex w-full items-center justify-between gap-2">
                        <span className="text-sm font-semibold text-text">{opt.label}</span>
                        <span
                          aria-hidden="true"
                          className={cn(
                            "flex size-4 shrink-0 items-center justify-center rounded-full border",
                            selected
                              ? "border-primary-600 bg-primary-fill text-on-primary"
                              : "border-border-strong bg-surface",
                          )}
                        >
                          {selected ? <Check className="size-3" strokeWidth={3} /> : null}
                        </span>
                      </span>
                      <span className="text-xs text-text-secondary">{opt.hint}</span>
                    </button>
                  );
                })}
              </div>
            </fieldset>

            <FormField
              label={t("amountLabel")}
              required
              hint={t("amountHint", {
                remaining: formatVnd(
                  existing
                    ? Math.min(
                        payment.refundableAmountVnd,
                        chosenClaim?.ceilingVnd ?? payment.refundableAmountVnd,
                      )
                    : Math.min(
                        payment.refundableAmountVnd,
                        summary?.availableAmountVnd ?? payment.refundableAmountVnd,
                      ),
                  locale,
                ),
              })}
              error={amountError}
            >
              {({ id, ...a11y }) => (
                <Input
                  {...a11y}
                  id={id}
                  ref={amountRef}
                  readOnly={Boolean(existing)}
                  inputMode="numeric"
                  value={amountInput}
                  onChange={(e) => {
                    amountEditedRef.current = true;
                    setAmountInput(e.target.value.replace(/\D+/g, ""));
                    if (amountErrorKey) setAmountErrorKey(null);
                  }}
                />
              )}
            </FormField>

            {kind === "MANUAL" ? (
              <FormField label={t("externalRefLabel")} required error={externalRefError}>
                {({ id, ...a11y }) => (
                  <Input
                    {...a11y}
                    id={id}
                    ref={externalRefInputRef}
                    maxLength={200}
                    value={externalRef}
                    onChange={(e) => {
                      setExternalRef(e.target.value);
                      if (externalRefErrorKey) setExternalRefErrorKey(null);
                    }}
                    placeholder={t("externalRefPlaceholder")}
                  />
                )}
              </FormField>
            ) : null}

            <FormField label={t("verifiedClaim")} error={sourceInvalid ? t("sourceRequired") : undefined}>
              {({ id, ...a11y }) => (
                <div ref={sourceRef} className="contents"><Select {...a11y} id={id} value={claimId || NO_CHOICE}
                  options={[
                    { value: NO_CHOICE, label: t("chooseSource") },
                    ...claims.flatMap((c, idx) => {
                      if (!c.id) return [];
                      const matchedDecision = decisions.find((d) => d.verifiedClaimId === c.id);
                      const matchedDecisionNumber = matchedDecision?.id
                        ? decisionIndexById.get(matchedDecision.id)
                        : undefined;
                      return [
                        {
                          value: c.id,
                          label: formatClaimOptionLabel({
                            claim: c,
                            claimIndex: idx + 1,
                            orderLines: order.lines ?? [],
                            locale,
                            tClaimSources,
                            decisionLabel:
                              matchedDecisionNumber != null
                                ? t("decisionItem", { index: matchedDecisionNumber })
                                : undefined,
                          }),
                        },
                      ];
                    }),
                  ]}
                  onValueChange={(value) => {
                    const id = value === NO_CHOICE ? "" : value;
                    setClaimId(id); setDocumentId(""); setSourceInvalid(false);
                    const same = decisions.find((d) => d.verifiedClaimId === id);
                    const claim = claims.find((c) => c.id === id);
                    if (claim) {
                      amountEditedRef.current = true;
                      setAmountInput(String(same?.amountVnd ?? Math.min(claim.ceilingVnd ?? 0, summary.availableAmountVnd ?? payment.refundableAmountVnd)));
                    }
                  }} /></div>
              )}
            </FormField>
            {!claimId && <FormField label={t("documentId")} hint={t("documentHint")}>
              {({ id, ...a11y }) => <Input {...a11y} id={id} value={documentId}
                onChange={(e) => { setDocumentId(e.target.value); setSourceInvalid(false); }} />}
            </FormField>}
            {previousShown && <FormField label={t("previousDecision")}
              error={previousInvalid ? t("previousRequired") : undefined}>
              {({ id, ...a11y }) => <div ref={previousRef} className="contents"><Select {...a11y} id={id} value={previousId || NO_CHOICE}
                options={[
                  { value: NO_CHOICE, label: t("chooseSource") },
                  ...decisions
                    .filter((d): d is typeof d & { id: string } => Boolean(d.id))
                    .map((d) => {
                      const decisionNumber = decisionIndexById.get(d.id)!;
                      const matchedClaim = d.verifiedClaimId
                        ? claims.find((c) => c.id === d.verifiedClaimId)
                        : undefined;
                      const sourceLabel = matchedClaim
                        ? resolveClaimSourceLabel(matchedClaim.sourceType, tClaimSources)
                        : undefined;
                      const decisionRefunds = sortRefundsChronologically(
                        payment.refunds.filter((r) => r.decisionId === d.id),
                      );
                      const latestRefund = decisionRefunds[decisionRefunds.length - 1];
                      const latestStateLabel = latestRefund
                        ? KNOWN_REFUND_ROW_STATUSES.has(latestRefund.state)
                          ? tRefundRowStatuses(latestRefund.state)
                          : tFallback("unknown")
                        : undefined;
                      return {
                        value: d.id,
                        label: [
                          t("decisionItem", { index: decisionNumber }),
                          formatVnd(d.amountVnd ?? 0, locale),
                          sourceLabel,
                          latestStateLabel,
                        ]
                          .filter(Boolean)
                          .join(" · "),
                      };
                    }),
                ]}
                onValueChange={(value) => { setPreviousId(value === NO_CHOICE ? "" : value); setPreviousInvalid(false); }} /></div>}
            </FormField>}

            <FormField label={t("reasonLabel")} required error={reasonError}>
              {({ id, ...a11y }) => (
                <Textarea
                  {...a11y}
                  id={id}
                  ref={reasonRef}
                  rows={3}
                  maxLength={1000}
                  value={reason}
                  onChange={(e) => {
                    setReason(e.target.value);
                    if (reasonErrorKey) setReasonErrorKey(null);
                  }}
                  placeholder={t("reasonPlaceholder")}
                />
              )}
            </FormField>

            <DialogFooter>
              <Button type="button" variant="secondary" disabled={isBusy} onClick={onClose}>
                {tDialogs("cancel")}
              </Button>
              <Button type="submit" variant="primary" loading={approve.isPending} disabled={isBusy}>
                {t("reviewDecision")}
              </Button>
            </DialogFooter>
          </form>
        )}
      </div>
    </>
  );
}

function LineReturnDialogBody({
  order,
  lines,
  initialLineId,
  modeSwitcher,
  onClose,
  onBusyChange,
}: {
  order: AdminOrderDetailResponse;
  lines: readonly AdminOrderLineView[];
  initialLineId?: string;
  modeSwitcher?: React.ReactNode;
  onClose: () => void;
  onBusyChange: (busy: boolean) => void;
}) {
  const t = useTranslations("orders.dialogs.lineReturn");
  const tLines = useTranslations("orders.lines");
  const tDialogs = useTranslations("orders.dialogs");
  const tErrors = useTranslations("orders.errors");
  const locale = useLocale();
  const queryClient = useQueryClient();

  const defaultLineId =
    (initialLineId && lines.some((l) => l.id === initialLineId) ? initialLineId : lines[0]?.id) ??
    "";
  const [selectedLineId, setSelectedLineId] = useState(defaultLineId);
  const [units, setUnits] = useState(1);
  const [reason, setReason] = useState("");
  const [reasonError, setReasonError] = useState<string | undefined>(undefined);
  const [submitError, setSubmitError] = useState<unknown>(null);

  const reasonRef = useRef<HTMLTextAreaElement>(null);
  const idempotencyRef = useRef<{ fingerprint: string; key: string } | null>(null);
  const submittingRef = useRef(false);

  const quoteQuery = useLineReturnQuoteQuery(
    order.code,
    selectedLineId,
    units,
    Boolean(selectedLineId),
  );
  const createLineReturnMutation = useCreateLineReturnMutation(order.code);

  const quote = quoteQuery.data;
  const maxUnits = quote?.maxUnits ?? 0;
  const effectiveUnits = maxUnits > 0 ? Math.min(units, maxUnits) : 0;

  const lineOptions = lines.map((line) => ({
    value: line.id,
    label: `${line.productName} (${line.productCode}) · ${tLines("returnedProgress", {
      returned: line.returnedUnits,
      total: line.quantity,
    })}`,
  }));

  const isSubmitDisabled =
    !selectedLineId ||
    quoteQuery.isPending ||
    quoteQuery.isError ||
    !quote ||
    quote.maxUnits === 0 ||
    Boolean(quote.blockedBy) ||
    createLineReturnMutation.isPending;

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (submittingRef.current || isSubmitDisabled) return;

    const trimmedReason = reason.trim();
    if (!trimmedReason) {
      setReasonError(t("reasonRequired"));
      reasonRef.current?.focus();
      return;
    }

    setReasonError(undefined);
    setSubmitError(null);

    const fingerprint = `${order.code}|${selectedLineId}|${effectiveUnits}|${trimmedReason}`;
    if (idempotencyRef.current?.fingerprint !== fingerprint) {
      idempotencyRef.current = { fingerprint, key: crypto.randomUUID() };
    }

    submittingRef.current = true;
    onBusyChange(true);
    try {
      await createLineReturnMutation.mutateAsync({
        lineId: selectedLineId,
        body: {
          units: effectiveUnits,
          reason: trimmedReason,
        },
        idempotencyKey: idempotencyRef.current.key,
      });
      notify.success(t("successToast", { code: order.code }));
      onClose();
    } catch (error) {
      setSubmitError(error);
      if (error instanceof ApiStatusError && error.status === 409) {
        void queryClient.invalidateQueries({ queryKey: orderKeys.detail(order.code) });
        void queryClient.invalidateQueries({ queryKey: orderKeys.lists() });
        void queryClient.invalidateQueries({ queryKey: orderKeys.attention() });
        void quoteQuery.refetch();
      }
    } finally {
      submittingRef.current = false;
      onBusyChange(false);
    }
  };

  const blockedMessage = quote?.blockedBy
    ? resolveOrderErrorMessage({ code: quote.blockedBy }, tErrors)
    : undefined;
  const submitErrorMessage = submitError
    ? resolveOrderErrorMessage(submitError, tErrors)
    : undefined;

  return (
    <>
      <DialogHeader>
        <DialogTitle>{t("title")}</DialogTitle>
        <DialogDescription>{t("description")}</DialogDescription>
      </DialogHeader>

      {modeSwitcher}

      <form onSubmit={(event) => void handleSubmit(event)} noValidate className="flex flex-col gap-4">
        <FormField label={t("lineLabel")}>
          {({ id, ...a11y }) => (
            <Select
              {...a11y}
              id={id}
              aria-label={t("lineLabel")}
              options={lineOptions}
              value={selectedLineId}
              disabled={createLineReturnMutation.isPending}
              onValueChange={(nextId) => {
                setSelectedLineId(nextId);
                setUnits(1);
                setSubmitError(null);
              }}
            />
          )}
        </FormField>

        <div className="rounded-lg border border-border bg-subtle p-3">
          {quoteQuery.isPending ? (
            <div className="flex flex-col gap-2" aria-busy="true" aria-label={t("quoteLoading")}>
              <Skeleton className="h-4 w-48" />
              <Skeleton className="h-6 w-36" />
            </div>
          ) : quoteQuery.isError ? (
            <div role="alert" className="flex flex-wrap items-center justify-between gap-2 text-sm text-danger">
              <div className="flex items-start gap-2">
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{resolveOrderErrorMessage(quoteQuery.error, tErrors)}</span>
              </div>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => void quoteQuery.refetch()}
              >
                {t("quoteRetry")}
              </Button>
            </div>
          ) : quote ? (
            <div className="flex flex-col gap-2.5">
              <p className="text-sm font-medium text-text tabular-nums">
                {t("maxUnitsHint", { max: quote.maxUnits })}
              </p>
              {blockedMessage ? (
                <div
                  role="alert"
                  className="flex items-start gap-2 rounded-md border border-danger/40 bg-danger-bg px-3 py-2 text-xs text-danger"
                >
                  <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                  <span>{blockedMessage}</span>
                </div>
              ) : null}
              <dl className="grid grid-cols-2 gap-3 text-xs">
                <div>
                  <dt className="text-text-secondary">{t("quoteAmountLabel")}</dt>
                  <dd className="mt-0.5 text-sm font-semibold text-primary-text tabular-nums">
                    {formatVnd(quote.amountVnd, locale)}
                  </dd>
                </div>
                <div>
                  <dt className="text-text-secondary">{t("quoteOrdinalsLabel")}</dt>
                  <dd className="mt-0.5 text-sm font-semibold text-text tabular-nums">
                    {quote.ordinals.length > 0
                      ? quote.ordinals.map((n) => `#${n}`).join(", ")
                      : "—"}
                  </dd>
                </div>
              </dl>
              {quote.maxUnits > 0 && quote.amountVnd === 0 ? (
                <p className="text-xs text-text-secondary">{t("quoteFreeNote")}</p>
              ) : null}
            </div>
          ) : null}
        </div>

        <FormField label={t("unitsLabel")}>
          {({ id }) => (
            <QuantityStepper
              id={id}
              value={effectiveUnits}
              min={maxUnits > 0 ? 1 : 0}
              max={maxUnits}
              disabled={
                maxUnits === 0 ||
                createLineReturnMutation.isPending ||
                quoteQuery.isPending ||
                quoteQuery.isError
              }
              onChange={(next) => {
                setUnits(next);
                setSubmitError(null);
              }}
              label={t("unitsLabel")}
              decrementLabel={t("unitsDecrement")}
              incrementLabel={t("unitsIncrement")}
            />
          )}
        </FormField>

        <FormField label={t("reasonLabel")} required error={reasonError}>
          {({ id, ...a11y }) => (
            <Textarea
              {...a11y}
              id={id}
              ref={reasonRef}
              rows={3}
              maxLength={1000}
              value={reason}
              disabled={createLineReturnMutation.isPending}
              onChange={(e) => {
                setReason(e.target.value);
                if (reasonError) setReasonError(undefined);
              }}
              placeholder={t("reasonPlaceholder")}
            />
          )}
        </FormField>

        {submitErrorMessage ? (
          <div
            role="alert"
            className="flex items-start gap-2 rounded-lg border border-danger/40 bg-danger-bg px-3 py-2.5 text-sm text-danger"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{submitErrorMessage}</span>
          </div>
        ) : null}

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            disabled={createLineReturnMutation.isPending}
            onClick={onClose}
          >
            {tDialogs("cancel")}
          </Button>
          <Button
            type="submit"
            variant="danger"
            loading={createLineReturnMutation.isPending}
            disabled={isSubmitDisabled}
          >
            {t("submit")}
          </Button>
        </DialogFooter>
      </form>
    </>
  );
}

export function RefundDialog({
  open,
  onOpenChange,
  order,
  payment,
  initialMode,
  initialLineId,
  initialDecisionId,
}: RefundDialogProps) {
  const tLineReturn = useTranslations("orders.dialogs.lineReturn");
  const [busy, setBusy] = useState(false);

  const lines = order.lines ?? [];
  const hasActivePaymentRefund = Boolean(
    payment?.refunds.some((r) => r.state === "UNKNOWN" || r.state === "PROCESSING"),
  );
  const canLineReturn = order.state === "FULFILLED" && lines.length > 0;
  const canAmountRefund = Boolean(payment);
  const canSwitchMode = canAmountRefund && canLineReturn && !hasActivePaymentRefund;

  const resolvedInitialMode: RefundDialogMode =
    initialMode ?? (canAmountRefund ? "AMOUNT" : "LINE_RETURN");
  const sessionKey = `${open}|${initialMode ?? ""}|${payment?.id ?? ""}|${initialLineId ?? ""}|${initialDecisionId ?? ""}`;
  const [modeChoice, setModeChoice] = useState<{
    sessionKey: string;
    mode: RefundDialogMode;
  } | null>(null);
  const mode = modeChoice?.sessionKey === sessionKey ? modeChoice.mode : resolvedInitialMode;

  const effectiveMode: RefundDialogMode =
    mode === "LINE_RETURN" && canLineReturn
      ? "LINE_RETURN"
      : canAmountRefund
        ? "AMOUNT"
        : "LINE_RETURN";

  const modeSwitcher = canSwitchMode ? (
    <Tabs
      variant="segmented"
      value={effectiveMode}
      onValueChange={(next) => {
        if (!busy) setModeChoice({ sessionKey, mode: next as RefundDialogMode });
      }}
    >
      <TabsList aria-label={tLineReturn("modeLabel")}>
        <TabsTrigger value="AMOUNT" disabled={busy}>
          {tLineReturn("modeAmount")}
        </TabsTrigger>
        <TabsTrigger value="LINE_RETURN" disabled={busy}>
          {tLineReturn("modeLineReturn")}
        </TabsTrigger>
      </TabsList>
    </Tabs>
  ) : null;

  return (
    <Dialog open={open} onOpenChange={(next) => !busy && onOpenChange(next)}>
      <DialogContent size="lg">
        {open ? (
          effectiveMode === "LINE_RETURN" && canLineReturn ? (
            <LineReturnDialogBody
              key={`line-return-${order.code}-${initialLineId ?? "first"}`}
              order={order}
              lines={lines}
              initialLineId={initialLineId}
              modeSwitcher={modeSwitcher}
              onClose={() => onOpenChange(false)}
              onBusyChange={setBusy}
            />
          ) : payment ? (
            <RefundDialogBody
              key={`${payment.id}-${initialDecisionId ?? "none"}`}
              order={order}
              payment={payment}
              initialDecisionId={initialDecisionId}
              modeSwitcher={modeSwitcher}
              onClose={() => onOpenChange(false)}
              onBusyChange={setBusy}
            />
          ) : null
        ) : null}
      </DialogContent>
    </Dialog>
  );
}
