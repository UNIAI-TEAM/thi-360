import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  BACKOFF_DELAYS_MS,
  createFallbackTracker,
  createReconnectScheduler,
  effectiveInterval,
  nextBackoffDelay,
  SAFETY_NET_INTERVAL_MS,
} from "./schedule";
import type { Health } from "./types";

describe("effectiveInterval", () => {
  const healthy: Health = { kind: "healthy", lastFrameAt: 1_000 };
  const idle: Health = { kind: "idle" };
  const connecting: Health = { kind: "connecting" };
  const unhealthy: Health = { kind: "unhealthy", reason: "error" };

  it("stretches fast polls to 60s when healthy and preserves >= 60s and false", () => {
    expect(effectiveInterval(2_000, healthy)).toBe(SAFETY_NET_INTERVAL_MS);
    expect(effectiveInterval(4_000, healthy)).toBe(SAFETY_NET_INTERVAL_MS);
    expect(effectiveInterval(15_000, healthy)).toBe(SAFETY_NET_INTERVAL_MS);
    expect(effectiveInterval(60_000, healthy)).toBe(60_000);
    expect(effectiveInterval(120_000, healthy)).toBe(120_000);
    expect(effectiveInterval(false, healthy)).toBe(false);
  });

  it("keeps base interval whenever channel is not healthy", () => {
    for (const h of [idle, connecting, unhealthy]) {
      expect(effectiveInterval(2_000, h)).toBe(2_000);
      expect(effectiveInterval(15_000, h)).toBe(15_000);
      expect(effectiveInterval(60_000, h)).toBe(60_000);
      expect(effectiveInterval(false, h)).toBe(false);
    }
  });
});

describe("createReconnectScheduler", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("follows backoff 5s, 10s, 30s, then 60s with a single active timer", () => {
    expect(BACKOFF_DELAYS_MS).toEqual([5_000, 10_000, 30_000, 60_000]);
    expect(nextBackoffDelay(0)).toBe(5_000);
    expect(nextBackoffDelay(1)).toBe(10_000);
    expect(nextBackoffDelay(2)).toBe(30_000);
    expect(nextBackoffDelay(3)).toBe(60_000);
    expect(nextBackoffDelay(10)).toBe(60_000);

    const onAttempt = vi.fn();
    const scheduler = createReconnectScheduler({
      canAttempt: () => true,
      onAttempt,
    });

    scheduler.schedule();
    scheduler.schedule();
    expect(scheduler.isScheduled()).toBe(true);

    vi.advanceTimersByTime(4_999);
    expect(onAttempt).toHaveBeenCalledTimes(0);
    vi.advanceTimersByTime(1);
    expect(onAttempt).toHaveBeenCalledTimes(1);

    scheduler.schedule();
    vi.advanceTimersByTime(9_999);
    expect(onAttempt).toHaveBeenCalledTimes(1);
    vi.advanceTimersByTime(1);
    expect(onAttempt).toHaveBeenCalledTimes(2);

    scheduler.schedule();
    vi.advanceTimersByTime(30_000);
    expect(onAttempt).toHaveBeenCalledTimes(3);

    scheduler.schedule();
    vi.advanceTimersByTime(60_000);
    expect(onAttempt).toHaveBeenCalledTimes(4);

    scheduler.schedule();
    vi.advanceTimersByTime(60_000);
    expect(onAttempt).toHaveBeenCalledTimes(5);

    scheduler.reset();
    scheduler.schedule();
    vi.advanceTimersByTime(5_000);
    expect(onAttempt).toHaveBeenCalledTimes(6);
    scheduler.dispose();
  });

  it("pauses when origin has no visible tab and resumes when visible again", () => {
    let canAttempt = true;
    const onAttempt = vi.fn();
    const scheduler = createReconnectScheduler({
      canAttempt: () => canAttempt,
      onAttempt,
    });

    scheduler.schedule();
    vi.advanceTimersByTime(2_000);

    canAttempt = false;
    scheduler.onCanAttemptChange();
    expect(scheduler.isScheduled()).toBe(false);
    expect(scheduler.isWaiting()).toBe(true);

    vi.advanceTimersByTime(120_000);
    expect(onAttempt).not.toHaveBeenCalled();

    canAttempt = true;
    scheduler.onCanAttemptChange();
    expect(scheduler.isScheduled()).toBe(true);

    vi.advanceTimersByTime(5_000);
    expect(onAttempt).toHaveBeenCalledTimes(1);
    scheduler.dispose();
  });

  it("cancels cleanly on logout so advancing timers never triggers attempts", () => {
    const onAttempt = vi.fn();
    const scheduler = createReconnectScheduler({
      canAttempt: () => true,
      onAttempt,
    });

    scheduler.schedule();
    scheduler.cancel();
    vi.advanceTimersByTime(300_000);
    expect(onAttempt).not.toHaveBeenCalled();
    scheduler.dispose();
  });

  it("distinguishes persisted, empty, and unavailable inputs in restore without wiping active local schedule", () => {
    vi.setSystemTime(1_000_000);
    const onAttempt = vi.fn();
    const scheduler = createReconnectScheduler({
      canAttempt: () => true,
      onAttempt,
    });

    scheduler.schedule();
    expect(scheduler.snapshot()).toEqual({ attemptCount: 1, nextAttemptAt: 1_005_000 });

    scheduler.restore({ kind: "unavailable" });
    expect(scheduler.snapshot()).toEqual({ attemptCount: 1, nextAttemptAt: 1_005_000 });
    expect(scheduler.isWaiting()).toBe(true);

    scheduler.restore({ kind: "empty" });
    expect(scheduler.snapshot()).toEqual({ attemptCount: 1, nextAttemptAt: 1_005_000 });
    expect(scheduler.isWaiting()).toBe(true);

    scheduler.restore({
      kind: "persisted",
      snapshot: { attemptCount: 2, nextAttemptAt: 1_015_000 },
    });
    expect(scheduler.snapshot()).toEqual({ attemptCount: 2, nextAttemptAt: 1_015_000 });
    expect(scheduler.isWaiting()).toBe(true);

    scheduler.restore({ kind: "persisted", snapshot: null });
    expect(scheduler.snapshot()).toEqual({ attemptCount: 0, nextAttemptAt: null });
    expect(scheduler.isWaiting()).toBe(false);

    scheduler.dispose();
  });
});

describe("createFallbackTracker", () => {
  const healthy: Health = { kind: "healthy", lastFrameAt: 1_000 };
  const unhealthy: Health = { kind: "unhealthy", reason: "eof" };

  it("triggers immediate fallback run only for stretched visible screens", () => {
    const onImmediate = vi.fn();
    const tracker = createFallbackTracker({
      baseInterval: 3_000,
      isVisible: () => true,
      onImmediateFallback: onImmediate,
    });

    tracker.onHealth(healthy);
    expect(tracker.wasStretched()).toBe(true);
    tracker.onHealth(unhealthy);
    expect(onImmediate).toHaveBeenCalledTimes(1);

    tracker.onHealth({ kind: "unhealthy", reason: "error" });
    expect(onImmediate).toHaveBeenCalledTimes(1);
  });

  it("does not trigger immediate fallback for finite schedules, >= 60s polls, unstretched, or hidden screens", () => {
    const onFinite = vi.fn();
    const finiteTracker = createFallbackTracker({
      baseInterval: 2_000,
      finiteSchedule: true,
      isVisible: () => true,
      onImmediateFallback: onFinite,
    });
    finiteTracker.onHealth(healthy);
    finiteTracker.onHealth(unhealthy);
    expect(onFinite).not.toHaveBeenCalled();

    const onSlow = vi.fn();
    const slowTracker = createFallbackTracker({
      baseInterval: 60_000,
      isVisible: () => true,
      onImmediateFallback: onSlow,
    });
    slowTracker.onHealth(healthy);
    slowTracker.onHealth(unhealthy);
    expect(onSlow).not.toHaveBeenCalled();

    const onUnstretched = vi.fn();
    const unstretchedTracker = createFallbackTracker({
      baseInterval: 3_000,
      isVisible: () => true,
      onImmediateFallback: onUnstretched,
    });
    unstretchedTracker.onHealth({ kind: "connecting" });
    unstretchedTracker.onHealth(unhealthy);
    expect(onUnstretched).not.toHaveBeenCalled();

    let visible = false;
    const onHidden = vi.fn();
    const hiddenTracker = createFallbackTracker({
      baseInterval: 3_000,
      isVisible: () => visible,
      onImmediateFallback: onHidden,
    });
    hiddenTracker.onHealth(healthy);
    hiddenTracker.onHealth(unhealthy);
    expect(onHidden).not.toHaveBeenCalled();
    visible = true;
    hiddenTracker.onHealth(unhealthy);
    expect(onHidden).not.toHaveBeenCalled();
  });

  it("triggers immediate fallback once across healthy -> connecting -> unhealthy and does not repeat on retries", () => {
    const onImmediate = vi.fn();
    const tracker = createFallbackTracker({
      baseInterval: 3_000,
      isVisible: () => true,
      onImmediateFallback: onImmediate,
    });

    tracker.onHealth(healthy);
    tracker.onHealth({ kind: "connecting" });
    tracker.onHealth({ kind: "unhealthy", reason: "ready-timeout" });
    expect(onImmediate).toHaveBeenCalledTimes(1);

    tracker.onHealth({ kind: "connecting" });
    tracker.onHealth({ kind: "unhealthy", reason: "eof" });
    expect(onImmediate).toHaveBeenCalledTimes(1);

    tracker.onHealth(healthy);
    tracker.onHealth({ kind: "connecting" });
    tracker.onHealth({ kind: "unhealthy", reason: "eof" });
    expect(onImmediate).toHaveBeenCalledTimes(2);
  });

  it("does not run immediate fallback when schedule is stopped via setBaseInterval(false), supports re-enabling and finite schedules", () => {
    const onImmediate = vi.fn();
    const tracker = createFallbackTracker({
      baseInterval: 3_000,
      isVisible: () => true,
      onImmediateFallback: onImmediate,
    });

    tracker.onHealth(healthy);
    tracker.setBaseInterval(false);
    tracker.onHealth(unhealthy);
    expect(onImmediate).toHaveBeenCalledTimes(0);

    tracker.onHealth(healthy);
    tracker.setBaseInterval(false);
    tracker.setBaseInterval(3_000);
    tracker.onHealth(unhealthy);
    expect(onImmediate).toHaveBeenCalledTimes(1);

    const onFinite = vi.fn();
    const finiteTracker = createFallbackTracker({
      baseInterval: 2_000,
      finiteSchedule: true,
      isVisible: () => true,
      onImmediateFallback: onFinite,
    });
    finiteTracker.onHealth(healthy);
    finiteTracker.setBaseInterval(false);
    finiteTracker.setBaseInterval(2_000);
    finiteTracker.onHealth(unhealthy);
    expect(onFinite).toHaveBeenCalledTimes(0);
  });
});
