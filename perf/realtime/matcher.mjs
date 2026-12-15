// Phép ghép mẫu theo thao tác (QC-5 b) và đánh giá độ trễ / đợt gộp cho ĐT 23 (AC-2).

/**
 * @typedef {{ topic: string, matchKey: string, commitAt: number }} PerfMark
 * @typedef {{ id: string, topic: string, action: string, matchKey?: string | null, startedAt: number, completedAt: number }} OperationRecord
 * @typedef {{ operationId: string, tab: string, matchKey?: string | null, uiAt: number | null, reachedFinalValue?: boolean }} UiObservation
 * @typedef {{ operation: string, topic: string, tab: string, startedAt: number, endedAt: number, commitAt: number, uiAt: number, latencyMs: number }} Sample
 */

/** @param {string[]} rawLines @returns {PerfMark[]} */
export function parsePerfMarks(rawLines) {
  const out = [];
  for (const line of rawLines) {
    if (!line || !line.trim()) continue;
    const parsed = JSON.parse(line);
    if (
      typeof parsed !== "object" ||
      parsed === null ||
      typeof parsed.topic !== "string" ||
      typeof parsed.matchKey !== "string" ||
      typeof parsed.commitAt !== "number" ||
      !Number.isFinite(parsed.commitAt)
    ) {
      throw new Error(`mốc đo không đúng định dạng: ${line}`);
    }
    out.push({ topic: parsed.topic, matchKey: parsed.matchKey, commitAt: parsed.commitAt });
  }
  return out;
}

/** Phân vị bậc gần nhất (nearest-rank), mảng rỗng trả null. */
export function percentile(values, p) {
  if (!values.length) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil((p / 100) * sorted.length) - 1));
  return sorted[idx];
}

/**
 * Ghép từng cặp (thao tác, tab) với mốc commit cuối của thao tác trong [startedAt, completedAt].
 * Mẫu thiếu thao tác, thiếu mốc hoặc không tới giao diện đều ghi vào failures (không loại bỏ).
 * @param {{ operations: OperationRecord[], marks: PerfMark[], observations: UiObservation[] }} input
 */
export function matchSamples({ operations, marks, observations }) {
  const opMap = new Map();
  const failures = [];
  for (const op of operations) {
    if (!op.id || opMap.has(op.id)) {
      failures.push({ reason: "DUPLICATE_OR_INVALID_OPERATION", operationId: op.id ?? "" });
      continue;
    }
    if (!Number.isFinite(op.startedAt) || !Number.isFinite(op.completedAt) || op.completedAt < op.startedAt) {
      failures.push({ reason: "INVALID_OPERATION_WINDOW", operationId: op.id });
      continue;
    }
    opMap.set(op.id, op);
  }

  const seenPairs = new Set();
  /** @type {Sample[]} */
  const samples = [];

  for (const obs of observations) {
    const op = opMap.get(obs.operationId);
    if (!op) {
      failures.push({ reason: "UNKNOWN_OPERATION", operationId: obs.operationId, tab: obs.tab });
      continue;
    }
    const pairKey = `${obs.operationId}::${obs.tab}`;
    if (seenPairs.has(pairKey)) {
      failures.push({ reason: "DUPLICATE_OBSERVATION", operationId: obs.operationId, tab: obs.tab });
      continue;
    }
    seenPairs.add(pairKey);

    const expectedMatchKey = obs.matchKey ?? op.matchKey ?? "";
    let latestCommitAt = null;
    for (const mark of marks) {
      if (mark.topic !== op.topic) continue;
      if (mark.matchKey !== expectedMatchKey) continue;
      if (mark.commitAt < op.startedAt || mark.commitAt > op.completedAt) continue;
      if (latestCommitAt === null || mark.commitAt > latestCommitAt) {
        latestCommitAt = mark.commitAt;
      }
    }

    if (latestCommitAt === null) {
      failures.push({
        reason: "MISSING_MARK",
        operationId: obs.operationId,
        tab: obs.tab,
        topic: op.topic,
        matchKey: expectedMatchKey,
      });
      continue;
    }

    if (obs.uiAt === null || obs.uiAt === undefined || !Number.isFinite(obs.uiAt)) {
      failures.push({ reason: "MISSING_UI_UPDATE", operationId: obs.operationId, tab: obs.tab });
      continue;
    }

    const latencyMs = obs.uiAt - latestCommitAt;
    if (latencyMs < 0) {
      failures.push({
        reason: "NEGATIVE_LATENCY",
        operationId: obs.operationId,
        tab: obs.tab,
        commitAt: latestCommitAt,
        uiAt: obs.uiAt,
      });
      continue;
    }

    samples.push({
      operation: op.id,
      topic: op.topic,
      tab: obs.tab,
      startedAt: op.startedAt,
      endedAt: op.completedAt,
      commitAt: latestCommitAt,
      uiAt: obs.uiAt,
      latencyMs,
    });
  }

  return { samples, failures };
}

export function evaluateLatencyGroup({ group, operations, marks, observations, expectedCount, p95LimitMs }) {
  const { samples, failures } = matchSamples({ operations, marks, observations });
  const countMismatch = samples.length !== expectedCount;
  if (countMismatch) {
    failures.push({ reason: "SAMPLE_COUNT_MISMATCH", expectedCount, matchedCount: samples.length });
  }
  const latencies = samples.map((s) => s.latencyMs);
  const p50 = percentile(latencies, 50);
  const p95 = percentile(latencies, 95);
  const p99 = percentile(latencies, 99);
  const max = latencies.length ? Math.max(...latencies) : null;
  const ok = failures.length === 0 && p95 !== null && p95 <= p95LimitMs;

  return {
    ok,
    group,
    expectedCount,
    matchedCount: samples.length,
    p50,
    p95,
    p99,
    max,
    p95LimitMs,
    failures,
    samples,
  };
}

/**
 * Đánh giá riêng đợt gộp (dashboard / nhật ký) ngoài p95:
 * mọi tab (đủ 5/5) phải tới giá trị cuối trong <= maxLatencyMs kể từ mốc commit cuối của đợt.
 */
export function evaluateCoalesceBurst({ burstOp, marks, observations, expectedTabs, maxLatencyMs }) {
  const failures = [];
  if (!Number.isFinite(burstOp.startedAt) || !Number.isFinite(burstOp.completedAt) || burstOp.completedAt < burstOp.startedAt) {
    failures.push({ reason: "INVALID_BURST_WINDOW", operationId: burstOp.id });
  }

  const expectedMatchKey = burstOp.matchKey ?? "";
  let commitAt = null;
  for (const mark of marks) {
    if (mark.topic !== burstOp.topic) continue;
    if (mark.matchKey !== expectedMatchKey) continue;
    if (mark.commitAt < burstOp.startedAt || mark.commitAt > burstOp.completedAt) continue;
    if (commitAt === null || mark.commitAt > commitAt) {
      commitAt = mark.commitAt;
    }
  }
  if (commitAt === null) {
    failures.push({ reason: "MISSING_MARK", operationId: burstOp.id, topic: burstOp.topic });
  }

  const seenTabs = new Set();
  let passedTabs = 0;
  let maxObservedMs = null;

  for (const obs of observations) {
    if (obs.operationId !== burstOp.id) {
      failures.push({ reason: "MISMATCHED_BURST_OPERATION", operationId: obs.operationId, tab: obs.tab });
      continue;
    }
    if (seenTabs.has(obs.tab)) {
      failures.push({ reason: "DUPLICATE_TAB", tab: obs.tab });
      continue;
    }
    seenTabs.add(obs.tab);

    if (obs.reachedFinalValue === false) {
      failures.push({ reason: "FINAL_VALUE_NOT_REACHED", tab: obs.tab });
      continue;
    }
    if (obs.uiAt === null || obs.uiAt === undefined || !Number.isFinite(obs.uiAt)) {
      failures.push({ reason: "MISSING_UI_UPDATE", tab: obs.tab });
      continue;
    }
    if (commitAt === null) continue;

    const latencyMs = obs.uiAt - commitAt;
    if (maxObservedMs === null || latencyMs > maxObservedMs) maxObservedMs = latencyMs;
    if (latencyMs < 0) {
      failures.push({ reason: "NEGATIVE_LATENCY", tab: obs.tab, commitAt, uiAt: obs.uiAt });
    } else if (latencyMs > maxLatencyMs) {
      failures.push({ reason: "BURST_TAB_TOO_SLOW", tab: obs.tab, latencyMs, maxLatencyMs });
    } else {
      passedTabs += 1;
    }
  }

  if (seenTabs.size !== expectedTabs) {
    failures.push({ reason: "TAB_COUNT_MISMATCH", expectedTabs, actualTabs: seenTabs.size });
  }

  return {
    ok: failures.length === 0 && passedTabs === expectedTabs,
    topic: burstOp.topic,
    commitAt,
    expectedTabs,
    passedTabs,
    maxObservedMs,
    maxLatencyMs,
    failures,
  };
}
