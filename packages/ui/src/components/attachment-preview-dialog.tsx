"use client";

import * as DialogPrimitive from "@radix-ui/react-dialog";
import {
  AlertTriangle,
  ChevronLeft,
  ChevronRight,
  Download,
  ExternalLink,
  FileImage,
  FileText,
  Loader2,
  Minus,
  MoreHorizontal,
  Plus,
  RotateCw,
  X,
} from "lucide-react";
import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type MouseEvent,
  type PointerEvent,
  type WheelEvent,
} from "react";
import { cn } from "../lib/cn";
import { applyImageInk } from "../lib/image-ink";
import {
  ReturnFocusContext,
  useReturnFocusContent,
  useReturnFocusRoot,
} from "../lib/return-focus";
import { focusRing } from "../lib/styles";
import { UI_STRINGS_BY_LOCALE, type UiLocale } from "../messages/ui-strings";
import { Button } from "./button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "./dropdown-menu";
import { Skeleton } from "./skeleton";
import { Tooltip } from "./tooltip";
import { useUiLocale, useUiStrings } from "./ui-strings";

const MIN_ZOOM = 0.5;
const MAX_ZOOM = 5;
const ZOOM_FACTOR = 1.25;
const DOUBLE_TAP_MS = 300;
const SWIPE_THRESHOLD_PX = 56;

export interface AttachmentPreviewItem {
  id: string;
  name: string;
  mimeType?: string;
  sizeBytes?: number;
  load: () => Promise<Blob>;
  cachedBlob?: Blob;
}

export interface AttachmentPreviewLabels {
  loading: string;
  errorTitle: string;
  retry: string;
  download: string;
  openInNewTab: string;
  close: string;
  zoomIn: string;
  zoomOut: string;
  resetZoom: string;
  rotate: string;
  previous: string;
  next: string;
  moreActions: string;
  pdfFallbackHint: string;
  thumbnailListLabel: string;
  counter: (current: number, total: number) => string;
  pdfLabel: string;
}

export interface AttachmentPreviewDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  items?: readonly AttachmentPreviewItem[];
  index?: number;
  onIndexChange?: (index: number) => void;
  /** Convenience single-item props when `items` is not provided. */
  name?: string;
  mimeType?: string;
  sizeBytes?: number;
  load?: () => Promise<Blob>;
  locale?: UiLocale;
  labels?: Partial<AttachmentPreviewLabels>;
}

export function inferAttachmentMimeType(name: string, explicitMime?: string): string {
  const cleaned = explicitMime?.split(";")[0]?.trim().toLowerCase();
  if (cleaned && cleaned !== "application/octet-stream") return cleaned;
  const lower = name.trim().toLowerCase();
  if (lower.endsWith(".png")) return "image/png";
  if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
  if (lower.endsWith(".webp")) return "image/webp";
  if (lower.endsWith(".gif")) return "image/gif";
  if (lower.endsWith(".pdf")) return "application/pdf";
  return "";
}

export function isImageAttachment(name: string, mimeType?: string): boolean {
  return inferAttachmentMimeType(name, mimeType).startsWith("image/");
}

export function isPdfAttachment(name: string, mimeType?: string): boolean {
  return inferAttachmentMimeType(name, mimeType) === "application/pdf";
}

export function formatAttachmentSize(bytes: number, locale: UiLocale): string {
  if (!Number.isFinite(bytes) || bytes < 0) return "";
  const fmt = new Intl.NumberFormat(locale === "en" ? "en-US" : "vi-VN", {
    maximumFractionDigits: 1,
  });
  if (bytes < 1024) return `${fmt.format(bytes)} B`;
  if (bytes < 1024 * 1024) return `${fmt.format(bytes / 1024)} KB`;
  return `${fmt.format(bytes / (1024 * 1024))} MB`;
}

function clampZoom(value: number): number {
  return Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, Math.round(value * 100) / 100));
}

function supportsInlinePdfViewer(): boolean {
  if (typeof navigator === "undefined") return true;
  if ("pdfViewerEnabled" in navigator && navigator.pdfViewerEnabled === false) {
    return false;
  }
  if (/Android|iPhone|iPad|iPod/i.test(navigator.userAgent)) {
    return false;
  }
  return true;
}

function triggerBlobDownload(url: string, filename: string) {
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  a.click();
}

interface LoadedAsset {
  url: string;
  size: number;
  mimeType: string;
}

const iconButtonClass = cn(
  "inline-flex size-9 sm:size-10 shrink-0 items-center justify-center rounded-full bg-white/10 text-lightbox-fg transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-white/20 disabled:pointer-events-none disabled:opacity-40 motion-reduce:transition-none",
  focusRing,
);

function PreviewContent({
  open,
  onOpenChange,
  items,
  activeIndex,
  setActiveIndex,
  locale,
  labels,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  items: readonly AttachmentPreviewItem[];
  activeIndex: number;
  setActiveIndex: (index: number) => void;
  locale: UiLocale;
  labels: AttachmentPreviewLabels;
}) {
  const returnFocusProps = useReturnFocusContent();
  const safeIndex = Math.max(0, Math.min(activeIndex, Math.max(0, items.length - 1)));
  const current = items[safeIndex];
  const hasMultiple = items.length > 1;

  const objectUrlsRef = useRef<Map<string, string>>(new Map());
  const inFlightRef = useRef<Set<string>>(new Set());
  const [assets, setAssets] = useState<Record<string, LoadedAsset>>({});
  const [errors, setErrors] = useState<Record<string, boolean>>({});
  const [retryToken, setRetryToken] = useState(0);
  const [imageReady, setImageReady] = useState(false);

  const [zoom, setZoom] = useState(1);
  const [pan, setPan] = useState({ x: 0, y: 0 });
  const [rotation, setRotation] = useState(0);
  const [isInteracting, setIsInteracting] = useState(false);

  const stageRef = useRef<HTMLDivElement | null>(null);
  const pointersRef = useRef<Map<number, { x: number; y: number }>>(new Map());
  const dragOriginRef = useRef<{
    x: number;
    y: number;
    panX: number;
    panY: number;
    pointerType: string;
  } | null>(null);
  const pinchStartRef = useRef<{
    distance: number;
    zoom: number;
    panX: number;
    panY: number;
    midX: number;
    midY: number;
  } | null>(null);
  const didDragRef = useRef(false);
  const lastTapRef = useRef<{ time: number; x: number; y: number } | null>(null);

  const inlinePdfSupported = useMemo(() => supportsInlinePdfViewer(), []);

  const revokeAllUrls = useCallback(() => {
    for (const url of objectUrlsRef.current.values()) {
      URL.revokeObjectURL(url);
    }
    objectUrlsRef.current.clear();
    inFlightRef.current.clear();
  }, []);

  // Revoke all blob URLs when Portal unmounts (after close animation) or component unmounts.
  useEffect(() => revokeAllUrls, [revokeAllUrls]);

  const resetView = useCallback(() => {
    setZoom(1);
    setPan({ x: 0, y: 0 });
    setRotation(0);
    setIsInteracting(false);
    pointersRef.current.clear();
    dragOriginRef.current = null;
    pinchStartRef.current = null;
  }, []);

  const selectIndex = useCallback(
    (next: number) => {
      const bounded = Math.max(0, Math.min(next, items.length - 1));
      if (bounded === safeIndex) return;
      resetView();
      setImageReady(false);
      setActiveIndex(bounded);
    },
    [items.length, resetView, safeIndex, setActiveIndex],
  );

  // Load current item blob (or reuse cachedBlob / already loaded object URL).
  useEffect(() => {
    if (!open || !current) return;
    if (objectUrlsRef.current.has(current.id)) return;
    if (inFlightRef.current.has(current.id)) return;

    let cancelled = false;
    inFlightRef.current.add(current.id);

    const resolveBlob = current.cachedBlob
      ? Promise.resolve(current.cachedBlob)
      : current.load();

    void resolveBlob
      .then((blob) => {
        inFlightRef.current.delete(current.id);
        if (cancelled) return;
        const url = URL.createObjectURL(blob);
        objectUrlsRef.current.set(current.id, url);
        setErrors((prev) => {
          if (!prev[current.id]) return prev;
          const next = { ...prev };
          delete next[current.id];
          return next;
        });
        setAssets((prev) => ({
          ...prev,
          [current.id]: {
            url,
            size: blob.size,
            mimeType: inferAttachmentMimeType(current.name, blob.type || current.mimeType),
          },
        }));
      })
      .catch(() => {
        inFlightRef.current.delete(current.id);
        if (cancelled) return;
        setErrors((prev) => ({ ...prev, [current.id]: true }));
      });

    return () => {
      cancelled = true;
    };
  }, [open, current, retryToken]);

  // Also load thumbnails for other image items in the bottom strip when multiple items exist.
  useEffect(() => {
    if (!open || items.length < 2) return;
    let cancelled = false;
    for (const item of items) {
      if (!isImageAttachment(item.name, item.mimeType)) continue;
      if (objectUrlsRef.current.has(item.id) || inFlightRef.current.has(item.id)) continue;
      inFlightRef.current.add(item.id);
      const promise = item.cachedBlob ? Promise.resolve(item.cachedBlob) : item.load();
      void promise
        .then((blob) => {
          inFlightRef.current.delete(item.id);
          if (cancelled) return;
          if (objectUrlsRef.current.has(item.id)) return;
          const url = URL.createObjectURL(blob);
          objectUrlsRef.current.set(item.id, url);
          setAssets((prev) => ({
            ...prev,
            [item.id]: {
              url,
              size: blob.size,
              mimeType: inferAttachmentMimeType(item.name, blob.type || item.mimeType),
            },
          }));
        })
        .catch(() => {
          inFlightRef.current.delete(item.id);
        });
    }
    return () => {
      cancelled = true;
    };
  }, [open, items]);

  const activeAsset = current ? assets[current.id] : undefined;
  const activeError = current ? Boolean(errors[current.id]) : false;
  const activeMime = current
    ? inferAttachmentMimeType(current.name, activeAsset?.mimeType || current.mimeType)
    : "";
  const isImage = current ? isImageAttachment(current.name, activeMime) : false;
  const isPdf = current ? isPdfAttachment(current.name, activeMime) : false;
  const sizeBytes = current?.sizeBytes ?? activeAsset?.size;
  const formattedSize =
    sizeBytes != null && sizeBytes > 0 ? formatAttachmentSize(sizeBytes, locale) : null;

  const zoomAtPoint = useCallback(
    (nextZoomRaw: number, clientX?: number, clientY?: number) => {
      const nextZoom = clampZoom(nextZoomRaw);
      if (nextZoom <= 1) {
        setZoom(nextZoom);
        setPan({ x: 0, y: 0 });
        return;
      }
      const stage = stageRef.current;
      if (!stage || clientX === undefined || clientY === undefined) {
        setZoom(nextZoom);
        return;
      }
      const rect = stage.getBoundingClientRect();
      const cx = clientX - (rect.left + rect.width / 2);
      const cy = clientY - (rect.top + rect.height / 2);
      setZoom((prevZoom) => {
        const ratio = nextZoom / prevZoom;
        setPan((prevPan) => ({
          x: cx - (cx - prevPan.x) * ratio,
          y: cy - (cy - prevPan.y) * ratio,
        }));
        return nextZoom;
      });
    },
    [],
  );

  const handleZoomIn = useCallback(() => {
    setIsInteracting(false);
    zoomAtPoint(zoom * ZOOM_FACTOR);
  }, [zoom, zoomAtPoint]);

  const handleZoomOut = useCallback(() => {
    setIsInteracting(false);
    zoomAtPoint(zoom / ZOOM_FACTOR);
  }, [zoom, zoomAtPoint]);

  const handleResetZoom = useCallback(() => {
    setIsInteracting(false);
    setZoom(1);
    setPan({ x: 0, y: 0 });
  }, []);

  const handleRotate = useCallback(() => {
    setIsInteracting(false);
    setRotation((prev) => (prev + 90) % 360);
  }, []);

  const handleRetry = useCallback(() => {
    if (!current) return;
    setErrors((prev) => {
      const next = { ...prev };
      delete next[current.id];
      return next;
    });
    setRetryToken((n) => n + 1);
  }, [current]);

  const handleDownload = useCallback(async () => {
    if (!current) return;
    const existingUrl = objectUrlsRef.current.get(current.id);
    if (existingUrl) {
      triggerBlobDownload(existingUrl, current.name);
      return;
    }
    try {
      const blob = current.cachedBlob ?? (await current.load());
      const tempUrl = URL.createObjectURL(blob);
      try {
        triggerBlobDownload(tempUrl, current.name);
      } finally {
        window.setTimeout(() => URL.revokeObjectURL(tempUrl), 0);
      }
    } catch {
      setErrors((prev) => ({ ...prev, [current.id]: true }));
    }
  }, [current]);

  const handleOpenNewTab = useCallback(async () => {
    if (!current) return;
    const existingUrl = objectUrlsRef.current.get(current.id);
    if (existingUrl) {
      window.open(existingUrl, "_blank", "noopener,noreferrer");
      return;
    }
    try {
      const blob = current.cachedBlob ?? (await current.load());
      const url = URL.createObjectURL(blob);
      objectUrlsRef.current.set(current.id, url);
      setAssets((prev) => ({
        ...prev,
        [current.id]: {
          url,
          size: blob.size,
          mimeType: inferAttachmentMimeType(current.name, blob.type || current.mimeType),
        },
      }));
      window.open(url, "_blank", "noopener,noreferrer");
    } catch {
      setErrors((prev) => ({ ...prev, [current.id]: true }));
    }
  }, [current]);

  const handleKeyDown = useCallback(
    (event: KeyboardEvent<HTMLDivElement>) => {
      if (event.metaKey || event.ctrlKey || event.altKey) return;
      if (event.key === "ArrowLeft" && hasMultiple && safeIndex > 0) {
        event.preventDefault();
        selectIndex(safeIndex - 1);
        return;
      }
      if (event.key === "ArrowRight" && hasMultiple && safeIndex < items.length - 1) {
        event.preventDefault();
        selectIndex(safeIndex + 1);
        return;
      }
      if (!isImage || !activeAsset) return;
      if (event.key === "+" || event.key === "=") {
        event.preventDefault();
        handleZoomIn();
      } else if (event.key === "-" || event.key === "_") {
        event.preventDefault();
        handleZoomOut();
      } else if (event.key === "0") {
        event.preventDefault();
        handleResetZoom();
      }
    },
    [
      activeAsset,
      handleResetZoom,
      handleZoomIn,
      handleZoomOut,
      hasMultiple,
      isImage,
      items.length,
      safeIndex,
      selectIndex,
    ],
  );

  const handleWheel = useCallback(
    (event: WheelEvent<HTMLDivElement>) => {
      if (!isImage || !activeAsset) return;
      event.preventDefault();
      setIsInteracting(true);
      const factor = event.deltaY < 0 ? 1.15 : 1 / 1.15;
      zoomAtPoint(zoom * factor, event.clientX, event.clientY);
    },
    [activeAsset, isImage, zoom, zoomAtPoint],
  );

  const handleImageDoubleClick = useCallback(
    (event: MouseEvent<HTMLImageElement>) => {
      event.stopPropagation();
      setIsInteracting(false);
      if (zoom > 1.05) {
        setZoom(1);
        setPan({ x: 0, y: 0 });
      } else {
        zoomAtPoint(2, event.clientX, event.clientY);
      }
    },
    [zoom, zoomAtPoint],
  );

  const handlePointerDown = useCallback(
    (event: PointerEvent<HTMLDivElement>) => {
      if (!isImage || !activeAsset) return;
      if (event.button !== 0 && event.pointerType === "mouse") return;
      pointersRef.current.set(event.pointerId, { x: event.clientX, y: event.clientY });
      didDragRef.current = false;

      if (pointersRef.current.size === 2) {
        const [p1, p2] = Array.from(pointersRef.current.values());
        if (p1 && p2) {
          const distance = Math.hypot(p2.x - p1.x, p2.y - p1.y);
          pinchStartRef.current = {
            distance: Math.max(distance, 1),
            zoom,
            panX: pan.x,
            panY: pan.y,
            midX: (p1.x + p2.x) / 2,
            midY: (p1.y + p2.y) / 2,
          };
          dragOriginRef.current = null;
          setIsInteracting(true);
        }
        return;
      }

      if (pointersRef.current.size === 1) {
        // Detect double-tap on touch devices
        if (event.pointerType === "touch") {
          const now = Date.now();
          const last = lastTapRef.current;
          if (
            last &&
            now - last.time < DOUBLE_TAP_MS &&
            Math.hypot(event.clientX - last.x, event.clientY - last.y) < 36
          ) {
            lastTapRef.current = null;
            setIsInteracting(false);
            if (zoom > 1.05) {
              setZoom(1);
              setPan({ x: 0, y: 0 });
            } else {
              zoomAtPoint(2, event.clientX, event.clientY);
            }
            return;
          }
          lastTapRef.current = { time: now, x: event.clientX, y: event.clientY };
        }

        dragOriginRef.current = {
          x: event.clientX,
          y: event.clientY,
          panX: pan.x,
          panY: pan.y,
          pointerType: event.pointerType,
        };
        if (zoom > 1) {
          event.currentTarget.setPointerCapture?.(event.pointerId);
          setIsInteracting(true);
        }
      }
    },
    [activeAsset, isImage, pan.x, pan.y, zoom, zoomAtPoint],
  );

  const handlePointerMove = useCallback(
    (event: PointerEvent<HTMLDivElement>) => {
      if (!pointersRef.current.has(event.pointerId)) return;
      pointersRef.current.set(event.pointerId, { x: event.clientX, y: event.clientY });

      if (pointersRef.current.size === 2 && pinchStartRef.current) {
        const [p1, p2] = Array.from(pointersRef.current.values());
        if (p1 && p2) {
          const distance = Math.hypot(p2.x - p1.x, p2.y - p1.y);
          const pinch = pinchStartRef.current;
          const nextZoom = clampZoom((pinch.zoom * distance) / pinch.distance);
          setZoom(nextZoom);
          if (nextZoom <= 1) {
            setPan({ x: 0, y: 0 });
          } else {
            const stage = stageRef.current;
            const rect = stage?.getBoundingClientRect();
            const midX = (p1.x + p2.x) / 2;
            const midY = (p1.y + p2.y) / 2;
            if (rect) {
              const cx = pinch.midX - (rect.left + rect.width / 2);
              const cy = pinch.midY - (rect.top + rect.height / 2);
              const ratio = nextZoom / pinch.zoom;
              setPan({
                x: cx - (cx - pinch.panX) * ratio + (midX - pinch.midX),
                y: cy - (cy - pinch.panY) * ratio + (midY - pinch.midY),
              });
            }
          }
          didDragRef.current = true;
        }
        return;
      }

      const origin = dragOriginRef.current;
      if (origin && zoom > 1) {
        const dx = event.clientX - origin.x;
        const dy = event.clientY - origin.y;
        if (Math.hypot(dx, dy) > 4) didDragRef.current = true;
        setPan({ x: origin.panX + dx, y: origin.panY + dy });
      }
    },
    [zoom],
  );

  const handlePointerEnd = useCallback(
    (event: PointerEvent<HTMLDivElement>) => {
      const origin = dragOriginRef.current;
      if (
        origin &&
        origin.pointerType === "touch" &&
        pointersRef.current.size === 1 &&
        zoom <= 1.01 &&
        hasMultiple
      ) {
        const dx = event.clientX - origin.x;
        const dy = event.clientY - origin.y;
        if (Math.abs(dx) >= SWIPE_THRESHOLD_PX && Math.abs(dx) > Math.abs(dy) * 1.4) {
          didDragRef.current = true;
          if (dx > 0 && safeIndex > 0) selectIndex(safeIndex - 1);
          else if (dx < 0 && safeIndex < items.length - 1) selectIndex(safeIndex + 1);
        }
      }

      pointersRef.current.delete(event.pointerId);
      if (pointersRef.current.size < 2) pinchStartRef.current = null;
      if (pointersRef.current.size === 0) {
        dragOriginRef.current = null;
        setIsInteracting(false);
      }
    },
    [hasMultiple, items.length, safeIndex, selectIndex, zoom],
  );

  const handleStageBackdropClick = useCallback(
    (event: MouseEvent<HTMLDivElement>) => {
      if (didDragRef.current) {
        didDragRef.current = false;
        return;
      }
      if (event.target === event.currentTarget) {
        onOpenChange(false);
      }
    },
    [onOpenChange],
  );

  if (!current) return null;

  const sublineParts = [
    formattedSize,
    hasMultiple ? labels.counter(safeIndex + 1, items.length) : null,
  ].filter(Boolean);

  const zoomPercent = `${Math.round(zoom * 100)}%`;

  return (
    <>
      <DialogPrimitive.Overlay
        data-slot="attachment-preview-overlay"
        className={cn(
          "fixed inset-0 z-50 bg-lightbox-backdrop backdrop-blur-sm",
          "data-[state=open]:animate-lightbox-backdrop-in data-[state=closed]:animate-lightbox-backdrop-out",
        )}
      />
      <DialogPrimitive.Content
        data-slot="attachment-preview-content"
        onKeyDown={handleKeyDown}
        className={cn(
          "fixed inset-0 z-50 flex flex-col text-lightbox-fg outline-none",
          "motion-safe:data-[state=open]:animate-lightbox-content-in motion-safe:data-[state=closed]:animate-lightbox-content-out",
          "motion-reduce:data-[state=open]:animate-lightbox-backdrop-in motion-reduce:data-[state=closed]:animate-lightbox-backdrop-out",
        )}
        {...returnFocusProps}
      >
        <DialogPrimitive.Description className="sr-only">
          {sublineParts.length > 0 ? `${current.name} — ${sublineParts.join(" · ")}` : current.name}
        </DialogPrimitive.Description>

        {/* Top floating bar */}
        <header
          onClick={(e) => e.stopPropagation()}
          className="relative z-20 flex items-center justify-between gap-3 bg-gradient-to-b from-black/75 via-black/45 to-transparent px-3 py-3 sm:px-5"
        >
          <div className="flex min-w-0 flex-1 items-center gap-3">
            <span
              aria-hidden
              className="grid size-9 shrink-0 place-items-center rounded-full bg-white/10 text-lightbox-fg"
            >
              {isImage ? <FileImage className="size-4.5" /> : <FileText className="size-4.5" />}
            </span>
            <div className="min-w-0 flex-1">
              <DialogPrimitive.Title
                title={current.name}
                className="truncate text-label font-semibold text-lightbox-fg"
              >
                {current.name}
              </DialogPrimitive.Title>
              {sublineParts.length > 0 && (
                <p className="truncate text-caption text-lightbox-fg/70 tabular-nums">
                  {sublineParts.join(" · ")}
                </p>
              )}
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-1.5 sm:gap-2">
            {/* Desktop-only controls */}
            {isImage && (
              <div className="hidden items-center gap-1.5 sm:flex">
                <Tooltip content={labels.zoomOut}>
                  <button
                    type="button"
                    aria-label={labels.zoomOut}
                    disabled={!activeAsset || zoom <= MIN_ZOOM}
                    onClick={handleZoomOut}
                    className={iconButtonClass}
                  >
                    <Minus aria-hidden className="size-4" />
                  </button>
                </Tooltip>

                <Tooltip content={labels.resetZoom}>
                  <button
                    type="button"
                    aria-label={`${labels.resetZoom} (${zoomPercent})`}
                    disabled={!activeAsset}
                    onClick={handleResetZoom}
                    className={cn(
                      "inline-flex h-10 min-w-14 items-center justify-center rounded-full bg-white/10 px-2.5 text-caption font-semibold text-lightbox-fg tabular-nums transition-colors duration-(--duration-fast) hover:bg-white/20 disabled:pointer-events-none disabled:opacity-40 motion-reduce:transition-none",
                      focusRing,
                    )}
                  >
                    {zoomPercent}
                  </button>
                </Tooltip>

                <Tooltip content={labels.zoomIn}>
                  <button
                    type="button"
                    aria-label={labels.zoomIn}
                    disabled={!activeAsset || zoom >= MAX_ZOOM}
                    onClick={handleZoomIn}
                    className={iconButtonClass}
                  >
                    <Plus aria-hidden className="size-4" />
                  </button>
                </Tooltip>

                <Tooltip content={labels.rotate}>
                  <button
                    type="button"
                    aria-label={labels.rotate}
                    disabled={!activeAsset}
                    onClick={handleRotate}
                    className={iconButtonClass}
                  >
                    <RotateCw aria-hidden className="size-4" />
                  </button>
                </Tooltip>
              </div>
            )}

            <div className="hidden sm:inline-flex">
              <Tooltip content={labels.openInNewTab}>
                <button
                  type="button"
                  aria-label={labels.openInNewTab}
                  onClick={() => void handleOpenNewTab()}
                  className={iconButtonClass}
                >
                  <ExternalLink aria-hidden className="size-4" />
                </button>
              </Tooltip>
            </div>

            {/* Mobile overflow menu (<640px) */}
            <div className="sm:hidden">
              <DropdownMenu>
                <DropdownMenuTrigger asChild>
                  <button
                    type="button"
                    aria-label={labels.moreActions}
                    className={iconButtonClass}
                  >
                    <MoreHorizontal aria-hidden className="size-4.5" />
                  </button>
                </DropdownMenuTrigger>
                <DropdownMenuContent align="end" className="z-60 min-w-44">
                  {isImage && (
                    <>
                      <DropdownMenuItem
                        disabled={!activeAsset || zoom >= MAX_ZOOM}
                        onSelect={handleZoomIn}
                      >
                        <Plus aria-hidden />
                        {labels.zoomIn}
                      </DropdownMenuItem>
                      <DropdownMenuItem
                        disabled={!activeAsset || zoom <= MIN_ZOOM}
                        onSelect={handleZoomOut}
                      >
                        <Minus aria-hidden />
                        {labels.zoomOut}
                      </DropdownMenuItem>
                      <DropdownMenuItem disabled={!activeAsset} onSelect={handleResetZoom}>
                        {labels.resetZoom} ({zoomPercent})
                      </DropdownMenuItem>
                      <DropdownMenuItem disabled={!activeAsset} onSelect={handleRotate}>
                        <RotateCw aria-hidden />
                        {labels.rotate}
                      </DropdownMenuItem>
                      <DropdownMenuSeparator />
                    </>
                  )}
                  <DropdownMenuItem onSelect={() => void handleOpenNewTab()}>
                    <ExternalLink aria-hidden />
                    {labels.openInNewTab}
                  </DropdownMenuItem>
                </DropdownMenuContent>
              </DropdownMenu>
            </div>

            <Tooltip content={labels.download}>
              <button
                type="button"
                aria-label={labels.download}
                onClick={() => void handleDownload()}
                className={iconButtonClass}
              >
                <Download aria-hidden className="size-4" />
              </button>
            </Tooltip>

            <Tooltip content={labels.close}>
              <DialogPrimitive.Close aria-label={labels.close} className={iconButtonClass}>
                <X aria-hidden className="size-4.5" />
              </DialogPrimitive.Close>
            </Tooltip>
          </div>
        </header>

        {/* Main stage */}
        <div
          ref={stageRef}
          data-slot="attachment-preview-stage"
          onClick={handleStageBackdropClick}
          onWheel={handleWheel}
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={handlePointerEnd}
          onPointerCancel={handlePointerEnd}
          className={cn(
            "relative flex min-h-0 flex-1 items-center justify-center overflow-hidden p-6 select-none",
            isImage && activeAsset ? "touch-none" : undefined,
          )}
        >
          {/* Desktop Prev / Next arrows when multiple attachments */}
          {hasMultiple && (
            <>
              <button
                type="button"
                aria-label={labels.previous}
                disabled={safeIndex <= 0}
                onClick={(e) => {
                  e.stopPropagation();
                  selectIndex(safeIndex - 1);
                }}
                className={cn(
                  "absolute left-4 z-20 hidden size-12 items-center justify-center rounded-full bg-white/10 text-lightbox-fg backdrop-blur-sm transition-colors duration-(--duration-fast) hover:bg-white/20 disabled:pointer-events-none disabled:opacity-30 sm:inline-flex motion-reduce:transition-none",
                  focusRing,
                )}
              >
                <ChevronLeft aria-hidden className="size-6" />
              </button>

              <button
                type="button"
                aria-label={labels.next}
                disabled={safeIndex >= items.length - 1}
                onClick={(e) => {
                  e.stopPropagation();
                  selectIndex(safeIndex + 1);
                }}
                className={cn(
                  "absolute right-4 z-20 hidden size-12 items-center justify-center rounded-full bg-white/10 text-lightbox-fg backdrop-blur-sm transition-colors duration-(--duration-fast) hover:bg-white/20 disabled:pointer-events-none disabled:opacity-30 sm:inline-flex motion-reduce:transition-none",
                  focusRing,
                )}
              >
                <ChevronRight aria-hidden className="size-6" />
              </button>
            </>
          )}

          {activeError ? (
            <div
              role="alert"
              onClick={(e) => e.stopPropagation()}
              className="flex max-w-sm flex-col items-center gap-4 rounded-xl border border-white/15 bg-white/10 px-6 py-7 text-center backdrop-blur-md"
            >
              <div
                aria-hidden
                className="grid size-12 place-items-center rounded-full bg-warning/20 text-warning"
              >
                <AlertTriangle className="size-6" />
              </div>
              <p className="text-title font-semibold text-lightbox-fg">{labels.errorTitle}</p>
              <div className="flex flex-wrap items-center justify-center gap-2.5">
                <Button type="button" size="sm" onClick={handleRetry}>
                  <RotateCw aria-hidden className="size-4" />
                  {labels.retry}
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => void handleDownload()}
                >
                  <Download aria-hidden className="size-4" />
                  {labels.download}
                </Button>
              </div>
            </div>
          ) : !activeAsset ? (
            <div
              role="status"
              aria-busy="true"
              aria-label={labels.loading}
              onClick={(e) => e.stopPropagation()}
              className="relative flex h-64 w-80 max-w-[82vw] items-center justify-center"
            >
              <Skeleton className="size-full rounded-xl bg-white/10" />
              <Loader2
                aria-hidden
                className="absolute size-7 animate-spin text-lightbox-fg/80 motion-reduce:animate-none"
              />
            </div>
          ) : isImage ? (
            <div
              onClick={(e) => e.stopPropagation()}
              className="relative flex max-h-full max-w-full items-center justify-center"
            >
              {!imageReady && (
                <div
                  aria-hidden
                  className="pointer-events-none absolute inset-0 flex items-center justify-center"
                >
                  <Skeleton className="h-64 w-80 max-w-[80vw] rounded-xl bg-white/10" />
                </div>
              )}
              <img
                key={current.id}
                ref={(el) => {
                  if (el && el.complete && el.naturalWidth > 0) {
                    applyImageInk(el);
                    setImageReady(true);
                  }
                }}
                src={activeAsset.url}
                alt={current.name}
                draggable={false}
                onLoad={(e) => {
                  applyImageInk(e.currentTarget);
                  setImageReady(true);
                }}
                onDoubleClick={handleImageDoubleClick}
                style={{
                  transform: `translate3d(${pan.x}px, ${pan.y}px, 0) scale(${zoom}) rotate(${rotation}deg)`,
                }}
                className={cn(
                  "max-h-[calc(100dvh-7.5rem)] max-w-[calc(100vw-3rem)] object-contain will-change-transform",
                  "data-[ink=dark]:rounded-sm data-[ink=dark]:bg-image-plate data-[ink=dark]:p-2 data-[ink=mixed]:rounded-sm data-[ink=mixed]:bg-image-plate data-[ink=mixed]:p-2",
                  hasMultiple && "max-h-[calc(100dvh-12.5rem)]",
                  zoom > 1 ? (isInteracting ? "cursor-grabbing" : "cursor-grab") : "cursor-zoom-in",
                  isInteracting
                    ? "transition-none"
                    : "transition-[transform,opacity] duration-(--duration-base) ease-(--ease-out) motion-reduce:transition-opacity",
                  imageReady ? "opacity-100" : "opacity-0",
                )}
              />
            </div>
          ) : isPdf && inlinePdfSupported ? (
            <div
              onClick={(e) => e.stopPropagation()}
              className={cn(
                "w-full max-w-[1100px] overflow-hidden rounded-lg bg-image-plate shadow-xl",
                hasMultiple ? "h-[calc(100dvh-11rem)]" : "h-[calc(100dvh-6rem)]",
              )}
            >
              <iframe
                key={current.id}
                src={activeAsset.url}
                title={current.name}
                className="size-full border-0"
              />
            </div>
          ) : (
            <div
              onClick={(e) => e.stopPropagation()}
              className="flex max-w-sm flex-col items-center gap-4 rounded-xl border border-white/15 bg-white/10 px-6 py-7 text-center backdrop-blur-md"
            >
              <div
                aria-hidden
                className="grid size-14 place-items-center rounded-xl bg-danger-bg text-danger"
              >
                <FileText className="size-7" />
              </div>
              <div className="space-y-1">
                <p className="text-title font-semibold break-words text-lightbox-fg">
                  {current.name}
                </p>
                {formattedSize && (
                  <p className="text-caption text-lightbox-fg/70 tabular-nums">
                    {labels.pdfLabel} · {formattedSize}
                  </p>
                )}
                <p className="text-caption text-lightbox-fg/75">{labels.pdfFallbackHint}</p>
              </div>
              <div className="flex flex-wrap items-center justify-center gap-2.5">
                <Button type="button" size="sm" onClick={() => void handleOpenNewTab()}>
                  <ExternalLink aria-hidden className="size-4" />
                  {labels.openInNewTab}
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => void handleDownload()}
                >
                  <Download aria-hidden className="size-4" />
                  {labels.download}
                </Button>
              </div>
            </div>
          )}
        </div>

        {/* Bottom thumbnail strip (only when >= 2 files) */}
        {hasMultiple && (
          <nav
            aria-label={labels.thumbnailListLabel}
            onClick={(e) => e.stopPropagation()}
            className="relative z-20 overflow-x-auto bg-gradient-to-t from-black/75 via-black/45 to-transparent px-4 py-3"
          >
            <div className="mx-auto flex w-fit items-center gap-2">
            {items.map((item, idx) => {
              const isActive = idx === safeIndex;
              const itemIsImage = isImageAttachment(item.name, item.mimeType);
              const thumbAsset = assets[item.id];
              return (
                <button
                  key={item.id}
                  type="button"
                  aria-label={item.name}
                  aria-current={isActive ? "true" : undefined}
                  title={item.name}
                  onClick={() => selectIndex(idx)}
                  className={cn(
                    "relative flex size-16 shrink-0 items-center justify-center overflow-hidden rounded-sm border-2 bg-white/10 transition-all duration-(--duration-fast) motion-reduce:transition-none",
                    isActive
                      ? "border-primary-fill ring-2 ring-primary-fill/50"
                      : "border-transparent opacity-65 hover:opacity-100",
                    focusRing,
                  )}
                >
                  {itemIsImage && thumbAsset ? (
                    <img
                      src={thumbAsset.url}
                      alt=""
                      ref={(el) => {
                        if (el && el.complete && el.naturalWidth > 0) applyImageInk(el);
                      }}
                      onLoad={(e) => {
                        applyImageInk(e.currentTarget);
                      }}
                      className="size-full object-cover data-[ink=dark]:bg-image-plate data-[ink=mixed]:bg-image-plate"
                    />
                  ) : itemIsImage ? (
                    <FileImage aria-hidden className="size-6 text-lightbox-fg/75" />
                  ) : (
                    <span className="flex flex-col items-center gap-0.5 text-lightbox-fg">
                      <FileText aria-hidden className="size-5 text-danger" />
                      <span className="text-caption leading-none font-semibold">
                        {labels.pdfLabel}
                      </span>
                    </span>
                  )}
                </button>
              );
            })}
            </div>
          </nav>
        )}
      </DialogPrimitive.Content>
    </>
  );
}

export function AttachmentPreviewDialog({
  open,
  onOpenChange,
  items: itemsProp,
  index,
  onIndexChange,
  name,
  mimeType,
  sizeBytes,
  load,
  locale: localeProp,
  labels,
}: AttachmentPreviewDialogProps) {
  const contextLocale = useUiLocale();
  const contextStrings = useUiStrings();
  const locale = localeProp ?? contextLocale;
  const baseLabels = localeProp
    ? UI_STRINGS_BY_LOCALE[localeProp].attachmentPreview
    : contextStrings.attachmentPreview;

  const resolvedLabels: AttachmentPreviewLabels = {
    loading: labels?.loading ?? baseLabels.loading,
    errorTitle: labels?.errorTitle ?? baseLabels.errorTitle,
    retry: labels?.retry ?? baseLabels.retry,
    download: labels?.download ?? baseLabels.download,
    openInNewTab: labels?.openInNewTab ?? baseLabels.openInNewTab,
    close: labels?.close ?? baseLabels.close,
    zoomIn: labels?.zoomIn ?? baseLabels.zoomIn,
    zoomOut: labels?.zoomOut ?? baseLabels.zoomOut,
    resetZoom: labels?.resetZoom ?? baseLabels.resetZoom,
    rotate: labels?.rotate ?? baseLabels.rotate,
    previous: labels?.previous ?? baseLabels.previous,
    next: labels?.next ?? baseLabels.next,
    moreActions: labels?.moreActions ?? baseLabels.moreActions,
    pdfFallbackHint: labels?.pdfFallbackHint ?? baseLabels.pdfFallbackHint,
    thumbnailListLabel: labels?.thumbnailListLabel ?? baseLabels.thumbnailListLabel,
    counter: labels?.counter ?? baseLabels.counter,
    pdfLabel: labels?.pdfLabel ?? baseLabels.pdfLabel,
  };

  const normalizedItems = useMemo<readonly AttachmentPreviewItem[]>(() => {
    if (itemsProp && itemsProp.length > 0) return itemsProp;
    if (name && load) {
      return [{ id: name, name, mimeType, sizeBytes, load }];
    }
    return [];
  }, [itemsProp, load, mimeType, name, sizeBytes]);

  const [internalIndex, setInternalIndex] = useState(index ?? 0);
  const activeIndex = index ?? internalIndex;
  const setActiveIndex = useCallback(
    (next: number) => {
      if (onIndexChange) onIndexChange(next);
      else setInternalIndex(next);
    },
    [onIndexChange],
  );

  const returnFocus = useReturnFocusRoot(open);

  return (
    <ReturnFocusContext.Provider value={returnFocus}>
      <DialogPrimitive.Root open={open && normalizedItems.length > 0} onOpenChange={onOpenChange}>
        <DialogPrimitive.Portal>
          <PreviewContent
            open={open && normalizedItems.length > 0}
            onOpenChange={onOpenChange}
            items={normalizedItems}
            activeIndex={activeIndex}
            setActiveIndex={setActiveIndex}
            locale={locale}
            labels={resolvedLabels}
          />
        </DialogPrimitive.Portal>
      </DialogPrimitive.Root>
    </ReturnFocusContext.Provider>
  );
}
