import type { DenialSource, Topic } from "@thi360/web-kit/realtime";

export type StudentRealtimeGate =
  | "attempt-state"
  | "attempt-result"
  | "attempt-explanations"
  | "practice-commentary"
  | "notifications-unread"
  | "notifications-list"
  | "support-ticket"
  | "checkout-order";

export interface StudentRealtimeSourceSpec {
  readonly id: string;
  readonly screen: string;
  readonly topic: Topic;
  readonly gate: StudentRealtimeGate;
  readonly endpoint: string;
  readonly buildSource: (resource: string) => DenialSource;
}

export function attemptStateSource(attemptId: string): DenialSource {
  return {
    gate: "attempt-state",
    endpoint: "/api/v1/me/attempts/{id}",
    resource: attemptId,
  };
}

export function attemptResultSource(attemptId: string): DenialSource {
  return {
    gate: "attempt-result",
    endpoint: "/api/v1/me/attempts/{id}/result",
    resource: attemptId,
  };
}

export function attemptExplanationsSource(attemptId: string, locale = "vi"): DenialSource {
  return {
    gate: "attempt-explanations",
    endpoint: "/api/v1/me/attempts/{id}/ai-explanations",
    resource: `${attemptId}:${locale}`,
  };
}

export function practiceCommentarySource(scopeKey: string): DenialSource {
  return {
    gate: "practice-commentary",
    endpoint: "/api/v1/me/practice-analysis/commentary",
    resource: scopeKey,
  };
}

export function notificationsUnreadSource(userId: string): DenialSource {
  return {
    gate: "notifications-unread",
    endpoint: "/api/v1/me/notifications/unread-count",
    resource: userId,
  };
}

export function notificationsListSource(userId: string): DenialSource {
  return {
    gate: "notifications-list",
    endpoint: "/api/v1/me/notifications",
    resource: userId,
  };
}

export function supportTicketSource(ticketId: string): DenialSource {
  return {
    gate: "support-ticket",
    endpoint: "/api/v1/me/support/tickets/{id}",
    resource: ticketId,
  };
}

export function supportMessagesSource(ticketId: string): DenialSource {
  return {
    gate: "support-ticket",
    endpoint: "/api/v1/me/support/tickets/{id}/messages",
    resource: ticketId,
  };
}

export function checkoutOrderSource(orderCode: string): DenialSource {
  return {
    gate: "checkout-order",
    endpoint: "/api/v1/me/orders/{code}",
    resource: orderCode,
  };
}

export const REALTIME_SOURCES: readonly StudentRealtimeSourceSpec[] = [
  {
    id: "#1-preparing",
    screen: "attempt-prepare",
    topic: "attempt",
    gate: "attempt-state",
    endpoint: "/api/v1/me/attempts/{id}",
    buildSource: attemptStateSource,
  },
  {
    id: "#4/#5-attempt-player",
    screen: "attempt-player",
    topic: "attempt",
    gate: "attempt-state",
    endpoint: "/api/v1/me/attempts/{id}",
    buildSource: attemptStateSource,
  },
  {
    id: "#8-attempt-result",
    screen: "attempt-result",
    topic: "attempt",
    gate: "attempt-result",
    endpoint: "/api/v1/me/attempts/{id}/result",
    buildSource: attemptResultSource,
  },
  {
    id: "#11-ai-explanations",
    screen: "attempt-review",
    topic: "attempt",
    gate: "attempt-explanations",
    endpoint: "/api/v1/me/attempts/{id}/ai-explanations",
    buildSource: (resource) => ({
      gate: "attempt-explanations",
      endpoint: "/api/v1/me/attempts/{id}/ai-explanations",
      resource,
    }),
  },
  {
    id: "#14-practice-commentary",
    screen: "practice-analysis",
    topic: "practice.commentary",
    gate: "practice-commentary",
    endpoint: "/api/v1/me/practice-analysis/commentary",
    buildSource: practiceCommentarySource,
  },
  {
    id: "#17-notifications-unread",
    screen: "notifications",
    topic: "learner.bell",
    gate: "notifications-unread",
    endpoint: "/api/v1/me/notifications/unread-count",
    buildSource: notificationsUnreadSource,
  },
  {
    id: "#17-notifications-list",
    screen: "notifications",
    topic: "learner.bell",
    gate: "notifications-list",
    endpoint: "/api/v1/me/notifications",
    buildSource: notificationsListSource,
  },
  {
    id: "#20-support-ticket",
    screen: "support",
    topic: "support.thread",
    gate: "support-ticket",
    endpoint: "/api/v1/me/support/tickets/{id}",
    buildSource: supportTicketSource,
  },
  {
    id: "#20-support-messages",
    screen: "support",
    topic: "support.thread",
    gate: "support-ticket",
    endpoint: "/api/v1/me/support/tickets/{id}/messages",
    buildSource: supportMessagesSource,
  },
  {
    id: "#21-checkout-order",
    screen: "checkout",
    topic: "order.status",
    gate: "checkout-order",
    endpoint: "/api/v1/me/orders/{code}",
    buildSource: checkoutOrderSource,
  },
] as const;
