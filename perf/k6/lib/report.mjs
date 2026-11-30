// Tổng kết AC-4 dựng từ `data.metrics` của handleSummary. Module thuần, chạy được cả trong node.
import { AUTH_KINDS, METRIC, STATUS_LABELS, outcomesFor, stepsFor, submetricKey } from "./schema.mjs";

function counter(metrics, key) {
  return metrics[key]?.values?.count ?? 0;
}

function percentiles(metrics, key, count) {
  const v = metrics[key]?.values;
  if (!v || count === 0) return { p50: null, p95: null, p99: null };
  return { p50: v.med ?? null, p95: v["p(95)"] ?? null, p99: v["p(99)"] ?? null };
}

/**
 * @param {Record<string, {values: Record<string, number>}>} metrics
 * @param {{sha: string, host: string, users: number, scenario: string,
 *          network: {rttMs: number|null, mbps: number|null}}} run
 */
export function buildSummary(metrics, run) {
  const steps = {};
  for (const step of stepsFor(run.scenario)) {
    const count = counter(metrics, submetricKey(METRIC.stepRequests, { step }));
    const errorsByStatus = {};
    for (const status of STATUS_LABELS) {
      const n = counter(metrics, submetricKey(METRIC.stepErrors, { step, status }));
      if (n > 0) errorsByStatus[status] = n;
    }
    steps[step] = { count, errorsByStatus, ...percentiles(metrics, submetricKey(METRIC.stepDuration, { step }), count) };
  }

  const auth = {};
  for (const kind of AUTH_KINDS) {
    const outcomes = {};
    for (const outcome of outcomesFor(run.scenario)) {
      outcomes[outcome] = counter(metrics, submetricKey(METRIC.vuOutcome, { auth: kind, outcome }));
    }
    auth[kind] = {
      requests: counter(metrics, submetricKey(METRIC.authRequests, { auth: kind })),
      errors: counter(metrics, submetricKey(METRIC.authErrors, { auth: kind })),
      outcomes,
    };
  }

  const startCount = metrics[METRIC.startToInProgress]?.values?.count ?? 0;

  return {
    sha: run.sha,
    host: run.host,
    users: run.users,
    scenario: run.scenario,
    network: { rttMs: run.network.rttMs, mbps: run.network.mbps },
    steps,
    auth,
    generationBusy: {
      served: counter(metrics, METRIC.busyServed),
      gaveUp: Object.values(auth).reduce((n, a) => n + a.outcomes.gave_up_busy, 0),
    },
    startToInProgress: { count: startCount, ...percentiles(metrics, METRIC.startToInProgress, startCount) },
    usesConsumedPerUser: {
      expected: 1,
      checked: counter(metrics, METRIC.usesChecked),
      violations: counter(metrics, METRIC.usesViolations),
    },
  };
}

export function summaryText(s) {
  const ms = (v) => (v == null ? "-" : Math.round(v));
  const lines = [
    `sha=${s.sha} host=${s.host} users=${s.users} scenario=${s.scenario}`,
    `network rtt=${ms(s.network.rttMs)}ms mbps=${s.network.mbps == null ? "-" : s.network.mbps.toFixed(1)}`,
    `generationBusy served=${s.generationBusy.served} gaveUp=${s.generationBusy.gaveUp}`,
    `startToInProgress n=${s.startToInProgress.count} p50=${ms(s.startToInProgress.p50)} p95=${ms(s.startToInProgress.p95)} p99=${ms(s.startToInProgress.p99)}`,
    `usesConsumedPerUser checked=${s.usesConsumedPerUser.checked} violations=${s.usesConsumedPerUser.violations}`,
  ];
  for (const [kind, a] of Object.entries(s.auth)) {
    const outcomes = Object.entries(a.outcomes).filter(([, n]) => n > 0).map(([k, n]) => `${k}=${n}`).join(" ");
    lines.push(`auth ${kind} requests=${a.requests} errors=${a.errors} ${outcomes}`);
  }
  for (const [step, v] of Object.entries(s.steps)) {
    lines.push(`${step.padEnd(22)} n=${String(v.count).padStart(7)} p50=${ms(v.p50)} p95=${ms(v.p95)} p99=${ms(v.p99)} errors=${JSON.stringify(v.errorsByStatus)}`);
  }
  return `${lines.join("\n")}\n`;
}
