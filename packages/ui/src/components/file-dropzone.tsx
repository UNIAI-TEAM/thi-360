"use client";

import { FileSpreadsheet, Upload, X } from "lucide-react";
import { type ChangeEvent, type DragEvent, type RefObject, useId, useRef, useState } from "react";
import { cn } from "../lib/cn";
import { buttonVariants } from "./button";
import { IconButton } from "./icon-button";

export interface FileDropzoneProps {
  id?: string;
  accept?: string;
  disabled?: boolean;
  compact?: boolean;
  title: string;
  hint?: string;
  chooseFileLabel: string;
  changeFileLabel?: string;
  selectedFile?: File | null;
  selectedFileLabel?: string;
  fileSizeText?: string;
  removeFileLabel?: string;
  removeFileTooltip?: string;
  onFileSelect: (file: File | undefined) => void;
  onRemoveFile?: () => void;
  inputRef?: RefObject<HTMLInputElement | null>;
  className?: string;
  "aria-describedby"?: string;
  "aria-invalid"?: boolean | "true" | "false";
  "aria-required"?: boolean | "true" | "false";
}

export function FileDropzone({
  id,
  accept,
  disabled = false,
  compact = false,
  title,
  hint,
  chooseFileLabel,
  changeFileLabel,
  selectedFile,
  selectedFileLabel,
  fileSizeText,
  removeFileLabel,
  removeFileTooltip,
  onFileSelect,
  onRemoveFile,
  inputRef,
  className,
  "aria-describedby": externalDescribedBy,
  "aria-invalid": ariaInvalid,
  "aria-required": ariaRequired,
}: FileDropzoneProps) {
  const internalRef = useRef<HTMLInputElement>(null);
  const resolvedRef = inputRef ?? internalRef;
  const generatedInputId = useId();
  const chooseFileLabelId = useId();
  const hintId = useId();
  const [isDragging, setIsDragging] = useState(false);

  const inputId = id ?? generatedInputId;
  const describedBy = [externalDescribedBy, hint ? hintId : undefined].filter(Boolean).join(" ") || undefined;
  const isInvalid = ariaInvalid === true || ariaInvalid === "true";

  function handleChange(event: ChangeEvent<HTMLInputElement>) {
    onFileSelect(event.target.files?.[0]);
    event.target.value = "";
  }

  function handleDrop(event: DragEvent<HTMLLabelElement>) {
    event.preventDefault();
    setIsDragging(false);
    if (disabled) return;
    onFileSelect(event.dataTransfer.files?.[0]);
  }

  function handleRemove() {
    onRemoveFile?.();
    resolvedRef.current?.focus();
  }

  return (
    <div className={cn("flex flex-col gap-3", className)}>
      <div className="relative">
        <input
          ref={resolvedRef}
          id={inputId}
          type="file"
          accept={accept}
          disabled={disabled}
          aria-labelledby={id ? undefined : chooseFileLabelId}
          aria-describedby={describedBy}
          aria-invalid={isInvalid ? true : undefined}
          aria-required={ariaRequired}
          onChange={handleChange}
          className="peer sr-only"
        />
        <label
          htmlFor={inputId}
          onDragOver={(event) => {
            event.preventDefault();
            if (!disabled) setIsDragging(true);
          }}
          onDragLeave={() => setIsDragging(false)}
          onDrop={handleDrop}
          className={cn(
            "flex flex-col items-center gap-2.5 rounded-xl border-2 border-dashed text-center transition-colors duration-150 motion-reduce:transition-none",
            compact ? "px-4 py-6" : "px-5 py-9",
            "peer-focus-visible:outline-3 peer-focus-visible:outline-offset-2 peer-focus-visible:outline-primary-text",
            disabled
              ? "cursor-not-allowed border-border bg-subtle/60 opacity-60"
              : isInvalid
                ? "cursor-pointer border-danger bg-surface hover:bg-danger-bg/40"
                : isDragging
                  ? "cursor-pointer border-primary-text bg-primary-50"
                  : "cursor-pointer border-primary-text/40 bg-surface hover:bg-primary-50",
          )}
        >
          <span
            aria-hidden
            className={cn(
              "flex items-center justify-center rounded-xl bg-primary-50 text-primary-text",
              compact ? "size-11" : "size-13",
            )}
          >
            <Upload className={compact ? "size-5" : "size-6"} />
          </span>
          <span className="text-body font-semibold text-text">{title}</span>
          {hint && (
            <span id={hintId} className="text-body text-text-muted">
              {hint}
            </span>
          )}
          <span
            id={chooseFileLabelId}
            className={cn(
              buttonVariants({ variant: selectedFile ? "secondary" : "primary" }),
              "gap-2",
            )}
          >
            <Upload aria-hidden className="size-4" />
            <span>{selectedFile && changeFileLabel ? changeFileLabel : chooseFileLabel}</span>
          </span>
        </label>
      </div>

      {selectedFile && (
        <div className="flex items-center justify-between gap-3 rounded-md border border-border bg-subtle px-3.5 py-2.5">
          <div className="flex min-w-0 items-center gap-2.5">
            <FileSpreadsheet aria-hidden className="size-5 shrink-0 text-primary-text" />
            <div className="min-w-0">
              {selectedFileLabel && (
                <div className="text-caption text-text-muted">{selectedFileLabel}</div>
              )}
              <div className="text-body font-semibold wrap-anywhere text-text">
                {selectedFile.name}
              </div>
            </div>
          </div>
          <div className="flex shrink-0 items-center gap-1">
            {fileSizeText && (
              <span className="text-caption text-text-muted tabular-nums">{fileSizeText}</span>
            )}
            {onRemoveFile && (
              <IconButton
                icon={<X />}
                aria-label={removeFileLabel ?? selectedFile.name}
                tooltip={removeFileTooltip}
                disabled={disabled}
                onClick={handleRemove}
              />
            )}
          </div>
        </div>
      )}
    </div>
  );
}
