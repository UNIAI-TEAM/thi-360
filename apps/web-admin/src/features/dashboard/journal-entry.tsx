import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { formatStructuredOrderReason, resolveOrderActorLabel } from "@/features/orders/audit-labels";
import { formatOrderDateTime } from "@/features/orders/format";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import type { AuditEvent } from "@/features/users/api";
import s from "./operations-side.module.css";

function targetHref(event: AuditEvent, permissions: ReadonlySet<string>) {
  const { targetType, targetId, targetLabel } = event;
  if (targetType === "PURCHASE_ORDER" && targetLabel && permissions.has("ORDER.VIEW")) {
    return "/orders/" + encodeURIComponent(targetLabel);
  }
  if (!targetId) return null;
  if (targetType === "ATTEMPT" && permissions.has("ATTEMPT.VIEW")) return "/attempts/" + encodeURIComponent(targetId);
  if (targetType === "ATTEMPT_ITEM" && permissions.has("GRADING.VIEW")) return "/grading/" + encodeURIComponent(targetId);
  if (targetType === "USER" && permissions.has("USER.VIEW")) return "/users/" + encodeURIComponent(targetId);
  return null;
}

function AppearanceDetails({ after }: { after?: Record<string, unknown> | null }) {
  const t = useTranslations("appearance");
  const palette = after?.palette;
  const preset = palette && typeof palette === "object" && "presetId" in palette ? palette.presetId : null;
  const presets: Record<string, string> = t.raw("presets");
  const name = preset === "custom" ? t("customCardTitle")
    : typeof preset === "string" && Object.hasOwn(presets, preset) ? presets[preset] : null;
  const mode = after?.mode === "dark" ? t("modeDark") : after?.mode === "light" ? t("modeLight") : null;
  const details = [name && `${t("paletteSection")}: ${name}`, mode && `${t("modeSection")}: ${mode}`].filter(Boolean);
  return details.length ? <p className={s.meta}>{details.join(" · ")}</p> : null;
}

export function JournalEntry({ event, actionLabel, permissions }: {
  event: AuditEvent; actionLabel: string; permissions: ReadonlySet<string>;
}) {
  const t = useTranslations("opsDashboard");
  const actorLabels = useTranslations("orders.detail.history");
  const reasonLabels = useTranslations("orders.historyReasons");
  const locale = useLocale();
  const username = event.actorUsername?.trim();
  const actor = username && event.actorType !== "SYSTEM"
    ? { label: username, isRawUsername: true }
    : resolveOrderActorLabel(username?.toLowerCase() === "system" ? null : username, event.actorType, actorLabels);
  const href = targetHref(event, permissions);
  const isAppearance = event.action === "APPEARANCE_UPDATED";
  const account = event.targetType === "USER" || event.targetType === "PLATFORM_ADMIN";
  const self = account && actor.isRawUsername && event.targetLabel === actor.label
    && (!event.actorId || !event.targetId || event.actorId === event.targetId);
  const types: Record<string, string> = t.raw("targets");
  const type = event.targetType && Object.hasOwn(types, event.targetType) ? types[event.targetType] : t("affectedRecord");
  const label = event.targetLabel?.trim();
  const target = label && !/^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(label) ? label : null;
  const bulk = event.targetType === "AUTHZ_BULK";
  const bulkLabels: Record<string, string> = t.raw("bulkChanges");
  const showTarget = !self && !isAppearance && !bulk && event.targetType !== "AUDIT_PARTITION";
  const reason = formatStructuredOrderReason(event.reason, reasonLabels);
  const systemReasons: Record<string, string> = t.raw("systemReasons");
  const note = reason.rawText && Object.hasOwn(systemReasons, reason.rawText)
    ? systemReasons[reason.rawText] : reason.localized ?? reason.rawText;
  return (
    <li>
      <time dateTime={event.occurredAt} title={formatOrderDateTime(event.occurredAt, locale)}>
        {new Date(event.occurredAt).toLocaleTimeString(locale, { timeZone: APP_TIME_ZONE, hour: "2-digit", minute: "2-digit" })}
      </time>
      <strong>{bulk && label && Object.hasOwn(bulkLabels, label) ? bulkLabels[label] : actionLabel}</strong>
      <small>
        {self ? type : t("performedBy")}: {self && href ? <Link href={href}>{actor.label}</Link> : actor.label}
        {showTarget && (target || href) && (
          <> · {type}: {href ? <Link href={href}>{target ?? t("viewRecord")}</Link> : target}</>
        )}
      </small>
      {isAppearance && <AppearanceDetails after={event.after} />}
      {note && <p className={s.meta}>{note}</p>}
    </li>
  );
}
