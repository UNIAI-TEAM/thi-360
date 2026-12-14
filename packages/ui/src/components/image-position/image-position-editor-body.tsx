"use client";

import { AlertCircle, Check, Crosshair, Info, Move } from "lucide-react";
import {
  type KeyboardEvent,
  type PointerEvent,
  type ReactNode,
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { cn } from "../../lib/cn";
import { focusRing } from "../../lib/styles";
import { Button } from "../button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "../dialog";
import { type FrameSpec, KEY_STEP_COARSE, KEY_STEP_FINE } from "./constants";
import { type ImagePositionEditorMessages, useImagePositionMessages } from "./messages";
import {
  type ArrowKey,
  DEFAULT_FOCUS_POINT,
  drag,
  type FocusAxis,
  type FocusPoint,
  focusToObjectPosition,
  keyStep,
  normalizeFocus,
  overflow,
  type Overflow2D,
  roundFocus,
  sliderKeyStep,
} from "./position-math";

export interface ImagePositionEditorBodyProps {
  open: boolean;
  src: string;
  frame: FrameSpec;
  previews: FrameSpec[];
  value: FocusPoint | null;
  onSave: (point: FocusPoint) => void | Promise<void>;
  onCancel: () => void;
  saving?: boolean;
  title?: string;
  description?: string;
  error?: ReactNode;
  lockedNotice?: ReactNode;
  imageAlt?: string;
  messages?: Partial<ImagePositionEditorMessages>;
  returnFocusTo?: HTMLElement | null;
}

const ZERO_OVERFLOW: Overflow2D = { dx: 0, dy: 0 };

const RULE_OF_THIRDS_GRID_STYLE = {
  backgroundImage: [
    "linear-gradient(to right, transparent calc(33.333% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(33.333% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(33.333% + 0.5px), transparent calc(33.333% + 0.5px), transparent calc(66.666% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(66.666% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(66.666% + 0.5px), transparent calc(66.666% + 0.5px))",
    "linear-gradient(to bottom, transparent calc(33.333% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(33.333% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(33.333% + 0.5px), transparent calc(33.333% + 0.5px), transparent calc(66.666% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(66.666% - 0.5px), color-mix(in srgb, var(--color-surface) 55%, transparent) calc(66.666% + 0.5px), transparent calc(66.666% + 0.5px))",
  ].join(", "),
} as const;

const CIRCLE_MASK_STYLE = {
  background: "radial-gradient(circle closest-side, transparent calc(100% - 1px), var(--color-overlay) 100%)",
} as const;

const CIRCLE_RING_STYLE = {
  boxShadow: "inset 0 0 0 2px var(--color-surface)",
} as const;

function isArrowKey(key: string): key is ArrowKey {
  return key === "ArrowLeft" || key === "ArrowRight" || key === "ArrowUp" || key === "ArrowDown";
}

function measureFrameOverflow(
  spec: FrameSpec,
  frameEl: HTMLElement | null,
  imgEl: HTMLImageElement | null,
): { loaded: boolean; value: Overflow2D } {
  if (!imgEl || !frameEl) return { loaded: false, value: ZERO_OVERFLOW };
  const nw = imgEl.naturalWidth;
  const nh = imgEl.naturalHeight;
  if (nw <= 0 || nh <= 0) return { loaded: false, value: ZERO_OVERFLOW };

  const imgRect = imgEl.getBoundingClientRect();
  const frameRect = imgRect.width > 0 && imgRect.height > 0 ? imgRect : frameEl.getBoundingClientRect();
  const fw = frameRect.width > 0 ? frameRect.width : (spec.sizePx ?? 320);
  const fh = frameRect.height > 0 ? frameRect.height : fw / spec.aspect;
  return {
    loaded: true,
    value: overflow({ width: nw, height: nh }, { width: fw, height: fh }),
  };
}

export default function ImagePositionEditorBody({
  open,
  src,
  frame,
  previews,
  value,
  onSave,
  onCancel,
  saving = false,
  title,
  description,
  error,
  lockedNotice,
  imageAlt,
  messages: messageOverrides,
  returnFocusTo,
}: ImagePositionEditorBodyProps) {
  const allMessages = useImagePositionMessages();
  const m = useMemo(
    () => (messageOverrides ? { ...allMessages.editor, ...messageOverrides } : allMessages.editor),
    [allMessages.editor, messageOverrides],
  );

  const sliderXId = useId();
  const sliderYId = useId();
  const noticeId = useId();

  const [focus, setFocus] = useState<FocusPoint>(() => normalizeFocus(value));
  const focusRef = useRef<FocusPoint>(focus);
  focusRef.current = focus;

  const [pendingSave, setPendingSave] = useState(false);
  const [draggingFrameId, setDraggingFrameId] = useState<string | null>(null);
  const [announcement, setAnnouncement] = useState("");
  const [imageLoaded, setImageLoaded] = useState(false);
  const [overflowById, setOverflowById] = useState<Record<string, Overflow2D>>({});

  const mainFrameRef = useRef<HTMLDivElement | null>(null);
  const frameElsRef = useRef<Map<string, HTMLElement>>(new Map());
  const imgElsRef = useRef<Map<string, HTMLImageElement>>(new Map());
  const dragStateRef = useRef<{ frameId: string; pointerId: number; lastX: number; lastY: number } | null>(
    null,
  );
  const saveInFlightRef = useRef(false);

  const isCircle = frame.shape === "circle";
  const busy = saving || pendingSave;
  const locked = Boolean(lockedNotice);
  const controlsDisabled = busy || locked;

  const interactiveSpecs = useMemo(() => {
    const list: FrameSpec[] = [frame];
    for (const pv of previews) {
      if (pv.interactive !== false) {
        list.push(pv);
      }
    }
    return list;
  }, [frame, previews]);

  const valueRef = useRef<FocusPoint | null>(value);
  valueRef.current = value;
  const sessionSrcRef = useRef<string | null>(open ? src : null);

  useEffect(() => {
    if (!open) {
      sessionSrcRef.current = null;
      return;
    }
    if (sessionSrcRef.current !== src) {
      sessionSrcRef.current = src;
      const initial = normalizeFocus(valueRef.current);
      focusRef.current = initial;
      setFocus(initial);
      setAnnouncement("");
    }
  }, [open, src]);

  const recomputeOverflows = useCallback(() => {
    let anyLoaded = false;
    const next: Record<string, Overflow2D> = {};
    for (const spec of interactiveSpecs) {
      const frameEl = frameElsRef.current.get(spec.id) ?? null;
      const imgEl = imgElsRef.current.get(spec.id) ?? null;
      const measured = measureFrameOverflow(spec, frameEl, imgEl);
      if (measured.loaded) anyLoaded = true;
      next[spec.id] = measured.value;
    }
    setImageLoaded(anyLoaded);
    setOverflowById(next);
  }, [interactiveSpecs]);

  useLayoutEffect(() => {
    if (!open) return;
    recomputeOverflows();
  }, [open, src, recomputeOverflows]);

  useEffect(() => {
    if (!open) return;
    const observer =
      typeof ResizeObserver !== "undefined" ? new ResizeObserver(() => recomputeOverflows()) : null;
    if (observer) {
      for (const el of frameElsRef.current.values()) {
        observer.observe(el);
      }
    }
    window.addEventListener("resize", recomputeOverflows);
    return () => {
      observer?.disconnect();
      window.removeEventListener("resize", recomputeOverflows);
    };
  }, [open, recomputeOverflows]);

  const registerFrame = useCallback(
    (id: string, isMain: boolean) => (el: HTMLDivElement | null) => {
      if (isMain) mainFrameRef.current = el;
      if (el) frameElsRef.current.set(id, el);
      else frameElsRef.current.delete(id);
    },
    [],
  );

  const registerImg = useCallback(
    (id: string) => (el: HTMLImageElement | null) => {
      if (el) imgElsRef.current.set(id, el);
      else imgElsRef.current.delete(id);
    },
    [],
  );

  const axes = useMemo(() => {
    let x = false;
    let y = false;
    for (const spec of interactiveSpecs) {
      const o = overflowById[spec.id];
      if (o && o.dx > 0) x = true;
      if (o && o.dy > 0) y = true;
    }
    return { x, y };
  }, [interactiveSpecs, overflowById]);

  const anyOverflow = axes.x || axes.y;
  const mainOverflow = overflowById[frame.id] ?? ZERO_OVERFLOW;
  const mainMovable = !controlsDisabled && (mainOverflow.dx > 0 || mainOverflow.dy > 0);
  const fitsEveryFrame = imageLoaded && !anyOverflow;

  const movablePreviewLabels = useMemo(() => {
    return previews
      .filter((pv) => {
        const o = overflowById[pv.id];
        return pv.interactive !== false && Boolean(o && (o.dx > 0 || o.dy > 0));
      })
      .map((pv) => pv.label);
  }, [previews, overflowById]);

  const showMainFitsHint =
    imageLoaded && !controlsDisabled && !mainMovable && anyOverflow && movablePreviewLabels.length > 0;

  const isCover16x9VerticalOnly =
    showMainFitsHint &&
    !isCircle &&
    !axes.x &&
    axes.y &&
    previews.some((pv) => pv.id === "storefront") &&
    previews.some((pv) => pv.id === "detail");

  const updateFocus = useCallback(
    (next: FocusPoint, announce = false) => {
      focusRef.current = next;
      setFocus(next);
      if (announce) {
        setAnnouncement(m.announcedPosition(Math.round(next.x * 100), Math.round(next.y * 100)));
      }
    },
    [m],
  );

  const measureCurrentFrame = useCallback((spec: FrameSpec): Overflow2D => {
    const measured = measureFrameOverflow(
      spec,
      frameElsRef.current.get(spec.id) ?? null,
      imgElsRef.current.get(spec.id) ?? null,
    );
    return measured.value;
  }, []);

  const cancelDrag = useCallback(() => {
    const active = dragStateRef.current;
    if (!active) return;
    const frameEl = frameElsRef.current.get(active.frameId);
    if (frameEl?.hasPointerCapture?.(active.pointerId)) {
      frameEl.releasePointerCapture?.(active.pointerId);
    }
    dragStateRef.current = null;
    setDraggingFrameId(null);
  }, []);

  useEffect(() => {
    if (controlsDisabled || !open) {
      cancelDrag();
    }
  }, [controlsDisabled, open, cancelDrag]);

  const handlePointerDown = useCallback(
    (spec: FrameSpec) => (event: PointerEvent<HTMLDivElement>) => {
      if (controlsDisabled || dragStateRef.current) return;
      const o = measureCurrentFrame(spec);
      if (o.dx <= 0 && o.dy <= 0) return;
      dragStateRef.current = {
        frameId: spec.id,
        pointerId: event.pointerId,
        lastX: event.clientX,
        lastY: event.clientY,
      };
      event.currentTarget.setPointerCapture?.(event.pointerId);
      setDraggingFrameId(spec.id);
    },
    [controlsDisabled, measureCurrentFrame],
  );

  const handlePointerMove = useCallback(
    (spec: FrameSpec) => (event: PointerEvent<HTMLDivElement>) => {
      if (controlsDisabled) {
        cancelDrag();
        return;
      }
      const active = dragStateRef.current;
      if (!active || active.frameId !== spec.id || active.pointerId !== event.pointerId) return;
      const o = measureCurrentFrame(spec);
      const next = drag(
        focusRef.current,
        { dx: event.clientX - active.lastX, dy: event.clientY - active.lastY },
        o,
      );
      active.lastX = event.clientX;
      active.lastY = event.clientY;
      updateFocus(next, false);
    },
    [cancelDrag, controlsDisabled, measureCurrentFrame, updateFocus],
  );

  const handlePointerEnd = useCallback(
    (spec: FrameSpec) => (event: PointerEvent<HTMLDivElement>) => {
      const active = dragStateRef.current;
      if (!active || active.frameId !== spec.id || active.pointerId !== event.pointerId) return;
      if (event.currentTarget.hasPointerCapture?.(event.pointerId)) {
        event.currentTarget.releasePointerCapture?.(event.pointerId);
      }
      dragStateRef.current = null;
      setDraggingFrameId(null);
    },
    [],
  );

  const handleFrameKeyDown = useCallback(
    (spec: FrameSpec) => (event: KeyboardEvent<HTMLDivElement>) => {
      if (controlsDisabled || !isArrowKey(event.key)) return;
      const o = measureCurrentFrame(spec);
      if (o.dx <= 0 && o.dy <= 0) return;
      event.preventDefault();
      const step = event.shiftKey ? KEY_STEP_COARSE : KEY_STEP_FINE;
      const next = keyStep(focusRef.current, event.key, o, step);
      updateFocus(next, true);
    },
    [controlsDisabled, measureCurrentFrame, updateFocus],
  );

  const handleSliderKeyDown = useCallback(
    (axis: FocusAxis) => (event: KeyboardEvent<HTMLInputElement>) => {
      if (controlsDisabled) return;
      const nextValue = sliderKeyStep(focusRef.current[axis], event.key);
      if (nextValue === null) return;
      event.preventDefault();
      updateFocus({ ...focusRef.current, [axis]: nextValue }, true);
    },
    [controlsDisabled, updateFocus],
  );

  const handleSliderChange = useCallback(
    (axis: FocusAxis) => (rawValue: number) => {
      if (controlsDisabled) return;
      const normalized = Math.min(1, Math.max(0, rawValue / 100));
      updateFocus({ ...focusRef.current, [axis]: normalized }, true);
    },
    [controlsDisabled, updateFocus],
  );

  const handleCenter = useCallback(() => {
    if (controlsDisabled) return;
    focusRef.current = { ...DEFAULT_FOCUS_POINT };
    setFocus({ ...DEFAULT_FOCUS_POINT });
    setAnnouncement(m.announcedCentered);
  }, [controlsDisabled, m.announcedCentered]);

  const handleSave = useCallback(async () => {
    if (controlsDisabled || saveInFlightRef.current) return;
    cancelDrag();
    saveInFlightRef.current = true;
    const rounded = roundFocus(focusRef.current);
    try {
      const result = onSave(rounded);
      if (result && typeof (result as PromiseLike<void>).then === "function") {
        setPendingSave(true);
        await result;
      }
    } finally {
      saveInFlightRef.current = false;
      setPendingSave(false);
    }
  }, [cancelDrag, controlsDisabled, onSave]);

  const handleRequestClose = useCallback(() => {
    if (busy) return;
    onCancel();
  }, [busy, onCancel]);

  const frameAriaLabel = (spec: FrameSpec, isPreview: boolean, movable: boolean) => {
    const base = isPreview ? m.previewAriaPrefix(spec.label) : spec.label;
    if (busy) return `${base}. ${m.frameSavingSuffix}`;
    if (movable) return `${base}. ${m.frameMovableSuffix}`;
    return `${base}. ${m.frameFitSuffix}`;
  };

  const objectPosition = focusToObjectPosition(focus);
  const xPercent = Math.round(focus.x * 100);
  const yPercent = Math.round(focus.y * 100);

  const resolvedTitle = title ?? (isCircle ? m.avatarTitle : m.coverTitle);
  const resolvedMoveDesc = description ?? (isCircle ? m.avatarDescription : m.coverDescription);
  const activeDescription = busy
    ? m.savingDescription
    : fitsEveryFrame
      ? m.fitDescription
      : resolvedMoveDesc;

  return (
    <Dialog
      open={open}
      onOpenChange={(nextOpen) => {
        if (!nextOpen) handleRequestClose();
      }}
    >
      <DialogContent
        size="lg"
        closeLabel={m.close}
        aria-busy={busy || undefined}
        aria-describedby={locked ? noticeId : undefined}
        onOpenAutoFocus={(event) => {
          if (locked) return;
          if (mainFrameRef.current) {
            event.preventDefault();
            mainFrameRef.current.focus();
          }
        }}
        onCloseAutoFocus={(event) => {
          if (returnFocusTo && returnFocusTo.isConnected) {
            event.preventDefault();
            returnFocusTo.focus();
          }
        }}
        onEscapeKeyDown={(event) => {
          if (busy) event.preventDefault();
        }}
        onPointerDownOutside={(event) => {
          if (busy) event.preventDefault();
        }}
        onInteractOutside={(event) => {
          if (busy) event.preventDefault();
        }}
        className={cn(
          "pointer-coarse:[&>button[aria-label]]:min-h-11 pointer-coarse:[&>button[aria-label]]:min-w-11 pointer-coarse:[&>button[aria-label]]:top-3 pointer-coarse:[&>button[aria-label]]:right-3",
          busy && "[&>button[aria-label]]:pointer-events-none [&>button[aria-label]]:opacity-40",
        )}
      >
        <DialogHeader>
          <DialogTitle>{resolvedTitle}</DialogTitle>
          {!locked && <DialogDescription>{activeDescription}</DialogDescription>}
        </DialogHeader>

        {lockedNotice && (
          <div
            id={noticeId}
            role="alert"
            className="flex items-start gap-2.5 rounded-lg border border-info/30 bg-info-bg px-3.5 py-3 text-body text-info"
          >
            <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
            <span>{lockedNotice}</span>
          </div>
        )}

        {error && !locked && (
          <div
            role="alert"
            className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-body text-danger"
          >
            <AlertCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
            <span>{error}</span>
          </div>
        )}

        <div
          aria-hidden={locked || undefined}
          className={cn(
            "grid grid-cols-1 items-start gap-5",
            isCircle ? "sm:grid-cols-[300px_minmax(0,1fr)] sm:gap-6" : "sm:grid-cols-[minmax(0,1fr)_200px]",
            locked && "pointer-events-none opacity-45",
          )}
        >
          <div className="grid content-start gap-3">
            <div
              ref={registerFrame(frame.id, true)}
              data-focus-frame={frame.id}
              role="group"
              tabIndex={mainMovable ? 0 : -1}
              aria-label={frameAriaLabel(frame, false, mainMovable)}
              onPointerDown={handlePointerDown(frame)}
              onPointerMove={handlePointerMove(frame)}
              onPointerUp={handlePointerEnd(frame)}
              onPointerCancel={handlePointerEnd(frame)}
              onKeyDown={handleFrameKeyDown(frame)}
              style={{
                aspectRatio: String(frame.aspect),
                touchAction: mainMovable ? "none" : "auto",
              }}
              className={cn(
                "relative overflow-hidden rounded-lg select-none",
                isCircle ? "bg-text" : "bg-primary-50",
                mainMovable
                  ? draggingFrameId === frame.id
                    ? "cursor-grabbing"
                    : "cursor-grab"
                  : "cursor-default",
                focusRing,
              )}
            >
              <img
                ref={registerImg(frame.id)}
                src={src}
                alt={imageAlt ?? m.imageAlt}
                draggable={false}
                onLoad={recomputeOverflows}
                style={{ objectPosition }}
                className="pointer-events-none absolute inset-0 block size-full object-cover select-none"
              />
              {isCircle ? (
                <>
                  <div aria-hidden className="pointer-events-none absolute inset-0" style={CIRCLE_MASK_STYLE} />
                  <div
                    aria-hidden
                    className="pointer-events-none absolute inset-0 rounded-full"
                    style={CIRCLE_RING_STYLE}
                  />
                </>
              ) : (
                <>
                  <div
                    aria-hidden
                    className="pointer-events-none absolute inset-0"
                    style={RULE_OF_THIRDS_GRID_STYLE}
                  />
                  {frame.ratioLabel && (
                    <span className="pointer-events-none absolute top-2.5 left-2.5 rounded-full border border-border-strong bg-surface px-2.5 py-0.5 text-caption font-semibold text-text shadow-sm">
                      {m.standardFrameBadge(frame.ratioLabel)}
                    </span>
                  )}
                </>
              )}
              {mainMovable && (
                <span className="pointer-events-none absolute bottom-3 left-1/2 inline-flex -translate-x-1/2 items-center gap-1.5 rounded-full border border-border-strong bg-surface px-3 py-1 text-caption font-medium whitespace-nowrap text-text shadow-sm">
                  <Move aria-hidden className="size-3.5" />
                  {m.dragHint}
                </span>
              )}
            </div>

            {!locked && (axes.x || axes.y) && (
              <div className="grid gap-2.5">
                {axes.x && (
                  <div className="grid grid-cols-[84px_minmax(0,1fr)_40px] items-center gap-2 sm:grid-cols-[96px_minmax(0,1fr)_44px] sm:gap-3">
                    <label htmlFor={sliderXId} className="text-body font-medium text-text-secondary">
                      {m.horizontalLabel}
                    </label>
                    <input
                      id={sliderXId}
                      type="range"
                      min={0}
                      max={100}
                      step={1}
                      value={xPercent}
                      disabled={controlsDisabled}
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={xPercent}
                      aria-valuetext={m.horizontalValueText(xPercent)}
                      onChange={(event) => handleSliderChange("x")(Number(event.target.value))}
                      onKeyDown={handleSliderKeyDown("x")}
                      className={cn(
                        "h-6 w-full cursor-pointer accent-primary-fill disabled:cursor-not-allowed disabled:opacity-50 pointer-coarse:min-h-11",
                        focusRing,
                      )}
                    />
                    <output
                      htmlFor={sliderXId}
                      className="text-right text-body text-text-muted tabular-nums"
                    >
                      {xPercent}%
                    </output>
                  </div>
                )}

                {axes.y && (
                  <div className="grid grid-cols-[84px_minmax(0,1fr)_40px] items-center gap-2 sm:grid-cols-[96px_minmax(0,1fr)_44px] sm:gap-3">
                    <label htmlFor={sliderYId} className="text-body font-medium text-text-secondary">
                      {m.verticalLabel}
                    </label>
                    <input
                      id={sliderYId}
                      type="range"
                      min={0}
                      max={100}
                      step={1}
                      value={yPercent}
                      disabled={controlsDisabled}
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={yPercent}
                      aria-valuetext={m.verticalValueText(yPercent)}
                      onChange={(event) => handleSliderChange("y")(Number(event.target.value))}
                      onKeyDown={handleSliderKeyDown("y")}
                      className={cn(
                        "h-6 w-full cursor-pointer accent-primary-fill disabled:cursor-not-allowed disabled:opacity-50 pointer-coarse:min-h-11",
                        focusRing,
                      )}
                    />
                    <output
                      htmlFor={sliderYId}
                      className="text-right text-body text-text-muted tabular-nums"
                    >
                      {yPercent}%
                    </output>
                  </div>
                )}
              </div>
            )}

            {showMainFitsHint && (
              <p className="flex items-start gap-1.5 text-caption text-text-muted">
                <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
                <span>
                  {isCover16x9VerticalOnly
                    ? m.cover16x9VerticalHint
                    : m.mainFrameFitsHint(movablePreviewLabels.join(", "))}
                </span>
              </p>
            )}

            {fitsEveryFrame && !locked && (
              <p className="flex items-center gap-2 rounded-md bg-subtle px-3 py-2.5 text-body text-text-muted">
                <Check aria-hidden className="size-4 shrink-0" />
                <span>{m.fitDescription}</span>
              </p>
            )}
          </div>

          {previews.length > 0 && (
            <div className="flex flex-col gap-3">
              <h3 className="text-overline font-semibold tracking-overline text-text-muted uppercase">
                {m.previewHeading}
              </h3>

              {isCircle ? (
                <div className="grid gap-4">
                  {previews.map((pv) => {
                    const sizePx = pv.sizePx ?? 64;
                    return (
                      <div key={pv.id} className="flex items-center gap-4">
                        <div
                          data-preview-frame={pv.id}
                          style={{ width: sizePx, height: sizePx }}
                          className={cn(
                            "relative shrink-0 overflow-hidden rounded-full bg-primary-50",
                            sizePx >= 80 && "ring-4 ring-primary-50",
                          )}
                        >
                          <img
                            src={src}
                            alt=""
                            draggable={false}
                            style={{ objectPosition }}
                            className="block size-full object-cover select-none"
                          />
                        </div>
                        <div className="text-caption text-text-muted">
                          <div className="font-medium text-text-secondary">{pv.label}</div>
                          {pv.ratioLabel && <div className="tabular-nums">{pv.ratioLabel}</div>}
                        </div>
                      </div>
                    );
                  })}
                </div>
              ) : (
                <div className="flex flex-col gap-2.5">
                  {previews.map((pv) => {
                    const pvOverflow = overflowById[pv.id] ?? ZERO_OVERFLOW;
                    const pvMovable =
                      pv.interactive !== false && !controlsDisabled && (pvOverflow.dx > 0 || pvOverflow.dy > 0);
                    return (
                      <figure key={pv.id} className="grid gap-1">
                        <figcaption className="flex justify-between gap-2 text-caption font-medium text-text-secondary">
                          <span>{pv.label}</span>
                          {pv.ratioLabel && (
                            <span className="font-normal text-text-muted tabular-nums">{pv.ratioLabel}</span>
                          )}
                        </figcaption>
                        <div
                          ref={registerFrame(pv.id, false)}
                          data-focus-frame={pv.id}
                          data-preview-frame={pv.id}
                          role={pv.interactive !== false ? "group" : undefined}
                          tabIndex={pvMovable ? 0 : -1}
                          aria-label={frameAriaLabel(pv, true, pvMovable)}
                          onPointerDown={pv.interactive !== false ? handlePointerDown(pv) : undefined}
                          onPointerMove={pv.interactive !== false ? handlePointerMove(pv) : undefined}
                          onPointerUp={pv.interactive !== false ? handlePointerEnd(pv) : undefined}
                          onPointerCancel={pv.interactive !== false ? handlePointerEnd(pv) : undefined}
                          onKeyDown={pv.interactive !== false ? handleFrameKeyDown(pv) : undefined}
                          style={{
                            aspectRatio: String(pv.aspect),
                            touchAction: pvMovable ? "none" : "auto",
                          }}
                          className={cn(
                            "relative overflow-hidden rounded-md border border-border bg-primary-50 select-none",
                            pvMovable
                              ? draggingFrameId === pv.id
                                ? "cursor-grabbing"
                                : "cursor-grab"
                              : "cursor-default",
                            focusRing,
                          )}
                        >
                          <img
                            ref={registerImg(pv.id)}
                            src={src}
                            alt=""
                            draggable={false}
                            onLoad={recomputeOverflows}
                            style={{ objectPosition }}
                            className="pointer-events-none absolute inset-0 block size-full object-cover select-none"
                          />
                        </div>
                      </figure>
                    );
                  })}
                </div>
              )}
            </div>
          )}
        </div>

        <span role="status" aria-live="polite" aria-atomic="true" className="sr-only">
          {announcement}
        </span>

        <DialogFooter className="items-center justify-between gap-3">
          {locked ? (
            <div className="ml-auto flex items-center gap-2">
              <Button
                variant="primary"
                onClick={handleRequestClose}
                className="pointer-coarse:min-h-11 pointer-coarse:min-w-11"
              >
                {m.close}
              </Button>
            </div>
          ) : (
            <>
              <div>
                {anyOverflow && (
                  <Button
                    variant="secondary"
                    disabled={controlsDisabled}
                    onClick={handleCenter}
                    className="pointer-coarse:min-h-11 pointer-coarse:min-w-11"
                  >
                    <Crosshair aria-hidden />
                    {m.center}
                  </Button>
                )}
              </div>
              <div className="flex flex-wrap items-center gap-2 sm:gap-3">
                <Button
                  variant="secondary"
                  disabled={busy}
                  onClick={handleRequestClose}
                  className="pointer-coarse:min-h-11 pointer-coarse:min-w-11"
                >
                  {m.cancel}
                </Button>
                <Button
                  variant="primary"
                  loading={busy}
                  onClick={() => void handleSave()}
                  className="pointer-coarse:min-h-11 pointer-coarse:min-w-11"
                >
                  {m.save}
                </Button>
              </div>
            </>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
