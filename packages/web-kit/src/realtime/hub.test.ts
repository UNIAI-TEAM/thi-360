import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createRealtimeHub, HIDDEN_CLOSE_MS } from "./hub";
import { READY_TIMEOUT_MS, SILENCE_TIMEOUT_MS } from "./health";
import {
  createFakeStream,
  FakeBroadcastBus,
  FakeVisibility,
  FakeWebLocks,
  flushMicrotasks,
  type FakeStreamController,
} from "./test-helpers";
import type { StreamOpen, SyncReason } from "./types";

describe("createRealtimeHub", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(1_000_000);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("opens only when subscribed and visible, closes after 60s all-hidden without error, and reopens immediately on visible", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(false);
    const streams: FakeStreamController[] = [];

    const open = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    const syncs: SyncReason[][] = [];
    hub.subscribe("learner.bell", null, (r) => syncs.push(r));
    await flushMicrotasks();

    expect(open).toHaveBeenCalledTimes(0);
    expect(hub.health()).toEqual({ kind: "idle" });

    vis.setVisible(true);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);
    expect(hub.health()).toEqual({ kind: "connecting" });

    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");

    vis.setVisible(false);
    vi.advanceTimersByTime(HIDDEN_CLOSE_MS - 1);
    await flushMicrotasks();
    expect(streams[0]!.closed).toBe(false);
    expect(hub.health().kind).toBe("healthy");

    vi.advanceTimersByTime(1);
    await flushMicrotasks();
    expect(streams[0]!.closed).toBe(true);
    expect(hub.health()).toEqual({ kind: "idle" });

    vi.advanceTimersByTime(120_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);

    vis.setVisible(true);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(2);

    hub.dispose();
  });

  it("delivers keyed, keyless, ready, resync signals and coalesces hidden debt into one visible sync", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    const streams: FakeStreamController[] = [];

    const hub = createRealtimeHub({
      open: async (signal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      },
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    const a1Syncs: SyncReason[][] = [];
    const a2Syncs: SyncReason[][] = [];
    const allAttemptSyncs: SyncReason[][] = [];
    const bellSyncs: SyncReason[][] = [];

    hub.subscribe("attempt", "a1", (r) => a1Syncs.push(r));
    hub.subscribe("attempt", "a2", (r) => a2Syncs.push(r));
    hub.subscribe("attempt", null, (r) => allAttemptSyncs.push(r));
    hub.subscribe("learner.bell", null, (r) => bellSyncs.push(r));
    await flushMicrotasks();

    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(a1Syncs).toEqual([["ready"]]);
    expect(a2Syncs).toEqual([["ready"]]);

    streams[0]!.push({ event: "attempt", key: "a1" });
    await flushMicrotasks();
    expect(a1Syncs).toEqual([["ready"], ["signal"]]);
    expect(a2Syncs).toEqual([["ready"]]);
    expect(allAttemptSyncs).toEqual([["ready"], ["signal"]]);
    expect(bellSyncs).toEqual([["ready"]]);

    streams[0]!.push({ event: "attempt", key: null });
    await flushMicrotasks();
    expect(a1Syncs).toEqual([["ready"], ["signal"], ["signal"]]);
    expect(a2Syncs).toEqual([["ready"], ["signal"]]);

    streams[0]!.push({ event: "resync", key: null });
    await flushMicrotasks();
    expect(bellSyncs).toEqual([["ready"], ["resync"]]);

    vis.setVisible(false);
    streams[0]!.push({ event: "attempt", key: "a1" });
    streams[0]!.push({ event: "resync", key: null });
    await flushMicrotasks();
    expect(a1Syncs).toHaveLength(4);

    vis.setVisible(true);
    await flushMicrotasks();
    expect(a1Syncs).toHaveLength(5);
    expect(a1Syncs[4]).toEqual(["signal", "resync", "visible"]);

    hub.dispose();
  });

  it("reconnects on backoff 5s, 10s, 30s, 60s without extra GETs and never throws UI errors", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    const open = vi.fn<() => Promise<StreamOpen>>().mockRejectedValue(new Error("network down"));

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    const syncs = vi.fn();
    hub.subscribe("desk.tickets", null, syncs);
    await flushMicrotasks();

    expect(open).toHaveBeenCalledTimes(1);
    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "error" });
    expect(syncs).not.toHaveBeenCalled();

    vi.advanceTimersByTime(4_999);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);
    vi.advanceTimersByTime(1);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(2);

    vi.advanceTimersByTime(10_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(3);

    vi.advanceTimersByTime(30_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(4);

    vi.advanceTimersByTime(60_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(5);

    expect(syncs).not.toHaveBeenCalled();

    hub.dispose();
  });

  it("handles evicted by stopping backoff and retrying only on a hidden -> visible transition after eviction", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    const streams: FakeStreamController[] = [];

    const open = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    hub.subscribe("learner.bell", null, () => {});
    await flushMicrotasks();
    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();

    streams[0]!.push({ event: "evicted", key: null });
    await flushMicrotasks();
    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "evicted" });
    expect(streams[0]!.closed).toBe(true);

    vi.advanceTimersByTime(300_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);

    vis.setVisible(false);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);

    vis.setVisible(true);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(2);

    hub.dispose();
  });

  it("keeps evicted blocked on duplicate same-generation session notification and reopens once on hidden -> visible or genuinely new session (evicted-duplicate)", async () => {
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const vis = new FakeVisibility(true);
      const streams: FakeStreamController[] = [];

      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => "E",
        locks,
        createChannel: bus.createChannel,
        visibility: vis,
      });

      hub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      streams[0]!.push({ event: "evicted", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hub.health()).toEqual({ kind: "unhealthy", reason: "evicted" });
      expect(streams).toHaveLength(1);

      hub.notifySessionChange("E");
      await vi.advanceTimersByTimeAsync(100);
      expect(streams).toHaveLength(1);
      expect(hub.health()).toEqual({ kind: "unhealthy", reason: "evicted" });

      vis.setVisible(false);
      await vi.advanceTimersByTimeAsync(50);
      expect(streams).toHaveLength(1);

      vis.setVisible(true);
      await vi.advanceTimersByTimeAsync(100);
      expect(streams).toHaveLength(2);

      streams[1]!.push({ event: "ready", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hub.health().kind).toBe("healthy");
      expect(streams).toHaveLength(2);

      hub.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const vis = new FakeVisibility(true);
      const streams: FakeStreamController[] = [];
      let eventId = "E1";

      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventId,
        locks,
        createChannel: bus.createChannel,
        visibility: vis,
      });

      hub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      streams[0]!.push({ event: "evicted", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hub.health()).toEqual({ kind: "unhealthy", reason: "evicted" });
      expect(streams).toHaveLength(1);

      hub.notifySessionChange("E1");
      await vi.advanceTimersByTimeAsync(100);
      expect(streams).toHaveLength(1);

      eventId = "E2";
      hub.notifySessionChange("E2");
      await vi.advanceTimersByTimeAsync(100);
      expect(streams).toHaveLength(2);

      streams[1]!.push({ event: "ready", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hub.health().kind).toBe("healthy");

      hub.dispose();
    }
  });

  it("stops retrying on 403 across same-session /me polls and reopens on new session epoch even with same principal", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    let epoch = 1;
    const streams: FakeStreamController[] = [];

    const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
      if (epoch === 1) {
        return { kind: "rejected", status: 403, code: "FORBIDDEN" };
      }
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      epoch: () => epoch,
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    hub.subscribe("ops.queues", null, () => {});
    await flushMicrotasks();

    expect(open).toHaveBeenCalledTimes(1);
    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "forbidden" });

    hub.notifySessionChange();
    hub.notifySessionChange();
    vis.setVisible(false);
    vis.setVisible(true);
    vi.advanceTimersByTime(120_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);
    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "forbidden" });

    epoch = 2;
    hub.notifySessionChange();
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(2);

    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");

    hub.dispose();
  });

  it("cancels scheduled backoff on logout or real 401 so advancing timers opens no stream and triggers no GET", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    let principal: string | null = "P1";

    const open = vi.fn<() => Promise<StreamOpen>>().mockRejectedValue(new Error("503"));
    const syncs = vi.fn();

    const hub = createRealtimeHub({
      open,
      principal: () => principal,
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    hub.subscribe("attempt", "a1", syncs);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);

    principal = null;
    hub.notifyLogout();

    vi.advanceTimersByTime(300_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);
    expect(syncs).not.toHaveBeenCalled();

    const open401 = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
      kind: "rejected",
      status: 401,
      code: "ACCESS_EXPIRED",
    });
    const hub2 = createRealtimeHub({
      open: open401,
      principal: () => "P1",
      locks: new FakeWebLocks(),
      createChannel: new FakeBroadcastBus().createChannel,
      visibility: new FakeVisibility(true),
    });
    const syncs2 = vi.fn();
    hub2.subscribe("attempt", "a1", syncs2);
    await flushMicrotasks();
    expect(open401).toHaveBeenCalledTimes(1);

    vi.advanceTimersByTime(300_000);
    await flushMicrotasks();
    expect(open401).toHaveBeenCalledTimes(1);
    expect(syncs2).not.toHaveBeenCalled();

    hub.dispose();
    hub2.dispose();
  });

  it("cancels ready and silence timeouts when ready or signal arrives before deadline", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    const streams: FakeStreamController[] = [];

    const open = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    const healthChanges: string[] = [];
    hub.onHealth((h) => healthChanges.push(h.kind));
    hub.subscribe("attempt", "a1", () => {});
    await flushMicrotasks();

    vi.advanceTimersByTime(READY_TIMEOUT_MS - 1);
    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");

    vi.advanceTimersByTime(5_000);
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");
    expect(open).toHaveBeenCalledTimes(1);

    vi.advanceTimersByTime(SILENCE_TIMEOUT_MS - 5_001);
    streams[0]!.push({ event: "attempt", key: "a1" });
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");

    vi.advanceTimersByTime(SILENCE_TIMEOUT_MS - 1);
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");
    expect(healthChanges).toEqual(["connecting", "healthy"]);

    hub.dispose();
  });

  it("closes stream and distributes no frames on principal mismatch", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const syncs = vi.fn();

    const hub = createRealtimeHub({
      open: async () => ({ kind: "mismatch" }),
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    hub.subscribe("learner.bell", null, syncs);
    await flushMicrotasks();

    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    expect(syncs).not.toHaveBeenCalled();

    vi.advanceTimersByTime(120_000);
    await flushMicrotasks();
    expect(syncs).not.toHaveBeenCalled();

    hub.dispose();
  });

  it("closes stream and schedules reconnect on ready-timeout and silence-timeout", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    const streams: FakeStreamController[] = [];

    const open = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    hub.subscribe("attempt", "a1", () => {});
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);

    vi.advanceTimersByTime(READY_TIMEOUT_MS);
    await flushMicrotasks();
    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "ready-timeout" });
    expect(streams[0]!.closed).toBe(true);

    vi.advanceTimersByTime(5_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(2);

    streams[1]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");

    vi.advanceTimersByTime(SILENCE_TIMEOUT_MS);
    await flushMicrotasks();
    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "silent" });
    expect(streams[1]!.closed).toBe(true);

    vi.advanceTimersByTime(5_000);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(3);

    hub.dispose();
  });

  it("does not reopen stream or trigger visible sync after 401 without epoch until a new session occurs", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    const streams: FakeStreamController[] = [];
    let allowOpen = false;

    const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
      if (!allowOpen) {
        return { kind: "rejected", status: 401, code: null };
      }
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    const sync = vi.fn();
    hub.subscribe("attempt", null, sync);
    await flushMicrotasks();

    expect(open).toHaveBeenCalledTimes(1);
    expect(hub.health()).toEqual({ kind: "unhealthy", reason: "closed" });

    vis.setVisible(false);
    vis.setVisible(true);
    await flushMicrotasks();

    expect([open.mock.calls.length, sync.mock.calls.length]).toEqual([1, 0]);

    allowOpen = true;
    hub.notifySessionChange();
    await flushMicrotasks();

    expect(open).toHaveBeenCalledTimes(2);
    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hub.health().kind).toBe("healthy");

    hub.dispose();
  });

  it("preserves backoff step and delay across hide/show lock release at 0/4999/5000ms and 10s/30s/60s steps", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const vis = new FakeVisibility(true);
    const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
      kind: "rejected",
      status: 503,
      code: null,
    });

    const hub = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: vis,
    });

    hub.subscribe("attempt", null, () => {});
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);

    vis.setVisible(false);
    await flushMicrotasks();
    vis.setVisible(true);
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(1);

    await vi.advanceTimersByTimeAsync(4_999);
    expect(open).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(open).toHaveBeenCalledTimes(2);

    for (const [stepDelay, expectedCalls] of [
      [10_000, 3],
      [30_000, 4],
      [60_000, 5],
    ] as const) {
      vis.setVisible(false);
      await flushMicrotasks();
      vis.setVisible(true);
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(expectedCalls - 1);

      await vi.advanceTimersByTimeAsync(stepDelay - 1);
      expect(open).toHaveBeenCalledTimes(expectedCalls - 1);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(expectedCalls);
    }

    hub.dispose();
  });

  it("records backoff on ready-timeout and silence-timeout while hidden and respects 5s window on re-show", async () => {
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const vis = new FakeVisibility(true);
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: vis,
      });

      hub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      expect(streams).toHaveLength(1);

      vis.setVisible(false);
      await vi.advanceTimersByTimeAsync(READY_TIMEOUT_MS + 1);

      vis.setVisible(true);
      await flushMicrotasks();
      expect(streams).toHaveLength(1);

      await vi.advanceTimersByTimeAsync(4_998);
      expect(streams).toHaveLength(1);

      await vi.advanceTimersByTimeAsync(1);
      expect(streams).toHaveLength(2);

      hub.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const vis = new FakeVisibility(true);
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: vis,
      });

      hub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      vis.setVisible(false);
      await vi.advanceTimersByTimeAsync(READY_TIMEOUT_MS + 5_001);

      vis.setVisible(true);
      await flushMicrotasks();
      expect(streams).toHaveLength(2);

      hub.dispose();
    }

    for (const showAfterMs of [1, 5_001] as const) {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const vis = new FakeVisibility(true);
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: vis,
      });

      hub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      await vi.advanceTimersByTimeAsync(30_000);
      vis.setVisible(false);
      await vi.advanceTimersByTimeAsync(30_000 + showAfterMs);

      vis.setVisible(true);
      await flushMicrotasks();

      if (showAfterMs < 5_000) {
        expect(streams).toHaveLength(1);
        await vi.advanceTimersByTimeAsync(5_000 - showAfterMs - 1);
        expect(streams).toHaveLength(1);
        await vi.advanceTimersByTimeAsync(1);
        expect(streams).toHaveLength(2);
      } else {
        expect(streams).toHaveLength(2);
      }

      hub.dispose();
    }
  });

  it("preserves backoff and stays poll-only when shared storage throws QuotaExceededError or is unavailable until writable again", async () => {
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const vis = new FakeVisibility(true);
      const entries = new Map<string, string>();
      let quotaFull = true;
      const storage = {
        getItem: (key: string) => entries.get(key) ?? null,
        setItem: (key: string, value: string) => {
          if (quotaFull) {
            throw new DOMException("full", "QuotaExceededError");
          }
          entries.set(key, value);
        },
      };
      const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
        kind: "rejected",
        status: 503,
        code: null,
      });

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: vis,
        storage,
      });

      hub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(0);

      vis.setVisible(false);
      await flushMicrotasks();
      vis.setVisible(true);
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(0);
      expect(hub.health().kind).toBe("unhealthy");

      await vi.advanceTimersByTimeAsync(4_999);
      expect(open).toHaveBeenCalledTimes(0);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(0);

      quotaFull = false;
      await vi.advanceTimersByTimeAsync(9_999);
      expect(open).toHaveBeenCalledTimes(0);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(1);

      await vi.advanceTimersByTimeAsync(29_999);
      expect(open).toHaveBeenCalledTimes(1);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(2);

      await vi.advanceTimersByTimeAsync(59_999);
      expect(open).toHaveBeenCalledTimes(2);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(3);

      hub.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const vis = new FakeVisibility(true);
      const entries = new Map<string, string>();
      let quotaFull = true;
      const storage = {
        getItem: (key: string) => entries.get(key) ?? null,
        setItem: (key: string, value: string) => {
          if (quotaFull) {
            throw new DOMException("full", "QuotaExceededError");
          }
          entries.set(key, value);
        },
      };
      const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
        kind: "rejected",
        status: 503,
        code: null,
      });

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: vis,
        storage,
      });

      hub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(0);

      vis.setVisible(false);
      await flushMicrotasks();
      quotaFull = false;
      vis.setVisible(true);
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(0);

      await vi.advanceTimersByTimeAsync(4_999);
      expect(open).toHaveBeenCalledTimes(0);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(1);

      await vi.advanceTimersByTimeAsync(9_999);
      expect(open).toHaveBeenCalledTimes(1);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(2);

      hub.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
        kind: "rejected",
        status: 503,
        code: null,
      });

      const noStorageHub = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage: null,
      });
      noStorageHub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      expect(noStorageHub.health()).toEqual({ kind: "unhealthy", reason: "closed" });
      expect(open).toHaveBeenCalledTimes(0);
      noStorageHub.dispose();

      const securityHub = createRealtimeHub({
        open,
        principal: () => "P1",
        locks: new FakeWebLocks(),
        createChannel: new FakeBroadcastBus().createChannel,
        visibility: new FakeVisibility(true),
        storage: {
          getItem: () => {
            throw new DOMException("denied", "SecurityError");
          },
          setItem: () => {
            throw new DOMException("denied", "SecurityError");
          },
        },
      });
      securityHub.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      expect(securityHub.health()).toEqual({ kind: "unhealthy", reason: "closed" });
      expect(open).toHaveBeenCalledTimes(0);
      securityHub.dispose();
    }
  });
});
