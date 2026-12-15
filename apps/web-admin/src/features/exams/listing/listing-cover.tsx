"use client";

import {
  COVER_ASPECT,
  type FocusPoint,
  getCoverFrameSpec,
  getCoverPreviewSpecs,
  ImagePositionEditor,
  ImageUploadField,
  MAX_UPLOAD_BYTES,
  MAX_UPLOAD_MB,
  useImagePositionMessages,
  cn,
} from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useEffect, useMemo, useRef, useState } from "react";
import { coverErrorKeyOf, type CoverErrorKey } from "./cover";
import { useUploadExamCover } from "./queries";

export interface UploadedCoverAsset {
  assetId: string;
  url: string;
}

export interface CoverValue extends UploadedCoverAsset {
  focus: FocusPoint | null;
}

interface CoverFailure {
  key: CoverErrorKey;
  fileName: string;
}

export interface CoverField {
  cover: CoverValue | null;
  failure: CoverFailure | null;
  uploading: boolean;
  pick: (file: File) => void;
  setFocus: (focus: FocusPoint | null) => void;
  clearFailure: () => void;
  remove: () => void;
  reset: () => void;
}

export interface CoverUploadMutation {
  isPending: boolean;
  mutate: (
    file: File,
    callbacks: { onSuccess: (uploaded: UploadedCoverAsset) => void; onError: (error: unknown) => void },
  ) => void;
}

export function useCoverFieldState(
  initial: CoverValue | null,
  upload: CoverUploadMutation,
  onChange?: (next: CoverValue | null) => void,
): CoverField {
  const [cover, setCover] = useState<CoverValue | null>(initial);
  const [failure, setFailure] = useState<CoverFailure | null>(null);
  const uploadSeqRef = useRef(0);

  return {
    cover,
    failure,
    uploading: upload.isPending,
    pick(file: File) {
      const seq = uploadSeqRef.current + 1;
      uploadSeqRef.current = seq;
      setFailure(null);
      upload.mutate(file, {
        onSuccess: (uploaded) => {
          if (uploadSeqRef.current !== seq) return;
          const next: CoverValue = { assetId: uploaded.assetId, url: uploaded.url, focus: null };
          setCover(next);
          onChange?.(next);
        },
        onError: (error) => {
          if (uploadSeqRef.current !== seq) return;
          setFailure({ key: coverErrorKeyOf(error), fileName: file.name });
        },
      });
    },
    setFocus(focus: FocusPoint | null) {
      if (!cover) return;
      setFailure(null);
      const next: CoverValue = { ...cover, focus };
      setCover(next);
      onChange?.(next);
    },
    clearFailure() {
      setFailure(null);
    },
    remove() {
      uploadSeqRef.current += 1;
      setFailure(null);
      setCover(null);
      onChange?.(null);
    },
    reset() {
      uploadSeqRef.current += 1;
      setFailure(null);
      setCover(initial);
      onChange?.(initial);
    },
  };
}

export function useCoverField(examId: string, initial: CoverValue | null): CoverField {
  const upload = useUploadExamCover(examId);
  return useCoverFieldState(initial, upload);
}

export function CoverFallback({
  label,
  aspect,
  className,
}: {
  label: string;
  aspect?: number;
  className?: string;
}) {
  return (
    <div
      aria-hidden
      style={aspect === undefined ? undefined : { aspectRatio: String(aspect) }}
      className={cn(
        "flex flex-col justify-end overflow-hidden bg-primary-fill p-3 text-on-primary",
        aspect === undefined && "aspect-video",
        className,
      )}
    >
      <span className="text-title font-bold wrap-anywhere">{label}</span>
    </div>
  );
}

export interface ListingCoverProps {
  value: CoverField;
  fallbackLabel: string;
  readOnly: boolean;
  alt?: string;
  hintNote?: string;
}

export function ListingCover({ value, fallbackLabel, readOnly, alt, hintNote }: ListingCoverProps) {
  const t = useTranslations("exams.listing.cover");
  const uiMessages = useImagePositionMessages();
  const [editorOpen, setEditorOpen] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const adjustButtonRef = useRef<HTMLButtonElement | null>(null);
  const { cover, failure, uploading } = value;
  const hasCover = Boolean(cover);

  useEffect(() => {
    fileInputRef.current?.setAttribute("data-listing-field", "cover");
  }, [hasCover, readOnly]);

  const frame = useMemo(() => getCoverFrameSpec(uiMessages), [uiMessages]);
  const previews = useMemo(() => getCoverPreviewSpecs(uiMessages), [uiMessages]);

  const serverError = failure
    ? `${t(`errors.${failure.key}`, { name: failure.fileName, max: MAX_UPLOAD_MB })}${cover ? ` ${t("keep")}` : ""}`
    : null;

  return (
    <>
      <ImageUploadField
        src={cover?.url ?? null}
        focus={cover?.focus ?? null}
        label={t("label")}
        hintNote={hintNote ?? t("publishNote")}
        imageAlt={alt ?? t("alt")}
        aspect={COVER_ASPECT}
        maxBytes={MAX_UPLOAD_BYTES}
        emptyFallback={<CoverFallback label={fallbackLabel} className="w-48 rounded-lg" />}
        uploading={uploading}
        readOnly={readOnly}
        error={serverError}
        onUpload={(file) => {
          setEditorOpen(false);
          value.pick(file);
        }}
        onAdjust={!readOnly && cover ? () => setEditorOpen(true) : undefined}
        onRemove={
          !readOnly && cover
            ? () => {
                setEditorOpen(false);
                value.remove();
              }
            : undefined
        }
        onValidationError={() => value.clearFailure()}
        inputRef={fileInputRef}
        adjustButtonRef={adjustButtonRef}
        inputDataField="cover"
      />
      {cover && !readOnly && (
        <ImagePositionEditor
          open={editorOpen}
          src={cover.url}
          frame={frame}
          previews={previews}
          value={cover.focus}
          imageAlt={alt ?? t("alt")}
          onSave={(nextFocus) => {
            value.setFocus(nextFocus);
            setEditorOpen(false);
          }}
          onCancel={() => setEditorOpen(false)}
        />
      )}
    </>
  );
}
