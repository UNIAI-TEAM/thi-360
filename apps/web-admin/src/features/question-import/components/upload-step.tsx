"use client";

import {
  Button,
  Card,
  CardList,
  CardListItem,
  FileDropzone,
  ListCard,
  StatusChip,
  useCardMode,
} from "@thi360/ui";
import { Upload } from "lucide-react";
import { useTranslations } from "next-intl";
import { type RefObject, useId, useState } from "react";
import { importApiErrorCode, type QuestionImportApiDeps } from "../api";
import { checkImportFile, isImportFileErrorCode, MAX_IMPORT_FILE_BYTES, MAX_IMPORT_ROWS } from "../files";
import { useUploadQuestionFile } from "../queries";
import type { ImportField, ImportUpload } from "../types";

/** Bề rộng thẻ (px) dưới đó bảng các cột của tệp mẫu thành danh sách thẻ, như màn cấp tài khoản hàng loạt. */
const TEMPLATE_COLUMNS_CARD_BREAKPOINT = 512;

/** Các cột của tệp mẫu (8 dạng câu), theo thứ tự cột của tệp; Bắt buộc theo `REQUIRED_IMPORT_FIELDS`. */
const TEMPLATE_ROWS = [
  { key: "sourceCode", required: false },
  { key: "type", required: true },
  { key: "content", required: true },
  { key: "points", required: false },
  { key: "options", required: false },
  { key: "matchRight", required: false },
  { key: "correctAnswer", required: true },
  { key: "scoring", required: false },
  { key: "inputHint", required: false },
  { key: "answerFormat", required: false },
  { key: "gradingGuide", required: false },
  { key: "rubric", required: false },
  { key: "solution", required: false },
  { key: "commonMistakes", required: false },
  { key: "subject", required: true },
  { key: "grade", required: true },
  { key: "difficulty", required: true },
  { key: "knowledge", required: false },
  { key: "tags", required: false },
  { key: "setCode", required: false },
  { key: "keepOptionOrder", required: false },
] as const satisfies ReadonlyArray<{ key: ImportField; required: boolean }>;

export interface UploadStepProps {
  deps: QuestionImportApiDeps;
  headingRef: RefObject<HTMLHeadingElement | null>;
  onUploaded: (upload: ImportUpload) => void;
}

/**
 * Bước 1: chọn tệp. Theo màn cấp tài khoản hàng loạt bước 1 (`CapBuoc1TaiTep`): vùng thả là nhãn của ô chọn tệp,
 * kiểm tra loại và cỡ tệp ngay khi chọn, bên phải là các cột của tệp mẫu.
 */
export function UploadStep({ deps, headingRef, onUploaded }: UploadStepProps) {
  const t = useTranslations("questionImport");
  const columnsHeadingId = useId();
  const [columnsFrameRef, columnsAsCards] = useCardMode(true, TEMPLATE_COLUMNS_CARD_BREAKPOINT);
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const uploadMutation = useUploadQuestionFile(deps);

  function acceptFile(file: File | undefined) {
    if (!file) return;
    const code = checkImportFile(file);
    if (code) {
      setSelectedFile(null);
      setErrorMessage(t(`fileErrors.${code}`));
      return;
    }
    setErrorMessage(null);
    setSelectedFile(file);
  }

  function handleRemoveFile() {
    setSelectedFile(null);
    setErrorMessage(null);
  }

  function handleSubmit() {
    if (!selectedFile || uploadMutation.isPending) return;
    setErrorMessage(null);
    uploadMutation.mutate(selectedFile, {
      onSuccess: onUploaded,
      onError: (error) => {
        const code = importApiErrorCode(error);
        setErrorMessage(isImportFileErrorCode(code) ? t(`fileErrors.${code}`) : t("upload.uploadErrorFallback"));
      },
    });
  }

  const templateRows = TEMPLATE_ROWS.map((row) => ({
    ...row,
    name: t(`upload.headers.${row.key}`),
    rules: t(`upload.rules.${row.key}`),
  }));

  return (
    <div className="grid items-start gap-4 @4xl:grid-cols-12">
      <Card padding="lg" className="flex flex-col gap-4 @4xl:col-span-5">
        <h2 ref={headingRef} tabIndex={-1} className="text-title font-semibold text-text outline-hidden">
          {t("upload.heading")}
        </h2>

        <FileDropzone
          accept=".xlsx,.csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv"
          disabled={uploadMutation.isPending}
          title={t("upload.dropzoneTitle")}
          hint={t("upload.dropzoneHint", {
            maxRows: MAX_IMPORT_ROWS,
            maxMb: MAX_IMPORT_FILE_BYTES / (1024 * 1024),
          })}
          chooseFileLabel={t("upload.chooseFile")}
          changeFileLabel={t("upload.changeFile")}
          selectedFile={selectedFile}
          selectedFileLabel={t("upload.selectedFileLabel")}
          fileSizeText={
            selectedFile
              ? t("upload.fileSizeKb", { size: Math.max(1, Math.round(selectedFile.size / 1024)) })
              : undefined
          }
          removeFileLabel={
            selectedFile ? t("upload.removeFile", { name: selectedFile.name }) : undefined
          }
          removeFileTooltip={t("upload.removeFileTooltip")}
          onFileSelect={acceptFile}
          onRemoveFile={handleRemoveFile}
        />

        <p className="text-caption text-text-muted">{t("upload.readNote")}</p>

        {errorMessage && (
          <div
            role="alert"
            className="rounded-md border border-danger/30 bg-danger-bg px-3.5 py-3 text-field-label text-danger"
          >
            {errorMessage}
          </div>
        )}

        <div className="flex justify-end">
          <Button type="button" disabled={!selectedFile} loading={uploadMutation.isPending} onClick={handleSubmit}>
            <Upload />
            <span>{t("upload.submit")}</span>
          </Button>
        </div>
      </Card>

      <Card padding="none" className="overflow-hidden @4xl:col-span-7">
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-5 py-4">
          <h2 id={columnsHeadingId} className="text-title font-semibold text-text">
            {t("upload.columnsHeading")}
          </h2>
          <span className="text-body text-text-muted">{t("upload.columnsHint", { count: templateRows.length })}</span>
        </div>
        <div ref={columnsFrameRef} className="min-w-0">
          {columnsAsCards ? (
            <CardList aria-labelledby={columnsHeadingId}>
              {templateRows.map((row) => (
                <CardListItem key={row.key}>
                  <ListCard
                    title={row.name}
                    status={
                      row.required ? (
                        <StatusChip tone="info">{t("upload.colRequired")}</StatusChip>
                      ) : (
                        <StatusChip tone="neutral">{t("upload.optional")}</StatusChip>
                      )
                    }
                    meta={[
                      { label: t("upload.colFileHeader"), value: row.key },
                      { label: t("upload.colRules"), value: row.rules },
                    ]}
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
                      {t("upload.colName")}
                    </th>
                    <th scope="col" className="px-2 py-3 font-semibold whitespace-nowrap">
                      {t("upload.colFileHeader")}
                    </th>
                    <th scope="col" className="px-2 py-3 font-semibold whitespace-nowrap">
                      {t("upload.colRequired")}
                    </th>
                    <th scope="col" className="px-4 py-3 font-semibold">
                      {t("upload.colRules")}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {templateRows.map((row) => (
                    <tr key={row.key} className="border-t border-border">
                      <th scope="row" className="px-4 py-2.5 text-left align-top font-semibold whitespace-nowrap text-text">
                        {row.name}
                      </th>
                      <td className="px-2 py-2.5 align-top text-text-secondary">{row.key}</td>
                      <td className="px-2 py-2.5 align-top text-text">
                        {row.required ? t("upload.yes") : t("upload.no")}
                      </td>
                      <td className="min-w-48 px-4 py-2.5 align-top text-text-secondary">{row.rules}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
        <div className="border-t border-border px-5 py-3 text-caption text-text-muted">{t("upload.footerNote")}</div>
      </Card>
    </div>
  );
}
