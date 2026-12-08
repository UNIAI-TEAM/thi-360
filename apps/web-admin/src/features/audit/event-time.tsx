import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";

const EVENT_TIME_FORMATTER = new Intl.DateTimeFormat("en-GB", {
  timeZone: APP_TIME_ZONE,
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

/** Định dạng thời điểm sự kiện theo giờ Việt Nam: "HH:mm:ss dd/MM/yyyy" (không kèm GMT+07:00). */
export function formatEventTime(value: string): string | null {
  const instant = new Date(value);
  if (!Number.isFinite(instant.getTime())) return null;
  const parts = EVENT_TIME_FORMATTER.formatToParts(instant);
  const byType = Object.fromEntries(parts.map((part) => [part.type, part.value]));
  const hour = byType.hour === "24" ? "00" : byType.hour;
  return `${hour}:${byType.minute}:${byType.second} ${byType.day}/${byType.month}/${byType.year}`;
}

export function EventTime({ value, inDefinition = false }: { value: string; inDefinition?: boolean }) {
  const formatted = formatEventTime(value);
  if (!formatted) return <span>—</span>;
  // Inside a definition, Orca can skip the text of a nested time role.
  return (
    <time
      dateTime={value}
      role={inDefinition ? "none" : undefined}
      className="whitespace-nowrap tabular-nums"
    >
      {formatted}
    </time>
  );
}
