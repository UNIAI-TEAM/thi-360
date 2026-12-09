"use client";

import { Button, StatusChip, type StatusTone } from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { RefreshCw, Users } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { Fragment, type ReactNode } from "react";
import { REVIEW_BUILD_MODE, rangeText } from "@/features/storefront/format";
import { readSupportContact } from "@/features/storefront/support";
import type { MyExamCardData } from "./api";
import { ExamCover } from "./exam-cover";

const STATUS_TONE: Record<Exclude<MyExamCardData["state"], "CHECKING" | "NONE">, StatusTone> = {
  IN_PROGRESS: "info",
  CAN_START: "success",
  EXHAUSTED: "neutral",
};

function formatSupportSummary(): string {
  const contact = readSupportContact();
  const channels = [contact.phone, contact.email].filter(Boolean).join(" · ");
  if (!channels) return contact.hours;
  return contact.hours ? `${channels} (${contact.hours})` : channels;
}

export function CheckingExamCard({
  card,
  onReload,
  reloading,
}: {
  card: MyExamCardData;
  onReload: () => void;
  reloading: boolean;
}) {
  const t = useTranslations("home.checking");
  const support = useTranslations("landing.support");
  const locale = useLocale();
  const examKindName = pickName(card.examKind, locale) || card.examKind.code;
  const contactText = formatSupportSummary();
  const orderCode = card.pendingOrderCode?.trim() ?? "";

  return (
    <article className="flex flex-wrap items-center gap-4 rounded-xl border border-warning border-l-4 bg-surface p-5">
      <div className="flex min-w-0 flex-[999_1_28rem] flex-col gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <span className="inline-flex min-h-6 items-center rounded-full bg-subtle px-2.5 py-0.5 text-caption font-medium text-text-secondary">
            {examKindName}
          </span>
          <StatusChip tone="warning">{t("status")}</StatusChip>
        </div>
        <h3 data-exam-content className="text-title font-semibold text-text">
          {card.name}
        </h3>
        <p className="text-body text-text-secondary">
          {orderCode
            ? contactText
              ? t("message", { orderCode, contact: contactText })
              : t("messageNoContact", { orderCode, pending: support("pending") })
            : contactText
              ? t("messageNoOrder", { contact: contactText })
              : t("messageNoOrderNoContact", { pending: support("pending") })}
        </p>
      </div>
      <div className="flex shrink-0 flex-wrap items-center gap-2">
        {orderCode && (
          <Button asChild variant="outline">
            <Link href={`/account/orders/${encodeURIComponent(orderCode)}`}>{t("viewOrder")}</Link>
          </Button>
        )}
        <Button type="button" variant="secondary" loading={reloading} onClick={onReload}>
          <RefreshCw aria-hidden />
          {t("reload")}
        </Button>
      </div>
    </article>
  );
}

export function MyExamCard({
  card,
  headingLevel = 3,
}: {
  card: MyExamCardData;
  headingLevel?: 3 | 4;
}) {
  const CardHeading = headingLevel === 4 ? "h4" : "h3";
  const t = useTranslations("home");
  const storefront = useTranslations("storefront");
  const formatT = useTranslations("storefront.format");
  const locale = useLocale();

  const examKindName = pickName(card.examKind, locale) || card.examKind.code;
  const formatLabel = formatT.has(card.format) ? formatT(card.format) : card.format;
  const scopeName = card.scopeLabel ? pickName(card.scopeLabel, locale) : "";
  const questions = rangeText(card.questionCount, locale);
  const minutes = rangeText(card.durationMinutes, locale);

  const infoParts: Array<{ key: string; node: ReactNode }> = [
    { key: "format", node: formatLabel },
  ];
  if (scopeName) {
    infoParts.push({
      key: "scope",
      node:
        card.format === "PART" ? (
          <span data-exam-content="">{scopeName}</span>
        ) : (
          <span>{scopeName}</span>
        ),
    });
  }
  if (questions !== null) {
    infoParts.push({
      key: "questions",
      node: storefront("units.questions", { value: questions, count: card.questionCount?.max ?? 0 }),
    });
  }
  if (minutes !== null) {
    infoParts.push({
      key: "minutes",
      node: t("card.minutesPerAttempt", { value: minutes, count: card.durationMinutes?.max ?? 0 }),
    });
  }

  const statusTone =
    card.state === "IN_PROGRESS" || card.state === "CAN_START" || card.state === "EXHAUSTED"
      ? STATUS_TONE[card.state]
      : "neutral";
  const statusLabel =
    card.state === "IN_PROGRESS" || card.state === "CAN_START" || card.state === "EXHAUSTED"
      ? t(`status.${card.state}`)
      : card.state;

  const hasAction = (action: MyExamCardData["actions"][number]) => card.actions.includes(action);
  const isClassOnly = card.entitlementSource === "CLASS";
  const hasPurchase = !isClassOnly;
  const hasClass = card.entitlementSource === "CLASS" || card.entitlementSource === "BOTH";
  const classTags = !hasClass
    ? []
    : card.classes && card.classes.length > 0
      ? card.classes.map((cls) => ({ key: cls.classId, name: cls.className?.trim() ?? "" }))
      : [{ key: card.classId ?? "class", name: card.className?.trim() ?? "" }];
  const canContinue = hasAction("CONTINUE") && Boolean(card.activeAttemptId);
  const canStart = hasAction("START") && Boolean(card.entitlementId);
  const canViewResult = hasAction("VIEW_RESULT") && Boolean(card.resultAttemptId);
  const canViewHistory = hasAction("HISTORY");
  const isOnSale = card.saleState === "ON_SALE";
  const canRebuy = !isClassOnly && isOnSale && !card.hasPendingFulfillment && hasAction("REBUY");
  const canBuyMore = !isClassOnly && isOnSale && !card.hasPendingFulfillment && hasAction("BUY_MORE");

  const primaryAction = canContinue
    ? { href: `/attempts/${encodeURIComponent(card.activeAttemptId!)}`, label: t("actions.continue") }
    : canStart
      ? { href: `/prepare/${encodeURIComponent(card.entitlementId!)}`, label: t("actions.start") }
      : canRebuy
        ? { href: `/checkout/${encodeURIComponent(card.code)}`, label: t("actions.rebuy") }
        : null;

  const infoNotes: string[] = [];
  if (card.state === "IN_PROGRESS" && card.attemptsLeft === 0) {
    infoNotes.push(t("notes.lastAttempt"));
  }
  if (isClassOnly && card.state === "EXHAUSTED") {
    infoNotes.push(
      canViewResult || canViewHistory
        ? t("notes.classExhaustedWithHistory")
        : t("notes.classExhausted"),
    );
  }
  if (!isClassOnly && !isOnSale && card.state === "EXHAUSTED") {
    infoNotes.push(
      canViewResult || canViewHistory
        ? t("notes.discontinuedExhaustedWithHistory")
        : t("notes.discontinuedExhausted"),
    );
  }
  if (!isClassOnly && !isOnSale && (card.state === "CAN_START" || card.state === "IN_PROGRESS")) {
    infoNotes.push(t("notes.discontinuedCanStart"));
  }
  const pendingTopUpNote =
    card.hasPendingFulfillment && card.pendingOrderCode
      ? t("notes.pendingTopUp", { orderCode: card.pendingOrderCode })
      : null;

  const hasSecondaryActions = canViewResult || canViewHistory || canBuyMore;
  const hasSecondary = infoNotes.length > 0 || Boolean(pendingTopUpNote) || hasSecondaryActions;
  const historyQuery = new URLSearchParams(card.examId ? { examId: card.examId } : { q: card.name });

  return (
    <article className="flex min-w-0 flex-col overflow-clip rounded-xl border border-border bg-surface shadow-xs transition-[transform,box-shadow,border-color] duration-(--duration-fast) ease-(--ease-out) hover:-translate-y-0.5 hover:border-border-strong hover:shadow-md motion-reduce:transition-none motion-reduce:hover:translate-y-0">
      <div className="relative">
        <ExamCover card={card} />
        <StatusChip
          tone={statusTone}
          className="absolute top-2.5 right-2.5 max-w-[calc(100%-1.25rem)] shadow-sm ring-1 ring-surface"
        >
          {statusLabel}
        </StatusChip>
      </div>

      <div className="flex flex-1 flex-col gap-3 p-4">
        <div className="flex min-w-0 flex-col gap-1.5">
          <p title={examKindName} className="text-caption font-medium wrap-break-word text-text-muted">
            {examKindName}
          </p>
          <CardHeading
            data-exam-content
            className="line-clamp-2 text-title font-semibold wrap-break-word text-text"
          >
            {card.name}
          </CardHeading>
          <p className="text-caption text-text-muted tabular-nums">
            {infoParts.map((part, index) => (
              <Fragment key={part.key}>
                {index > 0 && " · "}
                {part.node}
              </Fragment>
            ))}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          {hasPurchase && (
            <span className="inline-flex min-h-6 items-center rounded-full bg-primary-50 px-2.5 py-0.5 text-caption font-medium text-primary-text">
              {t("card.purchased")}
            </span>
          )}
          {classTags.map((cls) => (
            <span
              key={cls.key}
              title={cls.name || undefined}
              className="inline-flex min-h-6 max-w-full items-center gap-1 rounded-full bg-info-bg px-2.5 py-0.5 text-caption font-medium text-info"
            >
              <Users aria-hidden="true" className="size-3.5 shrink-0" />
              {cls.name ? (
                <>
                  <span className="sr-only">{t("card.classAssignedNoName")}: </span>
                  <span data-exam-content="" className="truncate">
                    {cls.name}
                  </span>
                </>
              ) : (
                <span>{t("card.classAssignedNoName")}</span>
              )}
            </span>
          ))}
          {card.buildMode === REVIEW_BUILD_MODE && (
            <span className="inline-flex min-h-6 items-center rounded-full bg-subtle px-2.5 py-0.5 text-caption font-medium text-text-secondary">
              {storefront("review")}
            </span>
          )}
        </div>

        <footer className="mt-auto flex flex-col gap-2.5 border-t border-border pt-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-caption text-text-secondary">
              {t("card.attemptsLeft")}{" "}
              <strong className="ml-0.5 text-title font-bold text-text tabular-nums">
                {card.attemptsLeft}
              </strong>
            </span>
            {primaryAction && (
              <Button asChild variant="primary" size="md" className="shrink-0 pointer-coarse:min-h-11">
                <Link href={primaryAction.href} prefetch={false}>
                  {primaryAction.label}
                </Link>
              </Button>
            )}
          </div>

          {hasSecondary && (
            <div className="flex flex-col gap-2">
              {infoNotes.map((note) => (
                <p key={note} className="text-caption text-text-muted">
                  {note}
                </p>
              ))}
              {pendingTopUpNote && <p className="text-caption text-warning">{pendingTopUpNote}</p>}
              {hasSecondaryActions && (
                <div className="flex flex-wrap items-center gap-1.5">
                  {canViewResult && (
                    <Button asChild variant="soft" size="sm" className="flex-1 pointer-coarse:min-h-11">
                      <Link
                        href={`/attempts/${encodeURIComponent(card.resultAttemptId!)}/result`}
                        prefetch={false}
                      >
                        {t("actions.viewResult")}
                      </Link>
                    </Button>
                  )}
                  {canViewHistory && (
                    <Button asChild variant="soft" size="sm" className="flex-1 pointer-coarse:min-h-11">
                      <Link href={`/history?${historyQuery}`} prefetch={false}>
                        {t("actions.history")}
                      </Link>
                    </Button>
                  )}
                  {canBuyMore && (
                    <Button asChild variant="outline" size="sm" className="flex-1 pointer-coarse:min-h-11">
                      <Link href={`/checkout/${encodeURIComponent(card.code)}`} prefetch={false}>
                        {t("actions.buyMore")}
                      </Link>
                    </Button>
                  )}
                </div>
              )}
            </div>
          )}
        </footer>
      </div>
    </article>
  );
}
