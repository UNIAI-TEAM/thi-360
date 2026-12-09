"use client";

import {
  DndContext,
  DragOverlay,
  MouseSensor,
  TouchSensor,
  defaultDropAnimationSideEffects,
  pointerWithin,
  rectIntersection,
  useDraggable,
  useDroppable,
  useSensor,
  useSensors,
  type Announcements,
  type AutoScrollOptions,
  type CollisionDetection,
  type DragEndEvent,
  type DragStartEvent,
  type DropAnimationFunction,
} from "@dnd-kit/core";
import { GripVertical, Lock, X } from "lucide-react";
import { useCallback, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent, type MouseEvent } from "react";
import { LiveStatus } from "../components/live-status";
import { useUiStrings } from "../components/ui-strings";
import { cn } from "../lib/cn";
import {
  MOTION_DURATION_SPRING_SMOOTH_MS,
  MOTION_EASE_OUT_FALLBACK,
  readCssDurationMs,
  readCssToken,
} from "../lib/motion-tokens";
import { prefersReducedMotion } from "../lib/reduced-motion";
import { focusRing } from "../lib/styles";
import { RichTextView } from "../rich-text";
import { matchLetter } from "./helpers";
import { MatchOptionContent } from "./match-select";
import {
  matchingReducer,
  type LeftId,
  type Lifted,
  type MatchingDragEvent,
  type MatchingDragState,
  type OptionId,
} from "./matching-reducer";
import { coarseTarget } from "./touch";
import type { MatchingAnswer, MatchingItem } from "./types";

const TRAY_DROP_ID = "drop-tray";
const NARROW_SLOT_SCROLL_MARGIN = "@max-[640px]:scroll-mt-[calc(var(--attempt-sticky-top,0.5rem)+40dvh)]";
const AUTO_SCROLL_THRESHOLD = { x: 0, y: 0.08 } as const;
const AUTO_SCROLL_ACCELERATION = 7;
const AUTO_SCROLL_INTERVAL_MS = 16;
const EDGE_SCROLL_RIM_PX = 16;

interface PendingSettle {
  kind: "slot" | "tray";
  id: string;
  fromRect: DOMRect;
}

function readSmoothDropMotion(): { duration: number; easing: string } {
  return {
    duration: readCssDurationMs("--duration-spring-smooth", MOTION_DURATION_SPRING_SMOOTH_MS),
    easing: readCssToken("--ease-spring-smooth", MOTION_EASE_OUT_FALLBACK),
  };
}

function animateSmoothTransform(
  node: HTMLElement,
  keyframes: Keyframe[],
  options: { duration: number; easing: string; fill?: FillMode },
): Animation | null {
  if (typeof node.animate !== "function") return null;
  try {
    return node.animate(keyframes, options);
  } catch {
    try {
      return node.animate(keyframes, { ...options, easing: MOTION_EASE_OUT_FALLBACK });
    } catch {
      return null;
    }
  }
}

interface Point {
  x: number;
  y: number;
}

type DragData = Lifted;
type DropData = { target: "tray" } | { target: "slot"; leftId: LeftId };

export interface MatchingDragBoardProps {
  left: MatchingItem[];
  right: MatchingItem[];
  pairs: Record<string, string | null>;
  reuse: boolean;
  locked: boolean;
  onChange?: (value: MatchingAnswer) => void;
}

const SILENT_ANNOUNCEMENTS: Announcements = {
  onDragStart: () => undefined,
  onDragOver: () => undefined,
  onDragEnd: () => undefined,
  onDragCancel: () => undefined,
};

/**
 * Read live viewport rects because @dnd-kit offsets droppableRects by scroll delta, which shifts
 * the sticky tray out of sync when auto-scroll moves the page. Prioritize the tray when pointer
 * hits both the tray and an underlying slot; fall back to rectIntersection without pointer coords.
 */
const detectDropTarget: CollisionDetection = (args) => {
  const liveRects = new Map(args.droppableRects);
  for (const container of args.droppableContainers) {
    const node = container.node.current;
    if (!node) continue;
    const rect = node.getBoundingClientRect();
    liveRects.set(container.id, {
      top: rect.top,
      left: rect.left,
      right: rect.right,
      bottom: rect.bottom,
      width: rect.width,
      height: rect.height,
    });
  }
  const liveArgs = { ...args, droppableRects: liveRects };
  const hits = pointerWithin(liveArgs);
  if (hits.length > 0) {
    const trayHit = hits.find((hit) => hit.id === TRAY_DROP_ID);
    return trayHit ? [trayHit] : hits;
  }
  return liveArgs.pointerCoordinates ? [] : rectIntersection(liveArgs);
};

function pointInRect(pt: Point, rect: DOMRect): boolean {
  return pt.x >= rect.left && pt.x <= rect.right && pt.y >= rect.top && pt.y <= rect.bottom;
}

function rectsOverlap(a: DOMRect, b: DOMRect): boolean {
  return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top;
}

function getVisibleScrollBounds(scrollContainer: Element): { top: number; bottom: number } {
  const vh = window.innerHeight;
  if (scrollContainer === document.scrollingElement) {
    return { top: 0, bottom: vh };
  }
  const rect = scrollContainer.getBoundingClientRect();
  return { top: Math.max(0, rect.top), bottom: Math.min(vh, rect.bottom) };
}

function canAutoScrollContainer(
  scrollContainer: Element,
  pointer: Point | null,
  boardEl: HTMLElement | null,
  trayEl: HTMLElement | null,
): boolean {
  const visibleHeight =
    scrollContainer === document.scrollingElement ? window.innerHeight : scrollContainer.clientHeight;
  if (scrollContainer.scrollHeight <= visibleHeight) {
    return false;
  }
  if (!pointer || !boardEl) {
    return true;
  }
  const trayRect = trayEl ? trayEl.getBoundingClientRect() : null;
  const hasVisibleTray = trayRect !== null && trayRect.width > 0 && trayRect.height > 0;
  if (scrollContainer === trayEl) {
    return hasVisibleTray && pointInRect(pointer, trayRect);
  }
  const bounds = getVisibleScrollBounds(scrollContainer);
  const height = bounds.bottom - bounds.top;
  if (height <= 0) {
    return false;
  }
  const rim = Math.min(EDGE_SCROLL_RIM_PX, height * AUTO_SCROLL_THRESHOLD.y);
  if (pointer.y <= bounds.top + rim || pointer.y >= bounds.bottom - rim) {
    return true;
  }
  if (hasVisibleTray && pointInRect(pointer, trayRect)) {
    return true;
  }
  const slots = boardEl.querySelectorAll<HTMLElement>("[data-matching-slot]");
  for (const slot of slots) {
    const slotRect = slot.getBoundingClientRect();
    if (slotRect.width <= 0 || slotRect.height <= 0) continue;
    if (!pointInRect(pointer, slotRect)) continue;
    const fullyVisible = slotRect.top >= bounds.top && slotRect.bottom <= bounds.bottom;
    const obscuredByTray = hasVisibleTray && rectsOverlap(trayRect, slotRect);
    if (fullyVisible && !obscuredByTray) {
      return false;
    }
  }
  return true;
}

function buildPairsMap(left: readonly MatchingItem[], pairs: Record<string, string | null>): Map<LeftId, OptionId | null> {
  return new Map(left.map((item) => [item.id, pairs[item.id] ?? null]));
}

function countMatched(pairs: ReadonlyMap<LeftId, OptionId | null>): number {
  let count = 0;
  for (const optionId of pairs.values()) {
    if (optionId != null) count += 1;
  }
  return count;
}

function sanitizeLifted(
  lifted: Lifted | null,
  pairs: ReadonlyMap<LeftId, OptionId | null>,
  reuse: boolean,
  rightIds: ReadonlySet<OptionId>,
): Lifted | null {
  if (lifted == null) return null;
  if (lifted.source === "slot") {
    return pairs.get(lifted.id) != null ? lifted : null;
  }
  if (!rightIds.has(lifted.id)) return null;
  if (!reuse && [...pairs.values()].includes(lifted.id)) return null;
  return lifted;
}

function handleArrowNavigation(
  event: KeyboardEvent<HTMLButtonElement>,
  onNavigate: (current: HTMLButtonElement, delta: 1 | -1) => void,
): void {
  if (event.key === "ArrowDown" || event.key === "ArrowRight") {
    event.preventDefault();
    onNavigate(event.currentTarget, 1);
  } else if (event.key === "ArrowUp" || event.key === "ArrowLeft") {
    event.preventDefault();
    onNavigate(event.currentTarget, -1);
  }
}

export function MatchingDragBoard({
  left,
  right,
  pairs,
  reuse,
  locked,
  onChange,
}: MatchingDragBoardProps) {
  const strings = useUiStrings().question;
  const dragStrings = strings.drag;

  const [lifted, setLifted] = useState<Lifted | null>(null);
  const [activeDrag, setActiveDrag] = useState<Lifted | null>(null);
  const [announcement, setAnnouncement] = useState("");

  const trayCardRefs = useRef(new Map<OptionId, HTMLButtonElement | null>());
  const slotButtonRefs = useRef(new Map<LeftId, HTMLButtonElement | null>());
  const returnButtonRef = useRef<HTMLButtonElement | null>(null);
  const boardRef = useRef<HTMLDivElement | null>(null);
  const trayRef = useRef<HTMLElement | null>(null);
  const lastPointerRef = useRef<Point | null>(null);
  const lastCanScrollRef = useRef(new Map<Element, boolean>());
  const [, setAutoScrollVersion] = useState(0);
  const justDraggedRef = useRef(false);
  const dragResetTimerRef = useRef<number | null>(null);
  const prevLockedRef = useRef(locked);
  const lastDropWasPlacedRef = useRef(false);
  const pendingSettleRef = useRef<PendingSettle | null>(null);
  const settleAnimationRef = useRef<Animation | null>(null);

  const rightEntries = right.map((item, index) => ({
    item,
    letter: matchLetter(index),
  }));
  const rightById = new Map(rightEntries.map((entry) => [entry.item.id, entry]));
  const rightIdSet = new Set(rightById.keys());
  const leftIndexById = new Map(left.map((item, index) => [item.id, index]));

  const pairsMap = buildPairsMap(left, pairs);
  const usedRightIds = new Set<OptionId>();
  for (const optionId of pairsMap.values()) {
    if (optionId != null) usedRightIds.add(optionId);
  }

  const effectiveLifted = locked ? null : sanitizeLifted(lifted, pairsMap, reuse, rightIdSet);
  const effectiveActiveDrag = locked ? null : activeDrag;

  const stateRef = useRef<MatchingDragState>({
    pairs: pairsMap,
    lifted: effectiveLifted,
    locked,
    reuseRight: reuse,
  });

  if (locked && !prevLockedRef.current) {
    // Run LOCK synchronously during render so mid-drag/mid-lift releases in the same commit ignore late events.
    const lockedResult = matchingReducer(stateRef.current, { type: "LOCK" });
    stateRef.current = { ...lockedResult.state, pairs: pairsMap };
    lastPointerRef.current = null;
    lastCanScrollRef.current.clear();
    lastDropWasPlacedRef.current = false;
    pendingSettleRef.current = null;
  } else {
    stateRef.current = {
      pairs: pairsMap,
      lifted: effectiveLifted,
      locked,
      reuseRight: reuse,
    };
  }
  prevLockedRef.current = locked;

  useEffect(() => {
    if (locked) {
      settleAnimationRef.current?.cancel?.();
      settleAnimationRef.current = null;
    }
    if (locked && (lifted !== null || activeDrag !== null)) {
      setLifted(null);
      setActiveDrag(null);
    }
  }, [locked, lifted, activeDrag]);

  useEffect(() => {
    return () => {
      if (dragResetTimerRef.current !== null) {
        window.clearTimeout(dragResetTimerRef.current);
      }
      settleAnimationRef.current?.cancel?.();
      settleAnimationRef.current = null;
    };
  }, []);

  useLayoutEffect(() => {
    const pending = pendingSettleRef.current;
    if (!pending) return;
    pendingSettleRef.current = null;
    if (locked || prefersReducedMotion()) return;
    const target =
      pending.kind === "slot"
        ? slotButtonRefs.current.get(pending.id)
        : trayCardRefs.current.get(pending.id);
    if (!target) return;
    const toRect = target.getBoundingClientRect();
    if (toRect.width <= 0 || toRect.height <= 0) return;
    const dx = pending.fromRect.left - toRect.left;
    const dy = pending.fromRect.top - toRect.top;
    if (Math.hypot(dx, dy) <= 2) return;
    settleAnimationRef.current?.cancel?.();
    const { duration, easing } = readSmoothDropMotion();
    const anim = animateSmoothTransform(
      target,
      [
        { transform: `translate3d(${Math.round(dx)}px, ${Math.round(dy)}px, 0)` },
        { transform: "translate3d(0, 0, 0)" },
      ],
      { duration, easing },
    );
    settleAnimationRef.current = anim;
    anim?.finished?.then(
      () => {
        if (settleAnimationRef.current === anim) settleAnimationRef.current = null;
      },
      () => {
        if (settleAnimationRef.current === anim) settleAnimationRef.current = null;
      },
    );
  }, [pairs, locked]);

  const sensors = useSensors(
    useSensor(MouseSensor, { activationConstraint: { distance: 6 } }),
    useSensor(TouchSensor, { activationConstraint: { delay: 150, tolerance: 8 } }),
  );

  function letterForLifted(target: Lifted | null, snapshotPairs: ReadonlyMap<LeftId, OptionId | null>): string | null {
    if (target == null) return null;
    const optionId = target.source === "tray" ? target.id : snapshotPairs.get(target.id);
    if (optionId == null) return null;
    return rightById.get(optionId)?.letter ?? null;
  }

  function buildAnnouncement(
    prev: MatchingDragState,
    event: MatchingDragEvent,
    next: MatchingDragState,
    changed: boolean,
  ): string | null {
    const done = countMatched(next.pairs);
    const total = left.length;
    switch (event.type) {
      case "LIFT": {
        if (next.lifted != null) {
          const letter = letterForLifted(next.lifted, next.pairs);
          return letter ? dragStrings.announcedLifted(letter) : null;
        }
        return prev.lifted != null ? dragStrings.announcedCancelled : null;
      }
      case "DROP_ON_SLOT": {
        const placedOptionId = next.pairs.get(event.leftId);
        const placedLetter = placedOptionId != null ? rightById.get(placedOptionId)?.letter : undefined;
        const targetNo = (leftIndexById.get(event.leftId) ?? 0) + 1;
        if (!changed) {
          const prevLetter = letterForLifted(prev.lifted, prev.pairs);
          return prevLetter ? dragStrings.announcedReturned(prevLetter) : null;
        }
        if (prev.lifted?.source === "slot" && !prev.reuseRight) {
          const displacedOptionId = next.pairs.get(prev.lifted.id);
          const displacedLetter = displacedOptionId != null ? rightById.get(displacedOptionId)?.letter : undefined;
          const sourceNo = (leftIndexById.get(prev.lifted.id) ?? 0) + 1;
          if (placedLetter && displacedLetter) {
            return dragStrings.announcedSwapped(placedLetter, targetNo, displacedLetter, sourceNo, done, total);
          }
        }
        return placedLetter ? dragStrings.announcedPlaced(placedLetter, targetNo, done, total) : null;
      }
      case "DROP_ON_TRAY": {
        if (changed && prev.lifted?.source === "slot") {
          const fromNo = (leftIndexById.get(prev.lifted.id) ?? 0) + 1;
          return dragStrings.announcedUnpaired(fromNo, done, total);
        }
        const prevLetter = letterForLifted(prev.lifted, prev.pairs);
        return prevLetter ? dragStrings.announcedReturned(prevLetter) : null;
      }
      case "UNPAIR": {
        if (!changed) return null;
        const leftNo = (leftIndexById.get(event.leftId) ?? 0) + 1;
        return dragStrings.announcedUnpaired(leftNo, done, total);
      }
      case "CANCEL":
        return prev.lifted != null ? dragStrings.announcedCancelled : null;
      case "DROP_OUTSIDE": {
        const prevLetter = letterForLifted(prev.lifted, prev.pairs);
        return prevLetter ? dragStrings.announcedReturned(prevLetter) : null;
      }
      case "LOCK":
        return null;
    }
  }

  function dispatch(event: MatchingDragEvent) {
    const prev = stateRef.current;
    if (prev.locked) return;
    const result = matchingReducer(prev, event);
    stateRef.current = result.state;
    setLifted(result.state.lifted);
    if (result.change !== undefined) {
      onChange?.({ pairs: Object.fromEntries(result.change) });
    }
    const nextMessage = buildAnnouncement(prev, event, result.state, result.change !== undefined);
    if (nextMessage !== null) {
      setAnnouncement(nextMessage);
    }
  }

  function clearJustDraggedSoon() {
    if (dragResetTimerRef.current !== null) {
      window.clearTimeout(dragResetTimerRef.current);
    }
    dragResetTimerRef.current = window.setTimeout(() => {
      justDraggedRef.current = false;
      dragResetTimerRef.current = null;
    }, 0);
  }

  const collisionDetection = useCallback<CollisionDetection>((args) => {
    lastPointerRef.current = args.pointerCoordinates;
    return detectDropTarget(args);
  }, []);

  function handleDragStart(event: DragStartEvent) {
    if (locked || stateRef.current.locked) return;
    justDraggedRef.current = true;
    lastDropWasPlacedRef.current = false;
    pendingSettleRef.current = null;
    settleAnimationRef.current?.cancel?.();
    settleAnimationRef.current = null;
    lastCanScrollRef.current.clear();
    const data = event.active.data.current as DragData | undefined;
    if (!data) return;
    setActiveDrag(data);
    const currentLifted = stateRef.current.lifted;
    if (!(currentLifted?.source === data.source && currentLifted.id === data.id)) {
      dispatch({ type: "LIFT", source: data.source, id: data.id });
    }
  }

  function handleDragMove() {
    if (locked || stateRef.current.locked || lastPointerRef.current == null) return;
    let changed = false;
    for (const [container, prevAllowed] of lastCanScrollRef.current) {
      const nextAllowed = canAutoScrollContainer(
        container,
        lastPointerRef.current,
        boardRef.current,
        trayRef.current,
      );
      if (nextAllowed !== prevAllowed) {
        lastCanScrollRef.current.set(container, nextAllowed);
        changed = true;
      }
    }
    if (changed) {
      setAutoScrollVersion((v) => v + 1);
    }
  }

  function handleDragEnd(event: DragEndEvent) {
    const overlayEl =
      typeof document !== "undefined"
        ? document.querySelector<HTMLElement>("[data-matching-drag-overlay]")
        : null;
    const overlayRect = overlayEl?.getBoundingClientRect() ?? null;
    const dragged = stateRef.current.lifted;

    setActiveDrag(null);
    lastPointerRef.current = null;
    lastCanScrollRef.current.clear();
    clearJustDraggedSoon();
    if (locked || stateRef.current.locked) {
      lastDropWasPlacedRef.current = false;
      pendingSettleRef.current = null;
      dispatch({ type: "DROP_OUTSIDE" });
      return;
    }
    const overData = event.over?.data.current as DropData | undefined;
    if (overData?.target === "slot") {
      const isSameSlot = dragged?.source === "slot" && dragged.id === overData.leftId;
      const isNoopReuse =
        dragged?.source === "tray" && stateRef.current.pairs.get(overData.leftId) === dragged.id;
      if (isSameSlot || isNoopReuse) {
        lastDropWasPlacedRef.current = false;
        pendingSettleRef.current = null;
      } else {
        lastDropWasPlacedRef.current = true;
        if (overlayRect && !prefersReducedMotion()) {
          pendingSettleRef.current = { kind: "slot", id: overData.leftId, fromRect: overlayRect };
        }
      }
      dispatch({ type: "DROP_ON_SLOT", leftId: overData.leftId });
      return;
    }
    if (overData?.target === "tray") {
      if (dragged?.source === "slot") {
        lastDropWasPlacedRef.current = true;
        const returnedOptionId = stateRef.current.pairs.get(dragged.id) ?? null;
        if (overlayRect && returnedOptionId && !prefersReducedMotion()) {
          pendingSettleRef.current = { kind: "tray", id: returnedOptionId, fromRect: overlayRect };
        }
      } else {
        lastDropWasPlacedRef.current = false;
        pendingSettleRef.current = null;
      }
      dispatch({ type: "DROP_ON_TRAY" });
      return;
    }
    lastDropWasPlacedRef.current = false;
    pendingSettleRef.current = null;
    dispatch({ type: "DROP_OUTSIDE" });
  }

  function handleDragCancel() {
    setActiveDrag(null);
    lastDropWasPlacedRef.current = false;
    pendingSettleRef.current = null;
    lastPointerRef.current = null;
    lastCanScrollRef.current.clear();
    clearJustDraggedSoon();
    dispatch({ type: "CANCEL" });
  }

  const dropAnimation: DropAnimationFunction = (args) => {
    if (locked || lastDropWasPlacedRef.current || prefersReducedMotion()) return;
    const { active, dragOverlay, transform } = args;
    const dx = active.rect.left - dragOverlay.rect.left;
    const dy = active.rect.top - dragOverlay.rect.top;
    const { duration, easing } = readSmoothDropMotion();
    const cleanup = defaultDropAnimationSideEffects({ styles: { active: { opacity: "0" } } })(args);
    const anim = animateSmoothTransform(
      dragOverlay.node,
      [
        { transform: `translate3d(${Math.round(transform.x)}px, ${Math.round(transform.y)}px, 0)` },
        { transform: `translate3d(${Math.round(transform.x + dx)}px, ${Math.round(transform.y + dy)}px, 0)` },
      ],
      { duration, easing, fill: "forwards" },
    );
    if (!anim) {
      cleanup?.();
      return;
    }
    return anim.finished
      .then(
        () => undefined,
        () => undefined,
      )
      .finally(() => {
        cleanup?.();
      });
  };

  function focusAdjacentControl(current: HTMLButtonElement, delta: 1 | -1) {
    const controls: HTMLButtonElement[] = [];
    if (returnButtonRef.current && !returnButtonRef.current.disabled) {
      controls.push(returnButtonRef.current);
    }
    for (const entry of rightEntries) {
      const btn = trayCardRefs.current.get(entry.item.id);
      if (btn && !btn.disabled) controls.push(btn);
    }
    for (const item of left) {
      const btn = slotButtonRefs.current.get(item.id);
      if (btn && !btn.disabled) controls.push(btn);
    }
    const idx = controls.indexOf(current);
    if (idx === -1 || controls.length === 0) return;
    const nextIdx = (idx + delta + controls.length) % controls.length;
    controls[nextIdx]?.focus();
  }

  function handleBoardKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "Escape" && stateRef.current.lifted != null && !locked && !stateRef.current.locked) {
      event.preventDefault();
      event.stopPropagation();
      dispatch({ type: "CANCEL" });
    }
  }

  function handleReturnToTray() {
    if (locked || stateRef.current.locked) return;
    const current = stateRef.current.lifted;
    if (current?.source !== "slot") return;
    const returnedOptionId = stateRef.current.pairs.get(current.id) ?? null;
    const fromSlotId = current.id;
    dispatch({ type: "DROP_ON_TRAY" });
    requestAnimationFrame(() => {
      const trayBtn = returnedOptionId ? trayCardRefs.current.get(returnedOptionId) : null;
      if (trayBtn) trayBtn.focus();
      else slotButtonRefs.current.get(fromSlotId)?.focus();
    });
  }

  const activeOptionId =
    effectiveActiveDrag == null
      ? null
      : effectiveActiveDrag.source === "tray"
        ? effectiveActiveDrag.id
        : (pairsMap.get(effectiveActiveDrag.id) ?? null);
  const activeOption = activeOptionId != null ? rightById.get(activeOptionId) : undefined;

  const autoScrollOptions: AutoScrollOptions = {
    threshold: AUTO_SCROLL_THRESHOLD,
    acceleration: AUTO_SCROLL_ACCELERATION,
    interval: AUTO_SCROLL_INTERVAL_MS,
    canScroll: (scrollContainer) => {
      const allowed = canAutoScrollContainer(
        scrollContainer,
        lastPointerRef.current,
        boardRef.current,
        trayRef.current,
      );
      lastCanScrollRef.current.set(scrollContainer, allowed);
      return allowed;
    },
  };

  return (
    <DndContext
      sensors={sensors}
      collisionDetection={collisionDetection}
      autoScroll={locked ? false : autoScrollOptions}
      accessibility={{
        announcements: SILENT_ANNOUNCEMENTS,
        screenReaderInstructions: { draggable: dragStrings.screenReaderInstructions },
      }}
      onDragStart={handleDragStart}
      onDragMove={handleDragMove}
      onDragEnd={handleDragEnd}
      onDragCancel={handleDragCancel}
    >
      <div className="@container min-w-0">
        <div
          ref={boardRef}
          className="grid min-w-0 items-start gap-4 @min-[640px]:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]"
          onKeyDown={handleBoardKeyDown}
        >
          <TrayPanel
            rightEntries={rightEntries}
            usedRightIds={usedRightIds}
            reuse={reuse}
            locked={locked}
            lifted={effectiveLifted}
            activeDrag={effectiveActiveDrag}
            justDraggedRef={justDraggedRef}
            registerTrayRef={(el) => {
              trayRef.current = el;
            }}
            trayCardRefs={trayCardRefs}
            returnButtonRef={returnButtonRef}
            onLiftCard={(optionId) => dispatch({ type: "LIFT", source: "tray", id: optionId })}
            onDropOnTray={handleReturnToTray}
            onNavigate={focusAdjacentControl}
          />

          <ul
            aria-label={dragStrings.slotsLabel}
            className="order-2 flex min-w-0 flex-col gap-2.5 @min-[640px]:order-1"
          >
            {left.map((item, index) => {
              const pickedId = pairsMap.get(item.id) ?? null;
              const picked = pickedId != null ? rightById.get(pickedId) : undefined;
              const isSlotLifted = effectiveLifted?.source === "slot" && effectiveLifted.id === item.id;
              const isSlotDragging = effectiveActiveDrag?.source === "slot" && effectiveActiveDrag.id === item.id;
              return (
                <MatchingSlotRow
                  key={item.id}
                  item={item}
                  index={index}
                  picked={picked}
                  locked={locked}
                  hasLifted={effectiveLifted != null}
                  isSlotLifted={isSlotLifted}
                  isSlotDragging={isSlotDragging}
                  justDraggedRef={justDraggedRef}
                  registerButtonRef={(el) => {
                    if (el) slotButtonRefs.current.set(item.id, el);
                    else slotButtonRefs.current.delete(item.id);
                  }}
                  onSlotActivate={() => {
                    if (locked || stateRef.current.locked) return;
                    if (stateRef.current.lifted == null) {
                      if (picked != null) dispatch({ type: "LIFT", source: "slot", id: item.id });
                      return;
                    }
                    if (stateRef.current.lifted.source === "slot" && stateRef.current.lifted.id === item.id) {
                      dispatch({ type: "LIFT", source: "slot", id: item.id });
                      return;
                    }
                    dispatch({ type: "DROP_ON_SLOT", leftId: item.id });
                  }}
                  onUnpair={() => {
                    if (locked || stateRef.current.locked) return;
                    dispatch({ type: "UNPAIR", leftId: item.id });
                    slotButtonRefs.current.get(item.id)?.focus();
                  }}
                  onNavigate={focusAdjacentControl}
                />
              );
            })}
          </ul>
        </div>
      </div>

      <DragOverlay dropAnimation={locked ? null : dropAnimation}>
        {!locked && activeOption ? (
          <div
            data-matching-drag-overlay=""
            className="max-w-[min(20rem,calc(100vw-2rem))] rounded-lg border-2 border-primary-600 bg-surface px-3 py-2 text-text shadow-lg touch-none"
          >
            <MatchOptionContent
              letter={activeOption.letter}
              html={activeOption.item.content}
              wrap
              className="min-w-0 [&_img]:h-auto [&_img]:max-h-24 [&_img]:max-w-full [&_img]:object-contain"
            />
          </div>
        ) : null}
      </DragOverlay>

      <LiveStatus data-testid="matching-drag-live" message={announcement} />
    </DndContext>
  );
}

interface TrayPanelProps {
  rightEntries: { item: MatchingItem; letter: string }[];
  usedRightIds: ReadonlySet<OptionId>;
  reuse: boolean;
  locked: boolean;
  lifted: Lifted | null;
  activeDrag: Lifted | null;
  justDraggedRef: React.MutableRefObject<boolean>;
  registerTrayRef: (el: HTMLElement | null) => void;
  trayCardRefs: React.MutableRefObject<Map<OptionId, HTMLButtonElement | null>>;
  returnButtonRef: React.MutableRefObject<HTMLButtonElement | null>;
  onLiftCard: (optionId: OptionId) => void;
  onDropOnTray: () => void;
  onNavigate: (current: HTMLButtonElement, delta: 1 | -1) => void;
}

function TrayPanel({
  rightEntries,
  usedRightIds,
  reuse,
  locked,
  lifted,
  activeDrag,
  justDraggedRef,
  registerTrayRef,
  trayCardRefs,
  returnButtonRef,
  onLiftCard,
  onDropOnTray,
  onNavigate,
}: TrayPanelProps) {
  const dragStrings = useUiStrings().question.drag;
  const { setNodeRef, isOver } = useDroppable({
    id: TRAY_DROP_ID,
    data: { target: "tray" } satisfies DropData,
    disabled: locked,
  });

  function setTrayRefs(el: HTMLElement | null) {
    setNodeRef(el);
    registerTrayRef(el);
  }

  const canReturnToTray = !locked && lifted?.source === "slot";

  function handleTrayClick(event: MouseEvent<HTMLElement>) {
    if (!canReturnToTray) return;
    if ((event.target as HTMLElement).closest("button")) return;
    onDropOnTray();
  }

  return (
    <section
      ref={setTrayRefs}
      aria-label={dragStrings.trayLabel}
      data-matching-tray=""
      onClick={handleTrayClick}
      className={cn(
        "sticky top-[var(--attempt-sticky-top,0.5rem)] z-10 order-1 flex min-w-0 flex-col gap-2.5 rounded-xl border p-3 transition-colors duration-(--duration-instant) ease-(--ease-out) motion-reduce:transition-none @min-[640px]:order-2 @max-[16rem]:gap-1.5 @max-[16rem]:p-1.5",
        "@max-[640px]:max-h-[38dvh] @max-[640px]:overflow-y-auto @max-[640px]:scroll-shadows-y @min-[640px]:max-h-[calc(100dvh-var(--attempt-sticky-top,1rem)-1.5rem)] @min-[640px]:overflow-y-auto @min-[640px]:scroll-shadows-y",
        isOver && canReturnToTray
          ? "border-primary-600 bg-primary-50 [--scroll-shadows-surface:var(--color-primary-50)]"
          : "border-border bg-subtle [--scroll-shadows-surface:var(--color-subtle)]",
      )}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-caption font-semibold text-text-secondary">{dragStrings.trayLabel}</p>
        {locked && (
          <span className="inline-flex items-center gap-1 rounded-full bg-neutral-bg px-2.5 py-0.5 text-caption font-medium text-neutral">
            <Lock aria-hidden className="size-3.5 shrink-0" />
            <span>{dragStrings.lockedBadge}</span>
          </span>
        )}
        {canReturnToTray && (
          <button
            ref={returnButtonRef}
            type="button"
            onClick={onDropOnTray}
            onKeyDown={(event) => handleArrowNavigation(event, onNavigate)}
            className={cn(
              "inline-flex min-h-8 items-center justify-center rounded-lg border border-primary-600 bg-primary-50 px-2.5 py-1 text-caption font-semibold text-primary-text transition-colors duration-(--duration-instant) ease-(--ease-out) hover:bg-primary-100 motion-reduce:transition-none",
              coarseTarget,
              focusRing,
            )}
          >
            {dragStrings.returnToTray}
          </button>
        )}
      </div>

      <ul className="flex min-w-0 flex-col gap-2">
        {rightEntries.map(({ item, letter }) => {
          const isUsedElsewhere = !reuse && usedRightIds.has(item.id);
          if (isUsedElsewhere) {
            return (
              <li key={item.id} className="min-w-0">
                <div
                  aria-hidden="true"
                  data-matching-tray-empty={item.id}
                  className="min-h-11 rounded-lg border border-dashed border-border-strong bg-page"
                />
              </li>
            );
          }
          const isLifted = lifted?.source === "tray" && lifted.id === item.id;
          const isDragging = activeDrag?.source === "tray" && activeDrag.id === item.id;
          return (
            <li key={item.id} className="min-w-0">
              <TrayCard
                item={item}
                letter={letter}
                locked={locked}
                isLifted={isLifted}
                isDragging={isDragging}
                justDraggedRef={justDraggedRef}
                registerRef={(el) => {
                  if (el) trayCardRefs.current.set(item.id, el);
                  else trayCardRefs.current.delete(item.id);
                }}
                onLift={() => onLiftCard(item.id)}
                onNavigate={onNavigate}
              />
            </li>
          );
        })}
      </ul>
    </section>
  );
}

interface TrayCardProps {
  item: MatchingItem;
  letter: string;
  locked: boolean;
  isLifted: boolean;
  isDragging: boolean;
  justDraggedRef: React.MutableRefObject<boolean>;
  registerRef: (el: HTMLButtonElement | null) => void;
  onLift: () => void;
  onNavigate: (current: HTMLButtonElement, delta: 1 | -1) => void;
}

function TrayCard({
  item,
  letter,
  locked,
  isLifted,
  isDragging,
  justDraggedRef,
  registerRef,
  onLift,
  onNavigate,
}: TrayCardProps) {
  const dragStrings = useUiStrings().question.drag;
  const { attributes, listeners, setNodeRef } = useDraggable({
    id: `tray:${item.id}`,
    data: { source: "tray", id: item.id } satisfies DragData,
    disabled: locked,
    attributes: { roleDescription: dragStrings.roleDescription },
  });

  function setRefs(el: HTMLButtonElement | null) {
    setNodeRef(el);
    registerRef(el);
  }

  return (
    <button
      ref={setRefs}
      type="button"
      disabled={locked}
      data-matching-card={item.id}
      aria-pressed={isLifted}
      aria-describedby={locked ? undefined : attributes["aria-describedby"]}
      aria-roledescription={locked ? undefined : attributes["aria-roledescription"]}
      onClick={() => {
        if (justDraggedRef.current || locked) return;
        onLift();
      }}
      onKeyDown={(event) => handleArrowNavigation(event, onNavigate)}
      {...(!locked ? listeners : undefined)}
      className={cn(
        "flex min-h-11 w-full min-w-0 items-center gap-2 rounded-lg border px-3 py-2 text-left touch-manipulation select-none transition-colors duration-(--duration-instant) ease-(--ease-out) motion-reduce:transition-none",
        "@max-[16rem]:flex-wrap @max-[16rem]:gap-1 @max-[16rem]:px-1.5 @max-[16rem]:py-1.5",
        "[&_img]:h-auto [&_img]:max-h-24 [&_img]:max-w-full [&_img]:object-contain [&_.katex-display]:max-w-full [&_.katex-display]:overflow-x-auto [&_.katex]:max-w-full",
        isLifted
          ? "border-2 border-primary-600 bg-primary-50 text-text shadow-xs"
          : "border-border bg-surface text-text shadow-xs hover:border-border-strong",
        isDragging && "border-dashed border-primary-600 opacity-40",
        locked && "cursor-not-allowed bg-subtle text-text-secondary shadow-none hover:border-border",
        coarseTarget,
        focusRing,
      )}
    >
      <span className="sr-only">{dragStrings.choicePrefix}</span>{" "}
      {!locked && <GripVertical aria-hidden className="size-4 shrink-0 text-text-muted @max-[16rem]:hidden" />}
      <MatchOptionContent
        letter={letter}
        html={item.content}
        wrap
        className="min-w-0 flex-1 text-left @max-[16rem]:w-full @max-[16rem]:flex-none"
      />
      {isLifted && (
        <span
          aria-hidden="true"
          className="shrink-0 rounded-full bg-primary-fill px-2 py-0.5 text-caption font-semibold text-on-primary"
        >
          {dragStrings.liftedBadge}
        </span>
      )}
    </button>
  );
}

interface MatchingSlotRowProps {
  item: MatchingItem;
  index: number;
  picked: { item: MatchingItem; letter: string } | undefined;
  locked: boolean;
  hasLifted: boolean;
  isSlotLifted: boolean;
  isSlotDragging: boolean;
  justDraggedRef: React.MutableRefObject<boolean>;
  registerButtonRef: (el: HTMLButtonElement | null) => void;
  onSlotActivate: () => void;
  onUnpair: () => void;
  onNavigate: (current: HTMLButtonElement, delta: 1 | -1) => void;
}

function MatchingSlotRow({
  item,
  index,
  picked,
  locked,
  hasLifted,
  isSlotLifted,
  isSlotDragging,
  justDraggedRef,
  registerButtonRef,
  onSlotActivate,
  onUnpair,
  onNavigate,
}: MatchingSlotRowProps) {
  const strings = useUiStrings().question;
  const dragStrings = strings.drag;

  const { setNodeRef: setDropRef, isOver } = useDroppable({
    id: `drop-slot:${item.id}`,
    data: { target: "slot", leftId: item.id } satisfies DropData,
    disabled: locked,
  });

  const draggableEnabled = !locked && picked != null;
  const {
    attributes,
    listeners,
    setNodeRef: setDragRef,
  } = useDraggable({
    id: `slot:${item.id}`,
    data: { source: "slot", id: item.id } satisfies DragData,
    disabled: !draggableEnabled,
    attributes: { roleDescription: dragStrings.roleDescription },
  });

  function setButtonRefs(el: HTMLButtonElement | null) {
    setDragRef(el);
    registerButtonRef(el);
  }

  function handleSlotKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
    if ((event.key === "Delete" || event.key === "Backspace") && picked != null && !locked) {
      event.preventDefault();
      onUnpair();
      return;
    }
    handleArrowNavigation(event, onNavigate);
  }

  return (
    <li className="flex min-w-0 flex-col gap-2.5 rounded-xl border border-border bg-surface p-3 @min-[960px]:flex-row @min-[960px]:items-center @min-[960px]:gap-3 @max-[16rem]:gap-1.5 @max-[16rem]:p-1.5">
      <div className="flex min-w-0 flex-1 items-start gap-2.5 @min-[960px]:items-center @max-[16rem]:gap-1.5">
        <span className="grid size-7 shrink-0 place-items-center rounded-full bg-primary-50 text-label font-bold text-primary-text @max-[16rem]:size-6">
          {index + 1}
        </span>
        <span data-exam-content className="min-w-0 flex-1 wrap-break-word text-title text-text">
          <RichTextView html={item.content} />
        </span>
      </div>

      <div
        ref={setDropRef}
        data-matching-slot={item.id}
        data-slot-filled={picked ? "true" : "false"}
        data-slot-over={isOver && !locked ? "true" : undefined}
        className={cn(
          "flex w-full min-w-0 items-stretch gap-1.5 rounded-lg p-1 transition-colors duration-(--duration-instant) ease-(--ease-out) motion-reduce:transition-none @min-[960px]:w-[min(50%,18rem)] @min-[960px]:shrink-0 @max-[16rem]:flex-col",
          isOver && !locked
            ? "border-2 border-primary-600 bg-primary-50"
            : picked
              ? "border border-border-primary bg-subtle"
              : hasLifted && !locked
                ? "border border-dashed border-primary-600 bg-primary-50"
                : "border border-dashed border-border-strong bg-page",
        )}
      >
        <button
          ref={setButtonRefs}
          type="button"
          disabled={locked}
          data-matching-slot-button={item.id}
          aria-pressed={picked ? isSlotLifted : undefined}
          aria-describedby={draggableEnabled ? attributes["aria-describedby"] : undefined}
          aria-roledescription={draggableEnabled ? attributes["aria-roledescription"] : undefined}
          onClick={() => {
            if (justDraggedRef.current || locked) return;
            onSlotActivate();
          }}
          onKeyDown={handleSlotKeyDown}
          {...(draggableEnabled ? listeners : undefined)}
          className={cn(
            "flex min-h-11 min-w-0 flex-1 items-center gap-2 rounded-md px-2.5 py-1.5 text-left transition-colors duration-(--duration-instant) ease-(--ease-out) motion-reduce:transition-none",
            "@max-[16rem]:flex-wrap @max-[16rem]:gap-1 @max-[16rem]:px-1.5 @max-[16rem]:py-1.5",
            "[&_img]:h-auto [&_img]:max-h-24 [&_img]:max-w-full [&_img]:object-contain [&_.katex-display]:max-w-full [&_.katex-display]:overflow-x-auto [&_.katex]:max-w-full",
            picked
              ? cn(
                  "border bg-surface text-text shadow-xs touch-manipulation select-none",
                  isSlotLifted
                    ? "border-2 border-primary-600 bg-primary-50"
                    : "border-border hover:border-border-strong",
                  isSlotDragging && "border-dashed border-primary-600 opacity-40",
                  locked && "cursor-not-allowed bg-subtle text-text-secondary shadow-none hover:border-border",
                )
              : cn(
                  "justify-center text-center text-body text-text-secondary",
                  !locked && hasLifted && "hover:bg-primary-50",
                  locked && "cursor-not-allowed text-text-secondary",
                ),
            coarseTarget,
            focusRing,
            NARROW_SLOT_SCROLL_MARGIN,
          )}
        >
          {picked ? (
            <>
              <span className="sr-only">{dragStrings.slotFilledPrefix(index + 1)}</span>{" "}
              {!locked && <GripVertical aria-hidden className="size-4 shrink-0 text-text-muted @max-[16rem]:hidden" />}
              <MatchOptionContent
                letter={picked.letter}
                html={picked.item.content}
                wrap
                className="min-w-0 flex-1 text-left @max-[16rem]:w-full @max-[16rem]:flex-none"
              />
              {isSlotLifted && (
                <span
                  aria-hidden="true"
                  className="shrink-0 rounded-full bg-primary-fill px-2 py-0.5 text-caption font-semibold text-on-primary"
                >
                  {dragStrings.liftedBadge}
                </span>
              )}
            </>
          ) : (
            <>
              <span className="sr-only">{dragStrings.slotLabel(index + 1)}:</span>{" "}
              <span className="min-w-0 wrap-break-word">{dragStrings.dropPlaceholder}</span>
            </>
          )}
        </button>

        {picked != null && (
          <button
            type="button"
            disabled={locked}
            aria-label={strings.matchClear(index + 1)}
            onClick={onUnpair}
            className={cn(
              "grid size-9 shrink-0 place-items-center self-center rounded-md text-text-secondary transition-colors duration-(--duration-instant) ease-(--ease-out) hover:bg-surface hover:text-text motion-reduce:transition-none disabled:cursor-not-allowed disabled:opacity-50 pointer-coarse:size-11 @max-[16rem]:self-end",
              coarseTarget,
              focusRing,
              NARROW_SLOT_SCROLL_MARGIN,
            )}
          >
            <X aria-hidden className="size-4" />
          </button>
        )}
      </div>
    </li>
  );
}
