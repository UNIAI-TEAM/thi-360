"use client";

import {
  CheckCircle2,
  Download,
  FileImage,
  FileText,
  MessageSquare,
  Paperclip,
  ZoomIn,
} from "lucide-react";
import {
  Fragment,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { cn } from "../lib/cn";
import { focusRing } from "../lib/styles";
import { UI_STRINGS_BY_LOCALE, type UiLocale } from "../messages/ui-strings";
import {
  AttachmentPreviewDialog,
  formatAttachmentSize,
  inferAttachmentMimeType,
  isImageAttachment,
  isPdfAttachment,
  type AttachmentPreviewItem,
} from "./attachment-preview-dialog";
import { EmptyState } from "./empty-state";
import { Skeleton } from "./skeleton";
import { Tooltip } from "./tooltip";
import { useUiLocale, useUiStrings } from "./ui-strings";
import { UserAvatar } from "./user-avatar";

const DEFAULT_TIME_ZONE = "Asia/Ho_Chi_Minh";
const GROUP_WINDOW_MS = 5 * 60 * 1000;
const MAX_VISIBLE_IMAGE_TILES = 4;

export type SupportChatSide = "self" | "other";
export type SupportChatTone = "default" | "conclusion";

export interface SupportChatAttachment {
  id: string;
  name: string;
  mimeType?: string;
  sizeBytes?: number;
  /** Async Blob loader for authenticated preview & download. */
  load?: () => Promise<Blob>;
  /** Set to false for attachments that are not yet ready to preview (e.g. pending/rejected). */
  previewable?: boolean;
  /** Legacy/direct download handler when `load` is not provided. */
  onDownload?: () => void;
  href?: string;
}

export interface SupportChatMessage {
  id: string;
  side: SupportChatSide;
  authorLabel: string;
  avatarInitials?: string;
  sentAt?: string | null;
  text: string;
  attachments?: readonly SupportChatAttachment[];
  tone?: SupportChatTone;
}

export interface SupportChatThreadLabels {
  logLabel: string;
  emptyTitle: string;
  emptyDescription?: string;
  today: string;
  yesterday: string;
  conclusionBadge: string;
}

export interface ChatBubbleProps {
  message: SupportChatMessage;
  grouped?: boolean;
  isLastInGroup?: boolean;
  shortTime?: string | null;
  fullTime?: string | null;
  conclusionBadge: string;
  locale?: UiLocale;
  onPreviewAttachment?: (
    attachments: readonly SupportChatAttachment[],
    targetId: string,
    cachedBlobs: ReadonlyMap<string, Blob>,
  ) => void;
}

export interface SupportChatThreadProps {
  messages: readonly SupportChatMessage[];
  locale?: UiLocale;
  timeZone?: string;
  now?: Date;
  labels?: Partial<SupportChatThreadLabels>;
  topAction?: ReactNode;
  composer?: ReactNode;
  emptyAction?: ReactNode;
  maxHeightClassName?: string;
  className?: string;
}

function getInitials(label: string): string {
  const words = label.trim().split(/\s+/).filter(Boolean);
  if (words.length === 0) return "?";
  if (words.length === 1) return words[0]!.slice(0, 2).toUpperCase();
  return (words[0]![0]! + words[words.length - 1]![0]!).toUpperCase();
}

function parseDate(iso: string | null | undefined): Date | null {
  if (!iso) return null;
  const date = new Date(iso);
  return Number.isNaN(date.getTime()) ? null : date;
}

function getCalendarDayKey(date: Date, timeZone: string): string {
  const parts = new Intl.DateTimeFormat("en-CA", {
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    timeZone,
  }).formatToParts(date);
  const year = parts.find((p) => p.type === "year")?.value ?? "0000";
  const month = parts.find((p) => p.type === "month")?.value ?? "00";
  const day = parts.find((p) => p.type === "day")?.value ?? "00";
  return `${year}-${month}-${day}`;
}

function getPreviousCalendarDayKey(dayKey: string): string {
  const [y, m, d] = dayKey.split("-").map(Number);
  if (!y || !m || !d) return "";
  const prev = new Date(Date.UTC(y, m - 1, d - 1, 12, 0, 0));
  const year = String(prev.getUTCFullYear()).padStart(4, "0");
  const month = String(prev.getUTCMonth() + 1).padStart(2, "0");
  const day = String(prev.getUTCDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

function formatShortTime(date: Date, timeZone: string): string {
  return new Intl.DateTimeFormat("en-GB", {
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
    timeZone,
  }).format(date);
}

function formatFullDateTime(date: Date, locale: UiLocale, timeZone: string): string {
  return new Intl.DateTimeFormat(locale === "en" ? "en-US" : "vi-VN", {
    dateStyle: "medium",
    timeStyle: "short",
    timeZone,
  }).format(date);
}

function formatDateDivider(
  date: Date,
  dayKey: string,
  todayKey: string,
  yesterdayKey: string,
  locale: UiLocale,
  timeZone: string,
  labels: Pick<SupportChatThreadLabels, "today" | "yesterday">,
): string {
  if (dayKey === todayKey) return labels.today;
  if (dayKey === yesterdayKey) return labels.yesterday;
  if (locale === "en") {
    return new Intl.DateTimeFormat("en-US", {
      month: "short",
      day: "numeric",
      year: "numeric",
      timeZone,
    }).format(date);
  }
  return new Intl.DateTimeFormat("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    timeZone,
  }).format(date);
}

function isPreviewableAttachment(file: SupportChatAttachment): boolean {
  if (file.previewable === false) return false;
  return Boolean(file.load);
}

function ImageThumbnailTile({
  file,
  isGrid,
  overflowCount,
  moreLabel,
  onLoadedBlob,
  onClick,
}: {
  file: SupportChatAttachment;
  isGrid: boolean;
  overflowCount: number;
  moreLabel?: string;
  onLoadedBlob: (id: string, blob: Blob) => void;
  onClick: () => void;
}) {
  const tileRef = useRef<HTMLButtonElement | null>(null);
  const [visible, setVisible] = useState(
    () => typeof IntersectionObserver === "undefined",
  );
  const [loaded, setLoaded] = useState<{
    fileId: string;
    url: string | null;
    failed: boolean;
  } | null>(null);
  const onLoadedBlobRef = useRef(onLoadedBlob);
  useEffect(() => {
    onLoadedBlobRef.current = onLoadedBlob;
  });

  useEffect(() => {
    if (visible || !file.load) return;
    const node = tileRef.current;
    if (!node || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          setVisible(true);
          observer.disconnect();
        }
      },
      { rootMargin: "120px" },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [visible, file.load]);

  useEffect(() => {
    if (!visible || !file.load) return;
    let cancelled = false;
    let createdUrl: string | null = null;

    void file
      .load()
      .then((blob) => {
        if (cancelled) return;
        onLoadedBlobRef.current(file.id, blob);
        createdUrl = URL.createObjectURL(blob);
        setLoaded({ fileId: file.id, url: createdUrl, failed: false });
      })
      .catch(() => {
        if (cancelled) return;
        setLoaded({ fileId: file.id, url: null, failed: true });
      });

    return () => {
      cancelled = true;
      if (createdUrl) URL.revokeObjectURL(createdUrl);
    };
  }, [visible, file]);

  const currentLoaded = loaded && loaded.fileId === file.id ? loaded : null;
  const loadState: "loading" | "ready" | "error" = !file.load
    ? "error"
    : !currentLoaded
      ? "loading"
      : currentLoaded.failed || !currentLoaded.url
        ? "error"
        : "ready";
  const thumbUrl = currentLoaded?.url ?? null;
  const disabled = file.previewable === false;

  return (
    <button
      ref={tileRef}
      type="button"
      disabled={disabled}
      aria-label={file.name}
      title={file.name}
      onClick={onClick}
      className={cn(
        "group relative block overflow-hidden rounded-md border border-border/80 bg-surface text-left transition-shadow duration-(--duration-fast) ease-(--ease-out) hover:shadow-md disabled:cursor-not-allowed disabled:opacity-60 motion-reduce:transition-none",
        isGrid
          ? "aspect-[4/3] w-full max-h-[160px]"
          : "h-[160px] w-[220px] max-w-full",
        focusRing,
      )}
    >
      {loadState === "ready" && thumbUrl ? (
        <img
          src={thumbUrl}
          alt={file.name}
          className="size-full object-cover transition-transform duration-(--duration-base) ease-(--ease-out) group-hover:scale-[1.02] motion-reduce:transition-none motion-reduce:group-hover:scale-100"
        />
      ) : loadState === "loading" ? (
        <Skeleton className="size-full rounded-none" />
      ) : (
        <div className="flex size-full flex-col items-center justify-center gap-1.5 bg-subtle px-2 text-center">
          <FileImage aria-hidden className="size-6 text-primary-text" />
          <span className="max-w-full truncate text-caption text-text-secondary">
            {file.name}
          </span>
        </div>
      )}

      {overflowCount > 0 && moreLabel ? (
        <span
          aria-hidden
          className="absolute inset-0 flex items-center justify-center bg-black/60 text-h3 font-bold text-lightbox-fg"
        >
          {moreLabel}
        </span>
      ) : (
        !disabled && (
          <span
            aria-hidden
            className="pointer-events-none absolute inset-0 flex items-center justify-center bg-black/0 opacity-0 transition-all duration-(--duration-fast) group-hover:bg-black/35 group-hover:opacity-100 group-focus-visible:bg-black/35 group-focus-visible:opacity-100 motion-reduce:transition-none"
          >
            <span className="grid size-9 place-items-center rounded-full bg-black/55 text-lightbox-fg">
              <ZoomIn className="size-4.5" />
            </span>
          </span>
        )
      )}
    </button>
  );
}

function PdfAttachmentCard({
  file,
  locale,
  pdfLabel,
  selfStyle,
  onClick,
}: {
  file: SupportChatAttachment;
  locale: UiLocale;
  pdfLabel: string;
  selfStyle: boolean;
  onClick: () => void;
}) {
  const disabled = file.previewable === false;
  const formattedSize =
    file.sizeBytes != null && file.sizeBytes > 0
      ? formatAttachmentSize(file.sizeBytes, locale)
      : null;
  const subline = formattedSize ? `${pdfLabel} · ${formattedSize}` : pdfLabel;

  const cardClass = cn(
    "group flex w-full max-w-[260px] min-h-11 items-center gap-2.5 rounded-md border px-3 py-2 text-left transition-all duration-(--duration-fast) ease-(--ease-out) hover:shadow-md disabled:cursor-not-allowed disabled:opacity-60 motion-reduce:transition-none",
    selfStyle
      ? "border-primary-200 bg-surface text-text hover:border-primary-600/40"
      : "border-border bg-surface text-text hover:border-border-strong",
    focusRing,
  );

  const inner = (
    <>
      <span
        aria-hidden
        className="grid size-9 shrink-0 place-items-center rounded-sm bg-danger-bg text-danger"
      >
        <FileText className="size-4.5" />
      </span>
      <span className="flex min-w-0 flex-1 flex-col">
        <span className="truncate text-caption font-semibold text-text">{file.name}</span>
        <span aria-hidden className="truncate text-caption text-text-muted tabular-nums">
          {subline}
        </span>
      </span>
    </>
  );

  if (file.href && !file.load && !file.onDownload) {
    return (
      <a
        href={file.href}
        download={file.name}
        aria-label={file.name}
        title={file.name}
        className={cardClass}
      >
        {inner}
      </a>
    );
  }

  return (
    <button
      type="button"
      disabled={disabled}
      aria-label={file.name}
      title={file.name}
      onClick={onClick}
      className={cardClass}
    >
      {inner}
    </button>
  );
}

function AttachmentList({
  attachments,
  selfStyle,
  locale,
  onPreviewAttachment,
}: {
  attachments: readonly SupportChatAttachment[];
  selfStyle: boolean;
  locale: UiLocale;
  onPreviewAttachment?: (
    attachments: readonly SupportChatAttachment[],
    targetId: string,
    cachedBlobs: ReadonlyMap<string, Blob>,
  ) => void;
}) {
  const strings = useUiStrings();
  const previewStrings = UI_STRINGS_BY_LOCALE[locale]?.attachmentPreview ?? strings.attachmentPreview;
  const cachedBlobsRef = useRef<Map<string, Blob>>(new Map());

  const handleLoadedBlob = useCallback((id: string, blob: Blob) => {
    cachedBlobsRef.current.set(id, blob);
  }, []);

  if (attachments.length === 0) return null;

  const images = attachments.filter((f) => isImageAttachment(f.name, f.mimeType));
  const nonImages = attachments.filter((f) => !isImageAttachment(f.name, f.mimeType));
  const visibleImages = images.slice(0, MAX_VISIBLE_IMAGE_TILES);
  const overflowCount = Math.max(0, images.length - MAX_VISIBLE_IMAGE_TILES);
  const useGrid = images.length >= 2;

  function handleActivate(file: SupportChatAttachment) {
    if (file.previewable === false) return;
    if (isPreviewableAttachment(file) && onPreviewAttachment) {
      onPreviewAttachment(attachments, file.id, cachedBlobsRef.current);
      return;
    }
    file.onDownload?.();
  }

  const genericChipClass = cn(
    "inline-flex max-w-full min-h-8 pointer-coarse:min-h-11 items-center gap-1.5 rounded-lg border px-2.5 py-1 text-caption font-medium transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
    selfStyle
      ? "border-primary-200 bg-surface text-text hover:bg-primary-50"
      : "border-border bg-surface text-text hover:bg-page",
    focusRing,
  );

  return (
    <div className="mt-2.5 flex flex-col gap-2">
      {visibleImages.length > 0 && (
        <div
          data-slot="chat-image-grid"
          className={cn(
            useGrid ? "grid w-full max-w-[320px] grid-cols-2 gap-1.5" : "flex",
          )}
        >
          {visibleImages.map((file, idx) => {
            const isLastOverflow =
              overflowCount > 0 && idx === visibleImages.length - 1;
            return (
              <ImageThumbnailTile
                key={file.id}
                file={file}
                isGrid={useGrid}
                overflowCount={isLastOverflow ? overflowCount : 0}
                moreLabel={
                  isLastOverflow
                    ? previewStrings.moreImages(overflowCount)
                    : undefined
                }
                onLoadedBlob={handleLoadedBlob}
                onClick={() => handleActivate(file)}
              />
            );
          })}
        </div>
      )}

      {nonImages.length > 0 && (
        <div className="flex flex-wrap gap-2">
          {nonImages.map((file) => {
            if (isPdfAttachment(file.name, file.mimeType)) {
              return (
                <PdfAttachmentCard
                  key={file.id}
                  file={file}
                  locale={locale}
                  pdfLabel={previewStrings.pdfLabel}
                  selfStyle={selfStyle}
                  onClick={() => handleActivate(file)}
                />
              );
            }

            const content = (
              <>
                <Paperclip aria-hidden className="size-3.5 shrink-0 text-primary-text" />
                <span className="max-w-44 truncate sm:max-w-56">{file.name}</span>
                <Download aria-hidden className="size-3.5 shrink-0 text-text-muted" />
              </>
            );
            if (file.href && !file.load && !file.onDownload) {
              return (
                <a
                  key={file.id}
                  href={file.href}
                  download={file.name}
                  title={file.name}
                  className={genericChipClass}
                >
                  {content}
                </a>
              );
            }
            return (
              <button
                key={file.id}
                type="button"
                disabled={file.previewable === false}
                title={file.name}
                onClick={() => handleActivate(file)}
                className={genericChipClass}
              >
                {content}
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}

function MessageTimestamp({
  sentAt,
  shortTime,
  fullTime,
}: {
  sentAt?: string | null;
  shortTime?: string | null;
  fullTime?: string | null;
}) {
  if (!sentAt || !shortTime) return null;
  const label = fullTime ?? shortTime;
  return (
    <Tooltip content={label}>
      <time
        dateTime={sentAt}
        title={label}
        tabIndex={0}
        className={cn(
          "inline-block cursor-default rounded-sm text-caption text-text-muted tabular-nums",
          focusRing,
        )}
      >
        {shortTime}
      </time>
    </Tooltip>
  );
}

export function ChatBubble({
  message,
  grouped = false,
  isLastInGroup = true,
  shortTime,
  fullTime,
  conclusionBadge,
  locale: localeProp,
  onPreviewAttachment,
}: ChatBubbleProps) {
  const contextLocale = useUiLocale();
  const locale = localeProp ?? contextLocale;
  const tone = message.tone ?? "default";
  const attachments = message.attachments ?? [];

  if (tone === "conclusion") {
    return (
      <div
        data-side={message.side}
        data-tone="conclusion"
        className="mx-auto w-full max-w-[94%] sm:max-w-[86%]"
      >
        <article
          aria-label={
            fullTime
              ? `${conclusionBadge} · ${message.authorLabel} · ${fullTime}`
              : `${conclusionBadge} · ${message.authorLabel}`
          }
          className="rounded-xl border border-success/35 bg-success-bg px-4 py-3.5 text-text shadow-xs"
        >
          <div className="mb-1.5 flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex items-center gap-1.5 rounded-full bg-surface/80 px-2.5 py-0.5 text-caption font-semibold text-success">
                <CheckCircle2 aria-hidden className="size-3.5 shrink-0" />
                {conclusionBadge}
              </span>
              {message.authorLabel && message.authorLabel !== conclusionBadge && (
                <span className="text-caption font-medium text-text-secondary">
                  {message.authorLabel}
                </span>
              )}
            </div>
            <MessageTimestamp
              sentAt={message.sentAt}
              shortTime={shortTime}
              fullTime={fullTime}
            />
          </div>
          <p className="whitespace-pre-wrap text-body break-words wrap-anywhere text-text">
            {message.text}
          </p>
          <AttachmentList
            attachments={attachments}
            selfStyle={false}
            locale={locale}
            onPreviewAttachment={onPreviewAttachment}
          />
        </article>
      </div>
    );
  }

  const isSelf = message.side === "self";
  const isFirstInGroup = !grouped;

  const bubbleRadius = isSelf
    ? isFirstInGroup && isLastInGroup
      ? "rounded-xl rounded-br-sm"
      : isFirstInGroup
        ? "rounded-xl rounded-br-sm"
        : isLastInGroup
          ? "rounded-xl rounded-tr-sm"
          : "rounded-xl rounded-r-sm"
    : isFirstInGroup && isLastInGroup
      ? "rounded-xl rounded-bl-sm"
      : isFirstInGroup
        ? "rounded-xl rounded-bl-sm"
        : isLastInGroup
          ? "rounded-xl rounded-tl-sm"
          : "rounded-xl rounded-l-sm";

  return (
    <div
      data-side={message.side}
      data-tone="default"
      data-grouped={grouped ? "true" : "false"}
      className="w-full"
    >
      <article
        aria-label={fullTime ? `${message.authorLabel}, ${fullTime}` : message.authorLabel}
        className={cn(
          "flex w-full min-w-0 flex-col",
          isSelf ? "items-end" : "items-start",
        )}
      >
        {isFirstInGroup ? (
          <span
            className={cn(
              "mb-1 px-1 text-caption font-medium",
              isSelf ? "text-primary-text" : "ps-11 text-text-secondary",
            )}
          >
            {message.authorLabel}
          </span>
        ) : (
          <span className="sr-only">
            {fullTime ? `${message.authorLabel}, ${fullTime}` : message.authorLabel}
          </span>
        )}

        <div
          className={cn(
            "flex w-full min-w-0 items-end gap-2.5",
            isSelf ? "justify-end" : "justify-start",
          )}
        >
          {!isSelf &&
            (isFirstInGroup ? (
              <UserAvatar
                initials={message.avatarInitials ?? getInitials(message.authorLabel)}
                className="size-8 border border-primary-200/70 bg-primary-50 text-caption font-semibold text-primary-text"
              />
            ) : (
              <span aria-hidden className="w-8 shrink-0" />
            ))}

          <div
            className={cn(
              "min-w-0 w-fit max-w-[88%] border px-3.5 py-2.5 text-body text-text shadow-xs sm:max-w-[78%]",
              bubbleRadius,
              isSelf
                ? "border-primary-200 bg-primary-100"
                : "border-border bg-subtle",
            )}
          >
            <p className="whitespace-pre-wrap break-words wrap-anywhere">{message.text}</p>
            <AttachmentList
              attachments={attachments}
              selfStyle={isSelf}
              locale={locale}
              onPreviewAttachment={onPreviewAttachment}
            />
          </div>
        </div>

        {message.sentAt && shortTime && (
          <div className={cn("mt-1 px-1", isSelf ? "text-right" : "ps-11 text-left")}>
            <MessageTimestamp
              sentAt={message.sentAt}
              shortTime={shortTime}
              fullTime={fullTime}
            />
          </div>
        )}
      </article>
    </div>
  );
}

interface PreparedMessage {
  message: SupportChatMessage;
  date: Date | null;
  dayKey: string | null;
  shortTime: string | null;
  fullTime: string | null;
  showDateDivider: boolean;
  dateDividerLabel: string | null;
  grouped: boolean;
  isLastInGroup: boolean;
}

export function SupportChatThread({
  messages,
  locale: localeProp,
  timeZone = DEFAULT_TIME_ZONE,
  now,
  labels,
  topAction,
  composer,
  emptyAction,
  maxHeightClassName = "max-h-[32rem]",
  className,
}: SupportChatThreadProps) {
  const contextLocale = useUiLocale();
  const contextStrings = useUiStrings();
  const locale = localeProp ?? contextLocale;
  const baseLabels = localeProp
    ? UI_STRINGS_BY_LOCALE[localeProp].supportChat
    : contextStrings.supportChat;

  const resolvedLabels: SupportChatThreadLabels = {
    logLabel: labels?.logLabel ?? baseLabels.logLabel,
    emptyTitle: labels?.emptyTitle ?? baseLabels.emptyTitle,
    emptyDescription:
      labels && "emptyDescription" in labels
        ? labels.emptyDescription
        : baseLabels.emptyDescription,
    today: labels?.today ?? baseLabels.today,
    yesterday: labels?.yesterday ?? baseLabels.yesterday,
    conclusionBadge: labels?.conclusionBadge ?? baseLabels.conclusionBadge,
  };

  const todayKey = useMemo(
    () => getCalendarDayKey(now ?? new Date(), timeZone),
    [now, timeZone],
  );
  const yesterdayKey = useMemo(() => getPreviousCalendarDayKey(todayKey), [todayKey]);

  const prepared = useMemo<PreparedMessage[]>(() => {
    const items = messages.map((message) => {
      const date = parseDate(message.sentAt);
      const dayKey = date ? getCalendarDayKey(date, timeZone) : null;
      const shortTime = date ? formatShortTime(date, timeZone) : null;
      const fullTime = date ? formatFullDateTime(date, locale, timeZone) : null;
      return { message, date, dayKey, shortTime, fullTime };
    });

    const groupedFlags = items.map((curr, index) => {
      if (index === 0) return false;
      const prev = items[index - 1]!;
      const currTone = curr.message.tone ?? "default";
      const prevTone = prev.message.tone ?? "default";
      if (currTone === "conclusion" || prevTone === "conclusion") return false;
      if (curr.message.side !== prev.message.side) return false;
      if (curr.message.authorLabel !== prev.message.authorLabel) return false;
      if (curr.dayKey !== prev.dayKey) return false;
      if (curr.date && prev.date) {
        const diff = curr.date.getTime() - prev.date.getTime();
        return diff >= 0 && diff <= GROUP_WINDOW_MS;
      }
      return true;
    });

    let lastDayKey: string | null = null;
    return items.map((item, index) => {
      const showDateDivider = Boolean(item.date && item.dayKey && item.dayKey !== lastDayKey);
      if (item.dayKey) lastDayKey = item.dayKey;
      const dateDividerLabel =
        showDateDivider && item.date && item.dayKey
          ? formatDateDivider(
              item.date,
              item.dayKey,
              todayKey,
              yesterdayKey,
              locale,
              timeZone,
              resolvedLabels,
            )
          : null;
      const grouped = !showDateDivider && groupedFlags[index]!;
      const nextGrouped = index + 1 < items.length ? groupedFlags[index + 1]! : false;
      const nextShowsDivider =
        index + 1 < items.length &&
        Boolean(items[index + 1]!.dayKey && items[index + 1]!.dayKey !== item.dayKey);
      return {
        ...item,
        showDateDivider,
        dateDividerLabel,
        grouped,
        isLastInGroup: !nextGrouped || nextShowsDivider,
      };
    });
  }, [
    messages,
    locale,
    timeZone,
    todayKey,
    yesterdayKey,
    resolvedLabels.today,
    resolvedLabels.yesterday,
  ]);

  const [previewState, setPreviewState] = useState<{
    items: AttachmentPreviewItem[];
    index: number;
  } | null>(null);

  const handleOpenPreview = useCallback(
    (
      attachments: readonly SupportChatAttachment[],
      targetId: string,
      cachedBlobs: ReadonlyMap<string, Blob>,
    ) => {
      const previewItems: AttachmentPreviewItem[] = attachments
        .filter(isPreviewableAttachment)
        .map((file) => ({
          id: file.id,
          name: file.name,
          mimeType: inferAttachmentMimeType(file.name, file.mimeType),
          sizeBytes: file.sizeBytes,
          load: file.load!,
          cachedBlob: cachedBlobs.get(file.id),
        }));
      if (previewItems.length === 0) return;
      const idx = Math.max(
        0,
        previewItems.findIndex((item) => item.id === targetId),
      );
      setPreviewState({ items: previewItems, index: idx });
    },
    [],
  );

  const scrollRef = useRef<HTMLDivElement | null>(null);
  const lastMessageId = messages.length > 0 ? messages[messages.length - 1]!.id : null;

  useEffect(() => {
    const el = scrollRef.current;
    if (!el || !lastMessageId) return;
    el.scrollTop = el.scrollHeight;
  }, [lastMessageId]);

  return (
    <div
      className={cn(
        "flex min-w-0 flex-col overflow-hidden rounded-xl border border-border bg-surface",
        className,
      )}
    >
      <div
        ref={scrollRef}
        role="log"
        aria-live="polite"
        aria-relevant="additions text"
        aria-label={resolvedLabels.logLabel}
        className={cn(
          "scroll-shadows-y min-h-[12rem] overflow-y-auto px-3.5 py-4 sm:px-5",
          maxHeightClassName,
        )}
      >
        {topAction && <div className="mb-3 flex justify-center">{topAction}</div>}

        {prepared.length === 0 ? (
          <EmptyState
            headingLevel={3}
            icon={<MessageSquare />}
            title={resolvedLabels.emptyTitle}
            description={resolvedLabels.emptyDescription}
            action={emptyAction}
            className="py-8"
          />
        ) : (
          <ol role="list" className="flex flex-col">
            {prepared.map((item, index) => (
              <Fragment key={item.message.id}>
                {item.showDateDivider && item.dateDividerLabel && (
                  <li
                    data-slot="date-divider"
                    className={cn(
                      "flex items-center gap-3 select-none",
                      index === 0 ? "mb-3" : "my-4",
                    )}
                  >
                    <span aria-hidden className="h-px flex-1 bg-border" />
                    <span className="rounded-full border border-border bg-subtle px-3 py-0.5 text-caption font-medium text-text-muted">
                      {item.dateDividerLabel}
                    </span>
                    <span aria-hidden className="h-px flex-1 bg-border" />
                  </li>
                )}
                <li
                  className={cn(
                    index === 0 || item.showDateDivider
                      ? "mt-0"
                      : item.grouped
                        ? "mt-1"
                        : "mt-3.5",
                  )}
                >
                  <ChatBubble
                    message={item.message}
                    grouped={item.grouped}
                    isLastInGroup={item.isLastInGroup}
                    shortTime={item.shortTime}
                    fullTime={item.fullTime}
                    conclusionBadge={resolvedLabels.conclusionBadge}
                    locale={locale}
                    onPreviewAttachment={handleOpenPreview}
                  />
                </li>
              </Fragment>
            ))}
          </ol>
        )}
      </div>

      {composer && (
        <div
          data-slot="chat-composer"
          className="border-t border-border bg-page/60 px-3.5 py-3.5 sm:px-5 sm:py-4"
        >
          {composer}
        </div>
      )}

      <AttachmentPreviewDialog
        open={previewState !== null}
        onOpenChange={(nextOpen) => {
          if (!nextOpen) setPreviewState(null);
        }}
        items={previewState?.items ?? []}
        index={previewState?.index ?? 0}
        onIndexChange={(nextIndex) =>
          setPreviewState((prev) => (prev ? { ...prev, index: nextIndex } : null))
        }
        locale={locale}
      />
    </div>
  );
}
