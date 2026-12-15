import type { ApiClient } from "@thi360/api-client";
import { pickName } from "@thi360/web-kit/i18n";
import { groupLabel, groupSearchText } from "@/features/support/group-label";

export interface ReportFilterOption {
  value: string;
  label: string;
  textValue: string;
}

export const REPORT_ATTEMPT_STATUSES = [
  "STARTING",
  "IN_PROGRESS",
  "GRADING",
  "PENDING_REVIEW",
  "SCORED",
  "GRADING_ERROR",
  "ABORTED",
] as const;

function normalizeLocale(locale: string): "vi" | "en" {
  return locale.toLowerCase().startsWith("en") ? "en" : "vi";
}

function formatCodeName(code: string | undefined, name: string | undefined): string {
  const cleanCode = code?.trim() ?? "";
  const cleanName = name?.trim() ?? "";
  if (cleanCode && cleanName && cleanCode !== cleanName) {
    return `${cleanCode} · ${cleanName}`;
  }
  return cleanName || cleanCode;
}

export async function fetchReportSubjects(
  client: ApiClient,
  locale: string,
): Promise<ReportFilterOption[]> {
  const { data, response } = await client.GET("/api/v1/catalog/options", {
    params: { query: { group: "SUBJECT" } },
  });
  if (!response.ok || !data) return [];
  const uiLocale = normalizeLocale(locale);
  return data
    .filter((item): item is typeof item & { id: string } => Boolean(item.id))
    .map((item) => {
      const name = pickName({ nameVi: item.nameVi, nameEn: item.nameEn }, uiLocale) || item.code || "";
      const label = formatCodeName(item.code, name) || item.id.slice(0, 8).toUpperCase();
      return {
        value: item.id,
        label,
        textValue: `${label} ${item.nameVi ?? ""} ${item.nameEn ?? ""} ${item.code ?? ""}`.trim(),
      };
    });
}

export async function fetchReportExams(client: ApiClient): Promise<ReportFilterOption[]> {
  const { data, response } = await client.GET("/api/v1/admin/exams", {
    params: { query: { page: 0, size: 100 } },
  });
  if (!response.ok || !data?.items) return [];
  return data.items
    .filter((item): item is typeof item & { id: string } => Boolean(item.id))
    .map((item) => {
      const label = formatCodeName(item.code, item.name) || item.id.slice(0, 8).toUpperCase();
      return {
        value: item.id,
        label,
        textValue: `${label} ${item.code ?? ""} ${item.name ?? ""}`.trim(),
      };
    });
}

export async function fetchReportBundles(client: ApiClient): Promise<ReportFilterOption[]> {
  const { data, response } = await client.GET("/api/v1/admin/bundles", {
    params: { query: { page: 0, size: 100 } },
  });
  if (!response.ok || !data?.items) return [];
  return data.items
    .filter((item): item is typeof item & { id: string } => Boolean(item.id))
    .map((item) => {
      const label = formatCodeName(item.code, item.name) || item.id.slice(0, 8).toUpperCase();
      return {
        value: item.id,
        label,
        textValue: `${label} ${item.code ?? ""} ${item.name ?? ""}`.trim(),
      };
    });
}

export async function fetchReportVouchers(client: ApiClient): Promise<ReportFilterOption[]> {
  const { data, response } = await client.GET("/api/v1/admin/promotions", {
    params: { query: { kind: "VOUCHER", page: 0, size: 100 } },
  });
  if (!response.ok || !data?.items) return [];
  return data.items
    .filter((item): item is typeof item & { id: string } => Boolean(item.id))
    .map((item) => {
      const label = formatCodeName(item.code, item.name) || item.id.slice(0, 8).toUpperCase();
      return {
        value: item.id,
        label,
        textValue: `${label} ${item.code ?? ""} ${item.name ?? ""}`.trim(),
      };
    });
}

export async function fetchReportExamVersions(
  client: ApiClient,
  examId: string,
  formatVersion: (version: number, state: string) => string,
): Promise<ReportFilterOption[]> {
  if (!examId) return [];
  const { data, response } = await client.GET("/api/v1/admin/exams/{examId}/versions", {
    params: { path: { examId } },
  });
  if (!response.ok || !data?.items) return [];
  return data.items
    .filter(
      (item): item is typeof item & { id: string; version: number } =>
        Boolean(item.id) && typeof item.version === "number",
    )
    .map((item) => {
      const label = formatVersion(item.version, item.state);
      return {
        value: item.id,
        label,
        textValue: `${label} v${item.version}`,
      };
    });
}

export async function fetchReportSupportTeams(
  client: ApiClient,
  locale: string,
): Promise<ReportFilterOption[]> {
  const { data, response } = await client.GET("/api/v1/admin/reports/support-teams");
  if (!response.ok || !data) return [];
  return data
    .filter((item): item is typeof item & { id: string } => Boolean(item.id))
    .flatMap((item) => {
      const label = groupLabel(item, locale);
      if (!label) return [];
      return [
        {
          value: item.id,
          label,
          textValue: groupSearchText(item) || label,
        },
      ];
    });
}

export function withAllOption(
  options: readonly ReportFilterOption[],
  allLabel: string,
  currentValue?: string,
): ReportFilterOption[] {
  const result: ReportFilterOption[] = [{ value: "", label: allLabel, textValue: allLabel }, ...options];
  const trimmed = currentValue?.trim();
  if (trimmed && !options.some((option) => option.value === trimmed)) {
    const shortCode = trimmed.slice(0, 8).toUpperCase();
    result.push({ value: trimmed, label: shortCode, textValue: shortCode });
  }
  return result;
}
