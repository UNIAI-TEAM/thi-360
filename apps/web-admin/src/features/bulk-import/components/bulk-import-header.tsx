"use client";

import { useMutation } from "@tanstack/react-query";
import { Button, DetailHeader, notify } from "@thi360/ui";
import { Download, History } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { useListBackHref } from "@/lib/list-return";
import type { BulkImportApiDeps } from "../api";
import { resolveImportApiErrorMessage } from "../utils";

export interface BulkImportHeaderProps {
  deps: BulkImportApiDeps;
  title?: string | null;
  showHistoryLink?: boolean;
}

export function BulkImportHeader({ deps, title, showHistoryLink }: BulkImportHeaderProps) {
  const t = useTranslations("bulkImport");
  const tCommon = useTranslations("common");
  const backHref = useListBackHref("/users");
  useSetBreadcrumbLeaf(t("breadcrumb"));

  const downloadTemplateMutation = useMutation({
    mutationFn: () => deps.downloadImportTemplate(),
    onSuccess: ({ blob, filename }) => {
      deps.saveBlobToDisk(blob, filename);
    },
    onError: (error) => {
      notify.error(
        resolveImportApiErrorMessage(
          error,
          (code) => t(`errorCodes.${code}`),
          t("downloadTemplateError"),
        ),
      );
    },
  });

  return (
    <DetailHeader
      back={{ href: backHref, label: tCommon("backTo.users") }}
      linkComponent={Link}
      title={title || t("title")}
      description={t("description")}
      actions={
        <>
          {showHistoryLink && (
            <Button asChild variant="secondary">
              <Link href="/users/bulk-import/history">
                <History aria-hidden />
                <span>{t("history.openHistory")}</span>
              </Link>
            </Button>
          )}
          <Button
            variant="secondary"
            loading={downloadTemplateMutation.isPending}
            onClick={() => downloadTemplateMutation.mutate()}
          >
            <Download />
            <span>{t("downloadTemplate")}</span>
          </Button>
        </>
      }
    />
  );
}
