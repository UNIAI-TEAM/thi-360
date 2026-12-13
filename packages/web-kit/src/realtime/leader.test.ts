import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createRealtimeHub } from "./hub";
import { REALTIME_CHANNEL_NAME } from "./leader";
import {
  createFakeStream,
  FakeBroadcastBus,
  FakeVisibility,
  FakeWebLocks,
  flushMicrotasks,
  type FakeStreamController,
} from "./test-helpers";
import type { SyncReason } from "./types";

describe("Multi-tab leader coordination (AC-5)", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(1_000_000);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("opens a single stream across two tabs and delivers frames only to matching principal", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const visA = new FakeVisibility(true);
    const visB = new FakeVisibility(true);
    const streams: FakeStreamController[] = [];

    const openA = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });
    const openB = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    let principalB: string | null = "P1";
    const hubA = createRealtimeHub({
      open: openA,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: visA,
    });
    const hubB = createRealtimeHub({
      open: openB,
      principal: () => principalB,
      locks,
      createChannel: bus.createChannel,
      visibility: visB,
    });

    const syncA: SyncReason[][] = [];
    const syncB: SyncReason[][] = [];
    hubA.subscribe("attempt", "a1", (r) => syncA.push(r));
    hubB.subscribe("attempt", "a1", (r) => syncB.push(r));
    await flushMicrotasks();

    expect(openA).toHaveBeenCalledTimes(1);
    expect(openB).toHaveBeenCalledTimes(0);

    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hubA.health().kind).toBe("healthy");
    expect(hubB.health().kind).toBe("healthy");
    expect(syncA).toEqual([["ready"]]);
    expect(syncB).toEqual([["ready"]]);

    streams[0]!.push({ event: "attempt", key: "a1" });
    await flushMicrotasks();
    expect(syncA).toEqual([["ready"], ["signal"]]);
    expect(syncB).toEqual([["ready"], ["signal"]]);

    vi.advanceTimersByTime(25_000);
    streams[0]!.push({ event: "ping", key: null });
    await flushMicrotasks();
    vi.advanceTimersByTime(25_000);
    streams[0]!.push({ event: "ping", key: null });
    await flushMicrotasks();
    vi.advanceTimersByTime(25_000);
    await flushMicrotasks();
    expect(hubA.health().kind).toBe("healthy");
    expect(hubB.health().kind).toBe("healthy");
    expect(syncB).toEqual([["ready"], ["signal"]]);

    principalB = "P2";
    streams[0]!.push({ event: "attempt", key: "a1" });
    await flushMicrotasks();
    expect(syncA).toEqual([["ready"], ["signal"], ["signal"]]);
    expect(syncB).toEqual([["ready"], ["signal"]]);

    hubA.dispose();
    hubB.dispose();
  });

  it("gives a newly joined tab current health and frame age without treating it as new ready", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const streams: FakeStreamController[] = [];

    const hubA = createRealtimeHub({
      open: async (signal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      },
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    hubA.subscribe("desk.tickets", null, () => {});
    await flushMicrotasks();
    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();

    vi.advanceTimersByTime(25_000);

    const openB = vi.fn();
    const syncB: SyncReason[][] = [];
    const hubB = createRealtimeHub({
      open: openB,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    hubB.subscribe("desk.tickets", null, (r) => syncB.push(r));
    await flushMicrotasks();

    expect(openB).not.toHaveBeenCalled();
    expect(hubB.health()).toEqual({ kind: "healthy", lastFrameAt: 1_000_000 });
    expect(syncB).toEqual([]);

    vi.advanceTimersByTime(34_999);
    expect(hubB.health().kind).toBe("healthy");
    vi.advanceTimersByTime(1);
    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });

    hubA.dispose();
    hubB.dispose();
  });

  it("enters fallback on follower after 60s silence if leader hangs without opening a second stream", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const openB = vi.fn();

    const leaderChannel = bus.createChannel(REALTIME_CHANNEL_NAME);
    void locks.request(REALTIME_CHANNEL_NAME, {}, () => new Promise<void>(() => {}));
    await flushMicrotasks();

    const hubB = createRealtimeHub({
      open: openB,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    hubB.subscribe("learner.bell", null, () => {});
    await flushMicrotasks();

    leaderChannel.postMessage({
      type: "frame",
      leaderId: "hung-leader",
      principal: "P1",
      frame: { event: "ready", key: null },
      at: Date.now(),
    });
    await flushMicrotasks();
    expect(hubB.health().kind).toBe("healthy");

    vi.advanceTimersByTime(59_999);
    expect(hubB.health().kind).toBe("healthy");
    vi.advanceTimersByTime(1);

    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });
    expect(openB).not.toHaveBeenCalled();

    leaderChannel.close();
    hubB.dispose();
  });

  it("transfers lock when leader leaves page, opens one new stream, and syncs all tabs on ready", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const streamsA: FakeStreamController[] = [];
    const streamsB: FakeStreamController[] = [];
    const openC = vi.fn();

    const hubA = createRealtimeHub({
      open: async (signal) => {
        const s = createFakeStream("P1", signal);
        streamsA.push(s);
        return s.openResult;
      },
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });
    const hubB = createRealtimeHub({
      open: async (signal) => {
        const s = createFakeStream("P1", signal);
        streamsB.push(s);
        return s.openResult;
      },
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });
    const hubC = createRealtimeHub({
      open: openC,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    const syncB: SyncReason[][] = [];
    const syncC: SyncReason[][] = [];
    hubA.subscribe("ops.queues", null, () => {});
    hubB.subscribe("ops.queues", null, (r) => syncB.push(r));
    hubC.subscribe("ops.queues", null, (r) => syncC.push(r));
    await flushMicrotasks();

    streamsA[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(syncB).toEqual([["ready"]]);
    expect(syncC).toEqual([["ready"]]);

    hubA.dispose();
    await flushMicrotasks(10);

    expect(streamsA[0]!.closed).toBe(true);
    expect(streamsB).toHaveLength(1);
    expect(openC).not.toHaveBeenCalled();

    streamsB[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hubB.health().kind).toBe("healthy");
    expect(hubC.health().kind).toBe("healthy");
    expect(syncB).toEqual([["ready"], ["ready"]]);
    expect(syncC).toEqual([["ready"], ["ready"]]);

    hubB.dispose();
    hubC.dispose();
  });

  it("closes stream and releases lock when all subscribers across origin unsubscribe, and reconnects while leader hidden if follower visible", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const visA = new FakeVisibility(true);
    const visB = new FakeVisibility(true);
    const streamsA: FakeStreamController[] = [];

    const openA = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streamsA.push(s);
      return s.openResult;
    });

    const hubA = createRealtimeHub({
      open: openA,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: visA,
    });
    const hubB = createRealtimeHub({
      open: vi.fn(),
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: visB,
    });

    const unsubA = hubA.subscribe("desk.tickets", null, () => {});
    const unsubB = hubB.subscribe("desk.tickets", null, () => {});
    await flushMicrotasks();

    streamsA[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(locks.isHeld(REALTIME_CHANNEL_NAME)).toBe(true);

    visA.setVisible(false);
    streamsA[0]!.end();
    await flushMicrotasks();
    expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "eof" });
    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "eof" });

    vi.advanceTimersByTime(5_000);
    await flushMicrotasks();
    expect(openA).toHaveBeenCalledTimes(2);
    streamsA[1]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hubB.health().kind).toBe("healthy");

    unsubA();
    await flushMicrotasks();
    expect(locks.isHeld(REALTIME_CHANNEL_NAME)).toBe(true);

    unsubB();
    await flushMicrotasks();
    expect(streamsA[1]!.closed).toBe(true);
    expect(locks.isHeld(REALTIME_CHANNEL_NAME)).toBe(false);

    hubA.dispose();
    hubB.dispose();
  });

  it("stays permanently unhealthy (poll-only) when streaming fetch, Web Locks, or BroadcastChannel is missing", () => {
    const open = vi.fn();

    const noLocks = createRealtimeHub({
      open,
      principal: () => "P1",
      locks: null,
      createChannel: new FakeBroadcastBus().createChannel,
      supportsStreamingFetch: true,
    });
    expect(noLocks.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    noLocks.subscribe("attempt", "a1", () => {});
    expect(open).not.toHaveBeenCalled();

    const noBc = createRealtimeHub({
      open,
      principal: () => "P1",
      locks: new FakeWebLocks(),
      createChannel: null,
      supportsStreamingFetch: true,
    });
    expect(noBc.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    noBc.subscribe("attempt", "a1", () => {});
    expect(open).not.toHaveBeenCalled();

    const noStream = createRealtimeHub({
      open,
      principal: () => "P1",
      locks: new FakeWebLocks(),
      createChannel: new FakeBroadcastBus().createChannel,
      supportsStreamingFetch: false,
    });
    expect(noStream.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    noStream.subscribe("attempt", "a1", () => {});
    expect(open).not.toHaveBeenCalled();
  });
});
