import { formatScoreValue } from "@/features/attempt-result/format";
import type { AnnouncementNotificationLink, StudentNotificationView } from "./api";

export function formatUnreadBadgeCount(count: number): string | null {
  if (!Number.isFinite(count) || count <= 0) return null;
  if (count > 99) return "99+";
  return String(Math.floor(count));
}

function readString(payload: Record<string, unknown> | undefined, key: string): string | null {
  const raw = payload?.[key];
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  return trimmed.length > 0 ? trimmed : null;
}

function readNumber(payload: Record<string, unknown> | undefined, key: string): number | null {
  const raw = payload?.[key];
  if (typeof raw === "number" && Number.isFinite(raw)) return raw;
  if (typeof raw === "string" && raw.trim().length > 0) {
    const parsed = Number(raw.trim());
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
}

function readItemNumbers(payload: Record<string, unknown> | undefined): number[] {
  const raw = payload?.itemNumbers;
  if (!Array.isArray(raw)) return [];
  return raw
    .map((entry) => (typeof entry === "number" ? entry : Number(entry)))
    .filter((num) => Number.isFinite(num));
}

export interface NotificationCopy {
  title: string;
  body: string;
}

export function buildAnnouncementLinkHref(
  link: AnnouncementNotificationLink | null | undefined,
): string | null {
  if (!link || link.code.trim().length === 0) return null;
  return `/exams/${encodeURIComponent(link.code)}`;
}

export function formatNotificationCopy(
  notification: StudentNotificationView,
  locale: string,
  t: (key: string, values?: Record<string, string | number>) => string,
): NotificationCopy {
  if (notification.kind === "ANNOUNCEMENT") {
    return {
      title: notification.title,
      body: notification.body,
    };
  }

  const payload = notification.payload;
  const examName = readString(payload, "examName") ?? t("fallbackExamName");

  switch (notification.kind) {
    case "ESSAY_GRADED": {
      const score = readNumber(payload, "score");
      const scaleMax = readNumber(payload, "scaleMax");
      const body =
        score != null && scaleMax != null
          ? t("kinds.ESSAY_GRADED.bodyWithScore", {
              examName,
              score: formatScoreValue(score, locale),
              scaleMax: formatScoreValue(scaleMax, locale),
            })
          : score != null
            ? t("kinds.ESSAY_GRADED.bodyScoreOnly", {
                examName,
                score: formatScoreValue(score, locale),
              })
            : t("kinds.ESSAY_GRADED.bodyFallback", { examName });
      return {
        title: t("kinds.ESSAY_GRADED.title"),
        body,
      };
    }

    case "ESSAY_REGRADED": {
      const before = readNumber(payload, "before");
      const after = readNumber(payload, "after");
      const isAppeal = payload?.isAppeal === true;
      const title = isAppeal
        ? t("kinds.ESSAY_REGRADED.appealTitle")
        : t("kinds.ESSAY_REGRADED.staffTitle");
      const body =
        before != null && after != null
          ? t("kinds.ESSAY_REGRADED.bodyWithDiff", {
              examName,
              before: formatScoreValue(before, locale),
              after: formatScoreValue(after, locale),
            })
          : t("kinds.ESSAY_REGRADED.bodyFallback", { examName });
      return { title, body };
    }

    case "APPEAL_APPROVED": {
      const itemNumbers = readItemNumbers(payload);
      const body =
        itemNumbers.length > 0
          ? t("kinds.APPEAL_APPROVED.bodyWithItems", {
              examName,
              items: itemNumbers.join(", "),
            })
          : t("kinds.APPEAL_APPROVED.bodyFallback", { examName });
      return {
        title: t("kinds.APPEAL_APPROVED.title"),
        body,
      };
    }

    case "APPEAL_REJECTED": {
      const reason = readString(payload, "rejectReason");
      const body = reason
        ? t("kinds.APPEAL_REJECTED.bodyWithReason", { examName, reason })
        : t("kinds.APPEAL_REJECTED.bodyFallback", { examName });
      return {
        title: t("kinds.APPEAL_REJECTED.title"),
        body,
      };
    }

    default:
      return {
        title: t("kinds.fallbackTitle"),
        body: examName,
      };
  }
}
