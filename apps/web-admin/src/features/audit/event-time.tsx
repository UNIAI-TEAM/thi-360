import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import { useLocale } from "next-intl";

const options: Intl.DateTimeFormatOptions = {
  timeZone: APP_TIME_ZONE, timeZoneName: "longOffset", day: "2-digit", month: "2-digit", year: "numeric",
  hourCycle: "h23", hour: "2-digit", minute: "2-digit", second: "2-digit",
};
const formats = {
  vi: new Intl.DateTimeFormat("vi-VN", options),
  en: new Intl.DateTimeFormat("en", options),
};

export function EventTime({ value, inDefinition = false }: { value: string; inDefinition?: boolean }) {
  const formatter = formats[useLocale().startsWith("en") ? "en" : "vi"];
  const instant = new Date(value);
  if (!Number.isFinite(instant.getTime())) return <span>—</span>;
  // Inside a definition, Orca can skip the text of a nested time role.
  return <time dateTime={value} role={inDefinition ? "none" : undefined}>{formatter.format(instant)}</time>;
}
