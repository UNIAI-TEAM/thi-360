import type { paths } from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";
import { toGradingApiError } from "./errors";

const root = "/api/v1/admin/grading/corrections";
const byId = "/api/v1/admin/grading/corrections/{id}";
type Creation = paths[typeof root]["post"]["requestBody"]["content"]["application/json"];

function result<T>(reply: { data?: T; error?: unknown; response: Response }): T {
  if (!reply.response.ok || !reply.data) throw toGradingApiError(reply.response.status, reply.error);
  return reply.data;
}

export async function getCorrection(id: string) {
  return result(await createBrowserApiClient().GET(byId, { params: { path: { id } } }));
}

export async function createCorrection(body: Creation) {
  return result(await createBrowserApiClient().POST(root, { body }));
}

export type Correction = Awaited<ReturnType<typeof getCorrection>>;
export type CorrectionAction = "preview" | "approve" | "reject" | "publish";

export async function actOnCorrection(entry: Correction, action: CorrectionAction) {
  const client = createBrowserApiClient();
  const { id, version } = entry;
  if (!id || version == null) throw toGradingApiError(409, {});
  const params = { path: { id } };
  switch (action) {
    case "preview":
      return result(await client.POST("/api/v1/admin/grading/corrections/{id}/preview", { params, body: { version } }));
    case "publish":
      return result(await client.POST("/api/v1/admin/grading/corrections/{id}/publication", { params, body: { version } }));
    case "approve":
    case "reject": {
      const ids = entry.targets?.map(row => row.attemptId);
      if (!ids?.length || !ids.every((value): value is string => Boolean(value))) throw toGradingApiError(409, {});
      return result(await client.POST("/api/v1/admin/grading/corrections/{id}/approval", {
        params, body: { version, attemptIds: ids, decision: action === "approve" ? "APPROVE" : "REJECT" },
      }));
    }
  }
}
