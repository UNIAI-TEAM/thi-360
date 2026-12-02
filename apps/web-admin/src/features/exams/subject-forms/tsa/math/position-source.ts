import { createBrowserApiClient } from "@/lib/api/client";
import { mapParts } from "../../../api-mapping";
import { toExamsApiError } from "../../../errors";
import type { ExamSection } from "../../../types";
import { layoutOf } from "./layout";

/** Mẫu chứa 40 dòng vị trí khi bài không từ mẫu "Theo vị trí" (bài `TSA_SUBJECT_TOAN`). */
const FALLBACK_TEMPLATES = ["TSA_PART_MATH", "TSA_FULL"];

/**
 * Môn Toán "Theo vị trí" của mẫu, đọc thô từ `GET /exam-templates` vì bản ánh xạ của danh sách mẫu không giữ ID dòng và
 * quy tắc MAPID; quy tắc đã giải mã theo môi trường đang chạy (P-4). Chỉ gọi khi người dùng chuyển sang "Theo vị trí".
 * `null`: không mẫu nào có môn Toán theo vị trí.
 */
export async function fetchPositionSource(templateCode: string | null): Promise<ExamSection | null> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/exam-templates", { params: { query: {} } });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  const order = [...(templateCode ? [templateCode] : []), ...FALLBACK_TEMPLATES];
  for (const code of order) {
    const template = data.find((item) => item.code === code && item.kindCode === "TSA");
    const section = mapParts(template?.structure?.parts)
      .flatMap((part) => part.sections)
      .find((item) => item.subjectCode === "TOAN" && layoutOf(item) === "POSITION");
    if (section) return section;
  }
  return null;
}
