"use client";

import { AlertCircle, Move, Upload } from "lucide-react";
import { type ChangeEvent, type ReactNode, useId, useMemo, useState } from "react";
import { cn } from "../lib/cn";
import { Button } from "./button";
import { ConfirmDialog } from "./confirm-dialog";
import {
  getAvatarFrameSpec,
  getAvatarPreviewSpecs,
  ImagePositionEditor,
  useImagePositionMessages,
  type FocusPoint,
} from "./image-position";

/** Giới hạn ảnh đại diện (TM E20): kiểm trước khi gửi để ảnh hiện tại không bị đụng tới khi vi phạm hiển nhiên. */
export const PROFILE_AVATAR_MAX_BYTES = 5 * 1024 * 1024;
export const PROFILE_AVATAR_ACCEPT = "image/jpeg,image/png,image/webp";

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
  /** Hàng tiêu đề tùy chọn ở đầu thẻ (vd. thẻ học viên hoặc nhãn tài khoản). */
  header?: ReactNode;
  /** Thông tin phụ tùy chọn dưới tên đăng nhập (vd. vai trò). */
  meta?: ReactNode;
  /** Gửi ảnh đại diện lên máy chủ; ném lỗi khi thất bại để thẻ hiện cảnh báo thân thiện. */
  onUpload: (file: File) => Promise<void>;
  /** Gửi vị trí hiển thị mới từ trình chỉnh ảnh đại diện. */
  onSaveFocus?: (point: FocusPoint) => Promise<ProfileAvatarSnapshot>;
  /** Đọc lại hồ sơ từ máy chủ để đối chiếu khi không rõ kết quả hoặc ảnh gốc 404. */
  reloadProfile?: () => Promise<ProfileAvatarSnapshot>;
  /** Tùy chọn thay thế hàm tải ảnh gốc (mặc định dùng `fetch`). */
  loadSourceImage?: (url: string) => Promise<Response>;
  /** Xóa ảnh đại diện sau khi người dùng xác nhận trong hộp thoại. */
  onRemove: () => Promise<void>;
  titleId?: string;
  /** Bảng màu của thẻ: `surface` mặc định (nền trắng/tối), `primary` cho thẻ học viên trên nền màu chính. */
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
  const [error, setError] = useState<ProfileAvatarErrorCode | null>(null);
  const [errorFile, setErrorFile] = useState<{ name: string; size: number } | null>(null);
  const [uploading, setUploading] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [removeError, setRemoveError] = useState<string | null>(null);
  const [editorOpen, setEditorOpen] = useState(false);
  const sizeFormatter = useMemo(() => new Intl.NumberFormat(undefined, { maximumFractionDigits: 1 }), []);

  void reloadProfile;
  void loadSourceImage;

  const busy = uploading || removing;
  const canAdjust = Boolean(avatarUrl && source?.url && onSaveFocus && labels.adjust);

  async function handleSaveFocusStub(point: FocusPoint) {
    if (!onSaveFocus) return;
    try {
      await onSaveFocus(point);
      setEditorOpen(false);
    } catch {
      setEditorOpen(false);
    }
  }

  async function handleFileChange(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    // Cho phép chọn lại đúng tệp vừa chọn.
    event.target.value = "";
    if (!file) return;
    setError(null);
    setErrorFile(null);
    if (file.size > PROFILE_AVATAR_MAX_BYTES) {
      setErrorFile({ name: file.name, size: file.size });
      setError("TOO_LARGE");
      return;
    }
    setUploading(true);
    try {
      await onUpload(file);
      setErrorFile(null);
    } catch (uploadError) {
      setError(classifyProfileAvatarError(uploadError));
    } finally {
      setUploading(false);
    }
  }

  async function handleConfirmRemove() {
    setError(null);
    setErrorFile(null);
    setRemoveError(null);
    setRemoving(true);
    try {
      await onRemove();
      setConfirmOpen(false);
    } catch {
      setRemoveError(labels.errors.generic);
    } finally {
      setRemoving(false);
    }
  }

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
      {avatarUrl ? (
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
            busy && "pointer-events-none opacity-60",
          )}
        >
          <input
            type="file"
            accept={PROFILE_AVATAR_ACCEPT}
            disabled={busy}
            onChange={(event) => void handleFileChange(event)}
            className="sr-only"
          />
          <Upload aria-hidden className="size-4" />
          {labels.upload}
        </label>
        {canAdjust && (
          <Button type="button" variant="secondary" disabled={busy} onClick={() => setEditorOpen(true)}>
            <Move aria-hidden className="size-4" />
            {labels.adjust}
          </Button>
        )}
        {avatarUrl && (
          <Button
            type="button"
            variant="secondary"
            disabled={busy}
            onClick={() => {
              setRemoveError(null);
              setConfirmOpen(true);
            }}
            className="text-danger"
          >
            {labels.remove}
          </Button>
        )}
      </div>
      <p className={cn("text-caption", onPrimary ? "text-on-primary" : "text-text-muted")}>{labels.hint}</p>

      {error && (
        <div
          role="alert"
          className="flex items-start gap-2.5 self-stretch rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-left text-body text-danger"
        >
          <AlertCircle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
          <span>
            {error === "TOO_LARGE" && errorFile
              ? labels.errors.tooLargeFile(
                  errorFile.name,
                  sizeFormatter.format(errorFile.size / (1024 * 1024)),
                )
              : labels.errors[error]}
          </span>
        </div>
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

      {source?.url && (
        <ImagePositionEditor
          open={editorOpen}
          src={source.url}
          frame={avatarFrame}
          previews={avatarPreviews}
          value={source.focus}
          onSave={handleSaveFocusStub}
          onCancel={() => setEditorOpen(false)}
        />
      )}
    </section>
  );
}
