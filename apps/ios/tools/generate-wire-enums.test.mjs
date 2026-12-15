import { test } from "node:test";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, unlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import {
  GENERATED_FILES,
  checkGeneratedFiles,
  collectResponseSchemaNames,
  countResponseEnums,
  generateFiles,
  transformContract,
} from "./generate-wire-enums.mjs";

const toolsDir = dirname(fileURLToPath(import.meta.url));
const iosRoot = resolve(toolsDir, "..");
const repoRoot = resolve(iosRoot, "../..");
const canonicalContractPath = join(repoRoot, "contracts/mobile/openapi-mobile.json");
const generatorScriptPath = join(toolsDir, "generate-wire-enums.mjs");

function withTempDir(fn) {
  const dir = mkdtempSync(join(tmpdir(), "ios-wire-enums-"));
  try {
    return fn(dir);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test("transforms every response enum in contracts/mobile/openapi-mobile.json with exact count parity", () => {
  const raw = readFileSync(canonicalContractPath, "utf8");
  const originalSpec = JSON.parse(raw);
  const expectedCount = countResponseEnums(originalSpec);
  assert.ok(expectedCount > 0, "canonical contract must declare response enums");

  const result = transformContract(raw);
  assert.equal(result.enums.length, expectedCount);
  assert.equal(result.expectedCount, expectedCount);

  const transformedSpec = JSON.parse(result.openApiJson);
  assert.equal(
    countResponseEnums(transformedSpec),
    0,
    "no raw enum should remain in any response schema after transformation",
  );

  const seenIds = new Set();
  for (const entry of result.enums) {
    assert.ok(!seenIds.has(entry.id), `duplicate enum id ${entry.id}`);
    seenIds.add(entry.id);
    assert.deepEqual(transformedSpec.components.schemas[entry.id], { type: "string" });
    assert.match(result.configYaml, new RegExp(`^    ${entry.id}: WireEnum\\.${entry.id}$`, "m"));
    assert.match(result.wireEnumsSwift, new RegExp(`enum ${entry.id}: String, OpenEnum \\{`));
    for (const val of entry.values) {
      assert.ok(result.wireEnumsSwift.includes(`\`${val}\``), `${entry.id} missing case ${val}`);
    }
  }

  assert.match(result.wireEnumsSwift, new RegExp(`static let generatedEnumCount = ${expectedCount}\\b`));
  assert.match(result.wireEnumsSwift, new RegExp(`static let sourceContractSHA256 = "${result.sourceContractSHA256}"`));
});

test("keeps request-only enums untouched while opening shared and nullable response enums", () => {
  const raw = readFileSync(canonicalContractPath, "utf8");
  const result = transformContract(raw);
  const transformedSpec = JSON.parse(result.openApiJson);

  const pushReq = transformedSpec.components.schemas.RegisterPushDeviceRequest;
  assert.ok(Array.isArray(pushReq.properties.apnsEnvironment.enum), "request-only apnsEnvironment stays inline enum");
  assert.ok(Array.isArray(pushReq.properties.appLocale.enum), "request-only appLocale stays inline enum");

  assert.deepEqual(transformedSpec.components.schemas.SourceRef.properties.kind, {
    $ref: "#/components/schemas/SourceRefKind",
  });

  const myExamCard = transformedSpec.components.schemas.MyExamCard;
  assert.deepEqual(myExamCard.properties.activeAttemptState, {
    $ref: "#/components/schemas/MyExamCardActiveAttemptState",
  });
  assert.ok(!(myExamCard.required ?? []).includes("activeAttemptState"));
  const activeAttemptEntry = result.enums.find((e) => e.id === "MyExamCardActiveAttemptState");
  assert.deepEqual(activeAttemptEntry?.values, ["STARTING", "IN_PROGRESS"]);
});

test("transformation is byte-deterministic across repeated runs", () => {
  const raw = readFileSync(canonicalContractPath, "utf8");
  const first = transformContract(raw);
  const second = transformContract(raw);
  assert.equal(first.openApiJson, second.openApiJson);
  assert.equal(first.configYaml, second.configYaml);
  assert.equal(first.wireEnumsSwift, second.wireEnumsSwift);
});

test("generateFiles and checkGeneratedFiles detect up-to-date, stale, and missing outputs", () => {
  withTempDir((dir) => {
    const inputPath = join(dir, "openapi-mobile.json");
    const outputDir = join(dir, "OpenAPI");
    const raw = readFileSync(canonicalContractPath, "utf8");
    writeFileSync(inputPath, raw, "utf8");

    const generated = generateFiles({ inputPath, outputDir });
    assert.ok(generated.enums.length > 0);
    assert.deepEqual(checkGeneratedFiles({ inputPath, outputDir }).mismatches, []);

    const mutated = JSON.parse(raw);
    mutated.components.schemas.HeartbeatResponse.properties.state.enum.push("FUTURE_STATE");
    writeFileSync(inputPath, JSON.stringify(mutated, null, 2), "utf8");
    const staleValue = checkGeneratedFiles({ inputPath, outputDir });
    assert.equal(staleValue.ok, false);
    assert.ok(staleValue.mismatches.some((m) => m.startsWith("WireEnums.swift: stale")));

    mutated.components.schemas.HeartbeatResponse.properties.futureFlag = {
      type: "string",
      enum: ["ON", "OFF"],
    };
    writeFileSync(inputPath, JSON.stringify(mutated, null, 2), "utf8");
    const staleAll = checkGeneratedFiles({ inputPath, outputDir });
    assert.equal(staleAll.ok, false);
    assert.equal(staleAll.mismatches.length, 3);
    assert.ok(staleAll.mismatches.every((m) => m.includes("stale")));

    generateFiles({ inputPath, outputDir });
    assert.equal(checkGeneratedFiles({ inputPath, outputDir }).ok, true);

    unlinkSync(join(outputDir, GENERATED_FILES.wireEnums));
    const missing = checkGeneratedFiles({ inputPath, outputDir });
    assert.equal(missing.ok, false);
    assert.deepEqual(missing.mismatches, ["WireEnums.swift: missing"]);
  });
});

test("handles required nullable enums, inline response enums, and discriminator mappings", () => {
  const synthetic = {
    openapi: "3.1.0",
    info: { title: "Synthetic", version: "1.0.0" },
    paths: {
      "/api/v1/demo": {
        get: {
          operationId: "getDemo",
          responses: {
            200: {
              description: "ok",
              content: {
                "application/json": {
                  schema: {
                    type: "object",
                    properties: {
                      envelope: { $ref: "#/components/schemas/BaseUnion" },
                      inlineStatus: { type: "string", enum: ["ALPHA", "BETA"] },
                    },
                  },
                },
              },
            },
          },
        },
      },
    },
    components: {
      schemas: {
        BaseUnion: {
          type: "object",
          discriminator: {
            propertyName: "kind",
            mapping: {
              SUB: "#/components/schemas/SubVariant",
            },
          },
          properties: { kind: { type: "string" } },
          required: ["kind"],
        },
        SubVariant: {
          type: "object",
          required: ["nullableCode", "strictCode"],
          properties: {
            nullableCode: { type: ["string", "null"], enum: ["ONE", null] },
            strictCode: { type: "string", enum: ["TWO"] },
          },
        },
      },
    },
  };

  const raw = JSON.stringify(synthetic);
  assert.deepEqual(collectResponseSchemaNames(synthetic), ["BaseUnion", "SubVariant"]);
  assert.equal(countResponseEnums(synthetic), 3);

  const result = transformContract(raw);
  assert.equal(result.enums.length, 3);
  const spec = JSON.parse(result.openApiJson);
  assert.equal(countResponseEnums(spec), 0);
  assert.deepEqual(spec.components.schemas.SubVariant.required, ["strictCode"]);
  assert.deepEqual(spec.components.schemas.SubVariant.properties.nullableCode, {
    $ref: "#/components/schemas/SubVariantNullableCode",
  });
});

test("rejects reserved UNKNOWN_DEFAULT value and invalid Swift identifiers", () => {
  const base = (values) =>
    JSON.stringify({
      openapi: "3.1.0",
      paths: {
        "/api/v1/x": {
          get: {
            operationId: "getX",
            responses: {
              200: { content: { "application/json": { schema: { $ref: "#/components/schemas/X" } } } },
            },
          },
        },
      },
      components: {
        schemas: {
          X: { type: "object", properties: { s: { type: "string", enum: values } } },
        },
      },
    });

  assert.throws(() => transformContract(base(["UNKNOWN_DEFAULT"])), /collides with reserved case/);
  assert.throws(() => transformContract(base(["123_BAD"])), /Unsupported enum value/);
  assert.throws(() => transformContract(base([null])), /no non-null values/);
});

test("CLI --check exits 0 when synchronized and exits 1 when stale", () => {
  withTempDir((dir) => {
    const inputPath = join(dir, "openapi-mobile.json");
    const outputDir = join(dir, "OpenAPI");
    writeFileSync(inputPath, readFileSync(canonicalContractPath, "utf8"), "utf8");

    execFileSync(process.execPath, [generatorScriptPath, "--input", inputPath, "--output-dir", outputDir], {
      stdio: "pipe",
    });
    execFileSync(process.execPath, [generatorScriptPath, "--check", "--input", inputPath, "--output-dir", outputDir], {
      stdio: "pipe",
    });

    writeFileSync(join(outputDir, GENERATED_FILES.openApi), "{}\n", "utf8");
    assert.throws(
      () =>
        execFileSync(process.execPath, [generatorScriptPath, "--check", "--input", inputPath, "--output-dir", outputDir], {
          stdio: "pipe",
        }),
      /Command failed/,
    );
  });
});

test("supports top-level $ref enum schemas in components.schemas referenced by responses", () => {
  const synthetic = {
    openapi: "3.1.0",
    info: { title: "TopLevelEnum", version: "1.0.0" },
    paths: {
      "/api/v1/top-level": {
        get: {
          operationId: "getTopLevel",
          responses: {
            200: {
              description: "ok",
              content: {
                "application/json": {
                  schema: {
                    $ref: "#/components/schemas/TopLevelEnvelope",
                  },
                },
              },
            },
          },
        },
      },
    },
    components: {
      schemas: {
        FutureTopLevelStatus: {
          type: "string",
          enum: ["ALPHA", "BETA"],
        },
        TopLevelEnvelope: {
          type: "object",
          properties: {
            status: { $ref: "#/components/schemas/FutureTopLevelStatus" },
          },
        },
      },
    },
  };

  const raw = JSON.stringify(synthetic);
  assert.deepEqual(collectResponseSchemaNames(synthetic), ["FutureTopLevelStatus", "TopLevelEnvelope"]);
  assert.equal(countResponseEnums(synthetic), 1);

  const result = transformContract(raw);
  assert.equal(result.enums.length, 1);
  assert.equal(result.enums[0].id, "FutureTopLevelStatus");
  assert.deepEqual(result.enums[0].values, ["ALPHA", "BETA"]);

  const spec = JSON.parse(result.openApiJson);
  assert.equal(countResponseEnums(spec), 0);
  assert.deepEqual(spec.components.schemas.FutureTopLevelStatus, { type: "string" });
  assert.deepEqual(spec.components.schemas.TopLevelEnvelope.properties.status, {
    $ref: "#/components/schemas/FutureTopLevelStatus",
  });
  assert.match(result.configYaml, /^    FutureTopLevelStatus: WireEnum\.FutureTopLevelStatus$/m);
  assert.match(result.wireEnumsSwift, /enum FutureTopLevelStatus: String, OpenEnum \{/);
});

test("follows $ref into components.responses when collecting and opening response enums", () => {
  const synthetic = {
    openapi: "3.1.0",
    info: { title: "ComponentsResponses", version: "1.0.0" },
    paths: {
      "/api/v1/shared-resp": {
        get: {
          operationId: "getSharedResp",
          responses: {
            200: {
              $ref: "#/components/responses/SharedDemoResponse",
            },
          },
        },
      },
    },
    components: {
      responses: {
        SharedDemoResponse: {
          description: "shared",
          content: {
            "application/json": {
              schema: {
                type: "object",
                properties: {
                  payload: { $ref: "#/components/schemas/SharedPayload" },
                  inlineKind: { type: "string", enum: ["ONE", "TWO"] },
                },
              },
            },
          },
        },
      },
      schemas: {
        SharedPayload: {
          type: "object",
          properties: {
            mode: { type: "string", enum: ["FAST", "SAFE"] },
          },
        },
      },
    },
  };

  const raw = JSON.stringify(synthetic);
  assert.deepEqual(collectResponseSchemaNames(synthetic), ["SharedPayload"]);
  assert.equal(countResponseEnums(synthetic), 2);

  const result = transformContract(raw);
  assert.equal(result.enums.length, 2);
  const spec = JSON.parse(result.openApiJson);
  assert.equal(countResponseEnums(spec), 0);
  assert.deepEqual(spec.components.schemas.SharedPayload.properties.mode, {
    $ref: "#/components/schemas/SharedPayloadMode",
  });
});
