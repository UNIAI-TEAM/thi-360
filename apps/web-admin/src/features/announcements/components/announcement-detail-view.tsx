"use client";

import {
  Button,
  Card,
  Chip,
  ConfirmDialog,
  DetailHeader,
  EmptyState,
  Skeleton,
  formatDateTime,
  notify,
} from "@thi360/ui";
import { AlertTriangle, Ban, Link2, Pencil, RotateCw } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";

import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { useListBackHref } from "@/lib/list-return";

import {
  announcementErrorCode,
  isNotFoundError,
  resolveAnnouncementErrorMessage,
} from "../errors";
import { useAnnouncementAccess } from "../permissions";
import { useAnnouncementDetailQuery, useCancelAnnouncementMutation } from "../queries";
import type { AnnouncementDetail } from "../types";
import { AnnouncementCancelSummary } from "./announcement-cancel-summary";
import { formatProductOptionLabel } from "./announcement-pickers";
import { AnnouncementStatusChip } from "./announcement-status-chip";

const INITIAL_VISIBLE_USERS = 10;

export function AnnouncementDetailView({ announcementId }: { announcementId: string }) {
  const t = useTranslations("announcements");
  const tErrors = useTranslations("announcements.errors");
  const format = useFormatter();
  const { canModify } = useAnnouncementAccess();
  const backHref = useListBackHref("/announcements");

  const query = useAnnouncementDetailQuery(announcementId);
  const cancelMutation = useCancelAnnouncementMutation();

  const [cancelTarget, setCancelTarget] = useState<AnnouncementDetail | null>(null);
  const [cancelDialogError, setCancelDialogError] = useState<string | null>(null);
  const [conflictCode, setConflictCode] = useState<
    "ANNOUNCEMENT_ALREADY_STARTED" | "ANNOUNCEMENT_STALE" | null
  >(null);
  const [showAllUsers, setShowAllUsers] = useState(false);

  useSetBreadcrumbLeaf(query.data ? query.data.title : t("detail.title"));

  const handleConfirmCancel = async () => {
    if (!cancelTarget) return;
    setCancelDialogError(null);
    try {
      await cancelMutation.mutateAsync({
        id: cancelTarget.id,
        version: cancelTarget.version,
      });
      setCancelTarget(null);
      setConflictCode(null);
      notify.success(t("cancelDialog.success"));
    } catch (error) {
      const code = announcementErrorCode(error);
      if (code === "ANNOUNCEMENT_ALREADY_STARTED" || code === "ANNOUNCEMENT_STALE") {
        setCancelTarget(null);
        setConflictCode(code);
        return;
      }
      setCancelDialogError(resolveAnnouncementErrorMessage(error, tErrors));
    }
  };

  const handleReload = async () => {
    setConflictCode(null);
    await query.refetch();
  };

  if (query.isLoading) {
    return (
      <div
        role="status"
        aria-label={t("detail.loadingLabel")}
        aria-busy="true"
        className="flex flex-col gap-5"
      >
        <Skeleton className="h-9 w-72" />
        <Skeleton className="h-5 w-48" />
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
          <div className="flex flex-col gap-4">
            <Skeleton className="h-44 w-full" />
            <Skeleton className="h-44 w-full" />
          </div>
          <Skeleton className="h-56 w-full" />
        </div>
      </div>
    );
  }

  if (query.isError || !query.data) {
    const notFound = isNotFoundError(query.error);
    return (
      <EmptyState
        headingLevel={1}
        icon={<AlertTriangle />}
        title={notFound ? t("detail.notFoundTitle") : t("detail.errorTitle")}
        description={
          notFound
            ? t("detail.notFoundDescription")
            : query.error
              ? resolveAnnouncementErrorMessage(query.error, tErrors)
              : t("detail.errorDescription")
        }
        action={
          notFound ? (
            <Button variant="secondary" asChild>
              <Link href={backHref}>{t("actions.backToList")}</Link>
            </Button>
          ) : (
            <Button variant="secondary" onClick={() => void query.refetch()}>
              {t("actions.retry")}
            </Button>
          )
        }
      />
    );
  }

  const detail = query.data;
  const authorName = detail.createdByName || t("detail.unknownAuthor");
  const canEditOrCancel = canModify && detail.status === "SCHEDULED";
  const selectedUsers = detail.selectedUsers ?? [];
  const visibleUsers = showAllUsers ? selectedUsers : selectedUsers.slice(0, INITIAL_VISIBLE_USERS);
  const remainingUsers = Math.max(0, selectedUsers.length - visibleUsers.length);

  return (
    <div className="flex flex-col gap-5">
      <DetailHeader
        back={{ href: backHref, label: t("actions.backToList") }}
        linkComponent={Link}
        title={detail.title}
        chips={<AnnouncementStatusChip status={detail.status} />}
        description={t("detail.headerMeta", {
          author: authorName,
          version: detail.version,
        })}
        actions={
          canEditOrCancel ? (
            <>
              <Button variant="secondary" asChild>
                <Link href={`/announcements/${detail.id}/edit`}>
                  <Pencil aria-hidden className="size-4" />
                  {t("actions.edit")}
                </Link>
              </Button>
              <Button
                variant="danger"
                onClick={() => {
                  setCancelDialogError(null);
                  setCancelTarget(detail);
                }}
              >
                <Ban aria-hidden className="size-4" />
                {t("actions.cancelSchedule")}
              </Button>
            </>
          ) : undefined
        }
      />

      {conflictCode && (
        <div
          role="alert"
          className={
            conflictCode === "ANNOUNCEMENT_ALREADY_STARTED"
              ? "flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/30 bg-warning-bg px-4 py-3 text-body text-warning"
              : "flex flex-wrap items-center justify-between gap-3 rounded-lg border border-danger/30 bg-danger-bg px-4 py-3 text-body text-danger"
          }
        >
          <div className="flex items-center gap-2.5">
            <AlertTriangle aria-hidden className="size-4.5 shrink-0" />
            <span className="font-semibold">{tErrors(conflictCode)}</span>
          </div>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => void handleReload()}
          >
            <RotateCw aria-hidden className="size-3.5" />
            {t("actions.reload")}
          </Button>
        </div>
      )}

      {detail.status === "SENDING" && (
        <div className="rounded-lg border border-warning/30 bg-warning-bg px-4 py-3 text-body text-warning">
          {t("detail.notes.SENDING", {
            created: detail.notificationsCreated,
            total: detail.recipientCount,
          })}
        </div>
      )}
      {detail.status === "CANCELLED" && (
        <div className="rounded-lg border border-border bg-subtle px-4 py-3 text-body text-text-secondary">
          {t("detail.notes.CANCELLED")}
        </div>
      )}
      {detail.status === "FAILED" && (
        <div className="rounded-lg border border-danger/30 bg-danger-bg px-4 py-3 text-body text-danger">
          {t("detail.notes.FAILED")}
        </div>
      )}

      <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-[minmax(0,1fr)_20rem]">
        <div className="flex min-w-0 flex-col gap-4">
          <Card className="flex flex-col gap-3">
            <h2 className="m-0 text-title font-bold text-text">{t("detail.bodyHeading")}</h2>
            <p className="m-0 whitespace-pre-line text-body text-text">{detail.body}</p>
            {detail.link && (
              <div className="border-t border-border pt-3">
                <div className="mb-1.5 text-caption text-text-muted">
                  {t("detail.linkedProductLabel")}
                </div>
                <div className="inline-flex max-w-full flex-wrap items-center gap-2 rounded-md border border-primary-200 bg-primary-50 px-3 py-2 text-body font-semibold text-primary-text tabular-nums">
                  <Link2 aria-hidden className="size-4 shrink-0" />
                  <span className="wrap-anywhere">
                    {formatProductOptionLabel(
                      detail.link,
                      t(`productTypes.${detail.link.type}`),
                    )}
                  </span>
                </div>
              </div>
            )}
          </Card>

          <Card className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2 className="m-0 text-title font-bold text-text">{t("detail.sectionAudience")}</h2>
              <Chip variant="tag">
                {detail.audienceType === "SELECTED"
                  ? t("detail.audienceSelectedBadge", { count: selectedUsers.length })
                  : t(`audienceTypes.${detail.audienceType}`)}
              </Chip>
            </div>

            {detail.audienceType === "BUYERS" && (
              <div className="text-body font-medium text-text tabular-nums">
                {detail.audienceProduct &&
                (detail.audienceProduct.name || detail.audienceProduct.code)
                  ? formatProductOptionLabel(
                      detail.audienceProduct,
                      t(`productTypes.${detail.audienceProduct.type}`),
                    )
                  : t("detail.productUnknown")}
              </div>
            )}

            {detail.audienceType === "SELECTED" && selectedUsers.length > 0 && (
              <div className="flex flex-col">
                <ul role="list" className="divide-y divide-border">
                  {visibleUsers.map((student) => (
                    <li
                      key={student.userId}
                      className="flex flex-wrap items-center justify-between gap-2 py-2 text-body"
                    >
                      <span className="font-semibold text-text">
                        {student.fullName || t("detail.unknownStudent")}
                      </span>
                      <span className="text-text-muted">
                        {student.email || t("detail.noEmail")}
                      </span>
                    </li>
                  ))}
                </ul>
                {selectedUsers.length > INITIAL_VISIBLE_USERS && (
                  <div className="flex items-center justify-between gap-2 pt-2">
                    {remainingUsers > 0 ? (
                      <span className="text-caption text-text-muted">
                        {t("detail.moreUsers", { count: remainingUsers })}
                      </span>
                    ) : (
                      <span />
                    )}
                    <Button
                      type="button"
                      variant="link"
                      size="sm"
                      onClick={() => setShowAllUsers((prev) => !prev)}
                    >
                      {showAllUsers
                        ? t("detail.showLessUsers")
                        : t("detail.showAllUsers", { count: selectedUsers.length })}
                    </Button>
                  </div>
                )}
              </div>
            )}
          </Card>

          <Card className="flex flex-col gap-3">
            <h2 className="m-0 text-title font-bold text-text">{t("detail.metrics.heading")}</h2>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div className="flex flex-col gap-1 rounded-md border border-border bg-subtle p-3">
                <span className="text-caption font-medium text-text-muted">
                  {detail.recipientCountIsEstimate
                    ? t("detail.metrics.estimatedRecipients")
                    : t("detail.metrics.finalRecipients")}
                </span>
                <span className="text-h3 font-bold text-text tabular-nums">
                  {format.number(detail.recipientCount)}{" "}
                  <span className="text-caption font-medium text-text-muted">
                    {t("detail.metrics.unitUsers")}
                  </span>
                </span>
              </div>

              <div className="flex flex-col gap-1 rounded-md border border-border bg-subtle p-3">
                <span className="text-caption font-medium text-text-muted">
                  {t("detail.metrics.bellCreated")}
                </span>
                <span className="text-h3 font-bold text-text tabular-nums">
                  {format.number(detail.notificationsCreated)}{" "}
                  <span className="text-caption font-medium text-text-muted">
                    {t("detail.metrics.unitItems")}
                  </span>
                </span>
              </div>
            </div>

            <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
              <div className="flex flex-col gap-1 rounded-md border border-success/25 bg-success-bg p-3">
                <span className="text-caption font-medium text-text-muted">
                  {t("detail.metrics.accepted")}
                </span>
                <span className="text-h3 font-bold text-success tabular-nums">
                  {format.number(detail.push.accepted)}{" "}
                  <span className="text-caption font-medium text-text-muted">
                    {t("detail.metrics.unitJobs")}
                  </span>
                </span>
              </div>

              <div className="flex flex-col gap-1 rounded-md border border-info/25 bg-info-bg p-3">
                <span className="text-caption font-medium text-text-muted">
                  {t("detail.metrics.pending")}
                </span>
                <span className="text-h3 font-bold text-info tabular-nums">
                  {format.number(detail.push.pending)}{" "}
                  <span className="text-caption font-medium text-text-muted">
                    {t("detail.metrics.unitJobs")}
                  </span>
                </span>
              </div>

              <div className="flex flex-col gap-1 rounded-md border border-danger/25 bg-danger-bg p-3">
                <span className="text-caption font-medium text-text-muted">
                  {t("detail.metrics.failed")}
                </span>
                <span className="text-h3 font-bold text-danger tabular-nums">
                  {format.number(detail.push.failed)}{" "}
                  <span className="text-caption font-medium text-text-muted">
                    {t("detail.metrics.unitJobs")}
                  </span>
                </span>
              </div>

              <div className="flex flex-col gap-1 rounded-md border border-border bg-subtle p-3">
                <span className="text-caption font-medium text-text-muted">
                  {t("detail.metrics.noDevice")}
                </span>
                <span className="text-h3 font-bold text-text tabular-nums">
                  {format.number(detail.push.recipientsWithoutDevice)}{" "}
                  <span className="text-caption font-medium text-text-muted">
                    {t("detail.metrics.unitUsers")}
                  </span>
                </span>
              </div>
            </div>
          </Card>
        </div>

        <aside className="flex min-w-0 flex-col gap-4">
          <Card>
            <h2 className="m-0 mb-3 text-title font-bold text-text">{t("detail.meta.heading")}</h2>
            <dl className="m-0 flex flex-col divide-y divide-border text-body tabular-nums">
              <div className="flex justify-between gap-3 py-2.5 first:pt-0 last:pb-0">
                <dt className="text-text-muted">{t("detail.meta.mode")}</dt>
                <dd className="m-0 text-right font-medium text-text">
                  {t(`timingModes.${detail.timing.mode}`)}
                </dd>
              </div>
              <div className="flex justify-between gap-3 py-2.5 first:pt-0 last:pb-0">
                <dt className="text-text-muted">{t("detail.meta.scheduledAt")}</dt>
                <dd className="m-0 text-right font-medium text-text">
                  {formatDateTime(detail.scheduledAt)}
                </dd>
              </div>
              {detail.startedAt && (
                <div className="flex justify-between gap-3 py-2.5 first:pt-0 last:pb-0">
                  <dt className="text-text-muted">{t("detail.meta.startedAt")}</dt>
                  <dd className="m-0 text-right font-medium text-text">
                    {formatDateTime(detail.startedAt)}
                  </dd>
                </div>
              )}
              <div className="flex justify-between gap-3 py-2.5 first:pt-0 last:pb-0">
                <dt className="text-text-muted">{t("detail.meta.author")}</dt>
                <dd className="m-0 text-right font-medium text-text">{authorName}</dd>
              </div>
              <div className="flex justify-between gap-3 py-2.5 first:pt-0 last:pb-0">
                <dt className="text-text-muted">{t("detail.meta.version")}</dt>
                <dd className="m-0 text-right font-medium text-text">#{detail.version}</dd>
              </div>
            </dl>
          </Card>
        </aside>
      </div>

      <ConfirmDialog
        open={Boolean(cancelTarget)}
        onOpenChange={(open) => {
          if (!open) {
            setCancelTarget(null);
            setCancelDialogError(null);
          }
        }}
        title={t("cancelDialog.title")}
        description={t("cancelDialog.description")}
        details={cancelTarget ? <AnnouncementCancelSummary detail={cancelTarget} /> : undefined}
        confirmLabel={t("cancelDialog.confirm")}
        cancelLabel={t("actions.keepScheduled")}
        tone="danger"
        loading={cancelMutation.isPending}
        error={cancelDialogError}
        onConfirm={() => void handleConfirmCancel()}
      />
    </div>
  );
}
