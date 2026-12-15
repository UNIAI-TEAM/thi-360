"use client";

import { AlertCircle, Info, Move, RefreshCw, Upload } from "lucide-react";
import { type ChangeEvent, type ReactNode, useEffect, useId, useMemo, useRef, useState } from "react";
import { cn } from "../lib/cn";
import { Button } from "./button";
import { ConfirmDialog } from "./confirm-dialog";
import {
  IMAGE_ACCEPT,
  MAX_UPLOAD_BYTES,
} from "./image-position/constants";
import { ImagePositionEditor } from "./image-position/image-position-editor";
import {
  getAvatarFrameSpec,
  getAvatarPreviewSpecs,
  useImagePositionMessages,
} from "./image-position/messages";
import {
  type FocusPoint,
  normalizeFocus,
  roundFocus,
  roundFocusValue,
} from "./image-position/position-math";
import { useUiLocale } from "./ui-strings";

export const PROFILE_AVATAR_MAX_BYTES = MAX_UPLOAD_BYTES;
export const PROFILE_AVATAR_ACCEPT = IMAGE_ACCEPT;

export type ProfileAvatarErrorCode = "TOO_LARGE" | "INVALID_IMAGE" | "DIMENSIONS_EXCEEDED" | "generic";

export interface ProfileAvatarSource {
  url: string;
  focus: FocusPoint | null;
  assetId: string;
}

export interface ProfileAvatarSnapshot {
  avatarUrl?: string | null;
  avatarAssetId?: string | null;
  avatarSourceUrl?: string | null;
  avatarFocus?: FocusPoint | null;
}

export function classifyProfileAvatarError(error: unknown): ProfileAvatarErrorCode {
  if (typeof error !== "object" || error === null || !("status" in error)) return "generic";
  const candidate = error as { status?: unknown; code?: unknown };
  if (candidate.status === 413 || candidate.code === "AVATAR_TOO_LARGE") return "TOO_LARGE";
  if (candidate.code === "AVATAR_DIMENSIONS_EXCEEDED") return "DIMENSIONS_EXCEEDED";
  if (candidate.code === "AVATAR_INVALID_IMAGE") return "INVALID_IMAGE";
  return "generic";
}

type ErrorOutcome =
  | { kind: "clientRejection"; status: number; code?: string }
  | { kind: "unknown" };

function classifyErrorOutcome(error: unknown): ErrorOutcome {
  if (typeof error === "object" && error !== null && "status" in error) {
    const candidate = error as { status?: unknown; code?: unknown };
    if (
      typeof candidate.status === "number" &&
      candidate.status >= 400 &&
      candidate.status < 500 &&
      candidate.status !== 408 &&
      candidate.status !== 499
    ) {
      return {
        kind: "clientRejection",
        status: candidate.status,
        code: typeof candidate.code === "string" ? candidate.code : undefined,
      };
    }
  }
  return { kind: "unknown" };
}

type FocusReconcileResult = "saved" | "unchanged" | "changedElsewhere";

function sameFocus(a: FocusPoint, b: FocusPoint): boolean {
  return roundFocusValue(a.x) === roundFocusValue(b.x) && roundFocusValue(a.y) === roundFocusValue(b.y);
}

function reconcileFocusSnapshot(
  sentSourceUrl: string,
  previousFocus: FocusPoint,
  sentFocus: FocusPoint,
  latest: ProfileAvatarSnapshot,
): FocusReconcileResult {
  const latestSourceUrl = latest.avatarSourceUrl ?? null;
  if (latestSourceUrl !== sentSourceUrl) {
    return "changedElsewhere";
  }
  const latestFocus = roundFocus(normalizeFocus(latest.avatarFocus ?? null));
  if (sameFocus(latestFocus, sentFocus)) {
    return "saved";
  }
  if (sameFocus(latestFocus, previousFocus)) {
    return "unchanged";
  }
  return "changedElsewhere";
}

type MissingSourceOutcome = "cleared" | "changedElsewhere" | "sourceMissing";

function classifyMissingSourceReload(
  expectedSourceUrl: string,
  latest: ProfileAvatarSnapshot,
): MissingSourceOutcome {
  if (!latest.avatarSourceUrl) return "cleared";
  if (latest.avatarSourceUrl !== expectedSourceUrl) return "changedElsewhere";
  return "sourceMissing";
}

function formatOverLimitMb(bytes: number, formatter: Intl.NumberFormat): string {
  const roundedUp = Math.ceil((bytes / (1024 * 1024)) * 10) / 10;
  return formatter.format(roundedUp);
}

function defaultLoadSourceImage(url: string): Promise<Response> {
  return fetch(url, { credentials: "same-origin", cache: "no-store" });
}

type AvatarCertainty = "known" | "uncertain" | "reloading";

type CardAlert =
  | { kind: "none" }
  | { kind: "uploadError"; code: ProfileAvatarErrorCode; file?: { name: string; size: number } }
  | { kind: "changedElsewhere" }
  | { kind: "loadSourceFailed" }
  | { kind: "uploadReconciled" };

type EditorSaveState =
  | { status: "idle" }
  | { status: "saving" }
  | { status: "rejected" }
  | { status: "reconciling" }
  | { status: "changedElsewhere" };

type EditorSession =
  | { kind: "closed" }
  | {
      kind: "open";
      source: ProfileAvatarSource;
      imageSrc: string;
      saveState: EditorSaveState;
    };

export interface ProfileAvatarCardLabels {
  title: string;
  current: string;
  currentEmpty: string;
  upload: string;
  adjust?: string;
  remove: string;
  hint: string;
  oldPhotoNote?: string;
  saveFocusFailed?: string;
  changedElsewhere?: string;
  changedElsewhereInEditor?: string;
  loadSourceFailed?: string;
  uploadReconciled?: string;
  uncertainTitle?: string;
  reloadPage?: string;
  unknownCurrent?: string;
  confirmRemoveTitle: string;
  confirmRemoveDescription: string;
  confirmRemoveAction: string;
  cancel: string;
  errors: {
    TOO_LARGE: string;
    tooLargeFile: (name: string, sizeMb: string) => string;
    INVALID_IMAGE: string;
    DIMENSIONS_EXCEEDED: string;
    generic: string;
  };
}

export interface ProfileAvatarCardProps {
  fullName: string;
  username: string;
  avatarUrl?: string | null;
  source?: ProfileAvatarSource | null;
  initials: string;
  header?: ReactNode;
  meta?: ReactNode;
  onUpload: (file: File) => Promise<void>;
  onSaveFocus?: (point: FocusPoint, assetId: string) => Promise<ProfileAvatarSnapshot>;
  reloadProfile?: () => Promise<ProfileAvatarSnapshot>;
  loadSourceImage?: (url: string) => Promise<Response>;
  onRemove: () => Promise<void>;
  titleId?: string;
  tone?: "surface" | "primary";
  labels: ProfileAvatarCardLabels;
  className?: string;
}

export function ProfileAvatarCard({
  fullName,
  username,
  avatarUrl,
  source = null,
  initials,
  header,
  meta,
  onUpload,
  onSaveFocus,
  reloadProfile,
  loadSourceImage,
  onRemove,
  titleId,
  tone = "surface",
  labels,
  className,
}: ProfileAvatarCardProps) {
  const onPrimary = tone === "primary";
  const generatedId = useId();
  const headingId = titleId ?? `${generatedId}-title`;
  const imagePositionMessages = useImagePositionMessages();
  const avatarFrame = useMemo(() => getAvatarFrameSpec(imagePositionMessages), [imagePositionMessages]);
  const avatarPreviews = useMemo(() => getAvatarPreviewSpecs(imagePositionMessages), [imagePositionMessages]);

  const [avatarCertainty, setAvatarCertainty] = useState<AvatarCertainty>("known");
  const [cardAlert, setCardAlert] = useState<CardAlert>({ kind: "none" });
  const [uploading, setUploading] = useState(false);
  const [loadingSource, setLoadingSource] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [removeError, setRemoveError] = useState<string | null>(null);
  const [editorSession, setEditorSession] = useState<EditorSession>({ kind: "closed" });

  const saveInFlightRef = useRef(false);
  const cardOpInFlightRef = useRef(false);
  const opSeqRef = useRef(0);
  const revokeUrlRef = useRef<string | null>(null);
  const mountedRef = useRef(true);
  const locale = useUiLocale();
  const sizeFormatter = useMemo(
    () => new Intl.NumberFormat(locale === "en" ? "en-US" : "vi-VN", { maximumFractionDigits: 1 }),
    [locale],
  );

  function revokeActiveObjectUrl() {
    if (revokeUrlRef.current && typeof URL !== "undefined" && typeof URL.revokeObjectURL === "function") {
      URL.revokeObjectURL(revokeUrlRef.current);
      revokeUrlRef.current = null;
    }
  }

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      revokeActiveObjectUrl();
    };
  }, []);

  function closeEditor() {
    revokeActiveObjectUrl();
    setEditorSession({ kind: "closed" });
  }

  function setEditorSaveState(next: EditorSaveState) {
    setEditorSession((prev) => (prev.kind === "open" ? { ...prev, saveState: next } : prev));
  }

  const uncertain = avatarCertainty !== "known";
  const reloadingUncertain = avatarCertainty === "reloading";
  const busy = uploading || removing || reloadingUncertain;
  const canAdjust = Boolean(!uncertain && avatarUrl && source?.url && onSaveFocus && labels.adjust);
  const showOldPhotoNote = Boolean(!uncertain && avatarUrl && !source?.url && labels.oldPhotoNote);

  async function handleFileChange(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    // Reset input value so selecting the same file again still triggers onChange.
    event.target.value = "";
    if (!file || busy || loadingSource || cardOpInFlightRef.current || saveInFlightRef.current) return;
    const seq = ++opSeqRef.current;
    setCardAlert({ kind: "none" });
    if (file.size > PROFILE_AVATAR_MAX_BYTES) {
      setCardAlert({ kind: "uploadError", code: "TOO_LARGE", file: { name: file.name, size: file.size } });
      return;
    }
    cardOpInFlightRef.current = true;
    setUploading(true);
    try {
      await onUpload(file);
      if (mountedRef.current && opSeqRef.current === seq) {
        setAvatarCertainty("known");
        setCardAlert({ kind: "none" });
      }
    } catch (uploadError) {
      if (!mountedRef.current || opSeqRef.current !== seq) return;
      const outcome = classifyErrorOutcome(uploadError);
      if (outcome.kind === "clientRejection" || !reloadProfile) {
        setCardAlert({ kind: "uploadError", code: classifyProfileAvatarError(uploadError) });
      } else {
        try {
          await reloadProfile();
          if (mountedRef.current && opSeqRef.current === seq) {
            setAvatarCertainty("known");
            setCardAlert({ kind: "uploadReconciled" });
          }
        } catch {
          if (mountedRef.current && opSeqRef.current === seq) {
            setAvatarCertainty("uncertain");
            setCardAlert({ kind: "none" });
          }
        }
      }
    } finally {
      cardOpInFlightRef.current = false;
      if (mountedRef.current) setUploading(false);
    }
  }

  async function handleOpenAdjust() {
    if (
      uncertain ||
      busy ||
      loadingSource ||
      cardOpInFlightRef.current ||
      saveInFlightRef.current ||
      !source?.url ||
      !onSaveFocus
    ) {
      return;
    }
    const targetSource = source;
    const seq = ++opSeqRef.current;
    cardOpInFlightRef.current = true;
    setCardAlert({ kind: "none" });
    setLoadingSource(true);
    const fetcher = loadSourceImage ?? defaultLoadSourceImage;
    try {
      const response = await fetcher(targetSource.url);
      if (!mountedRef.current || opSeqRef.current !== seq) return;
      if (response.status === 404) {
        if (!reloadProfile) {
          setCardAlert({ kind: "loadSourceFailed" });
          return;
        }
        try {
          const latest = await reloadProfile();
          if (!mountedRef.current || opSeqRef.current !== seq) return;
          const missingOutcome = classifyMissingSourceReload(targetSource.url, latest);
          if (missingOutcome === "changedElsewhere") {
            setCardAlert({ kind: "changedElsewhere" });
          } else if (missingOutcome === "sourceMissing") {
            setCardAlert({ kind: "loadSourceFailed" });
          } else {
            setCardAlert({ kind: "none" });
          }
        } catch {
          if (mountedRef.current && opSeqRef.current === seq) {
            setAvatarCertainty("uncertain");
            setCardAlert({ kind: "none" });
          }
        }
        return;
      }
      if (!response.ok) {
        setCardAlert({ kind: "loadSourceFailed" });
        return;
      }
      const blob = await response.blob();
      if (!mountedRef.current || opSeqRef.current !== seq) return;
      revokeActiveObjectUrl();
      let imageSrc = targetSource.url;
      if (blob.size > 0 && typeof URL !== "undefined" && typeof URL.createObjectURL === "function") {
        const objectUrl = URL.createObjectURL(blob);
        imageSrc = objectUrl;
        revokeUrlRef.current = objectUrl;
      }
      setEditorSession({
        kind: "open",
        source: targetSource,
        imageSrc,
        saveState: { status: "idle" },
      });
    } catch {
      if (mountedRef.current && opSeqRef.current === seq) setCardAlert({ kind: "loadSourceFailed" });
    } finally {
      cardOpInFlightRef.current = false;
      if (mountedRef.current) setLoadingSource(false);
    }
  }

  async function handleSaveFocus(point: FocusPoint) {
    if (editorSession.kind !== "open" || !onSaveFocus || saveInFlightRef.current) return;
    saveInFlightRef.current = true;
    const sessionSource = editorSession.source;
    const previousFocus = roundFocus(normalizeFocus(sessionSource.focus));
    const sentFocus = roundFocus(point);
    setEditorSaveState({ status: "saving" });

    try {
      await onSaveFocus(sentFocus, sessionSource.assetId);
      closeEditor();
      setCardAlert({ kind: "none" });
    } catch (saveError) {
      const outcome = classifyErrorOutcome(saveError);
      if (outcome.kind === "clientRejection") {
        if (outcome.status === 409 && outcome.code === "AVATAR_CHANGED") {
          if (!reloadProfile) {
            setEditorSaveState({ status: "changedElsewhere" });
          } else {
            setEditorSaveState({ status: "reconciling" });
            try {
              await reloadProfile();
              setEditorSaveState({ status: "changedElsewhere" });
            } catch {
              closeEditor();
              setAvatarCertainty("uncertain");
              setCardAlert({ kind: "none" });
            }
          }
        } else if (outcome.status === 409 && outcome.code === "AVATAR_SOURCE_MISSING") {
          if (!reloadProfile) {
            closeEditor();
            setCardAlert({ kind: "loadSourceFailed" });
          } else {
            setEditorSaveState({ status: "reconciling" });
            try {
              const latest = await reloadProfile();
              if (!mountedRef.current) return;
              const missingOutcome = classifyMissingSourceReload(sessionSource.url, latest);
              if (missingOutcome === "cleared") {
                closeEditor();
                setCardAlert({ kind: "none" });
              } else if (missingOutcome === "changedElsewhere") {
                setEditorSaveState({ status: "changedElsewhere" });
              } else {
                closeEditor();
                setCardAlert({ kind: "loadSourceFailed" });
              }
            } catch {
              if (!mountedRef.current) return;
              closeEditor();
              setAvatarCertainty("uncertain");
              setCardAlert({ kind: "none" });
            }
          }
        } else {
          setEditorSaveState({ status: "rejected" });
        }
      } else if (!reloadProfile) {
        setEditorSaveState({ status: "rejected" });
      } else {
        setEditorSaveState({ status: "reconciling" });
        try {
          const latest = await reloadProfile();
          const reconciled = reconcileFocusSnapshot(sessionSource.url, previousFocus, sentFocus, latest);
          if (reconciled === "saved") {
            closeEditor();
            setCardAlert({ kind: "none" });
          } else if (reconciled === "unchanged") {
            setEditorSaveState({ status: "rejected" });
          } else {
            setEditorSaveState({ status: "changedElsewhere" });
          }
        } catch {
          closeEditor();
          setAvatarCertainty("uncertain");
          setCardAlert({ kind: "none" });
        }
      }
    } finally {
      saveInFlightRef.current = false;
    }
  }

  async function handleReloadFromUncertain() {
    if (!reloadProfile || busy || loadingSource || cardOpInFlightRef.current || saveInFlightRef.current) return;
    cardOpInFlightRef.current = true;
    const seq = ++opSeqRef.current;
    setCardAlert({ kind: "none" });
    setAvatarCertainty("reloading");
    try {
      await reloadProfile();
      if (mountedRef.current && opSeqRef.current === seq) {
        setAvatarCertainty("known");
        setCardAlert({ kind: "none" });
      }
    } catch {
      if (mountedRef.current && opSeqRef.current === seq) {
        setAvatarCertainty("uncertain");
      }
    } finally {
      cardOpInFlightRef.current = false;
    }
  }

  async function handleConfirmRemove() {
    if (uncertain || busy || loadingSource || cardOpInFlightRef.current || saveInFlightRef.current) return;
    opSeqRef.current += 1;
    cardOpInFlightRef.current = true;
    setCardAlert({ kind: "none" });
    setRemoveError(null);
    setRemoving(true);
    try {
      await onRemove();
      if (mountedRef.current) setConfirmOpen(false);
    } catch {
      if (mountedRef.current) setRemoveError(labels.errors.generic);
    } finally {
      cardOpInFlightRef.current = false;
      if (mountedRef.current) setRemoving(false);
    }
  }

  const uploadErrorMessage =
    cardAlert.kind === "uploadError"
      ? cardAlert.code === "TOO_LARGE" && cardAlert.file
        ? labels.errors.tooLargeFile(
            cardAlert.file.name,
            formatOverLimitMb(cardAlert.file.size, sizeFormatter),
          )
        : labels.errors[cardAlert.code]
      : null;

  const editorSaving =
    editorSession.kind === "open" &&
    (editorSession.saveState.status === "saving" || editorSession.saveState.status === "reconciling");
  const editorError =
    editorSession.kind === "open" && editorSession.saveState.status === "rejected"
      ? (labels.saveFocusFailed ?? labels.errors.generic)
      : undefined;
  const editorLockedNotice =
    editorSession.kind === "open" && editorSession.saveState.status === "changedElsewhere"
      ? (labels.changedElsewhereInEditor ?? labels.changedElsewhere)
      : undefined;

  return (
    <section
      aria-labelledby={headingId}
      className={cn(
        "flex min-w-0 flex-col items-start gap-3.5 rounded-xl border border-border p-6 text-left",
        onPrimary ? "bg-primary-fill text-on-primary" : "bg-surface",
        className,
      )}
    >
      {header}
      <h2 id={headingId} className="sr-only">
        {labels.title}
      </h2>
      {uncertain ? (
        <span
          role="img"
          aria-label={labels.unknownCurrent ?? labels.currentEmpty}
          className="flex size-28 items-center justify-center rounded-full bg-subtle text-text-muted ring-4 ring-primary-50"
        >
          <RefreshCw aria-hidden className="size-8" />
        </span>
      ) : avatarUrl ? (
        <img
          src={avatarUrl}
          alt={labels.current}
          width={112}
          height={112}
          className="size-28 rounded-full object-cover ring-4 ring-primary-50"
        />
      ) : (
        <span
          role="img"
          aria-label={labels.currentEmpty}
          className="flex size-28 items-center justify-center rounded-full bg-primary-fill text-h2 font-bold text-on-primary ring-4 ring-primary-50"
        >
          {initials}
        </span>
      )}
      <div className="min-w-0 max-w-full">
        <div className={cn("text-h2 font-bold wrap-anywhere", onPrimary ? "text-on-primary" : "text-text")}>
          {fullName}
        </div>
        <div className={cn("text-body wrap-anywhere", onPrimary ? "text-on-primary" : "text-text-secondary")}>
          {username}
        </div>
      </div>
      {meta}

      <div className="flex flex-wrap items-center gap-2">
        <label
          className={cn(
            "relative inline-flex h-10 cursor-pointer items-center gap-2 rounded-lg border border-primary-200 bg-surface px-4 text-label font-semibold text-primary-800 transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-primary-50 motion-reduce:transition-none has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-2 has-[:focus-visible]:outline-primary-600 pointer-coarse:min-h-11",
            (busy || loadingSource) && "pointer-events-none opacity-60",
          )}
        >
          <input
            type="file"
            accept={PROFILE_AVATAR_ACCEPT}
            disabled={busy || loadingSource}
            onChange={(event) => void handleFileChange(event)}
            className="sr-only"
          />
          <Upload aria-hidden className="size-4" />
          {labels.upload}
        </label>
        {canAdjust && (
          <Button
            type="button"
            variant="secondary"
            disabled={busy}
            loading={loadingSource}
            onClick={() => void handleOpenAdjust()}
            className="pointer-coarse:min-h-11"
          >
            <Move aria-hidden className="size-4" />
            {labels.adjust}
          </Button>
        )}
        {!uncertain && avatarUrl && (
          <Button
            type="button"
            variant="secondary"
            disabled={busy || loadingSource}
            onClick={() => {
              setRemoveError(null);
              setConfirmOpen(true);
            }}
            className="text-danger pointer-coarse:min-h-11"
          >
            {labels.remove}
          </Button>
        )}
      </div>

      {showOldPhotoNote && (
        <p
          className={cn(
            "flex items-center gap-1.5 text-caption",
            onPrimary ? "text-on-primary" : "text-text-muted",
          )}
        >
          <Info aria-hidden className="size-3.5 shrink-0" />
          <span>{labels.oldPhotoNote}</span>
        </p>
      )}

      <p className={cn("text-caption", onPrimary ? "text-on-primary" : "text-text-muted")}>{labels.hint}</p>

      {uncertain ? (
        <div
          role="alert"
          className="flex flex-col items-start gap-2 self-stretch rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-left text-body text-danger"
        >
          {uploadErrorMessage && (
            <div className="flex items-start gap-2.5">
              <AlertCircle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
              <span>{uploadErrorMessage}</span>
            </div>
          )}
          <div
            className={cn(
              "flex items-start gap-2.5",
              uploadErrorMessage && "w-full border-t border-danger/20 pt-2",
            )}
          >
            <AlertCircle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
            <span>{labels.uncertainTitle ?? labels.errors.generic}</span>
          </div>
          {labels.reloadPage && reloadProfile && (
            <Button
              type="button"
              variant="secondary"
              size="sm"
              disabled={uploading || removing || loadingSource}
              loading={reloadingUncertain}
              onClick={() => void handleReloadFromUncertain()}
              className="pointer-coarse:min-h-11"
            >
              <RefreshCw aria-hidden className="size-3.5" />
              {labels.reloadPage}
            </Button>
          )}
        </div>
      ) : (
        <>
          {uploadErrorMessage && (
            <div
              role="alert"
              className="flex items-start gap-2.5 self-stretch rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-left text-body text-danger"
            >
              <AlertCircle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
              <span>{uploadErrorMessage}</span>
            </div>
          )}

          {cardAlert.kind === "loadSourceFailed" && (
            <div
              role="alert"
              className="flex items-start gap-2.5 self-stretch rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-left text-body text-danger"
            >
              <AlertCircle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
              <span>{labels.loadSourceFailed ?? labels.errors.generic}</span>
            </div>
          )}

          {(cardAlert.kind === "changedElsewhere" || cardAlert.kind === "uploadReconciled") && (
            <div
              role="alert"
              className="flex items-start gap-2.5 self-stretch rounded-lg border border-info/30 bg-info-bg px-3.5 py-3 text-left text-body text-info"
            >
              <Info aria-hidden className="mt-0.5 size-4.5 shrink-0" />
              <span>
                {cardAlert.kind === "changedElsewhere"
                  ? (labels.changedElsewhere ?? labels.errors.generic)
                  : (labels.uploadReconciled ?? labels.errors.generic)}
              </span>
            </div>
          )}
        </>
      )}

      <ConfirmDialog
        open={confirmOpen}
        onOpenChange={(next) => {
          setConfirmOpen(next);
          if (!next) setRemoveError(null);
        }}
        tone="danger"
        title={labels.confirmRemoveTitle}
        description={labels.confirmRemoveDescription}
        confirmLabel={labels.confirmRemoveAction}
        cancelLabel={labels.cancel}
        loading={removing}
        error={removeError}
        onConfirm={() => void handleConfirmRemove()}
      />

      <ImagePositionEditor
        open={editorSession.kind === "open"}
        src={editorSession.kind === "open" ? editorSession.imageSrc : ""}
        frame={avatarFrame}
        previews={avatarPreviews}
        value={editorSession.kind === "open" ? editorSession.source.focus : null}
        saving={editorSaving}
        error={editorError}
        lockedNotice={editorLockedNotice}
        onSave={handleSaveFocus}
        onCancel={closeEditor}
      />
    </section>
  );
}
