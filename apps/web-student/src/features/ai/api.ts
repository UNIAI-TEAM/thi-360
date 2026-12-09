import type { ApiError } from "@thi360/api-client";
import { createBrowserApiClient, toApiStatusError } from "@/lib/api/client";

interface AiOutputViewClient {
  POST(
    path: "/api/v1/me/ai-outputs/{outputId}/view",
    init: { params: { path: { outputId: string } } },
  ): Promise<{ response: Response; error?: ApiError }>;
}

export async function recordAiOutputView(outputId: string): Promise<void> {
  if (!outputId || outputId === "." || outputId === ".." || /[\s/?#\\]/.test(outputId)) {
    throw new TypeError("Invalid AI output id");
  }
  const client = createBrowserApiClient() as unknown as AiOutputViewClient;
  const { error, response } = await client.POST("/api/v1/me/ai-outputs/{outputId}/view", {
    params: { path: { outputId } },
  });
  if (!response.ok) {
    throw toApiStatusError(response.status, error);
  }
}
