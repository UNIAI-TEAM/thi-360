import { formatDateTimeWithSeconds } from "@thi360/ui";

/** Định dạng thời điểm sự kiện theo giờ Việt Nam: "dd/MM/yyyy HH:mm:ss". */
export function formatEventTime(value: string): string | null {
  return formatDateTimeWithSeconds(value) || null;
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
