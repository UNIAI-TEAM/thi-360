import { defineConfig } from "@playwright/test";
import baseConfig from "./playwright.config";

const baseWebServers = Array.isArray(baseConfig.webServer)
  ? baseConfig.webServer
  : baseConfig.webServer
    ? [baseConfig.webServer]
    : [];

export default defineConfig({
  ...baseConfig,
  testMatch: ["**/realtime-student.spec.ts"],
  testIgnore: undefined,
  grepInvert: undefined,
  webServer: baseWebServers.map((server, index) =>
    index === 0
      ? {
          ...server,
          env: {
            ...server.env,
            THI360_OPERATIONS_INTAKE_WEB_ENABLED:
              process.env.THI360_OPERATIONS_INTAKE_WEB_ENABLED ?? "true",
            THI360_OPERATIONS_INTAKE_WEB_VERSION:
              process.env.THI360_OPERATIONS_INTAKE_WEB_VERSION ?? "privacy-2026-12-12",
          },
        }
      : server,
  ),
});
