import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createHealthTracker, READY_TIMEOUT_MS, SILENCE_TIMEOUT_MS } from "./health";
import type { Health } from "./types";

describe("HealthTracker", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(1_000_000);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("becomes healthy only after ready within 10 seconds", () => {
    const events: Health[] = [];
    const onTimeout = vi.fn();
    const tracker = createHealthTracker({ onTimeout });
    tracker.onChange((h) => events.push(h));

    expect(tracker.current()).toEqual({ kind: "idle" });

    tracker.startConnecting();
    expect(tracker.current()).toEqual({ kind: "connecting" });

    tracker.onFrame();
    expect(tracker.current()).toEqual({ kind: "connecting" });

    vi.advanceTimersByTime(READY_TIMEOUT_MS - 1);
    tracker.onReady();
    expect(tracker.current()).toEqual({ kind: "healthy", lastFrameAt: 1_000_000 + READY_TIMEOUT_MS - 1 });

    vi.advanceTimersByTime(5_000);
    expect(onTimeout).not.toHaveBeenCalled();
    expect(tracker.current().kind).toBe("healthy");
    expect(events.map((e) => e.kind)).toEqual(["connecting", "healthy"]);
    tracker.dispose();
  });

  it("marks unhealthy ready-timeout if ready does not arrive within 10 seconds", () => {
    const onTimeout = vi.fn();
    const tracker = createHealthTracker({ onTimeout });

    tracker.startConnecting();
    vi.advanceTimersByTime(READY_TIMEOUT_MS);

    expect(tracker.current()).toEqual({ kind: "unhealthy", reason: "ready-timeout" });
    expect(onTimeout).toHaveBeenCalledWith("ready-timeout");
    tracker.dispose();
  });

  it("marks unhealthy silent after 60 seconds without frames and resets on each real frame", () => {
    const onTimeout = vi.fn();
    const tracker = createHealthTracker({ onTimeout });

    tracker.startConnecting();
    tracker.onReady();

    vi.advanceTimersByTime(SILENCE_TIMEOUT_MS - 1);
    expect(tracker.current().kind).toBe("healthy");

    tracker.onFrame();
    vi.advanceTimersByTime(SILENCE_TIMEOUT_MS - 1);
    expect(tracker.current().kind).toBe("healthy");
    expect(onTimeout).not.toHaveBeenCalled();

    vi.advanceTimersByTime(1);
    expect(tracker.current()).toEqual({ kind: "unhealthy", reason: "silent" });
    expect(onTimeout).toHaveBeenCalledWith("silent");
    tracker.dispose();
  });

  it("transitions cleanly on explicit error, eof, closed, evicted, forbidden, and idle", () => {
    const tracker = createHealthTracker();
    tracker.startConnecting();
    tracker.onReady();

    for (const reason of ["error", "eof", "closed", "evicted", "forbidden"] as const) {
      tracker.markUnhealthy(reason);
      expect(tracker.current()).toEqual({ kind: "unhealthy", reason });
    }

    tracker.markIdle();
    expect(tracker.current()).toEqual({ kind: "idle" });
    vi.advanceTimersByTime(SILENCE_TIMEOUT_MS * 2);
    expect(tracker.current()).toEqual({ kind: "idle" });
    tracker.dispose();
  });

  it("applies follower snapshot using remaining frame age without extending silence budget", () => {
    const onTimeout = vi.fn();
    const tracker = createHealthTracker({ onTimeout });

    tracker.applyFollowerSnapshot({ kind: "healthy", lastFrameAt: 975_000 }, 25_000);
    expect(tracker.current()).toEqual({ kind: "healthy", lastFrameAt: 975_000 });

    vi.advanceTimersByTime(34_999);
    expect(tracker.current().kind).toBe("healthy");

    vi.advanceTimersByTime(1);
    expect(tracker.current()).toEqual({ kind: "unhealthy", reason: "silent" });
    expect(onTimeout).toHaveBeenCalledWith("silent");

    const staleTracker = createHealthTracker({ onTimeout });
    staleTracker.applyFollowerSnapshot({ kind: "healthy", lastFrameAt: 900_000 }, 60_000);
    expect(staleTracker.current()).toEqual({ kind: "unhealthy", reason: "silent" });

    tracker.dispose();
    staleTracker.dispose();
  });

  it("computes remaining silence budget from lastFrameAt at receipt time and ignores older healthy snapshots", () => {
    const tracker = createHealthTracker();
    vi.setSystemTime(1_061_000);

    tracker.applyFollowerSnapshot({ kind: "healthy", lastFrameAt: 1_000_000 }, 0);
    expect(tracker.current()).toEqual({ kind: "unhealthy", reason: "silent" });

    const active = createHealthTracker();
    vi.setSystemTime(1_020_000);
    active.applyFollowerSnapshot({ kind: "healthy", lastFrameAt: 1_015_000 });
    expect(active.current()).toEqual({ kind: "healthy", lastFrameAt: 1_015_000 });

    active.applyFollowerSnapshot({ kind: "healthy", lastFrameAt: 1_000_000 });
    expect(active.current()).toEqual({ kind: "healthy", lastFrameAt: 1_015_000 });

    tracker.dispose();
    active.dispose();
  });
});
