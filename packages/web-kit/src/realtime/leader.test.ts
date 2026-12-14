import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createRealtimeHub } from "./hub";
import {
  createOriginStateStore,
  MAX_RECENT_SESSION_EVENT_IDS,
  REALTIME_CHANNEL_NAME,
} from "./leader";
import { createFallbackTracker } from "./schedule";
import {
  createFakeStream,
  FakeBroadcastBus,
  FakeVisibility,
  FakeWebLocks,
  flushMicrotasks,
  type FakeStreamController,
} from "./test-helpers";
import type { StreamOpen, SyncReason } from "./types";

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

  it("opens stream when subscriber is in a hidden tab and another unsubscribed tab is visible, regardless of order, and closes when last subscriber leaves", async () => {
    const bus1 = new FakeBroadcastBus();
    const locks1 = new FakeWebLocks();
    const visA1 = new FakeVisibility(false);
    const visB1 = new FakeVisibility(false);
    const streams1: FakeStreamController[] = [];
    const open1 = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams1.push(s);
      return s.openResult;
    });

    const hubA1 = createRealtimeHub({
      open: open1,
      principal: () => "P1",
      locks: locks1,
      createChannel: bus1.createChannel,
      visibility: visA1,
    });
    const hubB1 = createRealtimeHub({
      open: open1,
      principal: () => "P1",
      locks: locks1,
      createChannel: bus1.createChannel,
      visibility: visB1,
    });

    const unsubA1 = hubA1.subscribe("attempt", null, () => {});
    await flushMicrotasks();
    expect(streams1).toHaveLength(0);

    visB1.setVisible(true);
    await flushMicrotasks();
    expect(streams1).toHaveLength(1);

    unsubA1();
    await flushMicrotasks();
    expect(streams1[0]!.closed).toBe(true);
    expect(locks1.isHeld(REALTIME_CHANNEL_NAME)).toBe(false);

    hubA1.dispose();
    hubB1.dispose();

    const bus2 = new FakeBroadcastBus();
    const locks2 = new FakeWebLocks();
    const visB2 = new FakeVisibility(true);
    const visA2 = new FakeVisibility(false);
    const streams2: FakeStreamController[] = [];
    const open2 = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams2.push(s);
      return s.openResult;
    });

    const hubB2 = createRealtimeHub({
      open: open2,
      principal: () => "P1",
      locks: locks2,
      createChannel: bus2.createChannel,
      visibility: visB2,
    });
    const hubA2 = createRealtimeHub({
      open: open2,
      principal: () => "P1",
      locks: locks2,
      createChannel: bus2.createChannel,
      visibility: visA2,
    });

    const unsubA2 = hubA2.subscribe("attempt", null, () => {});
    await flushMicrotasks();
    expect(streams2).toHaveLength(1);

    streams2[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hubA2.health().kind).toBe("healthy");

    unsubA2();
    await flushMicrotasks();
    expect(streams2[0]!.closed).toBe(true);
    expect(locks2.isHeld(REALTIME_CHANNEL_NAME)).toBe(false);

    hubA2.dispose();
    hubB2.dispose();
  });

  it("stops peer tabs in the same session after leader 401 and reopens only on a new session epoch", async () => {
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const visA = new FakeVisibility(true);
    const visB = new FakeVisibility(true);
    const streams: FakeStreamController[] = [];
    let epoch = 1;

    const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
      if (epoch === 1) {
        return { kind: "rejected", status: 401, code: null };
      }
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hubA = createRealtimeHub({
      open,
      principal: () => "P1",
      epoch: () => epoch,
      locks,
      createChannel: bus.createChannel,
      visibility: visA,
    });
    const hubB = createRealtimeHub({
      open,
      principal: () => "P1",
      epoch: () => epoch,
      locks,
      createChannel: bus.createChannel,
      visibility: visB,
    });

    const syncB = vi.fn();
    hubA.subscribe("attempt", null, () => {});
    hubB.subscribe("attempt", null, syncB);
    await flushMicrotasks();
    await flushMicrotasks();

    expect(open).toHaveBeenCalledTimes(1);
    expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    expect(locks.isHeld(REALTIME_CHANNEL_NAME)).toBe(false);

    visB.setVisible(false);
    visB.setVisible(true);
    await vi.advanceTimersByTimeAsync(120_000);
    expect(open).toHaveBeenCalledTimes(1);
    expect(syncB).not.toHaveBeenCalled();

    epoch = 2;
    hubB.notifySessionChange();
    await flushMicrotasks();
    expect(open).toHaveBeenCalledTimes(2);
    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();
    expect(hubB.health().kind).toBe("healthy");

    hubA.dispose();
    hubB.dispose();
  });

  it("stops a newly promoted leader when a delayed 401 stop notification arrives after lock transfer", async () => {
    const bus = new FakeBroadcastBus();
    const send = bus.deliver.bind(bus);
    bus.deliver = (name, sender, message) => {
      if (
        typeof message === "object" &&
        message !== null &&
        "type" in message &&
        (message.type === "session-stopped" || message.type === "state")
      ) {
        setTimeout(() => send(name, sender, message), 10);
        return;
      }
      send(name, sender, message);
    };

    const locks = new FakeWebLocks();
    const streamsB: FakeStreamController[] = [];
    const openA = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
      kind: "rejected",
      status: 401,
      code: null,
    });
    const openB = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
      const s = createFakeStream("P1", signal);
      streamsB.push(s);
      return s.openResult;
    });

    const hubA = createRealtimeHub({
      open: openA,
      principal: () => "P1",
      epoch: () => 1,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });
    const hubB = createRealtimeHub({
      open: openB,
      principal: () => "P1",
      epoch: () => 1,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    hubA.subscribe("attempt", null, () => {});
    hubB.subscribe("attempt", null, () => {});
    await flushMicrotasks(10);

    await vi.advanceTimersByTimeAsync(10);
    await flushMicrotasks();

    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    expect(locks.isHeld(REALTIME_CHANNEL_NAME)).toBe(false);
    if (streamsB.length > 0) {
      expect(streamsB[0]!.closed).toBe(true);
    }

    const callsAfterStop = openB.mock.calls.length;
    await vi.advanceTimersByTimeAsync(120_000);
    expect(openB).toHaveBeenCalledTimes(callsAfterStop);

    hubA.dispose();
    hubB.dispose();
  });

  it("triggers immediate fallback once on stretched follower after leader handover fails by ready-timeout or eof", async () => {
    for (const failureMode of ["ready-timeout", "eof"] as const) {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      const get = vi.fn();
      const fallback = createFallbackTracker({
        baseInterval: 3_000,
        onImmediateFallback: get,
      });
      hubB.onHealth(fallback.onHealth);

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();

      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();
      expect(hubB.health().kind).toBe("healthy");

      hubA.dispose();
      await flushMicrotasks(10);

      if (failureMode === "ready-timeout") {
        await vi.advanceTimersByTimeAsync(10_001);
        expect([hubB.health().kind, get.mock.calls.length]).toEqual(["unhealthy", 1]);

        await vi.advanceTimersByTimeAsync(5_000 + 10_001);
        expect(get).toHaveBeenCalledTimes(1);
      } else {
        streams[1]!.end();
        await flushMicrotasks();
        expect([hubB.health().kind, get.mock.calls.length]).toEqual(["unhealthy", 1]);

        await vi.advanceTimersByTimeAsync(5_000);
        streams[2]!.end();
        await flushMicrotasks();
        expect(get).toHaveBeenCalledTimes(1);
      }

      hubB.dispose();
    }
  });

  it("computes delayed follower state age at receipt time (59s/60s/61s) and ignores stale state after newer state", async () => {
    for (const delayMs of [59_000, 60_000, 61_000] as const) {
      vi.setSystemTime(1_000_000);
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      hubA.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      const send = bus.deliver.bind(bus);
      bus.deliver = (name, sender, message) => {
        if (
          typeof message === "object" &&
          message !== null &&
          "type" in message &&
          message.type === "state"
        ) {
          setTimeout(() => send(name, sender, message), delayMs);
          return;
        }
        send(name, sender, message);
      };

      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();

      if (delayMs === 59_000) {
        await vi.advanceTimersByTimeAsync(59_000);
        expect(hubB.health().kind).toBe("healthy");
        await vi.advanceTimersByTimeAsync(999);
        expect(hubB.health().kind).toBe("healthy");
        await vi.advanceTimersByTimeAsync(1);
        expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });
      } else {
        await vi.advanceTimersByTimeAsync(delayMs + 1);
        expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });
      }

      hubA.dispose();
      hubB.dispose();
    }

    vi.setSystemTime(1_000_000);
    const bus = new FakeBroadcastBus();
    const locks = new FakeWebLocks();
    const streams: FakeStreamController[] = [];
    const open = vi.fn(async (signal: AbortSignal) => {
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hubA = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });
    hubA.subscribe("attempt", null, () => {});
    await flushMicrotasks();
    streams[0]!.push({ event: "ready", key: null });
    await flushMicrotasks();

    const send = bus.deliver.bind(bus);
    let delayedOnce = false;
    bus.deliver = (name, sender, message) => {
      if (
        !delayedOnce &&
        typeof message === "object" &&
        message !== null &&
        "type" in message &&
        message.type === "state"
      ) {
        delayedOnce = true;
        setTimeout(() => send(name, sender, message), 5_000);
        return;
      }
      send(name, sender, message);
    };

    const hubB = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });
    hubB.subscribe("attempt", null, () => {});
    await flushMicrotasks();

    await vi.advanceTimersByTimeAsync(2_000);
    streams[0]!.end();
    await flushMicrotasks();
    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "eof" });

    await vi.advanceTimersByTimeAsync(3_000);
    await flushMicrotasks();
    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "eof" });

    hubA.dispose();
    hubB.dispose();
  });

  it("does not reopen stream on lock-acquiring peer when 401 stop notification is delayed on the bus", async () => {
    const bus = new FakeBroadcastBus();
    const send = bus.deliver.bind(bus);
    bus.deliver = (...args) => {
      setTimeout(() => send(...args), 20);
    };

    const locks = new FakeWebLocks();
    let epoch = 1;
    const streams: FakeStreamController[] = [];
    const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
      if (epoch === 1) {
        return { kind: "rejected", status: 401, code: null };
      }
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hubA = createRealtimeHub({
      open,
      principal: () => "P1",
      epoch: () => epoch,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });
    const hubB = createRealtimeHub({
      open,
      principal: () => "P1",
      epoch: () => epoch,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    hubA.subscribe("attempt", null, () => {});
    hubB.subscribe("attempt", null, () => {});
    await vi.advanceTimersByTimeAsync(25);

    expect(open).toHaveBeenCalledTimes(1);
    expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    expect(locks.isHeld(REALTIME_CHANNEL_NAME)).toBe(false);

    epoch = 2;
    hubB.notifySessionChange();
    await vi.advanceTimersByTimeAsync(25);

    expect(open).toHaveBeenCalledTimes(2);
    streams[0]!.push({ event: "ready", key: null });
    await vi.advanceTimersByTimeAsync(25);
    expect(hubB.health().kind).toBe("healthy");
    expect(hubA.health().kind).toBe("healthy");

    hubA.dispose();
    hubB.dispose();
  });

  it("prevents lock-acquiring peer from opening or syncing before delayed 401 bus message arrives", async () => {
    const bus = new FakeBroadcastBus();
    const send = bus.deliver.bind(bus);
    const locks = new FakeWebLocks();
    const streams: FakeStreamController[] = [];

    const hubA = createRealtimeHub({
      open: async () => ({ kind: "rejected", status: 401, code: null }),
      principal: () => "P1",
      epoch: () => 1,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });
    const hubB = createRealtimeHub({
      open: async (signal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      },
      principal: () => "P1",
      epoch: () => 1,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
    });

    const syncB = vi.fn();
    hubA.subscribe("attempt", null, () => {});
    hubB.subscribe("attempt", null, syncB);
    bus.deliver = (...args) => {
      setTimeout(() => send(...args), 20);
    };

    await flushMicrotasks();
    await flushMicrotasks();
    streams[0]?.push({ event: "ready", key: null });
    await flushMicrotasks();
    await vi.advanceTimersByTimeAsync(25);

    expect([streams.length, syncB.mock.calls.length, streams[0]?.closed]).toEqual([0, 0, undefined]);

    hubA.dispose();
    hubB.dispose();
  });

  it("preserves backoff across tab visibility swap and async bus delivery for both directions and 5/10/30/60s steps", async () => {
    const bus = new FakeBroadcastBus();
    const send = bus.deliver.bind(bus);
    bus.deliver = (...args) => {
      setTimeout(() => send(...args), 1);
    };

    const locks = new FakeWebLocks();
    const visA = new FakeVisibility(true);
    const visB = new FakeVisibility(false);
    const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
      kind: "rejected",
      status: 503,
      code: null,
    });

    const hubA = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: visA,
    });
    const hubB = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: visB,
    });

    hubA.subscribe("attempt", null, () => {});
    hubB.subscribe("attempt", null, () => {});
    await vi.advanceTimersByTimeAsync(100);
    visA.setVisible(false);
    await vi.advanceTimersByTimeAsync(100);
    visB.setVisible(true);
    await vi.advanceTimersByTimeAsync(100);

    expect(open).toHaveBeenCalledTimes(1);

    await vi.advanceTimersByTimeAsync(4_699);
    expect(open).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(open).toHaveBeenCalledTimes(2);

    const steps = [
      { delayMs: 10_000, hide: visB, show: visA, expectedAfter: 3 },
      { delayMs: 30_000, hide: visA, show: visB, expectedAfter: 4 },
      { delayMs: 60_000, hide: visB, show: visA, expectedAfter: 5 },
    ] as const;

    for (const step of steps) {
      await vi.advanceTimersByTimeAsync(100);
      step.hide.setVisible(false);
      await vi.advanceTimersByTimeAsync(100);
      step.show.setVisible(true);
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(step.expectedAfter - 1);

      await vi.advanceTimersByTimeAsync(step.delayMs - 301);
      expect(open).toHaveBeenCalledTimes(step.expectedAfter - 1);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(step.expectedAfter);
    }

    hubA.dispose();
    hubB.dispose();
  });

  it("computes follower frame age from source timestamp for delayed ready, ping, 59/60/61s boundaries, and ignores older snapshot after newer frame", async () => {
    for (const delayMs of [59_000, 60_000, 61_000] as const) {
      vi.setSystemTime(1_000_000);
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();

      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), delayMs);
      };

      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      if (delayMs === 59_000) {
        await vi.advanceTimersByTimeAsync(59_000);
        expect(hubB.health()).toEqual({ kind: "healthy", lastFrameAt: 1_000_000 });
        await vi.advanceTimersByTimeAsync(999);
        expect(hubB.health().kind).toBe("healthy");
        await vi.advanceTimersByTimeAsync(1);
        expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });
      } else {
        await vi.advanceTimersByTimeAsync(delayMs + 1);
        expect(hubB.health().kind).not.toBe("healthy");
        expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });
      }

      hubA.dispose();
      hubB.dispose();
    }

    vi.setSystemTime(1_000_000);
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      await vi.advanceTimersByTimeAsync(10_000);
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 40_000);
      };
      streams[0]!.push({ event: "ping", key: null });
      await vi.advanceTimersByTimeAsync(40_000);

      expect(hubB.health()).toEqual({ kind: "healthy", lastFrameAt: 1_010_000 });
      await vi.advanceTimersByTimeAsync(19_999);
      expect(hubB.health().kind).toBe("healthy");
      await vi.advanceTimersByTimeAsync(1);
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });

      hubA.dispose();
      hubB.dispose();
    }

    vi.setSystemTime(1_000_000);
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();

      const send = bus.deliver.bind(bus);
      let delayedState = false;
      bus.deliver = (name, sender, message) => {
        if (
          !delayedState &&
          typeof message === "object" &&
          message !== null &&
          "type" in message &&
          message.type === "state"
        ) {
          delayedState = true;
          setTimeout(() => send(name, sender, message), 10_000);
          return;
        }
        send(name, sender, message);
      };

      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();
      await vi.advanceTimersByTimeAsync(5_000);
      streams[0]!.push({ event: "ping", key: null });
      await flushMicrotasks();
      await vi.advanceTimersByTimeAsync(5_000);

      expect(hubB.health()).toEqual({ kind: "healthy", lastFrameAt: 1_005_000 });
      await vi.advanceTimersByTimeAsync(54_999);
      expect(hubB.health().kind).toBe("healthy");
      await vi.advanceTimersByTimeAsync(1);
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "silent" });

      hubA.dispose();
      hubB.dispose();
    }
  });

  it("stops peer tabs after 401 when tabs have different local guard epoch counters, and reopens on new session while ignoring late old stop", async () => {
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
        kind: "rejected",
        status: 401,
        code: null,
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 3,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(1);
      expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "closed" });
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });
      expect(locks.isHeld(REALTIME_CHANNEL_NAME)).toBe(false);

      hubA.dispose();
      hubB.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (name, sender, message) => {
        if (
          typeof message === "object" &&
          message !== null &&
          "type" in message &&
          message.type === "session-stopped"
        ) {
          setTimeout(() => send(name, sender, message), 50);
          return;
        }
        send(name, sender, message);
      };

      const locks = new FakeWebLocks();
      let epochA = 3;
      let epochB = 1;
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

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => epochA,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => epochB,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(1);
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });

      await vi.advanceTimersByTimeAsync(10);
      allowOpen = true;
      epochB = 2;
      hubB.notifySessionChange();
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(2);
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();
      expect(hubB.health().kind).toBe("healthy");

      await vi.advanceTimersByTimeAsync(50);
      await flushMicrotasks();
      expect(hubB.health().kind).toBe("healthy");
      expect(streams[0]!.closed).toBe(false);

      epochA = 4;
      hubA.notifySessionChange();
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(2);

      hubA.dispose();
      hubB.dispose();
    }
  });

  it("does not reopen stream when a new tab joins after 401 or 403 in the same session", async () => {
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
        kind: "rejected",
        status: 401,
        code: null,
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      hubA.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      await vi.advanceTimersByTimeAsync(1);

      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(1);
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });

      hubA.dispose();
      hubB.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const streams: FakeStreamController[] = [];
      let epochB = 1;
      const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
        if (epochB === 1) {
          return { kind: "rejected", status: 403, code: "FORBIDDEN" };
        }
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 3,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      hubA.subscribe("ops.queues", null, () => {});
      await flushMicrotasks();
      await vi.advanceTimersByTimeAsync(1);

      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => epochB,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      hubB.subscribe("ops.queues", null, () => {});
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(1);
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "forbidden" });

      hubA.dispose();
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(1);

      epochB = 2;
      hubB.notifySessionChange();
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(2);
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();
      expect(hubB.health().kind).toBe("healthy");

      hubB.dispose();
    }
  });

  it("stays poll-only and prevents lock-acquiring peer from reopening after 401 when shared storage throws QuotaExceededError", async () => {
    const bus = new FakeBroadcastBus();
    const send = bus.deliver.bind(bus);
    bus.deliver = (...args) => {
      setTimeout(() => send(...args), 20);
    };

    const locks = new FakeWebLocks();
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

    let epochB = 1;
    const streams: FakeStreamController[] = [];
    const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
      if (epochB === 1) {
        return { kind: "rejected", status: 401, code: null };
      }
      const s = createFakeStream("P1", signal);
      streams.push(s);
      return s.openResult;
    });

    const hubA = createRealtimeHub({
      open,
      principal: () => "P1",
      epoch: () => 1,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
      storage,
    });
    const hubB = createRealtimeHub({
      open,
      principal: () => "P1",
      epoch: () => epochB,
      locks,
      createChannel: bus.createChannel,
      visibility: new FakeVisibility(true),
      storage,
    });

    hubA.subscribe("attempt", null, () => {});
    hubB.subscribe("attempt", null, () => {});
    await vi.advanceTimersByTimeAsync(25);

    expect(open).toHaveBeenCalledTimes(0);
    expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "closed" });
    expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });

    quotaFull = false;
    epochB = 2;
    hubB.notifySessionChange();
    await vi.advanceTimersByTimeAsync(25);

    expect(open).toHaveBeenCalledTimes(1);
    streams[0]!.push({ event: "ready", key: null });
    await vi.advanceTimersByTimeAsync(25);
    expect(hubB.health().kind).toBe("healthy");

    hubA.dispose();
    hubB.dispose();
  });

  it("keeps origin poll-only across async tab swap when shared storage is full and resumes preserved backoff once writable", async () => {
    const bus = new FakeBroadcastBus();
    const send = bus.deliver.bind(bus);
    bus.deliver = (...args) => {
      setTimeout(() => send(...args), 1);
    };

    const locks = new FakeWebLocks();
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

    const visA = new FakeVisibility(true);
    const visB = new FakeVisibility(false);
    const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
      kind: "rejected",
      status: 503,
      code: null,
    });

    const hubA = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: visA,
      storage,
    });
    const hubB = createRealtimeHub({
      open,
      principal: () => "P1",
      locks,
      createChannel: bus.createChannel,
      visibility: visB,
      storage,
    });

    hubA.subscribe("attempt", null, () => {});
    hubB.subscribe("attempt", null, () => {});
    await vi.advanceTimersByTimeAsync(100);
    visA.setVisible(false);
    await vi.advanceTimersByTimeAsync(100);
    visB.setVisible(true);
    await vi.advanceTimersByTimeAsync(100);

    expect(open).toHaveBeenCalledTimes(0);
    expect(hubA.health().kind).toBe("unhealthy");
    expect(hubB.health().kind).toBe("unhealthy");

    await vi.advanceTimersByTimeAsync(4_699);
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

    hubA.dispose();
    hubB.dispose();
  });

  it("ignores late 401, 403, and mismatch from an open started in an older session generation so peer new session stays active (old-401-new-session)", async () => {
    const outcomes: readonly StreamOpen[] = [
      { kind: "rejected", status: 401, code: null },
      { kind: "rejected", status: 403, code: "FORBIDDEN" },
      { kind: "mismatch" },
    ];

    for (const staleOutcome of outcomes) {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 10);
      };

      const locks = new FakeWebLocks();
      const pending = { resolve: null as ((result: StreamOpen) => void) | null };
      let epochB = 1;
      const open = vi.fn(
        () =>
          new Promise<StreamOpen>((resolve) => {
            pending.resolve = resolve;
          }),
      );

      const visA = new FakeVisibility(true);
      const visB = new FakeVisibility(true);
      const syncB = vi.fn<(reasons: SyncReason[]) => void>();

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: visA,
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => epochB,
        locks,
        createChannel: bus.createChannel,
        visibility: visB,
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, syncB);
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(1);

      epochB += 1;
      hubB.notifySessionChange();
      await vi.advanceTimersByTimeAsync(50);

      pending.resolve!(staleOutcome);
      await vi.advanceTimersByTimeAsync(100);

      visB.setVisible(false);
      visB.setVisible(true);
      await vi.advanceTimersByTimeAsync(100);

      expect([open.mock.calls.length, syncB.mock.calls]).toEqual([2, [[["visible"]]]]);

      hubA.dispose();
      hubB.dispose();
    }
  });

  it("blocks reopening after leader exits when shared storage is full or leaves an unsettled open (quota-exit)", async () => {
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const open = vi.fn<() => Promise<StreamOpen>>().mockResolvedValue({
        kind: "rejected",
        status: 401,
        code: null,
      });
      const storage = {
        getItem: () => null,
        setItem: () => {
          throw new DOMException("full", "QuotaExceededError");
        },
      };

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      hubA.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      hubA.dispose();

      await vi.advanceTimersByTimeAsync(1_000);
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(0);
      expect(hubB.health().kind).toBe("unhealthy");
      hubB.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const entries = new Map<string, string>();
      let quotaFull = false;
      const storage = {
        getItem: (key: string) => entries.get(key) ?? null,
        setItem: (key: string, value: string) => {
          if (quotaFull) {
            throw new DOMException("full", "QuotaExceededError");
          }
          entries.set(key, value);
        },
      };

      let epochB = 1;
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
        if (epochB === 1) {
          quotaFull = true;
          return { kind: "rejected", status: 401, code: null };
        }
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      hubA.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      hubA.dispose();

      quotaFull = false;
      await vi.advanceTimersByTimeAsync(1_000);

      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => epochB,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(1);
      expect(hubB.health().kind).toBe("unhealthy");

      epochB = 2;
      hubB.notifySessionChange();
      await flushMicrotasks();

      expect(open).toHaveBeenCalledTimes(2);
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();
      expect(hubB.health().kind).toBe("healthy");

      hubB.dispose();
    }
  });

  it("prevents queued peer from opening when leader exits after storage failure (quota-queued-exit)", async () => {
    {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 20);
      };

      const locks = new FakeWebLocks();
      const pending = { resolve: null as ((result: StreamOpen) => void) | null };
      const open = vi.fn(
        () =>
          new Promise<StreamOpen>((resolve) => {
            pending.resolve = resolve;
          }),
      );
      const storage = {
        getItem: () => null,
        setItem: () => {
          throw new DOMException("full", "QuotaExceededError");
        },
      };

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await vi.advanceTimersByTimeAsync(100);
      pending.resolve?.({ kind: "rejected", status: 401, code: null });
      await vi.advanceTimersByTimeAsync(1);
      hubA.dispose();
      await vi.advanceTimersByTimeAsync(50);

      expect(open).toHaveBeenCalledTimes(0);
      expect(hubB.health().kind).toBe("unhealthy");
      hubB.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 20);
      };

      const locks = new FakeWebLocks();
      const entries = new Map<string, string>();
      let quotaFull = false;
      const storage = {
        getItem: (key: string) => entries.get(key) ?? null,
        setItem: (key: string, value: string) => {
          if (quotaFull) {
            throw new DOMException("full", "QuotaExceededError");
          }
          entries.set(key, value);
        },
      };

      const pending = { resolve: null as ((result: StreamOpen) => void) | null };
      const open = vi.fn(
        () =>
          new Promise<StreamOpen>((resolve) => {
            quotaFull = true;
            pending.resolve = resolve;
          }),
      );

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        epoch: () => 1,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await vi.advanceTimersByTimeAsync(100);
      pending.resolve!({ kind: "rejected", status: 401, code: null });
      await vi.advanceTimersByTimeAsync(1);
      hubA.dispose();
      await vi.advanceTimersByTimeAsync(50);

      expect(open).toHaveBeenCalledTimes(1);
      expect(hubB.health().kind).toBe("unhealthy");
      hubB.dispose();
    }
  });

  it("preserves 30s backoff across leader exit when storage quota caps at pre-open record length (quota-30s-exit)", async () => {
    {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 20);
      };

      const locks = new FakeWebLocks();
      let raw: string | null = null;
      let limit = Infinity;
      const storage = {
        getItem: () => raw,
        setItem: (_key: string, value: string) => {
          if (value.length > limit) {
            throw new DOMException("full", "QuotaExceededError");
          }
          raw = value;
        },
      };

      const open = vi.fn(async (): Promise<StreamOpen> => {
        if (open.mock.calls.length === 3) {
          limit = raw?.length ?? 0;
        }
        return { kind: "rejected", status: 503, code: null };
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await vi.advanceTimersByTimeAsync(15_001);
      expect(open).toHaveBeenCalledTimes(3);

      hubA.dispose();
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(3);

      await vi.advanceTimersByTimeAsync(29_898);
      expect(open).toHaveBeenCalledTimes(3);
      await vi.advanceTimersByTimeAsync(1);
      expect(open).toHaveBeenCalledTimes(4);

      hubB.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 20);
      };

      const locks = new FakeWebLocks();
      let raw: string | null = null;
      let quotaFull = false;
      const storage = {
        getItem: () => raw,
        setItem: (_key: string, value: string) => {
          if (quotaFull) {
            throw new DOMException("full", "QuotaExceededError");
          }
          raw = value;
        },
      };

      const open = vi.fn(async (): Promise<StreamOpen> => {
        if (open.mock.calls.length === 3) {
          quotaFull = true;
        }
        return { kind: "rejected", status: 503, code: null };
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await vi.advanceTimersByTimeAsync(15_001);
      expect(open).toHaveBeenCalledTimes(3);

      hubA.dispose();
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(3);
      expect(hubB.health().kind).toBe("unhealthy");

      hubB.dispose();
    }
  });

  it("does not double-bump generation or reopen on 401, 403, or mismatch when two tabs receive the same login sessionEventId (one-login-two-guards)", async () => {
    const outcomes: readonly { readonly outcome: StreamOpen; readonly expectedReason: "closed" | "forbidden" }[] = [
      { outcome: { kind: "rejected", status: 401, code: null }, expectedReason: "closed" },
      { outcome: { kind: "rejected", status: 403, code: "FORBIDDEN" }, expectedReason: "forbidden" },
      { outcome: { kind: "mismatch" }, expectedReason: "closed" },
    ];

    for (const deliveryMode of ["option-getter", "notify-arg"] as const) {
      for (const { outcome, expectedReason } of outcomes) {
        const bus = new FakeBroadcastBus();
        const send = bus.deliver.bind(bus);
        bus.deliver = (...args) => {
          setTimeout(() => send(...args), 20);
        };

        const locks = new FakeWebLocks();
        let ea = 1;
        let eb = 1;
        let eventIdA: string | null = "login-1";
        let eventIdB: string | null = "login-1";
        let end: ((result: StreamOpen) => void) | undefined;
        const open = vi.fn(
          () =>
            new Promise<StreamOpen>((resolve) => {
              end = resolve;
            }),
        );

        const hubA = createRealtimeHub({
          open,
          principal: () => "P1",
          epoch: () => ea,
          ...(deliveryMode === "option-getter" ? { sessionEventId: () => eventIdA } : {}),
          locks,
          createChannel: bus.createChannel,
          visibility: new FakeVisibility(true),
        });
        const hubB = createRealtimeHub({
          open,
          principal: () => "P1",
          epoch: () => eb,
          ...(deliveryMode === "option-getter" ? { sessionEventId: () => eventIdB } : {}),
          locks,
          createChannel: bus.createChannel,
          visibility: new FakeVisibility(true),
        });

        hubA.subscribe("attempt", null, () => {});
        hubB.subscribe("attempt", null, () => {});
        await vi.advanceTimersByTimeAsync(100);
        expect(open).toHaveBeenCalledTimes(1);

        ea += 1;
        eventIdA = "login-2";
        if (deliveryMode === "notify-arg") {
          hubA.notifySessionChange("login-2");
        } else {
          hubA.notifySessionChange();
        }
        await vi.advanceTimersByTimeAsync(10);

        eb += 1;
        eventIdB = "login-2";
        if (deliveryMode === "notify-arg") {
          hubB.notifySessionChange("login-2");
        } else {
          hubB.notifySessionChange();
        }
        await vi.advanceTimersByTimeAsync(50);
        expect(open).toHaveBeenCalledTimes(2);

        end!(outcome);
        await vi.advanceTimersByTimeAsync(100);

        expect(open).toHaveBeenCalledTimes(2);
        expect(hubA.health()).toEqual({ kind: "unhealthy", reason: expectedReason });
        expect(hubB.health()).toEqual({ kind: "unhealthy", reason: expectedReason });

        if (expectedReason === "forbidden") {
          hubA.dispose();
          await vi.advanceTimersByTimeAsync(100);
          expect(open).toHaveBeenCalledTimes(2);
          expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "forbidden" });
        } else {
          hubA.dispose();
        }
        hubB.dispose();
      }
    }
  });

  it("opens on two genuine consecutive logins with distinct sessionEventIds and deduplicates late same-event delivery after settlement", async () => {
    {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 20);
      };

      const locks = new FakeWebLocks();
      let eventIdA: string | null = "login-1";
      let eventIdB: string | null = "login-1";
      const streams: FakeStreamController[] = [];
      let openCount = 0;
      const open = vi.fn(async (signal: AbortSignal): Promise<StreamOpen> => {
        openCount += 1;
        if (openCount <= 2) {
          return { kind: "rejected", status: 401, code: null };
        }
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdA,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdB,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(1);

      eventIdA = "login-2";
      hubA.notifySessionChange();
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(2);
      expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "closed" });

      eventIdB = "login-3";
      hubB.notifySessionChange();
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(3);

      streams[0]!.push({ event: "ready", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hubB.health().kind).toBe("healthy");

      hubA.notifySessionChange("login-2");
      await vi.advanceTimersByTimeAsync(50);
      expect(open).toHaveBeenCalledTimes(3);
      expect(streams[0]!.closed).toBe(false);

      hubA.dispose();
      hubB.dispose();
    }

    for (const outcome of [
      { kind: "rejected", status: 401, code: null } as const,
      { kind: "rejected", status: 403, code: "FORBIDDEN" } as const,
      { kind: "mismatch" } as const,
    ]) {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      let eventIdA: string | null = "login-1";
      let eventIdB: string | null = "login-1";
      const open = vi.fn(async (): Promise<StreamOpen> => outcome);

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdA,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdB,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(1);

      eventIdA = "login-2";
      hubA.notifySessionChange();
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(2);

      eventIdB = "login-2";
      hubB.notifySessionChange();
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(2);

      hubA.dispose();
      hubB.dispose();
    }
  });

  it("handles follower-first login event, sessionEventId-only 403 guard, and caps recentSessionEventIds at 16", async () => {
    {
      const bus = new FakeBroadcastBus();
      const send = bus.deliver.bind(bus);
      bus.deliver = (...args) => {
        setTimeout(() => send(...args), 20);
      };

      const locks = new FakeWebLocks();
      let eventIdA: string | null = "login-1";
      let eventIdB: string | null = "login-1";
      let end: ((result: StreamOpen) => void) | undefined;
      const open = vi.fn(
        () =>
          new Promise<StreamOpen>((resolve) => {
            end = resolve;
          }),
      );

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdA,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdB,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(1);

      eventIdB = "login-2";
      hubB.notifySessionChange();
      await vi.advanceTimersByTimeAsync(10);

      eventIdA = "login-2";
      hubA.notifySessionChange();
      await vi.advanceTimersByTimeAsync(50);
      expect(open).toHaveBeenCalledTimes(2);

      end!({ kind: "rejected", status: 401, code: null });
      await vi.advanceTimersByTimeAsync(100);
      expect(open).toHaveBeenCalledTimes(2);
      expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "closed" });
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "closed" });

      hubA.dispose();
      hubB.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const entries = new Map<string, string>();
      const storage = {
        getItem: (key: string) => entries.get(key) ?? null,
        setItem: (key: string, value: string) => {
          entries.set(key, value);
        },
      };
      let currentEventId = "evt-0";
      const open = vi.fn(async (): Promise<StreamOpen> => ({
        kind: "rejected",
        status: 403,
        code: "FORBIDDEN",
      }));

      const hub = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => currentEventId,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
        storage,
      });

      hub.subscribe("ops.queues", null, () => {});
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(1);
      expect(hub.health()).toEqual({ kind: "unhealthy", reason: "forbidden" });

      hub.notifySessionChange();
      hub.notifySessionChange();
      await flushMicrotasks();
      expect(open).toHaveBeenCalledTimes(1);

      for (let i = 1; i <= 20; i += 1) {
        currentEventId = `evt-${i}`;
        hub.notifySessionChange();
        await flushMicrotasks();
      }
      expect(open).toHaveBeenCalledTimes(21);

      const store = createOriginStateStore(storage, REALTIME_CHANNEL_NAME);
      const saved = store.read();
      expect(saved.kind).toBe("present");
      if (saved.kind === "present") {
        expect(saved.state.sessionEventId).toBe("evt-20");
        expect(saved.state.recentSessionEventIds).toHaveLength(MAX_RECENT_SESSION_EVENT_IDS);
        expect(saved.state.recentSessionEventIds[0]).toBe("evt-5");
        expect(saved.state.recentSessionEventIds[MAX_RECENT_SESSION_EVENT_IDS - 1]).toBe("evt-20");
      }

      hub.dispose();
    }
  });

  it("keeps evicted blocked across tabs on duplicate same-generation session event and reopens on peer hidden -> visible or genuinely newer peer session (evicted-duplicate-tabs)", async () => {
    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const visA = new FakeVisibility(true);
      const visB = new FakeVisibility(true);
      const streams: FakeStreamController[] = [];
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => "E1",
        locks,
        createChannel: bus.createChannel,
        visibility: visA,
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => "E1",
        locks,
        createChannel: bus.createChannel,
        visibility: visB,
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      streams[0]!.push({ event: "evicted", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "evicted" });
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "evicted" });
      expect(streams).toHaveLength(1);

      hubA.notifySessionChange("E1");
      hubB.notifySessionChange("E1");
      await vi.advanceTimersByTimeAsync(100);
      expect(streams).toHaveLength(1);
      expect(hubA.health()).toEqual({ kind: "unhealthy", reason: "evicted" });
      expect(hubB.health()).toEqual({ kind: "unhealthy", reason: "evicted" });

      visB.setVisible(false);
      await vi.advanceTimersByTimeAsync(50);
      expect(streams).toHaveLength(1);

      visB.setVisible(true);
      await vi.advanceTimersByTimeAsync(100);
      expect(streams).toHaveLength(2);

      streams[1]!.push({ event: "ready", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hubA.health().kind).toBe("healthy");
      expect(hubB.health().kind).toBe("healthy");
      expect(streams).toHaveLength(2);

      hubA.dispose();
      hubB.dispose();
    }

    {
      const bus = new FakeBroadcastBus();
      const locks = new FakeWebLocks();
      const streams: FakeStreamController[] = [];
      let eventIdA = "E1";
      let eventIdB = "E1";
      const open = vi.fn(async (signal: AbortSignal) => {
        const s = createFakeStream("P1", signal);
        streams.push(s);
        return s.openResult;
      });

      const hubA = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdA,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });
      const hubB = createRealtimeHub({
        open,
        principal: () => "P1",
        sessionEventId: () => eventIdB,
        locks,
        createChannel: bus.createChannel,
        visibility: new FakeVisibility(true),
      });

      hubA.subscribe("attempt", null, () => {});
      hubB.subscribe("attempt", null, () => {});
      await flushMicrotasks();
      streams[0]!.push({ event: "ready", key: null });
      await flushMicrotasks();

      streams[0]!.push({ event: "evicted", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(streams).toHaveLength(1);

      eventIdB = "E2";
      hubB.notifySessionChange("E2");
      await vi.advanceTimersByTimeAsync(20);

      const offExtra = hubA.subscribe("learner.bell", null, () => {});
      eventIdA = "E2";
      hubA.notifySessionChange("E2");
      await vi.advanceTimersByTimeAsync(100);
      expect(streams).toHaveLength(2);

      streams[1]!.push({ event: "ready", key: null });
      await vi.advanceTimersByTimeAsync(50);
      expect(hubA.health().kind).toBe("healthy");
      expect(hubB.health().kind).toBe("healthy");
      expect(streams).toHaveLength(2);

      offExtra();
      hubA.dispose();
      hubB.dispose();
    }
  });
});
