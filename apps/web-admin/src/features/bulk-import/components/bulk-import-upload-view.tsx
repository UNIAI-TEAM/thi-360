"use client";

import { useMutation } from "@tanstack/react-query";
import {
  Button,
  Card,
  CardList,
  CardListItem,
  Checkbox,
  EmptyState,
  FileDropzone,
  Label,
  ListCard,
  Skeleton,
  StatusChip,
  useCardMode,
} from "@thi360/ui";
import { TriangleAlert, Upload } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useId, useMemo, useState } from "react";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { type BulkImportApiDeps, defaultBulkImportApiDeps } from "../api";
import { resolveImportApiErrorMessage, validateSelectedExcelFile } from "../utils";
import { BulkImportHeader } from "./bulk-import-header";
import { BulkImportNavTabs } from "./bulk-import-nav-tabs";
import { BulkImportStepper } from "./bulk-import-stepper";

/**
 * Bề rộng thẻ (px) dưới đó bảng các cột của tệp mẫu thành danh sách thẻ: 32rem, chỗ ba cột Cột, Bắt buộc, Quy tắc
 * còn đọc được mà không ép quy tắc xuống mỗi chữ một dòng. Trên máy tính thẻ này hẹp nhất khoảng 513px (cửa sổ
 * khoảng 1210px, hai thẻ vừa đứng cạnh nhau ở `@4xl`), nên từ 1024px trở lên vẫn là bảng.
 */
const TEMPLATE_COLUMNS_CARD_BREAKPOINT = 512;

export interface BulkImportUploadViewProps {
  deps?: Partial<BulkImportApiDeps>;
}

export function BulkImportUploadView({ deps }: BulkImportUploadViewProps) {
  const t = useTranslations("bulkImport");
  const common = useTranslations("common");
  const sessionState = useSession();
  const { can } = usePermissions();
  // Giữ identity `deps` ổn định giữa các render (xem ghi chú tương tự ở batch view).
  const apiDeps = useMemo<BulkImportApiDeps>(
    () => ({ ...defaultBulkImportApiDeps, ...deps }),
    [deps],
  );

  if (sessionState.status === "loading") {
    return <BulkImportUploadSkeleton />;
  }

  if (sessionState.status === "error") {
    return (
      <SessionErrorView
        title={t("sessionError.title")}
        description={t("sessionError.description")}
        retryLabel={common("retry")}
        onRetry={sessionState.retry}
      />
    );
  }

  if (!can("USER.MODIFY")) {
    return <ForbiddenView />;
  }

  return <BulkImportUploadContent deps={apiDeps} />;
}

function SessionErrorView({
  title,
  description,
  retryLabel,
  onRetry,
}: {
  title: string;
  description: string;
  retryLabel: string;
  onRetry: () => void;
}) {
  return (
    <Card>
      <EmptyState
        icon={<TriangleAlert />}
        title={title}
        description={description}
        action={<Button onClick={onRetry}>{retryLabel}</Button>}
      />
    </Card>
  );
}

function BulkImportUploadSkeleton() {
  const common = useTranslations("common");
  return (
    <div role="status" aria-label={common("loading")} className="@container flex flex-col gap-4">
      <Skeleton className="h-12 w-72 max-w-full" />
      <Skeleton className="h-16 w-full" />
      <div className="grid gap-4 @4xl:grid-cols-12">
        <Skeleton className="h-80 w-full @4xl:col-span-5" />
        <Skeleton className="h-80 w-full @4xl:col-span-7" />
      </div>
    </div>
  );
}

function BulkImportUploadContent({ deps }: { deps: BulkImportApiDeps }) {
  const t = useTranslations("bulkImport");
  const router = useRouter();
  const mustChangeId = useId();
  const columnsHeadingId = useId();
  const [columnsFrameRef, columnsAsCards] = useCardMode(true, TEMPLATE_COLUMNS_CARD_BREAKPOINT);

  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [mustChangePassword, setMustChangePassword] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const uploadMutation = useMutation({
    mutationFn: ({ file, forceChange }: { file: File; forceChange: boolean }) =>
      deps.uploadImportBatch(file, forceChange),
    onSuccess: (batch) => {
      router.push(`/users/bulk-import/${batch.id}`);
    },
    onError: (error) => {
      setErrorMessage(
        resolveImportApiErrorMessage(
          error,
          (code) => t(`errorCodes.${code}`),
          t("upload.uploadErrorFallback"),
        ),
      );
    },
  });

  function acceptFile(file: File | undefined) {
    if (!file) return;
    const validationCode = validateSelectedExcelFile(file);
    if (validationCode) {
      setSelectedFile(null);
      setErrorMessage(t(`errorCodes.${validationCode}`));
      return;
    }
    setErrorMessage(null);
    setSelectedFile(file);
  }

  function handleRemoveFile() {
    setSelectedFile(null);
    setErrorMessage(null);
  }

  function handleUploadSubmit() {
    if (!selectedFile || uploadMutation.isPending) return;
    setErrorMessage(null);
    uploadMutation.mutate({ file: selectedFile, forceChange: mustChangePassword });
  }

  const templateColumns = [
    {
      name: t("columns.USERNAME"),
      required: true,
      rules: t("upload.ruleUsername"),
    },
    {
      name: t("columns.PASSWORD"),
      required: false,
      rules: t("upload.rulePassword"),
    },
    {
      name: t("columns.FULL_NAME"),
      required: true,
      rules: t("upload.ruleFullName"),
    },
    {
      name: t("columns.EMAIL"),
      required: false,
      rules: t("upload.ruleEmail"),
    },
    {
      name: t("columns.PHONE"),
      required: false,
      rules: t("upload.rulePhone"),
    },
    {
      name: t("columns.CLASS_CODE"),
      required: false,
      rules: t("upload.ruleClassCode"),
    },
  ];

  return (
    <div className="@container flex flex-col gap-4">
      <BulkImportHeader deps={deps} />
      <BulkImportNavTabs active="upload" />
      <BulkImportStepper currentStep={1} />

      {/*
        Hai thẻ cạnh nhau khi vùng nội dung đủ rộng cho bảng các cột (từ `@4xl`, theo bề rộng vùng chứa chứ không
        theo màn hình), dưới đó xếp chồng.
      */}
      <div className="grid items-start gap-4 @4xl:grid-cols-12">
        <Card padding="lg" className="flex flex-col gap-4 @4xl:col-span-5">
          <h2 className="text-title font-semibold text-text">{t("upload.sectionTitle")}</h2>

          <FileDropzone
            accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            disabled={uploadMutation.isPending}
            title={t("upload.dropzoneTitle")}
            hint={t("upload.dropzoneHint")}
            chooseFileLabel={t("upload.chooseFile")}
            changeFileLabel={t("upload.changeFile")}
            selectedFile={selectedFile}
            selectedFileLabel={t("upload.selectedFileLabel")}
            fileSizeText={
              selectedFile
                ? t("upload.fileSizeKb", {
                    size: Math.max(1, Math.round(selectedFile.size / 1024)),
                  })
                : undefined
            }
            removeFileLabel={
              selectedFile ? t("upload.removeFile", { name: selectedFile.name }) : undefined
            }
            removeFileTooltip={t("upload.removeFileTooltip")}
            onFileSelect={acceptFile}
            onRemoveFile={handleRemoveFile}
          />

          <div className="flex min-h-10 items-center gap-2">
            <Checkbox
              id={mustChangeId}
              checked={mustChangePassword}
              onCheckedChange={(checked) => setMustChangePassword(checked === true)}
            />
            <Label htmlFor={mustChangeId} className="cursor-pointer font-normal text-text">
              {t("upload.mustChangePassword")}
            </Label>
          </div>

          {errorMessage && (
            <div
              role="alert"
              className="rounded-md border border-danger/30 bg-danger-bg px-3.5 py-3 text-field-label text-danger"
            >
              {errorMessage}
            </div>
          )}

          <div className="flex justify-end">
            <Button
              type="button"
              disabled={!selectedFile}
              loading={uploadMutation.isPending}
              onClick={handleUploadSubmit}
            >
              <Upload />
              <span>{t("upload.submit")}</span>
            </Button>
          </div>
        </Card>

        <Card padding="none" className="overflow-hidden @4xl:col-span-7">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-5 py-4">
            <h2 id={columnsHeadingId} className="text-title font-semibold text-text">
              {t("upload.columnsHeader")}
            </h2>
            <span className="text-body text-text-muted">{t("upload.columnsHint")}</span>
          </div>

          {/*
            Thẻ hẹp (dưới 32rem): danh sách thẻ thay cho bảng (DESIGN.md mục 5.9), mỗi cột của tệp một thẻ gồm tên cột,
            chip Bắt buộc/Không bắt buộc và quy tắc.
          */}
          <div ref={columnsFrameRef} className="min-w-0">
            {columnsAsCards ? (
              <CardList aria-labelledby={columnsHeadingId}>
                {templateColumns.map((col) => (
                  <CardListItem key={col.name}>
                    <ListCard
                      title={col.name}
                      status={
                        col.required ? (
                          <StatusChip tone="info">{t("upload.columnsTable.colRequired")}</StatusChip>
                        ) : (
                          <StatusChip tone="neutral">{t("upload.columnsTable.optional")}</StatusChip>
                        )
                      }
                      meta={[{ label: t("upload.columnsTable.colRules"), value: col.rules }]}
                    />
                  </CardListItem>
                ))}
              </CardList>
            ) : (
              <div className="overflow-x-auto">
                <table aria-labelledby={columnsHeadingId} className="w-full border-collapse text-body">
                  <thead>
                    <tr className="bg-table-head text-left text-field-label text-text-muted">
                      <th scope="col" className="px-4 py-3 font-semibold">
                        {t("upload.columnsTable.colName")}
                      </th>
                      <th scope="col" className="px-2 py-3 font-semibold whitespace-nowrap">
                        {t("upload.columnsTable.colRequired")}
                      </th>
                      <th scope="col" className="px-4 py-3 font-semibold">
                        {t("upload.columnsTable.colRules")}
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {templateColumns.map((col) => (
                      <tr key={col.name} className="border-t border-border">
                        <td className="px-4 py-2.5 align-top font-semibold whitespace-nowrap text-text">
                          {col.name}
                        </td>
                        <td className="px-2 py-2.5 align-top text-text">
                          {col.required
                            ? t("upload.columnsTable.yes")
                            : t("upload.columnsTable.no")}
                        </td>
                        <td className="min-w-48 px-4 py-2.5 align-top text-text-secondary">{col.rules}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>

          <div className="border-t border-border px-5 py-3 text-caption text-text-muted">
            {t("upload.footerNote")}
          </div>
        </Card>
      </div>
    </div>
  );
}
