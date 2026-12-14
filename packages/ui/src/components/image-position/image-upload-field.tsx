"use client";

import { CircleAlert, ImageOff, LoaderCircle, Move, Upload } from "lucide-react";
import { type ChangeEvent, type ReactNode, type RefObject, useEffect, useId, useMemo, useRef, useState } from "react";
import { cn } from "../../lib/cn";
import { Button, buttonVariants } from "../button";
import { FileDropzone } from "../file-dropzone";
import { useUiLocale } from "../ui-strings";
import { COVER_ASPECT, type FrameShape, IMAGE_ACCEPT, MAX_UPLOAD_BYTES } from "./constants";
import { type ImageUploadErrorCode, inspectImageFile } from "./file-validation";
import { type ImageUploadFieldMessages, useImagePositionMessages } from "./messages";
import { type FocusPoint, focusToObjectPosition } from "./position-math";

export interface ImageUploadValidationError {
  code: ImageUploadErrorCode;
  fileName: string;
  fileSize: number;
  message: string;
}

export interface ImageUploadFieldProps {
  src?: string | null;
  focus?: FocusPoint | null;
  label?: string;
  hint?: string;
  hintNote?: string;
  imageAlt?: string;
  aspect?: number;
  shape?: FrameShape;
  emptyFallback?: ReactNode;
  maxBytes?: number;
  uploading?: boolean;
  readOnly?: boolean;
  disabled?: boolean;
  error?: string | null;
  onUpload: (file: File) => void | Promise<void>;
  onAdjust?: () => void;
  onRemove?: () => void;
  onValidationError?: (error: ImageUploadValidationError) => void;
  adjustButtonRef?: RefObject<HTMLButtonElement | null>;
  inputRef?: RefObject<HTMLInputElement | null>;
  inputDataField?: string;
  messages?: Partial<ImageUploadFieldMessages>;
  className?: string;
}

function formatErrorMessage(
  code: ImageUploadErrorCode,
  fileName: string,
  fileSize: number,
  maxBytes: number,
  locale: string,
  messages: ImageUploadFieldMessages,
): string {
  switch (code) {
    case "tooLarge": {
      const formatter = new Intl.NumberFormat(locale === "en" ? "en-US" : "vi-VN", {
        maximumFractionDigits: 1,
      });
      const sizeMb = formatter.format(fileSize / (1024 * 1024));
      const maxMb = formatter.format(maxBytes / (1024 * 1024));
      return messages.errors.tooLarge(fileName, sizeMb === maxMb ? "" : sizeMb);
    }
    case "animated":
      return messages.errors.animated(fileName);
    case "unsupportedType":
      return messages.errors.unsupportedType(fileName);
    case "empty":
      return messages.errors.empty(fileName);
  }
}

export function ImageUploadField({
  src,
  focus,
  label,
  hint,
  hintNote,
  imageAlt,
  aspect = COVER_ASPECT,
  shape = "rect",
  emptyFallback,
  maxBytes = MAX_UPLOAD_BYTES,
  uploading = false,
  readOnly = false,
  disabled = false,
  error: externalError,
  onUpload,
  onAdjust,
  onRemove,
  onValidationError,
  adjustButtonRef,
  inputRef,
  inputDataField,
  messages: messageOverrides,
  className,
}: ImageUploadFieldProps) {
  const locale = useUiLocale();
  const defaultMessages = useImagePositionMessages();
  const m = useMemo(
    () =>
      messageOverrides
        ? {
            ...defaultMessages,
            ...messageOverrides,
            errors: { ...defaultMessages.errors, ...messageOverrides.errors },
          }
        : defaultMessages,
    [defaultMessages, messageOverrides],
  );

  const inputId = useId();
  const labelId = useId();
  const hintId = useId();
  const errorId = useId();

  const [validationError, setValidationError] = useState<string | null>(null);
  const selectionSeqRef = useRef(0);
  const isBusy = disabled || uploading;
  const hasImage = Boolean(src);
  const baseHint = hint ?? (readOnly ? m.coverHintReadOnly : m.coverHint);
  const fullHint = hintNote ? `${baseHint} ${hintNote}` : baseHint;
  const activeError = validationError ?? externalError ?? null;
  const showKeepCurrent = Boolean(hasImage && validationError);

  useEffect(() => {
    if (disabled || readOnly) {
      selectionSeqRef.current += 1;
    }
  }, [disabled, readOnly]);

  useEffect(() => {
    return () => {
      selectionSeqRef.current += 1;
    };
  }, []);

  async function processFile(file: File | undefined) {
    if (!file || isBusy || readOnly) return;
    const seq = selectionSeqRef.current + 1;
    selectionSeqRef.current = seq;
    setValidationError(null);
    const inspection = await inspectImageFile(file, maxBytes);
    if (selectionSeqRef.current !== seq) return;
    if (!inspection.ok) {
      const message = formatErrorMessage(
        inspection.code,
        inspection.fileName,
        inspection.fileSize,
        maxBytes,
        locale,
        m,
      );
      setValidationError(message);
      onValidationError?.({
        code: inspection.code,
        fileName: inspection.fileName,
        fileSize: inspection.fileSize,
        message,
      });
      return;
    }
    await onUpload(file);
  }

  function handleInputChange(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = "";
    void processFile(file);
  }

  const showDropzone = !hasImage && !readOnly;

  return (
    <div className={cn("flex flex-col gap-1.5", className)}>
      {label && (
        <span id={labelId} className="text-field-label font-medium text-text-secondary">
          {label}
        </span>
      )}

      {showDropzone ? (
        <FileDropzone
          id={inputId}
          inputRef={inputRef}
          compact
          accept={IMAGE_ACCEPT}
          disabled={isBusy}
          title={m.dropzoneTitle}
          hint={fullHint}
          chooseFileLabel={uploading ? m.uploading : m.chooseImage}
          onFileSelect={(file) => void processFile(file)}
          aria-invalid={activeError ? true : undefined}
          aria-describedby={activeError ? errorId : undefined}
        />
      ) : (
        <>
          <div className="flex flex-wrap items-center gap-4">
            {hasImage && src ? (
              <div
                style={{ aspectRatio: String(aspect) }}
                className={cn(
                  "relative w-48 overflow-hidden border border-border bg-primary-50",
                  shape === "circle" ? "size-28 rounded-full" : "rounded-lg",
                )}
              >
                <img
                  src={src}
                  alt={imageAlt ?? m.currentImage}
                  style={{ objectPosition: focusToObjectPosition(focus) }}
                  className="block size-full object-cover"
                />
              </div>
            ) : (
              emptyFallback ?? (
                <div
                  style={{ aspectRatio: String(aspect) }}
                  className={cn(
                    "flex w-48 items-center justify-center border border-border bg-subtle text-text-muted",
                    shape === "circle" ? "size-28 rounded-full" : "rounded-lg",
                  )}
                >
                  <ImageOff aria-hidden className="size-6" />
                </div>
              )
            )}

            <div className="flex min-w-0 flex-1 basis-64 flex-col gap-2">
              <p className="flex items-center gap-2 font-semibold text-text">
                {uploading ? (
                  <>
                    <LoaderCircle
                      aria-hidden
                      className="size-4 animate-spin motion-reduce:animate-[spin_6s_linear_infinite]"
                    />
                    {m.uploading}
                  </>
                ) : hasImage ? (
                  m.currentImage
                ) : (
                  <>
                    <ImageOff aria-hidden className="size-4 text-text-muted" />
                    {m.emptyImage}
                  </>
                )}
              </p>

              {!readOnly && (
                <div className="flex flex-wrap gap-2">
                  <div className="relative">
                    <input
                      ref={inputRef}
                      id={inputId}
                      data-listing-field={inputDataField}
                      type="file"
                      accept={IMAGE_ACCEPT}
                      aria-labelledby={label ? `${labelId} ${inputId}-text` : `${inputId}-text`}
                      aria-describedby={[hintId, activeError ? errorId : undefined]
                        .filter(Boolean)
                        .join(" ")}
                      aria-invalid={activeError ? true : undefined}
                      disabled={isBusy}
                      onChange={handleInputChange}
                      className="peer sr-only"
                    />
                    <label
                      htmlFor={inputId}
                      className={cn(
                        buttonVariants({ variant: "outline" }),
                        "cursor-pointer pointer-coarse:min-h-11 peer-disabled:pointer-events-none peer-disabled:opacity-50",
                        "peer-focus-visible:outline-3 peer-focus-visible:outline-offset-2 peer-focus-visible:outline-primary-text",
                      )}
                    >
                      <Upload aria-hidden />
                      <span id={`${inputId}-text`}>{hasImage ? m.changeImage : m.chooseImage}</span>
                    </label>
                  </div>

                  {hasImage && onAdjust && (
                    <Button
                      ref={adjustButtonRef}
                      type="button"
                      variant="secondary"
                      disabled={isBusy}
                      onClick={onAdjust}
                      className="pointer-coarse:min-h-11 pointer-coarse:min-w-11"
                    >
                      <Move aria-hidden />
                      {m.adjust}
                    </Button>
                  )}

                  {hasImage && onRemove && (
                    <Button
                      type="button"
                      variant="secondary"
                      disabled={isBusy}
                      onClick={() => {
                        selectionSeqRef.current += 1;
                        setValidationError(null);
                        onRemove();
                      }}
                      className="pointer-coarse:min-h-11 pointer-coarse:min-w-11"
                    >
                      {m.removeImage}
                    </Button>
                  )}
                </div>
              )}
            </div>
          </div>

          <p id={hintId} className="text-caption text-text-muted">
            {fullHint}
          </p>
        </>
      )}

      {activeError && (
        <p id={errorId} role="alert" className="flex items-start gap-1.5 text-caption text-danger">
          <CircleAlert aria-hidden className="mt-0.5 size-3.5 shrink-0" />
          <span>
            {activeError}
            {showKeepCurrent ? ` ${m.keepCurrent}` : ""}
          </span>
        </p>
      )}
    </div>
  );
}
