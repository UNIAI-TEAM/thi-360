import type { DenialSource, Topic } from "@thi360/web-kit/realtime";

export type GateName =
  | "ticket-view"
  | "ticket-edit"
  | "refund-clock"
  | "incident-view"
  | "audit-view"
  | "dash-orders"
  | "dash-grading"
  | "list-tickets"
  | "list-incidents"
  | "desk-notifications"
  | "import-batch"
  | "exam-check";

export interface GateKey {
  readonly gate: GateName;
  readonly resource: string;
}

export interface RealtimeSourceKey extends DenialSource {
  readonly gate: GateName;
  readonly endpoint: string;
  readonly resource: string;
}

export interface RealtimeSourceSpec {
  readonly id: string;
  readonly gate: GateName;
  readonly endpoint: string;
  readonly topic: Topic;
  readonly baseIntervalMs: number;
  readonly denyStatuses: readonly number[];
  source(resource: string): RealtimeSourceKey;
}

const DEFAULT_DENY_STATUSES: readonly number[] = [403, 404];
const CURSOR_LIST_DENY_STATUSES: readonly number[] = [403, 404, 400];

function defineSource(
  id: string,
  gate: GateName,
  endpoint: string,
  topic: Topic,
  baseIntervalMs: number,
  denyStatuses: readonly number[] = DEFAULT_DENY_STATUSES,
): RealtimeSourceSpec {
  return {
    id,
    gate,
    endpoint,
    topic,
    baseIntervalMs,
    denyStatuses,
    source(resource: string): RealtimeSourceKey {
      return { gate, endpoint, resource };
    },
  };
}

export const REALTIME_SOURCES = {
  deskQueue: defineSource(
    "deskQueue",
    "list-tickets",
    "/api/v1/admin/support/tickets/search",
    "desk.tickets",
    4_000,
    CURSOR_LIST_DENY_STATUSES,
  ),
  deskProfile: defineSource(
    "deskProfile",
    "list-tickets",
    "/api/v1/admin/support/tickets/search:profile",
    "desk.tickets",
    4_000,
  ),
  deskIncidents: defineSource(
    "deskIncidents",
    "list-incidents",
    "/api/v1/admin/support/incidents",
    "desk.tickets",
    4_000,
    CURSOR_LIST_DENY_STATUSES,
  ),
  deskTicket: defineSource(
    "deskTicket",
    "ticket-view",
    "/api/v1/admin/support/tickets/{id}",
    "desk.tickets",
    4_000,
  ),
  deskTicketMessages: defineSource(
    "deskTicketMessages",
    "ticket-view",
    "/api/v1/admin/support/tickets/{id}/messages",
    "desk.tickets",
    4_000,
  ),
  deskTicketReturn: defineSource(
    "deskTicketReturn",
    "ticket-view",
    "/api/v1/admin/support/tickets/{id}:return",
    "desk.tickets",
    4_000,
  ),
  deskTicketHistory: defineSource(
    "deskTicketHistory",
    "ticket-edit",
    "/api/v1/admin/support/tickets/{id}/history",
    "desk.tickets",
    4_000,
  ),
  deskRefundClock: defineSource(
    "deskRefundClock",
    "refund-clock",
    "/api/v1/admin/support/tickets/{id}/refund-clock",
    "desk.tickets",
    4_000,
  ),
  deskIncident: defineSource(
    "deskIncident",
    "incident-view",
    "/api/v1/admin/support/incidents/{id}",
    "desk.tickets",
    4_000,
  ),
  deskNotifications: defineSource(
    "deskNotifications",
    "desk-notifications",
    "/api/v1/admin/support/tickets/search:new-count",
    "desk.tickets",
    60_000,
  ),
  dashOrdersAttention: defineSource(
    "dashOrdersAttention",
    "dash-orders",
    "/api/v1/admin/orders/attention",
    "ops.queues",
    60_000,
  ),
  dashOrdersList: defineSource(
    "dashOrdersList",
    "dash-orders",
    "/api/v1/admin/orders",
    "ops.queues",
    60_000,
  ),
  dashGradingCounts: defineSource(
    "dashGradingCounts",
    "dash-grading",
    "/api/v1/admin/grading/items/counts",
    "ops.queues",
    60_000,
  ),
  dashGradingOldest: defineSource(
    "dashGradingOldest",
    "dash-grading",
    "/api/v1/admin/grading/items:oldest",
    "ops.queues",
    60_000,
  ),
  dashGradingList: defineSource(
    "dashGradingList",
    "dash-grading",
    "/api/v1/admin/grading/items",
    "ops.queues",
    60_000,
  ),
  importBatch: defineSource(
    "importBatch",
    "import-batch",
    "/api/v1/admin/import-batches/{id}",
    "admin.import-batch",
    2_000,
  ),
  examCheckRun: defineSource(
    "examCheckRun",
    "exam-check",
    "/api/v1/admin/exams/{examId}/check/runs/{runId}",
    "admin.exam-check",
    2_000,
  ),
  auditList: defineSource(
    "auditList",
    "audit-view",
    "/api/v1/admin/audit-events",
    "audit.feed",
    15_000,
  ),
  auditDetail: defineSource(
    "auditDetail",
    "audit-view",
    "/api/v1/admin/audit-events/{id}",
    "audit.feed",
    15_000,
  ),
  auditChain: defineSource(
    "auditChain",
    "audit-view",
    "/api/v1/admin/audit-events/{id}/chain",
    "audit.feed",
    15_000,
  ),
  auditEventFields: defineSource(
    "auditEventFields",
    "audit-view",
    "/api/v1/admin/audit-events:fields",
    "audit.feed",
    15_000,
  ),
} as const satisfies Record<string, RealtimeSourceSpec>;

export type RealtimeSourceId = keyof typeof REALTIME_SOURCES;
