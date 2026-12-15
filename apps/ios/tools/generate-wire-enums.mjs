#!/usr/bin/env node
import { createHash } from "node:crypto";
import { existsSync, lstatSync, mkdirSync, readFileSync, realpathSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const TRANSPARENT_KEYS = new Set(["properties", "items", "allOf", "oneOf", "anyOf", "additionalProperties"]);
const HTTP_METHODS = new Set(["get", "head", "post", "put", "patch", "delete", "options", "trace"]);
const SWIFT_IDENT_RE = /^[A-Za-z_][A-Za-z0-9_]*$/;

export const GENERATED_FILES = Object.freeze({
  openApi: "openapi.json",
  config: "openapi-generator-config.yaml",
  wireEnums: "WireEnums.swift",
});

function toPascalId(name) {
  const pascal = name.replace(/[^A-Za-z0-9]+(.)?/g, (_, ch) => (ch ? ch.toUpperCase() : ""));
  if (!pascal) throw new Error(`Cannot derive Swift type name from "${name}"`);
  return pascal[0].toUpperCase() + pascal.slice(1);
}

function collectSchemaRefs(node, schemas, acc) {
  if (Array.isArray(node)) {
    for (const item of node) collectSchemaRefs(item, schemas, acc);
    return;
  }
  if (!node || typeof node !== "object") return;

  for (const [key, value] of Object.entries(node)) {
    if (key === "$ref" && typeof value === "string") {
      const target = value.split("/").pop();
      if (target && Object.hasOwn(schemas, target) && !acc.has(target)) {
        acc.add(target);
        collectSchemaRefs(schemas[target], schemas, acc);
      }
    } else if (key === "mapping" && value && typeof value === "object") {
      for (const ref of Object.values(value)) {
        const target = String(ref).split("/").pop();
        if (target && Object.hasOwn(schemas, target) && !acc.has(target)) {
          acc.add(target);
          collectSchemaRefs(schemas[target], schemas, acc);
        }
      }
    } else {
      collectSchemaRefs(value, schemas, acc);
    }
  }
}

export function collectResponseSchemaNames(spec) {
  const schemas = spec?.components?.schemas ?? {};
  const names = new Set();
  for (const pathItem of Object.values(spec?.paths ?? {})) {
    if (!pathItem || typeof pathItem !== "object") continue;
    for (const [method, operation] of Object.entries(pathItem)) {
      if (!HTTP_METHODS.has(method.toLowerCase()) || !operation || typeof operation !== "object") continue;
      collectSchemaRefs(operation.responses ?? {}, schemas, names);
    }
  }
  return [...names].sort();
}

function isNullableEnumNode(node) {
  return (
    node.nullable === true ||
    (Array.isArray(node.type) && node.type.includes("null")) ||
    (Array.isArray(node.enum) && node.enum.includes(null))
  );
}

function countEnumsInNode(node) {
  if (Array.isArray(node)) {
    return node.reduce((sum, item) => sum + countEnumsInNode(item), 0);
  }
  if (!node || typeof node !== "object") return 0;
  if (Array.isArray(node.enum)) return 1;
  return Object.values(node).reduce((sum, value) => sum + countEnumsInNode(value), 0);
}

export function countResponseEnums(spec) {
  const schemas = spec?.components?.schemas ?? {};
  const responseSchemas = collectResponseSchemaNames(spec);
  let total = 0;
  for (const name of responseSchemas) {
    total += countEnumsInNode(schemas[name]);
  }
  for (const pathItem of Object.values(spec?.paths ?? {})) {
    if (!pathItem || typeof pathItem !== "object") continue;
    for (const [method, operation] of Object.entries(pathItem)) {
      if (!HTTP_METHODS.has(method.toLowerCase()) || !operation || typeof operation !== "object") continue;
      total += countEnumsInNode(operation.responses ?? {});
    }
  }
  return total;
}

export function transformContract(rawContractJson) {
  const sourceContractSHA256 = createHash("sha256").update(rawContractJson, "utf8").digest("hex");
  const spec = JSON.parse(rawContractJson);
  const expectedCount = countResponseEnums(spec);
  const schemas = spec?.components?.schemas;
  if (!schemas || typeof schemas !== "object") {
    throw new Error("OpenAPI contract is missing components.schemas");
  }

  const responseSchemaNames = collectResponseSchemaNames(spec);
  const existingSchemaNames = new Set(Object.keys(schemas));
  const extracted = [];
  const extractedIds = new Set();

  function registerEnum(node, nameHint, trail) {
    const id = toPascalId(nameHint);
    if (extractedIds.has(id) || existingSchemaNames.has(id)) {
      throw new Error(`Duplicate generated enum schema name "${id}" at ${trail}`);
    }
    const rawValues = node.enum.filter((v) => v !== null);
    if (rawValues.length === 0) {
      throw new Error(`Enum "${id}" at ${trail} has no non-null values`);
    }
    const seenValues = new Set();
    const values = [];
    for (const value of rawValues) {
      if (typeof value !== "string" || !SWIFT_IDENT_RE.test(value)) {
        throw new Error(`Unsupported enum value ${JSON.stringify(value)} in "${id}" at ${trail}`);
      }
      if (value === "UNKNOWN_DEFAULT") {
        throw new Error(`Enum "${id}" at ${trail} collides with reserved case UNKNOWN_DEFAULT`);
      }
      if (!seenValues.has(value)) {
        seenValues.add(value);
        values.push(value);
      }
    }
    extractedIds.add(id);
    extracted.push({ id, values, trail, nullable: isNullableEnumNode(node) });
    return { $ref: `#/components/schemas/${id}` };
  }

  function walk(node, nameHint, trail) {
    if (Array.isArray(node)) {
      return node.map((item, idx) => walk(item, nameHint, `${trail}[${idx}]`));
    }
    if (!node || typeof node !== "object") return node;
    if (Array.isArray(node.enum)) {
      return registerEnum(node, nameHint, trail);
    }

    const nullableEnumProps = new Set();
    const result = {};
    for (const [key, value] of Object.entries(node)) {
      if (key === "properties" && value && typeof value === "object" && !Array.isArray(value)) {
        const nextProps = {};
        for (const propName of Object.keys(value)) {
          const propSchema = value[propName];
          if (propSchema && typeof propSchema === "object" && Array.isArray(propSchema.enum) && isNullableEnumNode(propSchema)) {
            nullableEnumProps.add(propName);
          }
          nextProps[propName] = walk(propSchema, `${nameHint}_${propName}`, `${trail}.properties.${propName}`);
        }
        result[key] = nextProps;
      } else {
        const nextHint = TRANSPARENT_KEYS.has(key) ? nameHint : `${nameHint}_${key}`;
        result[key] = walk(value, nextHint, `${trail}.${key}`);
      }
    }

    if (nullableEnumProps.size > 0 && Array.isArray(result.required)) {
      // Nullable $ref must be optional in Swift so KeyedDecodingContainer.decodeIfPresent accepts JSON null.
      const filtered = result.required.filter((prop) => !nullableEnumProps.has(prop));
      if (filtered.length > 0) {
        result.required = filtered;
      } else {
        delete result.required;
      }
    }

    return result;
  }

  for (const schemaName of responseSchemaNames) {
    schemas[schemaName] = walk(schemas[schemaName], schemaName, schemaName);
  }

  for (const pathKey of Object.keys(spec.paths ?? {}).sort()) {
    const pathItem = spec.paths[pathKey];
    if (!pathItem || typeof pathItem !== "object") continue;
    for (const method of Object.keys(pathItem).sort()) {
      if (!HTTP_METHODS.has(method.toLowerCase())) continue;
      const operation = pathItem[method];
      if (!operation || typeof operation !== "object" || !operation.responses) continue;
      const opPrefix = operation.operationId ? toPascalId(operation.operationId) : toPascalId(`${method}_${pathKey}`);
      for (const statusCode of Object.keys(operation.responses).sort()) {
        operation.responses[statusCode] = walk(
          operation.responses[statusCode],
          `${opPrefix}_Status${statusCode}`,
          `${method.toUpperCase()} ${pathKey}.responses.${statusCode}`,
        );
      }
    }
  }

  extracted.sort((a, b) => a.id.localeCompare(b.id));
  if (extracted.length !== expectedCount) {
    throw new Error(`Response enum count mismatch: extracted ${extracted.length}, expected ${expectedCount}`);
  }

  for (const entry of extracted) {
    schemas[entry.id] = { type: "string" };
  }

  const openApiJson = `${JSON.stringify(spec, null, 2)}\n`;

  const configYaml = [
    "generate:",
    "  - types",
    "  - client",
    "accessModifier: internal",
    "namingStrategy: defensive",
    "typeOverrides:",
    "  schemas:",
    ...extracted.map((entry) => `    ${entry.id}: WireEnum.${entry.id}`),
    "",
  ].join("\n");

  const enumDecls = extracted.map(
    (entry) =>
      `    enum ${entry.id}: String, OpenEnum {\n        case ${entry.values.map((v) => `\`${v}\``).join(", ")}, UNKNOWN_DEFAULT\n    }`,
  );
  const wireEnumsSwift = [
    "// Generated by apps/ios/tools/generate-wire-enums.mjs. Do not edit by hand.",
    "enum WireEnum {",
    `    static let sourceContractSHA256 = "${sourceContractSHA256}"`,
    `    static let generatedEnumCount = ${extracted.length}`,
    "",
    ...enumDecls,
    "}",
    "",
  ].join("\n");

  return {
    sourceContractSHA256,
    enums: extracted,
    expectedCount,
    openApiJson,
    configYaml,
    wireEnumsSwift,
  };
}

function writeReplacingSymlink(filePath, content) {
  if (existsSync(filePath) || lstatSafe(filePath)?.isSymbolicLink()) {
    const stat = lstatSafe(filePath);
    if (stat?.isSymbolicLink()) {
      unlinkSync(filePath);
    }
  }
  writeFileSync(filePath, content, "utf8");
}

function lstatSafe(filePath) {
  try {
    return lstatSync(filePath);
  } catch {
    return null;
  }
}

export function generateFiles({ inputPath, outputDir }) {
  const raw = readFileSync(inputPath, "utf8");
  const result = transformContract(raw);
  mkdirSync(outputDir, { recursive: true });
  writeReplacingSymlink(join(outputDir, GENERATED_FILES.openApi), result.openApiJson);
  writeReplacingSymlink(join(outputDir, GENERATED_FILES.config), result.configYaml);
  writeReplacingSymlink(join(outputDir, GENERATED_FILES.wireEnums), result.wireEnumsSwift);
  return result;
}

export function checkGeneratedFiles({ inputPath, outputDir }) {
  const raw = readFileSync(inputPath, "utf8");
  const expected = transformContract(raw);
  const expectedMap = [
    [GENERATED_FILES.openApi, expected.openApiJson],
    [GENERATED_FILES.config, expected.configYaml],
    [GENERATED_FILES.wireEnums, expected.wireEnumsSwift],
  ];
  const mismatches = [];
  for (const [fileName, expectedContent] of expectedMap) {
    const fullPath = join(outputDir, fileName);
    const stat = lstatSafe(fullPath);
    if (!stat) {
      mismatches.push(`${fileName}: missing`);
      continue;
    }
    if (stat.isSymbolicLink()) {
      mismatches.push(`${fileName}: must be a generated file, not a symlink`);
      continue;
    }
    const actualContent = readFileSync(fullPath, "utf8");
    if (actualContent !== expectedContent) {
      mismatches.push(`${fileName}: stale or modified compared to ${inputPath}`);
    }
  }
  return { ok: mismatches.length === 0, mismatches, result: expected };
}

function parseArgs(argv, defaults) {
  let inputPath = defaults.inputPath;
  let outputDir = defaults.outputDir;
  let checkOnly = false;

  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--check") {
      checkOnly = true;
    } else if (arg === "--input" && i + 1 < argv.length) {
      inputPath = resolve(argv[++i]);
    } else if (arg === "--output-dir" && i + 1 < argv.length) {
      outputDir = resolve(argv[++i]);
    } else {
      throw new Error(`Unknown argument: ${arg}`);
    }
  }
  return { inputPath, outputDir, checkOnly };
}

const scriptPath = fileURLToPath(import.meta.url);
if (process.argv[1] && realpathSync(process.argv[1]) === realpathSync(scriptPath)) {
  const iosRoot = resolve(dirname(scriptPath), "..");
  const defaults = {
    inputPath: resolve(iosRoot, "../../contracts/mobile/openapi-mobile.json"),
    outputDir: join(iosRoot, "Thi360/Core/Network/OpenAPI"),
  };
  const { inputPath, outputDir, checkOnly } = parseArgs(process.argv.slice(2), defaults);

  if (checkOnly) {
    const { ok, mismatches, result } = checkGeneratedFiles({ inputPath, outputDir });
    if (!ok) {
      for (const issue of mismatches) console.error(`generate-wire-enums: ${issue}`);
      process.exit(1);
    }
    console.log(
      `generate-wire-enums: up to date (${result.enums.length} response enums, sha256=${result.sourceContractSHA256.slice(0, 12)})`,
    );
  } else {
    const result = generateFiles({ inputPath, outputDir });
    console.log(
      `generate-wire-enums: generated ${result.enums.length} response enums in ${outputDir} (sha256=${result.sourceContractSHA256.slice(0, 12)})`,
    );
  }
}
