import type { components } from "@thi360/api-client";
import { z } from "zod";
import {
  isSttSharedAnthropicConflict,
  isValidHttpUrl,
  providerOptions,
  requiresApiKey,
  resolveEffectiveBaseUrl,
  supportsApiStyle,
  type AiConfigData,
  type AiConnectionData,
  type ApiStyle,
  type ConnectionRole,
  type ProviderKind,
} from "./model";

export interface OwnConnectionForm {
  enabled: boolean;
  mode: "OWN";
  provider: ProviderKind | "";
  apiStyle: ApiStyle;
  baseUrl: string;
  apiKey: string;
  model: string;
}

export interface SharedConnectionForm {
  enabled: boolean;
  mode: "SHARED";
  provider: "";
  apiStyle: ApiStyle;
  baseUrl: "";
  apiKey: "";
  model: string;
}

export type SecondaryConnectionForm = OwnConnectionForm | SharedConnectionForm;

export interface AiConfigFormValues {
  enabled: boolean;
  connections: {
    MAIN: OwnConnectionForm;
    VISION: SecondaryConnectionForm;
    STT: SecondaryConnectionForm;
  };
}

export interface AiConfigValidationMessages {
  providerRequired: string;
  baseUrlRequired: string;
  baseUrlInvalid: string;
  apiKeyRequired: string;
  modelRequired: string;
  mainRequiredForShared: string;
  sttAnthropicUnsupported: string;
}

type ConnectionInputDto = components["schemas"]["ConnectionInputDto"];
type UpdateAiConfigRequest = components["schemas"]["UpdateAiConfigRequest"];
type AiProbeRequest = components["schemas"]["AiProbeRequest"];

const providerFieldSchema = z.enum(["", "OPENAI", "ANTHROPIC", "CUSTOM", "ELEVENLABS"]);
const apiStyleSchema = z.enum(["CHAT_COMPLETIONS", "RESPONSES"]);

const ownConnectionSchema = z.object({
  enabled: z.boolean(),
  mode: z.literal("OWN"),
  provider: providerFieldSchema,
  apiStyle: apiStyleSchema,
  baseUrl: z.string(),
  apiKey: z.string(),
  model: z.string(),
});

const sharedConnectionSchema = z.object({
  enabled: z.boolean(),
  mode: z.literal("SHARED"),
  provider: z.literal(""),
  apiStyle: apiStyleSchema,
  baseUrl: z.literal(""),
  apiKey: z.literal(""),
  model: z.string(),
});

const secondaryConnectionSchema = z.discriminatedUnion("mode", [
  ownConnectionSchema,
  sharedConnectionSchema,
]);

function hasAnyOwnInput(conn: OwnConnectionForm): boolean {
  return (
    conn.provider !== "" ||
    conn.baseUrl.trim().length > 0 ||
    conn.apiKey.trim().length > 0 ||
    conn.model.trim().length > 0
  );
}

function validateOwnFields(
  role: ConnectionRole,
  conn: OwnConnectionForm,
  saved: AiConnectionData,
  requireComplete: boolean,
  messages: AiConfigValidationMessages,
  ctx: z.RefinementCtx,
) {
  const pathBase: (string | number)[] = ["connections", role];
  const anyInput = hasAnyOwnInput(conn);
  if (!requireComplete && !anyInput) return;

  const allowed = providerOptions(role, "OWN");
  if (!conn.provider || !allowed.includes(conn.provider)) {
    ctx.addIssue({
      code: "custom",
      path: [...pathBase, "provider"],
      message: messages.providerRequired,
    });
    return;
  }

  const trimmedUrl = conn.baseUrl.trim();
  if (conn.provider === "CUSTOM" && trimmedUrl.length === 0) {
    ctx.addIssue({
      code: "custom",
      path: [...pathBase, "baseUrl"],
      message: messages.baseUrlRequired,
    });
  } else {
    const effectiveUrl = resolveEffectiveBaseUrl(conn.provider, conn.baseUrl);
    if (!isValidHttpUrl(effectiveUrl)) {
      ctx.addIssue({
        code: "custom",
        path: [...pathBase, "baseUrl"],
        message: messages.baseUrlInvalid,
      });
    }
  }

  if (requiresApiKey(saved, conn) && conn.apiKey.trim().length === 0) {
    ctx.addIssue({
      code: "custom",
      path: [...pathBase, "apiKey"],
      message: messages.apiKeyRequired,
    });
  }

  if (requireComplete && conn.model.trim().length === 0) {
    ctx.addIssue({
      code: "custom",
      path: [...pathBase, "model"],
      message: messages.modelRequired,
    });
  }
}

export function createAiConfigSchema(saved: AiConfigData, messages: AiConfigValidationMessages) {
  return z
    .object({
      enabled: z.boolean(),
      connections: z.object({
        MAIN: ownConnectionSchema,
        VISION: secondaryConnectionSchema,
        STT: secondaryConnectionSchema,
      }),
    })
    .superRefine((values, ctx) => {
      const main = values.connections.MAIN;
      validateOwnFields("MAIN", main, saved.connections.MAIN, values.enabled, messages, ctx);

      const vision = values.connections.VISION;
      if (vision.mode === "SHARED") {
        if (vision.enabled) {
          if (!main.provider) {
            ctx.addIssue({
              code: "custom",
              path: ["connections", "VISION", "mode"],
              message: messages.mainRequiredForShared,
            });
          }
          if (vision.model.trim().length === 0) {
            ctx.addIssue({
              code: "custom",
              path: ["connections", "VISION", "model"],
              message: messages.modelRequired,
            });
          }
        }
      } else {
        validateOwnFields("VISION", vision, saved.connections.VISION, vision.enabled, messages, ctx);
      }

      const stt = values.connections.STT;
      if (stt.mode === "SHARED") {
        if (stt.enabled) {
          if (isSttSharedAnthropicConflict(main.provider, stt)) {
            ctx.addIssue({
              code: "custom",
              path: ["connections", "STT", "mode"],
              message: messages.sttAnthropicUnsupported,
            });
          } else if (!main.provider) {
            ctx.addIssue({
              code: "custom",
              path: ["connections", "STT", "mode"],
              message: messages.mainRequiredForShared,
            });
          }
          if (stt.model.trim().length === 0) {
            ctx.addIssue({
              code: "custom",
              path: ["connections", "STT", "model"],
              message: messages.modelRequired,
            });
          }
        }
      } else {
        validateOwnFields("STT", stt, saved.connections.STT, stt.enabled, messages, ctx);
      }
    });
}

function ownFormFromConnection(conn: AiConnectionData): OwnConnectionForm {
  return {
    enabled: conn.enabled,
    mode: "OWN",
    provider: conn.provider ?? "",
    apiStyle: conn.apiStyle ?? "CHAT_COMPLETIONS",
    baseUrl: conn.baseUrl ?? "",
    apiKey: "",
    model: conn.model ?? "",
  };
}

function secondaryFormFromConnection(conn: AiConnectionData): SecondaryConnectionForm {
  if (conn.mode === "SHARED") {
    return {
      enabled: conn.enabled,
      mode: "SHARED",
      provider: "",
      apiStyle: "CHAT_COMPLETIONS",
      baseUrl: "",
      apiKey: "",
      model: conn.model ?? "",
    };
  }
  return ownFormFromConnection(conn);
}

export function formValuesFromConfig(config: AiConfigData): AiConfigFormValues {
  return {
    enabled: config.enabled,
    connections: {
      MAIN: { ...ownFormFromConnection(config.connections.MAIN), enabled: config.enabled },
      VISION: secondaryFormFromConnection(config.connections.VISION),
      STT: secondaryFormFromConnection(config.connections.STT),
    },
  };
}

export function toConnectionInputDto(
  role: ConnectionRole,
  conn: OwnConnectionForm | SecondaryConnectionForm,
  enabledOverride?: boolean,
): ConnectionInputDto {
  const enabled = enabledOverride ?? conn.enabled;
  const trimmedModel = conn.model.trim();
  if (conn.mode === "SHARED") {
    return {
      enabled,
      mode: "SHARED",
      ...(trimmedModel ? { model: trimmedModel } : {}),
    };
  }

  const provider = conn.provider || undefined;
  const trimmedUrl = conn.baseUrl.trim();
  const trimmedKey = conn.apiKey.trim();
  const apiStyle =
    provider && supportsApiStyle(role, "OWN", provider) ? conn.apiStyle : undefined;

  return {
    enabled,
    mode: "OWN",
    ...(provider ? { provider } : {}),
    ...(apiStyle ? { apiStyle } : {}),
    ...(trimmedUrl ? { baseUrl: trimmedUrl } : {}),
    ...(trimmedKey ? { apiKey: trimmedKey } : {}),
    ...(trimmedModel ? { model: trimmedModel } : {}),
  };
}

export function toUpdateAiConfigRequest(
  values: AiConfigFormValues,
  version: number,
): UpdateAiConfigRequest {
  return {
    version,
    enabled: values.enabled,
    connections: {
      MAIN: toConnectionInputDto("MAIN", values.connections.MAIN, values.enabled),
      VISION: toConnectionInputDto("VISION", values.connections.VISION),
      STT: toConnectionInputDto("STT", values.connections.STT),
    },
  };
}

export function toAiProbeRequest(role: ConnectionRole, values: AiConfigFormValues): AiProbeRequest {
  return {
    role,
    connections: {
      MAIN: toConnectionInputDto("MAIN", values.connections.MAIN, values.enabled),
      VISION: toConnectionInputDto("VISION", values.connections.VISION),
      STT: toConnectionInputDto("STT", values.connections.STT),
    },
  };
}
