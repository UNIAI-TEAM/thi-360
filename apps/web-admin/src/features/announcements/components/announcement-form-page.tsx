"use client";

import { Button, DetailHeader, EmptyState, Skeleton } from "@thi360/ui";
import { AlertTriangle, RotateCw } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";

import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { useListBackHref } from "@/lib/list-return";

import { isNotFoundError, resolveAnnouncementErrorMessage } from "../errors";
import { useAnnouncementDetailQuery } from "../queries";
import { AnnouncementForm } from "./announcement-form";

export function AnnouncementCreatePage() {
  const t = useTranslations("announcements");
  const backHref = useListBackHref("/announcements");

  useSetBreadcrumbLeaf(t("create.breadcrumb"));

  return (
    <div className="flex flex-col gap-5">
      <DetailHeader
        back={{ href: backHref, label: t("actions.backToList") }}
        linkComponent={Link}
        title={t("create.title")}
      />

      <AnnouncementForm mode="create" cancelHref={backHref} />
    </div>
  );
}

export function AnnouncementEditPage({ announcementId }: { announcementId: string }) {
  const t = useTranslations("announcements");
  const tErrors = useTranslations("announcements.errors");
  const listBackHref = useListBackHref("/announcements");
  const query = useAnnouncementDetailQuery(announcementId);

  const [conflictCode, setConflictCode] = useState<
    "ANNOUNCEMENT_ALREADY_STARTED" | "ANNOUNCEMENT_STALE" | null
  >(null);
  const [reloadSeq, setReloadSeq] = useState(0);

  useSetBreadcrumbLeaf(query.data ? query.data.title : t("edit.breadcrumb"));

  const handleReload = async () => {
    setConflictCode(null);
    await query.refetch();
    setReloadSeq((seq) => seq + 1);
  };

  if (query.isLoading) {
    return (
      <div className="flex flex-col gap-5" aria-busy="true">
        <Skeleton className="h-9 w-64" />
        <Skeleton className="h-96 w-full max-w-[52rem]" />
      </div>
    );
  }

  if (query.isError || !query.data) {
    const notFound = isNotFoundError(query.error);
    return (
      <EmptyState
        headingLevel={1}
        icon={<AlertTriangle />}
        title={notFound ? t("detail.notFoundTitle") : t("edit.errorTitle")}
        description={
          notFound
            ? t("detail.notFoundDescription")
            : query.error
              ? resolveAnnouncementErrorMessage(query.error, tErrors)
              : t("edit.errorDescription")
        }
        action={
          notFound ? (
            <Button variant="secondary" asChild>
              <Link href={listBackHref}>{t("actions.backToList")}</Link>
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
  const detailHref = `/announcements/${detail.id}`;

  if (detail.status !== "SCHEDULED") {
    return (
      <div className="flex flex-col gap-5">
        <DetailHeader
          back={{ href: detailHref, label: t("actions.backToDetail") }}
          linkComponent={Link}
          title={detail.title}
        />
        <div
          role="alert"
          className="flex max-w-[52rem] flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/30 bg-warning-bg px-4 py-3 text-body text-warning"
        >
          <div className="flex items-center gap-2.5">
            <AlertTriangle aria-hidden className="size-4.5 shrink-0" />
            <span className="font-semibold">
              {detail.status === "SENDING" || detail.status === "SENT"
                ? tErrors("ANNOUNCEMENT_ALREADY_STARTED")
                : t("edit.notEditable")}
            </span>
          </div>
          <Button variant="secondary" size="sm" asChild>
            <Link href={detailHref}>{t("actions.backToDetail")}</Link>
          </Button>
        </div>
      </div>
    );
  }

  const conflictBanner = conflictCode ? (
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
  ) : null;

  return (
    <div className="flex flex-col gap-5">
      <DetailHeader
        back={{ href: detailHref, label: t("actions.backToDetail") }}
        linkComponent={Link}
        title={t("edit.title")}
        description={detail.title}
      />

      <AnnouncementForm
        key={`${detail.id}:${detail.version}:${reloadSeq}`}
        mode="edit"
        initialDetail={detail}
        cancelHref={detailHref}
        conflictBanner={conflictBanner}
        onConflict={(code) => setConflictCode(code)}
      />
    </div>
  );
}
