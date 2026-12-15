#!/usr/bin/env node
/*
 * Cổng kiểm tra tương thích hợp đồng mobile (SPEC-V R-1).
 *
 * Giới hạn đã biết (D-14, D-16):
 * 1. Thuộc tính mới tuỳ chọn (hoặc bắt buộc nhưng cho phép null ở phản hồi) được nhận mà không
 *    giải bài toán thoả mãn JSON Schema tổng quát; tính đúng của trường mới thuộc IT và FIX-CERT.
 * 2. So sánh trên dạng schema hiệu lực đã chuẩn hoá (gộp $ref, allOf và nullability 3.0/3.1).
 * 3. Công cụ không tự phát hiện đổi mã lỗi nghiệp vụ hay đổi ý nghĩa trường — PR phải kèm bảng
 *    thay đổi và test hành vi bằng request của app cũ (SPEC-V AC-3).
 */
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_REPO = path.resolve(SCRIPT_DIR, "../../..");
const HTTP_METHODS = ["get", "head", "post", "put", "patch", "delete", "options", "trace"];
const DOC_KEYS = new Set(["summary", "description"]);
const MAP_CONTAINER_KEYS = new Set([
  "properties",
  "patternProperties",
  "dependentSchemas",
  "mapping",
  "headers",
  "content",
]);
const HANDLED_PARAM_KEYS = new Set([
  "in",
  "name",
  "required",
  "description",
  "summary",
  "schema",
  "explode",
  "style",
]);
const HANDLED_OP_KEYS = new Set([
  "operationId",
  "summary",
  "description",
  "deprecated",
  "security",
  "parameters",
  "requestBody",
  "responses",
]);
const HANDLED_REQUEST_BODY_KEYS = new Set(["required", "description", "content"]);
const HANDLED_RESPONSE_KEYS = new Set(["description", "headers", "content"]);
const HANDLED_MEDIA_KEYS = new Set(["schema"]);
const VALID_PLATFORMS = new Set(["ANDROID", "IOS"]);
const SHA_RE = /^[0-9a-f]{7,40}$/i;

function usage(message) {
  if (message) console.error(`ERROR: ${message}\n`);
  console.error(`Usage:
  compat-mobile.mjs [--contract <file>] [--baselines <dir>] [--allow <file>] [--repo <dir>]

Exit codes:
  0  compatible with all baselines
  1  breaking change or stale allowlist entry detected
  2  usage, malformed baseline, invalid JSON, or invalid allowlist error`);
  process.exit(2);
}

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    if (token === "--help" || token === "-h") usage();
    if (!token.startsWith("--")) usage(`Unexpected argument: ${token}`);
    const key = token.slice(2);
    if (!["contract", "baselines", "allow", "repo"].includes(key)) {
      usage(`Unknown option: --${key}`);
    }
    const next = argv[i + 1];
    if (next === undefined || next.startsWith("--")) {
      usage(`Missing value for --${key}`);
    }
    args[key] = next;
    i += 1;
  }

  const repo = args.repo ? path.resolve(args.repo) : DEFAULT_REPO;
  const baselinesDir = args.baselines
    ? path.resolve(args.baselines)
    : path.join(repo, "contracts/mobile/baselines");
  const contractPath = args.contract
    ? path.resolve(args.contract)
    : path.join(repo, "contracts/mobile/openapi-mobile.json");
  const allowPath = args.allow
    ? path.resolve(args.allow)
    : path.join(baselinesDir, "allow.json");

  return { repo, baselinesDir, contractPath, allowPath, explicitAllow: Boolean(args.allow) };
}

function isPlainObject(value) {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function readJsonStrict(filePath, label) {
  let raw;
  try {
    raw = readFileSync(filePath, "utf8");
  } catch (err) {
    throw new Error(`Cannot read ${label} (${filePath}): ${err.message}`);
  }
  try {
    return JSON.parse(raw);
  } catch (err) {
    throw new Error(`Invalid JSON in ${label} (${filePath}): ${err.message}`);
  }
}

function validateOpenApiDoc(doc, label) {
  if (!isPlainObject(doc) || !isPlainObject(doc.paths)) {
    throw new Error(`Invalid OpenAPI document in ${label}: missing "paths" object`);
  }
}

function validateBaselineMeta(meta, dirName, filePath) {
  if (!isPlainObject(meta)) {
    throw new Error(`Invalid baseline.json (${filePath}): expected JSON object`);
  }
  if (typeof meta.id !== "string" || !meta.id.trim()) {
    throw new Error(`Invalid baseline.json (${filePath}): missing non-empty "id"`);
  }
  if (meta.id !== dirName) {
    throw new Error(`Invalid baseline.json (${filePath}): id "${meta.id}" does not match directory "${dirName}"`);
  }
  if (!VALID_PLATFORMS.has(meta.platform)) {
    throw new Error(`Invalid baseline.json (${filePath}): platform must be ANDROID or IOS`);
  }
  if (!Number.isSafeInteger(meta.build) || meta.build <= 0) {
    throw new Error(`Invalid baseline.json (${filePath}): build must be a positive integer`);
  }
  if (typeof meta.version !== "string" || !meta.version.trim()) {
    throw new Error(`Invalid baseline.json (${filePath}): missing non-empty "version"`);
  }
  if (typeof meta.sourceSha !== "string" || !SHA_RE.test(meta.sourceSha)) {
    throw new Error(`Invalid baseline.json (${filePath}): sourceSha must be a valid git SHA`);
  }
  if (typeof meta.toleratesUnknown !== "boolean") {
    throw new Error(`Invalid baseline.json (${filePath}): toleratesUnknown must be a boolean`);
  }
  return meta;
}

function loadBaselines(baselinesDir) {
  if (!existsSync(baselinesDir)) {
    throw new Error(`Baselines directory does not exist: ${baselinesDir}`);
  }
  const entries = readdirSync(baselinesDir, { withFileTypes: true });
  const dirs = entries.filter((e) => e.isDirectory()).map((e) => e.name).sort();
  if (dirs.length === 0) {
    throw new Error(`No baseline directories found in ${baselinesDir}`);
  }

  return dirs.map((dirName) => {
    const dir = path.join(baselinesDir, dirName);
    const metaPath = path.join(dir, "baseline.json");
    const contractPath = path.join(dir, "openapi-mobile.json");
    const meta = validateBaselineMeta(readJsonStrict(metaPath, `baseline ${dirName} metadata`), dirName, metaPath);
    const doc = readJsonStrict(contractPath, `baseline ${dirName} contract`);
    validateOpenApiDoc(doc, contractPath);
    return { ...meta, doc };
  });
}

function hasValidTest(entry) {
  if (typeof entry.test === "string") return entry.test.trim().length > 0;
  if (Array.isArray(entry.test)) {
    return entry.test.length > 0 && entry.test.every((t) => typeof t === "string" && t.trim().length > 0);
  }
  return false;
}

function loadAllowlist(allowPath, explicit) {
  if (!existsSync(allowPath)) {
    if (explicit) throw new Error(`Allowlist not found: ${allowPath}`);
    return [];
  }
  const parsed = readJsonStrict(allowPath, "allowlist");
  const entries = Array.isArray(parsed) ? parsed : parsed?.entries;
  if (!Array.isArray(entries)) {
    throw new Error(`Allowlist ${allowPath} must be an array or an object with an "entries" array`);
  }
  entries.forEach((entry, idx) => {
    if (!isPlainObject(entry)) {
      throw new Error(`Allowlist entry #${idx} must be an object`);
    }
    if (typeof entry.baseline !== "string" || !entry.baseline.trim()) {
      throw new Error(`Allowlist entry #${idx} must specify a non-empty "baseline"`);
    }
    if (typeof entry.operation !== "string" || !entry.operation.trim()) {
      throw new Error(`Allowlist entry #${idx} must specify a non-empty "operation"`);
    }
    const normalizedChange =
      typeof entry.change === "string" ? entry.change.replaceAll(":content:*/*:", ":content:__ANY__:") : "";
    if (typeof entry.change !== "string" || !entry.change || normalizedChange.includes("*")) {
      throw new Error(`Allowlist entry #${idx} must specify an exact "change" string without wildcards`);
    }
    if (
      !Object.prototype.hasOwnProperty.call(entry, "before") ||
      !Object.prototype.hasOwnProperty.call(entry, "after")
    ) {
      throw new Error(`Allowlist entry #${idx} (${entry.change}) must specify both "before" and "after"`);
    }
    if (typeof entry.reason !== "string" || !entry.reason.trim()) {
      throw new Error(`Allowlist entry #${idx} must specify a non-empty "reason"`);
    }
    if (!hasValidTest(entry)) {
      throw new Error(`Allowlist entry #${idx} must specify a non-empty "test"`);
    }
  });
  return entries;
}

function canonicalJson(value) {
  if (value === undefined) return "undefined";
  if (value === null || typeof value !== "object") return JSON.stringify(value);
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(",")}]`;
  const keys = Object.keys(value).sort();
  return `{${keys.map((k) => `${JSON.stringify(k)}:${canonicalJson(value[k])}`).join(",")}}`;
}

function deepEqual(a, b) {
  return canonicalJson(a) === canonicalJson(b);
}

function stripDocs(value, preserveMapKeys = false) {
  if (value === undefined) return null;
  if (value === null || typeof value !== "object") return value;
  if (Array.isArray(value)) return value.map((v) => stripDocs(v, false));
  const out = {};
  for (const key of Object.keys(value).sort()) {
    if (!preserveMapKeys && DOC_KEYS.has(key)) continue;
    out[key] = stripDocs(value[key], !preserveMapKeys && MAP_CONTAINER_KEYS.has(key));
  }
  return out;
}

function normalizeHeaderValue(header) {
  if (!isPlainObject(header)) return stripDocs(header);
  const clean = stripDocs(header);
  if (clean.style === undefined) clean.style = "simple";
  return clean;
}

function normalizeResponseValue(resp) {
  if (!isPlainObject(resp)) return stripDocs(resp);
  const clean = stripDocs(resp);
  if (isPlainObject(clean.headers)) {
    const normalizedHeaders = {};
    for (const key of Object.keys(clean.headers).sort()) {
      normalizedHeaders[key] = normalizeHeaderValue(clean.headers[key]);
    }
    clean.headers = normalizedHeaders;
  }
  return clean;
}

function uniqueCanonicalValues(values) {
  const byKey = new Map();
  for (const v of values) {
    const k = canonicalJson(v);
    if (!byKey.has(k)) byKey.set(k, v);
  }
  return [...byKey.entries()].sort((a, b) => a[0].localeCompare(b[0])).map(([, v]) => v);
}

function unwrapSingle(values) {
  if (values.length === 0) return null;
  return values.length === 1 ? values[0] : values;
}

function canonicalNodeSetKey(nodes) {
  return canonicalJson(uniqueCanonicalValues(nodes.map((n) => stripDocs(n))));
}

function isBareComponentRef(node) {
  if (!isPlainObject(node) || typeof node.$ref !== "string") return false;
  if (!node.$ref.startsWith("#/components/schemas/")) return false;
  return Object.keys(node).every((k) => k === "$ref" || DOC_KEYS.has(k));
}

function isPureNullSchema(node) {
  if (!isPlainObject(node)) return false;
  const nonDocKeys = Object.keys(node).filter((k) => !DOC_KEYS.has(k));
  if (nonDocKeys.length !== 1) return false;
  if (nonDocKeys[0] === "type") return node.type === "null";
  if (nonDocKeys[0] === "enum") return Array.isArray(node.enum) && node.enum.length === 1 && node.enum[0] === null;
  return false;
}

function collectDirectSchemaRefs(node, out = new Set()) {
  if (!node || typeof node !== "object") return out;
  if (typeof node.$ref === "string" && node.$ref.startsWith("#/components/schemas/")) {
    out.add(node.$ref.slice("#/components/schemas/".length));
  }
  if (isPlainObject(node.discriminator?.mapping)) {
    for (const ref of Object.values(node.discriminator.mapping)) {
      if (typeof ref === "string" && ref.startsWith("#/components/schemas/")) {
        out.add(ref.slice("#/components/schemas/".length));
      }
    }
  }
  for (const value of Object.values(node)) {
    collectDirectSchemaRefs(value, out);
  }
  return out;
}

function createIdenticalSchemaCache(fromDoc, toDoc) {
  const fromSchemas = fromDoc.components?.schemas ?? {};
  const toSchemas = toDoc.components?.schemas ?? {};
  const cache = new Map();

  function isIdentical(name, stack = new Set()) {
    if (cache.has(name)) return cache.get(name);
    if (stack.has(name)) return true;
    if (
      !Object.prototype.hasOwnProperty.call(fromSchemas, name) ||
      !Object.prototype.hasOwnProperty.call(toSchemas, name)
    ) {
      cache.set(name, false);
      return false;
    }
    const a = stripDocs(fromSchemas[name]);
    const b = stripDocs(toSchemas[name]);
    if (!deepEqual(a, b)) {
      cache.set(name, false);
      return false;
    }
    const nextStack = new Set(stack);
    nextStack.add(name);
    for (const ref of collectDirectSchemaRefs(fromSchemas[name])) {
      if (!isIdentical(ref, nextStack)) {
        if (stack.size === 0) cache.set(name, false);
        return false;
      }
    }
    if (stack.size === 0) cache.set(name, true);
    return true;
  }

  return isIdentical;
}

function listOperations(doc) {
  const ops = [];
  for (const [apiPath, pathItem] of Object.entries(doc.paths ?? {})) {
    if (!isPlainObject(pathItem)) continue;
    for (const method of HTTP_METHODS) {
      const operation = pathItem[method];
      if (!isPlainObject(operation)) continue;
      ops.push({
        path: apiPath,
        method: method.toUpperCase(),
        methodKey: method,
        operationId: operation.operationId || `${method.toUpperCase()} ${apiPath}`,
        operation:
          Array.isArray(pathItem.parameters) && pathItem.parameters.length > 0
            ? { ...operation, parameters: [...pathItem.parameters, ...(operation.parameters ?? [])] }
            : operation,
      });
    }
  }
  return ops.sort((a, b) => a.path.localeCompare(b.path) || a.method.localeCompare(b.method));
}

function makeDiff({ baseline, operation, direction, fieldPath, change, kind, detail, before = null, after = null }) {
  return {
    baseline,
    operation,
    direction,
    fieldPath,
    change,
    kind,
    detail,
    before,
    after,
    status: null,
    reason: null,
    allowEntry: null,
  };
}

function enrichDiscriminatorProperty(propSchema, mappedValues, legacyPropEnum) {
  const cloned = structuredClone(propSchema);
  if (isPlainObject(cloned) && cloned.enum === undefined && cloned.const === undefined) {
    const ordered = [];
    if (Array.isArray(legacyPropEnum)) {
      for (const v of legacyPropEnum) {
        if (mappedValues.includes(v) && !ordered.includes(v)) ordered.push(v);
      }
    }
    for (const v of [...mappedValues].sort()) {
      if (!ordered.includes(v)) ordered.push(v);
    }
    cloned.enum = ordered;
  }
  return cloned;
}

function collectEffectiveSchema(
  doc,
  rootNodes,
  {
    rootSchemaName = null,
    rootIsDereferenced = false,
    skipDiscriminatorOnSchemas = null,
    skipUnionOnSchemas = null,
    discriminatorEnrichment = null,
  } = {},
) {
  const schemas = doc?.components?.schemas ?? {};
  const properties = new Map();
  const required = new Set();
  const keywords = new Map();
  const unresolvedRefs = new Set();
  const nonObjects = [];
  const visitedRefs = new Set(rootIsDereferenced && rootSchemaName ? [rootSchemaName] : []);
  let nullable = false;

  const pushProp = (propName, entry) => {
    if (!properties.has(propName)) properties.set(propName, []);
    properties.get(propName).push(entry);
  };
  const pushKeyword = (key, rawVal, normVal, sourceSchemaName = null) => {
    if (!keywords.has(key)) keywords.set(key, []);
    keywords.get(key).push({ raw: rawVal, norm: normVal, sourceSchemaName });
  };

  function absorb(node, currentSchemaName, viaRef) {
    if (node === undefined) return;
    if (!isPlainObject(node)) {
      nonObjects.push(stripDocs(node));
      return;
    }

    if (node.nullable === true) {
      nullable = true;
    }

    if (typeof node.$ref === "string") {
      if (node.$ref.startsWith("#/components/schemas/")) {
        const refName = node.$ref.slice("#/components/schemas/".length);
        if (!visitedRefs.has(refName)) {
          visitedRefs.add(refName);
          if (Object.prototype.hasOwnProperty.call(schemas, refName)) {
            const nextViaRef = viaRef || rootSchemaName === null || refName !== rootSchemaName;
            absorb(schemas[refName], refName, nextViaRef);
          } else {
            unresolvedRefs.add(node.$ref);
          }
        }
      } else {
        unresolvedRefs.add(node.$ref);
      }
    }

    if (Array.isArray(node.allOf)) {
      for (const part of node.allOf) {
        absorb(part, currentSchemaName, viaRef);
      }
    } else if (node.allOf !== undefined) {
      pushKeyword("allOf", node.allOf, stripDocs(node.allOf), currentSchemaName);
    }

    // Unwrap OpenAPI 3.1 nullable unions: anyOf/oneOf containing {"type": "null"}.
    for (const unionKey of ["anyOf", "oneOf"]) {
      if (!Array.isArray(node[unionKey])) continue;
      if (
        (skipUnionOnSchemas && currentSchemaName && skipUnionOnSchemas.has(currentSchemaName)) ||
        (viaRef &&
          rootSchemaName &&
          currentSchemaName &&
          currentSchemaName !== rootSchemaName &&
          node[unionKey].some((item) => isPlainObject(item) && item.$ref === `#/components/schemas/${rootSchemaName}`))
      ) {
        continue;
      }
      const nonNullBranches = [];
      let sawNullBranch = false;
      for (const branch of node[unionKey]) {
        if (isPureNullSchema(branch)) {
          sawNullBranch = true;
        } else {
          nonNullBranches.push(branch);
        }
      }
      if (sawNullBranch) {
        nullable = true;
        if (nonNullBranches.length === 1) {
          absorb(nonNullBranches[0], currentSchemaName, viaRef);
          continue;
        }
        if (nonNullBranches.length > 1) {
          pushKeyword(unionKey, nonNullBranches, stripDocs(nonNullBranches), currentSchemaName);
        }
        continue;
      }
      pushKeyword(unionKey, node[unionKey], stripDocs(node[unionKey]), currentSchemaName);
    }

    if (isPlainObject(node.properties)) {
      for (const [propName, propSchema] of Object.entries(node.properties)) {
        const shouldEnrich =
          discriminatorEnrichment &&
          currentSchemaName === discriminatorEnrichment.baseSchemaName &&
          propName === discriminatorEnrichment.propName &&
          discriminatorEnrichment.mappedValues.length > 0;
        const effectiveRaw = shouldEnrich
          ? enrichDiscriminatorProperty(
              propSchema,
              discriminatorEnrichment.mappedValues,
              discriminatorEnrichment.legacyPropEnum,
            )
          : propSchema;
        pushProp(propName, { raw: effectiveRaw, schema: stripDocs(effectiveRaw), viaRef });
      }
    } else if (node.properties !== undefined) {
      pushKeyword("properties", node.properties, stripDocs(node.properties), currentSchemaName);
    }

    if (Array.isArray(node.required)) {
      for (const reqProp of node.required) required.add(reqProp);
    } else if (node.required !== undefined) {
      pushKeyword("required", node.required, stripDocs(node.required), currentSchemaName);
    }

    for (const [k, v] of Object.entries(node)) {
      if (
        DOC_KEYS.has(k) ||
        k === "$ref" ||
        k === "allOf" ||
        k === "anyOf" ||
        k === "oneOf" ||
        k === "properties" ||
        k === "required" ||
        k === "nullable"
      ) {
        continue;
      }
      if (
        k === "discriminator" &&
        skipDiscriminatorOnSchemas &&
        currentSchemaName &&
        skipDiscriminatorOnSchemas.has(currentSchemaName)
      ) {
        continue;
      }
      if (
        k === "discriminator" &&
        viaRef &&
        rootSchemaName &&
        currentSchemaName &&
        currentSchemaName !== rootSchemaName &&
        isPlainObject(v?.mapping) &&
        Object.values(v.mapping).includes(`#/components/schemas/${rootSchemaName}`)
      ) {
        continue;
      }
      if (k === "type") {
        if (Array.isArray(v)) {
          const nonNull = v.filter((t) => t !== "null").sort();
          if (nonNull.length < v.length) nullable = true;
          const normalizedType = nonNull.length === 0 ? "null" : nonNull.length === 1 ? nonNull[0] : nonNull;
          pushKeyword("type", normalizedType, normalizedType, currentSchemaName);
        } else {
          if (v === "null") nullable = true;
          pushKeyword("type", v, v, currentSchemaName);
        }
        continue;
      }
      pushKeyword(k, v, stripDocs(v, MAP_CONTAINER_KEYS.has(k)), currentSchemaName);
    }
  }

  for (const node of rootNodes) {
    absorb(node, rootSchemaName, false);
  }

  if (nullable && keywords.has("enum")) {
    const cleaned = keywords.get("enum").map((entry) => {
      if (!Array.isArray(entry.norm)) return entry;
      const filtered = entry.norm.filter((v) => v !== null);
      return { raw: filtered, norm: filtered };
    });
    keywords.set("enum", cleaned);
  }

  return { properties, required, keywords, unresolvedRefs, nonObjects, nullable };
}

function mergePropReqViews(parentView, ownView) {
  const properties = new Map();
  for (const [k, list] of parentView.properties.entries()) properties.set(k, [...list]);
  for (const [k, list] of ownView.properties.entries()) {
    if (!properties.has(k)) properties.set(k, []);
    properties.get(k).push(...list);
  }
  const required = new Set([...parentView.required, ...ownView.required]);
  return { properties, required };
}

function collectMergedSchemaMap(mapList) {
  const merged = new Map();
  for (const obj of mapList) {
    for (const [k, v] of Object.entries(obj)) {
      if (!merged.has(k)) merged.set(k, []);
      merged.get(k).push(v);
    }
  }
  return merged;
}

function branchLabel(branch, idx) {
  if (isPlainObject(branch) && typeof branch.$ref === "string" && branch.$ref.startsWith("#/components/schemas/")) {
    return branch.$ref.slice("#/components/schemas/".length);
  }
  return `branch[${idx}]`;
}

function matchUnionBranches(oldArr, newArr) {
  const oldUsed = new Set();
  const newUsed = new Set();
  const matched = [];

  const refNameOf = (node) =>
    isPlainObject(node) && typeof node.$ref === "string" && node.$ref.startsWith("#/components/schemas/")
      ? node.$ref.slice("#/components/schemas/".length)
      : null;

  for (let i = 0; i < oldArr.length; i += 1) {
    const ref = refNameOf(oldArr[i]);
    if (!ref) continue;
    const j = newArr.findIndex((n, idx) => !newUsed.has(idx) && refNameOf(n) === ref);
    if (j !== -1) {
      oldUsed.add(i);
      newUsed.add(j);
      matched.push({ label: ref, oldBranch: oldArr[i], newBranch: newArr[j] });
    }
  }

  for (let i = 0; i < oldArr.length; i += 1) {
    if (oldUsed.has(i)) continue;
    const oldKey = canonicalJson(stripDocs(oldArr[i]));
    const j = newArr.findIndex((n, idx) => !newUsed.has(idx) && canonicalJson(stripDocs(n)) === oldKey);
    if (j !== -1) {
      oldUsed.add(i);
      newUsed.add(j);
      matched.push({ label: branchLabel(oldArr[i], i), oldBranch: oldArr[i], newBranch: newArr[j] });
    }
  }

  const unmatchedOld = [];
  for (let i = 0; i < oldArr.length; i += 1) {
    if (!oldUsed.has(i)) unmatchedOld.push({ idx: i, label: branchLabel(oldArr[i], i), branch: oldArr[i] });
  }
  const unmatchedNew = [];
  for (let j = 0; j < newArr.length; j += 1) {
    if (!newUsed.has(j)) unmatchedNew.push({ idx: j, label: branchLabel(newArr[j], j), branch: newArr[j] });
  }

  if (unmatchedOld.length === 1 && unmatchedNew.length === 1 && !refNameOf(unmatchedOld[0].branch) && !refNameOf(unmatchedNew[0].branch)) {
    matched.push({
      label: unmatchedOld[0].label,
      oldBranch: unmatchedOld[0].branch,
      newBranch: unmatchedNew[0].branch,
    });
    return { matched, removed: [], added: [] };
  }

  return { matched, removed: unmatchedOld, added: unmatchedNew };
}

function checkLegacyDiscriminatorBranches(oldView, newDisc, ctx, diffs) {
  const { fromDoc, toDoc, baseSchemaName } = ctx;
  const propName = newDisc.propertyName;
  const mapping = isPlainObject(newDisc.mapping) ? newDisc.mapping : {};
  const oldPropEntries = oldView.properties.get(propName) ?? [];
  const legacyEnum =
    oldPropEntries.length > 0 && Array.isArray(oldPropEntries[0].schema?.enum)
      ? oldPropEntries[0].schema.enum
      : null;

  const branchesToCheck = new Map();
  if (legacyEnum && legacyEnum.length > 0) {
    for (const val of legacyEnum) {
      const ref = mapping[val];
      if (typeof ref !== "string" || !ref.startsWith("#/components/schemas/")) {
        diffs.push(
          makeDiff({
            baseline: ctx.baseline.id,
            operation: ctx.operation,
            direction: ctx.direction,
            fieldPath: `${ctx.fieldPath}.discriminator.mapping.${val}`,
            change: `${ctx.changePrefix}:legacy-branch:discriminator-value-missing:${val}`,
            kind: "breaking",
            detail: `Legacy discriminator value "${val}" is missing from discriminator.mapping`,
            before: val,
            after: null,
          }),
        );
        continue;
      }
      const targetName = ref.slice("#/components/schemas/".length);
      if (!branchesToCheck.has(targetName)) branchesToCheck.set(targetName, []);
      branchesToCheck.get(targetName).push(val);
    }
  }

  const allMappedByTarget = new Map();
  for (const [val, ref] of Object.entries(mapping)) {
    if (typeof ref === "string" && ref.startsWith("#/components/schemas/")) {
      const targetName = ref.slice("#/components/schemas/".length);
      if (!allMappedByTarget.has(targetName)) allMappedByTarget.set(targetName, []);
      allMappedByTarget.get(targetName).push(val);
    }
  }

  const toSchemas = toDoc.components?.schemas ?? {};
  for (const branchName of [...branchesToCheck.keys()].sort()) {
    const branchSchema = toSchemas[branchName];
    if (!branchSchema) {
      diffs.push(
        makeDiff({
          baseline: ctx.baseline.id,
          operation: ctx.operation,
          direction: ctx.direction,
          fieldPath: `${ctx.fieldPath}.discriminator.${branchName}`,
          change: `${ctx.changePrefix}:legacy-branch:${branchName}:schema-missing`,
          kind: "breaking",
          detail: `Discriminator target schema ${branchName} is missing`,
          before: baseSchemaName ?? branchName,
          after: null,
        }),
      );
      continue;
    }
    const mappedValues = allMappedByTarget.get(branchName) ?? [];
    const skipNewDisc = baseSchemaName ? new Set([baseSchemaName]) : null;
    const newBranchView = collectEffectiveSchema(toDoc, [branchSchema], {
      rootSchemaName: branchName,
      rootIsDereferenced: true,
      skipDiscriminatorOnSchemas: skipNewDisc,
      discriminatorEnrichment: baseSchemaName
        ? { baseSchemaName, propName, mappedValues, legacyPropEnum: legacyEnum }
        : null,
    });
    diffEffectiveSchemaViews(
      oldView,
      newBranchView,
      {
        ...ctx,
        fieldPath: `${ctx.fieldPath}.discriminator.${branchName}`,
        changePrefix: `${ctx.changePrefix}:legacy-branch:${branchName}`,
        ancestorStates: new Set(ctx.ancestorStates),
        parentContext: null,
        rootSchemaName: null,
        oldRootSchemaName: null,
        newRootSchemaName: branchName,
        skipOldDiscriminatorOnSchemas: null,
        skipNewDiscriminatorOnSchemas: skipNewDisc,
        skipOldUnionOnSchemas: null,
        skipNewUnionOnSchemas: null,
      },
      diffs,
    );
  }
}

function diffEffectiveSchemaViews(oldOwnView, newOwnView, ctx, diffs) {
  const { baseline, operation, direction, fieldPath, changePrefix, fromDoc, toDoc, parentContext } = ctx;
  const isReq = direction === "request";
  const prefix = changePrefix ? `${changePrefix}:` : "";
  const emit = (suffix, kind, detail, subPath = fieldPath, before = null, after = null) => {
    diffs.push(
      makeDiff({
        baseline: baseline.id,
        operation,
        direction,
        fieldPath: subPath,
        change: `${prefix}${suffix}`,
        kind,
        detail,
        before,
        after,
      }),
    );
  };

  if (oldOwnView.nullable !== newOwnView.nullable) {
    if (oldOwnView.nullable && !newOwnView.nullable) {
      emit(
        "nullable:removed",
        isReq ? "breaking" : "compatible",
        "Nullable changed (nullable -> non-null)",
        fieldPath,
        true,
        false,
      );
    } else {
      emit(
        "nullable:added",
        isReq ? "compatible" : "breaking",
        "Nullable changed (non-null -> nullable)",
        fieldPath,
        false,
        true,
      );
    }
  }

  const oldNonObjs = uniqueCanonicalValues(oldOwnView.nonObjects);
  const newNonObjs = uniqueCanonicalValues(newOwnView.nonObjects);
  if (!deepEqual(oldNonObjs, newNonObjs)) {
    emit(
      "schema-changed",
      "breaking",
      `Schema node changed (${JSON.stringify(unwrapSingle(oldNonObjs))} -> ${JSON.stringify(unwrapSingle(newNonObjs))})`,
      fieldPath,
      unwrapSingle(oldNonObjs),
      unwrapSingle(newNonObjs),
    );
  }

  const oldUnresolved = [...oldOwnView.unresolvedRefs].sort();
  const newUnresolved = [...newOwnView.unresolvedRefs].sort();
  if (!deepEqual(oldUnresolved, newUnresolved)) {
    emit(
      "unresolved-ref",
      "breaking",
      `Unresolved $ref changed (${JSON.stringify(oldUnresolved)} -> ${JSON.stringify(newUnresolved)})`,
      fieldPath,
      oldUnresolved,
      newUnresolved,
    );
  }

  const oldView = parentContext ? mergePropReqViews(parentContext.oldView, oldOwnView) : oldOwnView;
  const newView = parentContext ? mergePropReqViews(parentContext.newView, newOwnView) : newOwnView;

  const ownTouchedProps = parentContext
    ? new Set([
        ...oldOwnView.properties.keys(),
        ...newOwnView.properties.keys(),
        ...oldOwnView.required,
        ...newOwnView.required,
      ])
    : null;

  const newlyAddedRequiredProps = new Set();
  const allProps = [...new Set([...oldView.properties.keys(), ...newView.properties.keys()])].sort();

  for (const prop of allProps) {
    if (ownTouchedProps && !ownTouchedProps.has(prop)) continue;
    const oldEntries = oldView.properties.get(prop) ?? [];
    const newEntries = newView.properties.get(prop) ?? [];
    const oldUnique = uniqueCanonicalValues(oldEntries.map((e) => e.schema));
    const newUnique = uniqueCanonicalValues(newEntries.map((e) => e.schema));
    const propFieldPath = `${fieldPath}.properties.${prop}`;
    const propPrefix = changePrefix ? `${changePrefix}:property:${prop}` : `property:${prop}`;

    if (oldEntries.length === 0 && newEntries.length > 0) {
      if (newView.required.has(prop) || oldView.required.has(prop)) {
        newlyAddedRequiredProps.add(prop);
        const newPropNullable = collectEffectiveSchema(toDoc, newEntries.map((e) => e.raw)).nullable;
        const kind = isReq ? "breaking" : newPropNullable ? "compatible" : "breaking";
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction,
            fieldPath: propFieldPath,
            change: `${propPrefix}:added-required`,
            kind,
            detail:
              kind === "compatible"
                ? `Required nullable property "${prop}" added in response`
                : `Required property "${prop}" added`,
            before: null,
            after: unwrapSingle(newUnique),
          }),
        );
      } else {
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction,
            fieldPath: propFieldPath,
            change: `${propPrefix}:added-optional`,
            kind: "compatible",
            detail: `Optional property "${prop}" added`,
            before: null,
            after: unwrapSingle(newUnique),
          }),
        );
      }
    } else if (oldEntries.length > 0 && newEntries.length === 0) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction,
          fieldPath: propFieldPath,
          change: `${propPrefix}:removed`,
          kind: "breaking",
          detail: `Property "${prop}" removed`,
          before: unwrapSingle(oldUnique),
          after: null,
        }),
      );
    } else {
      diffEffectiveSchemas(
        oldEntries.map((e) => e.raw),
        newEntries.map((e) => e.raw),
        {
          ...ctx,
          fieldPath: propFieldPath,
          changePrefix: propPrefix,
          parentContext: null,
          rootSchemaName: null,
          oldRootSchemaName: null,
          newRootSchemaName: null,
          skipOldDiscriminatorOnSchemas: null,
          skipNewDiscriminatorOnSchemas: null,
          skipOldUnionOnSchemas: null,
          skipNewUnionOnSchemas: null,
        },
        diffs,
      );
    }
  }

  for (const reqProp of [...oldView.required].sort()) {
    if (ownTouchedProps && !ownTouchedProps.has(reqProp)) continue;
    if (!newView.required.has(reqProp)) {
      emit(
        `required:removed:${reqProp}`,
        isReq ? "compatible" : "breaking",
        `Property "${reqProp}" removed from required`,
        `${fieldPath}.required.${reqProp}`,
        true,
        false,
      );
    }
  }
  for (const reqProp of [...newView.required].sort()) {
    if (ownTouchedProps && !ownTouchedProps.has(reqProp)) continue;
    if (!oldView.required.has(reqProp) && !newlyAddedRequiredProps.has(reqProp)) {
      emit(
        `required:added:${reqProp}`,
        isReq ? "breaking" : "compatible",
        `Property "${reqProp}" added to required`,
        `${fieldPath}.required.${reqProp}`,
        false,
        true,
      );
    }
  }

  const variantParentContext =
    oldView.properties.size > 0 ||
    oldView.required.size > 0 ||
    newView.properties.size > 0 ||
    newView.required.size > 0
      ? { oldView, newView }
      : null;

  const allKeywords = [...new Set([...oldOwnView.keywords.keys(), ...newOwnView.keywords.keys()])].sort();
  for (const key of allKeywords) {
    const oldEntries = oldOwnView.keywords.get(key) ?? [];
    const newEntries = newOwnView.keywords.get(key) ?? [];
    const oldNorms = uniqueCanonicalValues(oldEntries.map((e) => e.norm));
    const newNorms = uniqueCanonicalValues(newEntries.map((e) => e.norm));

    if (key === "type" || key === "format") {
      if (!deepEqual(oldNorms, newNorms)) {
        emit(
          `${key}:changed`,
          "breaking",
          `${key} changed (${JSON.stringify(unwrapSingle(oldNorms))} -> ${JSON.stringify(unwrapSingle(newNorms))})`,
          `${fieldPath}.${key}`,
          unwrapSingle(oldNorms),
          unwrapSingle(newNorms),
        );
      }
      continue;
    }

    if (key === "discriminator") {
      if (oldNorms.length === 0 && newNorms.length > 0) {
        const newDisc = unwrapSingle(newNorms);
        emit("discriminator:added", "breaking", "discriminator added", `${fieldPath}.discriminator`, null, newDisc);
        if (isPlainObject(newDisc) && typeof newDisc.propertyName === "string") {
          const baseSchemaName =
            newEntries.map((e) => e.sourceSchemaName).find(Boolean) ?? ctx.newRootSchemaName ?? ctx.rootSchemaName ?? null;
          checkLegacyDiscriminatorBranches(oldOwnView, newDisc, { ...ctx, baseSchemaName }, diffs);
        }
        continue;
      }
      if (oldNorms.length > 0 && newNorms.length === 0) {
        emit("discriminator:removed", "breaking", "discriminator removed", `${fieldPath}.discriminator`, unwrapSingle(oldNorms), null);
        continue;
      }
      const oldDisc = unwrapSingle(oldNorms);
      const newDisc = unwrapSingle(newNorms);
      if (!isPlainObject(oldDisc) || !isPlainObject(newDisc) || oldDisc.propertyName !== newDisc.propertyName) {
        emit(
          "discriminator:changed",
          "breaking",
          "discriminator propertyName changed",
          `${fieldPath}.discriminator`,
          oldDisc,
          newDisc,
        );
        continue;
      }

      const oldMapping = isPlainObject(oldDisc.mapping) ? oldDisc.mapping : {};
      const newMapping = isPlainObject(newDisc.mapping) ? newDisc.mapping : {};
      const allKeys = [...new Set([...Object.keys(oldMapping), ...Object.keys(newMapping)])].sort();
      const nextSkipOldDisc = new Set(ctx.skipOldDiscriminatorOnSchemas ?? []);
      for (const entry of oldEntries) {
        if (entry.sourceSchemaName) nextSkipOldDisc.add(entry.sourceSchemaName);
      }
      const nextSkipNewDisc = new Set(ctx.skipNewDiscriminatorOnSchemas ?? []);
      for (const entry of newEntries) {
        if (entry.sourceSchemaName) nextSkipNewDisc.add(entry.sourceSchemaName);
      }
      for (const variantKey of allKeys) {
        const oldRef = oldMapping[variantKey];
        const newRef = newMapping[variantKey];
        if (oldRef !== undefined && newRef === undefined) {
          emit(
            `variant:removed:${variantKey}`,
            isReq ? "breaking" : "compatible",
            `Discriminator variant "${variantKey}" removed`,
            `${fieldPath}.discriminator.mapping.${variantKey}`,
            oldRef,
            null,
          );
        } else if (oldRef === undefined && newRef !== undefined) {
          const kind = isReq ? "compatible" : baseline.toleratesUnknown ? "compatible" : "breaking";
          emit(
            `variant:added:${variantKey}`,
            kind,
            `Discriminator variant "${variantKey}" added`,
            `${fieldPath}.discriminator.mapping.${variantKey}`,
            null,
            newRef,
          );
        } else if (typeof oldRef === "string" && typeof newRef === "string") {
          if (
            ctx.oldRootSchemaName &&
            ctx.oldRootSchemaName === ctx.newRootSchemaName &&
            oldRef === `#/components/schemas/${ctx.oldRootSchemaName}` &&
            newRef === `#/components/schemas/${ctx.newRootSchemaName}`
          ) {
            continue;
          }
          diffEffectiveSchemas(
            [{ $ref: oldRef }],
            [{ $ref: newRef }],
            {
              ...ctx,
              fieldPath: `${fieldPath}.discriminator[${variantKey}]`,
              changePrefix: changePrefix ? `${changePrefix}:variant:${variantKey}` : `variant:${variantKey}`,
              parentContext: null,
              rootSchemaName: null,
              oldRootSchemaName: null,
              newRootSchemaName: null,
              skipOldDiscriminatorOnSchemas: nextSkipOldDisc,
              skipNewDiscriminatorOnSchemas: nextSkipNewDisc,
            },
            diffs,
          );
        }
      }
      continue;
    }

    if (key === "enum") {
      if (deepEqual(oldNorms, newNorms)) continue;
      if (oldNorms.length === 1 && Array.isArray(oldNorms[0]) && newNorms.length === 0) {
        emit("enum-removed", "breaking", `enum [${oldNorms[0].join(", ")}] removed`, `${fieldPath}.enum`, oldNorms[0], null);
      } else if (oldNorms.length === 0 && newNorms.length === 1 && Array.isArray(newNorms[0])) {
        emit("enum-added", "breaking", `enum [${newNorms[0].join(", ")}] added`, `${fieldPath}.enum`, null, newNorms[0]);
      } else if (oldNorms.length === 1 && Array.isArray(oldNorms[0]) && newNorms.length === 1 && Array.isArray(newNorms[0])) {
        const oldSet = new Set(oldNorms[0].map((v) => canonicalJson(v)));
        const newSet = new Set(newNorms[0].map((v) => canonicalJson(v)));
        for (const v of oldNorms[0]) {
          if (!newSet.has(canonicalJson(v))) {
            emit(
              `enum:removed:${v}`,
              isReq ? "breaking" : "compatible",
              `enum value ${JSON.stringify(v)} removed`,
              `${fieldPath}.enum`,
              v,
              null,
            );
          }
        }
        for (const v of newNorms[0]) {
          if (!oldSet.has(canonicalJson(v))) {
            const kind = isReq ? "compatible" : baseline.toleratesUnknown ? "compatible" : "breaking";
            emit(
              `enum:added:${v}`,
              kind,
              `enum value ${JSON.stringify(v)} added`,
              `${fieldPath}.enum`,
              null,
              v,
            );
          }
        }
      } else {
        emit("enum-changed", "breaking", "enum changed", `${fieldPath}.enum`, unwrapSingle(oldNorms), unwrapSingle(newNorms));
      }
      continue;
    }

    if (key === "oneOf" || key === "anyOf") {
      if (oldEntries.length === 0 && newEntries.length > 0) {
        emit(`composition:${key}:added`, "breaking", `${key} added`, `${fieldPath}.${key}`, null, unwrapSingle(newNorms));
        continue;
      }
      if (oldEntries.length > 0 && newEntries.length === 0) {
        emit(`composition:${key}:removed`, "breaking", `${key} removed`, `${fieldPath}.${key}`, unwrapSingle(oldNorms), null);
        continue;
      }
      if (
        oldEntries.length === 1 &&
        newEntries.length === 1 &&
        Array.isArray(oldEntries[0].raw) &&
        Array.isArray(newEntries[0].raw)
      ) {
        const { matched, removed, added } = matchUnionBranches(oldEntries[0].raw, newEntries[0].raw);
        for (const r of removed) {
          emit(
            `variant:removed:${r.label}`,
            isReq ? "breaking" : "compatible",
            `${key} variant "${r.label}" removed`,
            `${fieldPath}.${key}`,
            stripDocs(r.branch),
            null,
          );
        }
        for (const a of added) {
          const kind = isReq ? "compatible" : baseline.toleratesUnknown ? "compatible" : "breaking";
          emit(
            `variant:added:${a.label}`,
            kind,
            `${key} variant "${a.label}" added`,
            `${fieldPath}.${key}`,
            null,
            stripDocs(a.branch),
          );
        }
        const nextSkipOldUnion = new Set(ctx.skipOldUnionOnSchemas ?? []);
        for (const entry of oldEntries) {
          if (entry.sourceSchemaName) nextSkipOldUnion.add(entry.sourceSchemaName);
        }
        const nextSkipNewUnion = new Set(ctx.skipNewUnionOnSchemas ?? []);
        for (const entry of newEntries) {
          if (entry.sourceSchemaName) nextSkipNewUnion.add(entry.sourceSchemaName);
        }
        for (const m of matched) {
          if (
            ctx.oldRootSchemaName &&
            ctx.oldRootSchemaName === ctx.newRootSchemaName &&
            isBareComponentRef(m.oldBranch) &&
            isBareComponentRef(m.newBranch) &&
            m.oldBranch.$ref === `#/components/schemas/${ctx.oldRootSchemaName}` &&
            m.newBranch.$ref === `#/components/schemas/${ctx.newRootSchemaName}`
          ) {
            continue;
          }
          const branchPrefix = changePrefix ? `${changePrefix}:${key}:${m.label}` : `${key}:${m.label}`;
          diffEffectiveSchemas(
            [m.oldBranch],
            [m.newBranch],
            {
              ...ctx,
              fieldPath: `${fieldPath}.${key}[${m.label}]`,
              changePrefix: branchPrefix,
              parentContext: variantParentContext,
              rootSchemaName: null,
              oldRootSchemaName: null,
              newRootSchemaName: null,
              skipOldUnionOnSchemas: nextSkipOldUnion,
              skipNewUnionOnSchemas: nextSkipNewUnion,
            },
            diffs,
          );
        }
        continue;
      }
      if (!deepEqual(oldNorms, newNorms)) {
        emit(`composition:${key}:changed`, "breaking", `${key} changed`, `${fieldPath}.${key}`, unwrapSingle(oldNorms), unwrapSingle(newNorms));
      }
      continue;
    }

    if (key === "items" || key === "additionalProperties") {
      const oldAllObjects = oldEntries.length > 0 && oldEntries.every((e) => isPlainObject(e.raw));
      const newAllObjects = newEntries.length > 0 && newEntries.every((e) => isPlainObject(e.raw));
      if (oldAllObjects && newAllObjects) {
        const subPrefix = changePrefix ? `${changePrefix}:${key}` : key;
        diffEffectiveSchemas(
          oldEntries.map((e) => e.raw),
          newEntries.map((e) => e.raw),
          {
            ...ctx,
            fieldPath: `${fieldPath}.${key}`,
            changePrefix: subPrefix,
            parentContext: null,
            rootSchemaName: null,
            oldRootSchemaName: null,
            newRootSchemaName: null,
            skipOldDiscriminatorOnSchemas: null,
            skipNewDiscriminatorOnSchemas: null,
            skipOldUnionOnSchemas: null,
            skipNewUnionOnSchemas: null,
          },
          diffs,
        );
        continue;
      }
      if (!deepEqual(oldNorms, newNorms)) {
        emit(
          `${key}:changed`,
          "breaking",
          `${key} changed (${JSON.stringify(unwrapSingle(oldNorms))} -> ${JSON.stringify(unwrapSingle(newNorms))})`,
          `${fieldPath}.${key}`,
          unwrapSingle(oldNorms),
          unwrapSingle(newNorms),
        );
      }
      continue;
    }

    if (key === "prefixItems") {
      if (
        oldEntries.length === 1 &&
        newEntries.length === 1 &&
        Array.isArray(oldEntries[0].raw) &&
        Array.isArray(newEntries[0].raw) &&
        oldEntries[0].raw.length === newEntries[0].raw.length
      ) {
        for (let i = 0; i < oldEntries[0].raw.length; i += 1) {
          const itemPrefix = changePrefix ? `${changePrefix}:prefixItems[${i}]` : `prefixItems[${i}]`;
          diffEffectiveSchemas(
            [oldEntries[0].raw[i]],
            [newEntries[0].raw[i]],
            {
              ...ctx,
              fieldPath: `${fieldPath}.prefixItems[${i}]`,
              changePrefix: itemPrefix,
              parentContext: null,
              rootSchemaName: null,
              oldRootSchemaName: null,
              newRootSchemaName: null,
              skipOldDiscriminatorOnSchemas: null,
              skipNewDiscriminatorOnSchemas: null,
              skipOldUnionOnSchemas: null,
              skipNewUnionOnSchemas: null,
            },
            diffs,
          );
        }
        continue;
      }
      if (!deepEqual(oldNorms, newNorms)) {
        emit("prefixItems:changed", "breaking", "prefixItems changed", `${fieldPath}.prefixItems`, unwrapSingle(oldNorms), unwrapSingle(newNorms));
      }
      continue;
    }

    if (key === "patternProperties" || key === "dependentSchemas") {
      const oldAllMaps = oldEntries.length > 0 && oldEntries.every((e) => isPlainObject(e.raw));
      const newAllMaps = newEntries.length > 0 && newEntries.every((e) => isPlainObject(e.raw));
      if (oldAllMaps && newAllMaps) {
        const oldMap = collectMergedSchemaMap(oldEntries.map((e) => e.raw));
        const newMap = collectMergedSchemaMap(newEntries.map((e) => e.raw));
        const oldKeys = [...oldMap.keys()].sort();
        const newKeys = [...newMap.keys()].sort();
        if (!deepEqual(oldKeys, newKeys)) {
          emit(
            `${key}:changed`,
            "breaking",
            `${key} keys changed (${JSON.stringify(oldKeys)} -> ${JSON.stringify(newKeys)})`,
            `${fieldPath}.${key}`,
            unwrapSingle(oldNorms),
            unwrapSingle(newNorms),
          );
        } else {
          for (const mapKey of oldKeys) {
            const subPrefix = changePrefix ? `${changePrefix}:${key}:${mapKey}` : `${key}:${mapKey}`;
            diffEffectiveSchemas(
              oldMap.get(mapKey),
              newMap.get(mapKey),
              {
                ...ctx,
                fieldPath: `${fieldPath}.${key}.${mapKey}`,
                changePrefix: subPrefix,
                parentContext: null,
                rootSchemaName: null,
                oldRootSchemaName: null,
                newRootSchemaName: null,
                skipOldDiscriminatorOnSchemas: null,
                skipNewDiscriminatorOnSchemas: null,
                skipOldUnionOnSchemas: null,
                skipNewUnionOnSchemas: null,
              },
              diffs,
            );
          }
        }
        continue;
      }
      if (!deepEqual(oldNorms, newNorms)) {
        emit(`${key}:changed`, "breaking", `${key} changed`, `${fieldPath}.${key}`, unwrapSingle(oldNorms), unwrapSingle(newNorms));
      }
      continue;
    }

    if (!deepEqual(oldNorms, newNorms)) {
      emit(
        `${key}:changed`,
        "breaking",
        `${key} changed (${JSON.stringify(unwrapSingle(oldNorms))} -> ${JSON.stringify(unwrapSingle(newNorms))})`,
        `${fieldPath}.${key}`,
        unwrapSingle(oldNorms),
        unwrapSingle(newNorms),
      );
    }
  }
}

function diffEffectiveSchemas(oldNodes, newNodes, ctx, diffs) {
  const { baseline, operation, direction, fieldPath, changePrefix, fromDoc, toDoc, isSchemaIdentical, ancestorStates, parentContext } = ctx;
  const prefix = changePrefix ? `${changePrefix}:` : "";

  if (oldNodes.length === 0 && newNodes.length > 0) {
    const afterVal = uniqueCanonicalValues(newNodes.map((n) => stripDocs(n)));
    diffs.push(
      makeDiff({
        baseline: baseline.id,
        operation,
        direction,
        fieldPath,
        change: `${prefix}schema:added`,
        kind: "breaking",
        detail: "Schema node added",
        before: null,
        after: unwrapSingle(afterVal),
      }),
    );
    return;
  }
  if (oldNodes.length > 0 && newNodes.length === 0) {
    const beforeVal = uniqueCanonicalValues(oldNodes.map((n) => stripDocs(n)));
    diffs.push(
      makeDiff({
        baseline: baseline.id,
        operation,
        direction,
        fieldPath,
        change: `${prefix}schema:removed`,
        kind: "breaking",
        detail: "Schema node removed",
        before: unwrapSingle(beforeVal),
        after: null,
      }),
    );
    return;
  }

  let oldRootName = ctx.oldRootSchemaName ?? ctx.rootSchemaName ?? null;
  let newRootName = ctx.newRootSchemaName ?? ctx.rootSchemaName ?? null;
  if (oldNodes.length === 1 && isBareComponentRef(oldNodes[0])) {
    oldRootName = oldNodes[0].$ref.slice("#/components/schemas/".length);
  }
  if (newNodes.length === 1 && isBareComponentRef(newNodes[0])) {
    newRootName = newNodes[0].$ref.slice("#/components/schemas/".length);
  }

  const skipOldDiscKey = ctx.skipOldDiscriminatorOnSchemas ? [...ctx.skipOldDiscriminatorOnSchemas].sort().join(",") : "";
  const skipNewDiscKey = ctx.skipNewDiscriminatorOnSchemas ? [...ctx.skipNewDiscriminatorOnSchemas].sort().join(",") : "";
  const skipOldUnionKey = ctx.skipOldUnionOnSchemas ? [...ctx.skipOldUnionOnSchemas].sort().join(",") : "";
  const skipNewUnionKey = ctx.skipNewUnionOnSchemas ? [...ctx.skipNewUnionOnSchemas].sort().join(",") : "";

  if (
    !parentContext &&
    oldRootName &&
    oldRootName === newRootName &&
    skipOldDiscKey === skipNewDiscKey &&
    skipOldUnionKey === skipNewUnionKey &&
    isSchemaIdentical(oldRootName)
  ) {
    return;
  }

  const stateKey = `${oldRootName ?? ""}|${newRootName ?? ""}|${direction}|${parentContext ? "P" : ""}|${skipOldDiscKey}|${skipNewDiscKey}|${skipOldUnionKey}|${skipNewUnionKey}|${canonicalNodeSetKey(oldNodes)}|${canonicalNodeSetKey(newNodes)}`;
  if (ancestorStates.has(stateKey)) return;

  const nextAncestors = new Set(ancestorStates);
  nextAncestors.add(stateKey);

  const oldOwnView = collectEffectiveSchema(fromDoc, oldNodes, {
    rootSchemaName: oldRootName,
    skipDiscriminatorOnSchemas: ctx.skipOldDiscriminatorOnSchemas ?? null,
    skipUnionOnSchemas: ctx.skipOldUnionOnSchemas ?? null,
  });
  const newOwnView = collectEffectiveSchema(toDoc, newNodes, {
    rootSchemaName: newRootName,
    skipDiscriminatorOnSchemas: ctx.skipNewDiscriminatorOnSchemas ?? null,
    skipUnionOnSchemas: ctx.skipNewUnionOnSchemas ?? null,
  });

  diffEffectiveSchemaViews(
    oldOwnView,
    newOwnView,
    {
      ...ctx,
      rootSchemaName: oldRootName === newRootName ? oldRootName : null,
      oldRootSchemaName: oldRootName,
      newRootSchemaName: newRootName,
      ancestorStates: nextAncestors,
    },
    diffs,
  );
}

function diffParameterList(oldParams = [], newParams = [], ctx, diffs) {
  const { baseline, operation, fieldPath } = ctx;
  const keyOf = (p) => `${p.in}:${p.name}`;
  const oldMap = new Map(oldParams.map((p) => [keyOf(p), p]));
  const newMap = new Map(newParams.map((p) => [keyOf(p), p]));
  const allKeys = [...new Set([...oldMap.keys(), ...newMap.keys()])].sort();

  for (const key of allKeys) {
    const oldP = oldMap.get(key);
    const newP = newMap.get(key);
    const pPath = `${fieldPath}.parameters[${key}]`;

    if (!oldP && newP) {
      const isReq = Boolean(newP.required);
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "request",
          fieldPath: pPath,
          change: `param:${key}:${isReq ? "added-required" : "added-optional"}`,
          kind: isReq ? "breaking" : "compatible",
          detail: `${isReq ? "Required" : "Optional"} parameter ${key} added`,
          before: null,
          after: stripDocs(newP),
        }),
      );
      continue;
    }
    if (oldP && !newP) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "request",
          fieldPath: pPath,
          change: `param:${key}:removed`,
          kind: "breaking",
          detail: `Parameter ${key} removed`,
          before: stripDocs(oldP),
          after: null,
        }),
      );
      continue;
    }

    if (Boolean(oldP.required) !== Boolean(newP.required)) {
      const becameRequired = !oldP.required && Boolean(newP.required);
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "request",
          fieldPath: `${pPath}.required`,
          change: `param:${key}:${becameRequired ? "required-added" : "required-removed"}`,
          kind: becameRequired ? "breaking" : "compatible",
          detail: `Parameter ${key} required changed (${Boolean(oldP.required)} -> ${Boolean(newP.required)})`,
          before: Boolean(oldP.required),
          after: Boolean(newP.required),
        }),
      );
    }

    if (oldP.schema !== undefined || newP.schema !== undefined) {
      diffEffectiveSchemas(
        oldP.schema === undefined ? [] : [oldP.schema],
        newP.schema === undefined ? [] : [newP.schema],
        {
          ...ctx,
          direction: "request",
          fieldPath: `${pPath}.schema`,
          changePrefix: `param:${key}`,
          ancestorStates: new Set(),
          parentContext: null,
          rootSchemaName: null,
        },
        diffs,
      );
    }

    if (Boolean(oldP.explode) !== Boolean(newP.explode) || oldP.style !== newP.style) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "request",
          fieldPath: pPath,
          change: `param:${key}:serialization-changed`,
          kind: "breaking",
          detail: `Parameter ${key} style/explode changed`,
          before: { style: oldP.style ?? null, explode: Boolean(oldP.explode) },
          after: { style: newP.style ?? null, explode: Boolean(newP.explode) },
        }),
      );
    }

    const extraKeys = [...new Set([...Object.keys(oldP), ...Object.keys(newP)])]
      .filter((k) => !HANDLED_PARAM_KEYS.has(k))
      .sort();
    for (const k of extraKeys) {
      if (!deepEqual(oldP[k], newP[k])) {
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction: "request",
            fieldPath: `${pPath}.${k}`,
            change: `param:${key}:${k}-changed`,
            kind: "breaking",
            detail: `Parameter ${key} field ${k} changed`,
            before: stripDocs(oldP[k]),
            after: stripDocs(newP[k]),
          }),
        );
      }
    }
  }
}

function diffContentMap(oldContent = {}, newContent = {}, ctx, diffs) {
  const { baseline, operation, direction, fieldPath, changePrefix } = ctx;
  const isReq = direction === "request";
  const mediaTypes = [...new Set([...Object.keys(oldContent), ...Object.keys(newContent)])].sort();

  for (const mt of mediaTypes) {
    const inOld = Object.prototype.hasOwnProperty.call(oldContent, mt);
    const inNew = Object.prototype.hasOwnProperty.call(newContent, mt);
    const mtPath = `${fieldPath}.content.${mt}`;
    if (!inOld && inNew) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction,
          fieldPath: mtPath,
          change: `${changePrefix}:content:${mt}:added`,
          kind: isReq ? "compatible" : "breaking",
          detail: `Media type ${mt} added`,
          before: null,
          after: stripDocs(newContent[mt]),
        }),
      );
    } else if (inOld && !inNew) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction,
          fieldPath: mtPath,
          change: `${changePrefix}:content:${mt}:removed`,
          kind: "breaking",
          detail: `Media type ${mt} removed`,
          before: stripDocs(oldContent[mt]),
          after: null,
        }),
      );
    } else {
      const oldSchema = oldContent[mt]?.schema;
      const newSchema = newContent[mt]?.schema;
      if (oldSchema !== undefined || newSchema !== undefined) {
        diffEffectiveSchemas(
          oldSchema === undefined ? [] : [oldSchema],
          newSchema === undefined ? [] : [newSchema],
          {
            ...ctx,
            fieldPath: `${mtPath}.schema`,
            changePrefix: `${changePrefix}:content:${mt}`,
            ancestorStates: new Set(),
            parentContext: null,
            rootSchemaName: null,
          },
          diffs,
        );
      }
      const extraKeys = [...new Set([...Object.keys(oldContent[mt] ?? {}), ...Object.keys(newContent[mt] ?? {})])]
        .filter((k) => !HANDLED_MEDIA_KEYS.has(k))
        .sort();
      for (const k of extraKeys) {
        if (!deepEqual(oldContent[mt]?.[k], newContent[mt]?.[k])) {
          diffs.push(
            makeDiff({
              baseline: baseline.id,
              operation,
              direction,
              fieldPath: `${mtPath}.${k}`,
              change: `${changePrefix}:content:${mt}:${k}-changed`,
              kind: "breaking",
              detail: `Media type ${mt} field ${k} changed`,
              before: stripDocs(oldContent[mt]?.[k]),
              after: stripDocs(newContent[mt]?.[k]),
            }),
          );
        }
      }
    }
  }
}

function diffOperation(oldOp, newOp, ctx, diffs) {
  const { baseline, apiPath, method } = ctx;
  const operation = oldOp.operationId || `${method} ${apiPath}`;
  const fieldPath = `paths.${apiPath}.${method.toLowerCase()}`;
  const opCtx = { ...ctx, operation, fieldPath };

  if (oldOp.operationId !== newOp.operationId) {
    diffs.push(
      makeDiff({
        baseline: baseline.id,
        operation,
        direction: "operation",
        fieldPath: `${fieldPath}.operationId`,
        change: "operationId:changed",
        kind: "breaking",
        detail: `operationId changed (${oldOp.operationId} -> ${newOp.operationId})`,
        before: oldOp.operationId ?? null,
        after: newOp.operationId ?? null,
      }),
    );
  }

  if (!deepEqual(oldOp.security, newOp.security)) {
    diffs.push(
      makeDiff({
        baseline: baseline.id,
        operation,
        direction: "operation",
        fieldPath: `${fieldPath}.security`,
        change: "security:changed",
        kind: "breaking",
        detail: "Operation security changed",
        before: stripDocs(oldOp.security),
        after: stripDocs(newOp.security),
      }),
    );
  }

  diffParameterList(oldOp.parameters, newOp.parameters, opCtx, diffs);

  const oldBody = oldOp.requestBody;
  const newBody = newOp.requestBody;
  if (!oldBody && newBody) {
    diffs.push(
      makeDiff({
        baseline: baseline.id,
        operation,
        direction: "request",
        fieldPath: `${fieldPath}.requestBody`,
        change: "requestBody:added",
        kind: newBody.required ? "breaking" : "compatible",
        detail: `${newBody.required ? "Required" : "Optional"} requestBody added`,
        before: null,
        after: stripDocs(newBody),
      }),
    );
  } else if (oldBody && !newBody) {
    diffs.push(
      makeDiff({
        baseline: baseline.id,
        operation,
        direction: "request",
        fieldPath: `${fieldPath}.requestBody`,
        change: "requestBody:removed",
        kind: "breaking",
        detail: "requestBody removed",
        before: stripDocs(oldBody),
        after: null,
      }),
    );
  } else if (oldBody && newBody) {
    if (Boolean(oldBody.required) !== Boolean(newBody.required)) {
      const becameRequired = !oldBody.required && Boolean(newBody.required);
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "request",
          fieldPath: `${fieldPath}.requestBody.required`,
          change: `requestBody:${becameRequired ? "required-added" : "required-removed"}`,
          kind: becameRequired ? "breaking" : "compatible",
          detail: `requestBody.required changed (${Boolean(oldBody.required)} -> ${Boolean(newBody.required)})`,
          before: Boolean(oldBody.required),
          after: Boolean(newBody.required),
        }),
      );
    }
    diffContentMap(
      oldBody.content,
      newBody.content,
      { ...opCtx, direction: "request", fieldPath: `${fieldPath}.requestBody`, changePrefix: "requestBody" },
      diffs,
    );
    const extraBodyKeys = [...new Set([...Object.keys(oldBody), ...Object.keys(newBody)])]
      .filter((k) => !HANDLED_REQUEST_BODY_KEYS.has(k))
      .sort();
    for (const k of extraBodyKeys) {
      if (!deepEqual(oldBody[k], newBody[k])) {
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction: "request",
            fieldPath: `${fieldPath}.requestBody.${k}`,
            change: `requestBody:${k}-changed`,
            kind: "breaking",
            detail: `requestBody field ${k} changed`,
            before: stripDocs(oldBody[k]),
            after: stripDocs(newBody[k]),
          }),
        );
      }
    }
  }

  const oldResponses = oldOp.responses ?? {};
  const newResponses = newOp.responses ?? {};
  const codes = [...new Set([...Object.keys(oldResponses), ...Object.keys(newResponses)])].sort();

  for (const code of codes) {
    const oldResp = oldResponses[code];
    const newResp = newResponses[code];
    const rPath = `${fieldPath}.responses.${code}`;

    if (!oldResp && newResp) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "response",
          fieldPath: rPath,
          change: `response:${code}:added`,
          kind: "breaking",
          detail: `Response status ${code} added`,
          before: null,
          after: normalizeResponseValue(newResp),
        }),
      );
      continue;
    }
    if (oldResp && !newResp) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "response",
          fieldPath: rPath,
          change: `response:${code}:removed`,
          kind: "breaking",
          detail: `Response status ${code} removed`,
          before: normalizeResponseValue(oldResp),
          after: null,
        }),
      );
      continue;
    }

    const oldHeaders = oldResp.headers ?? {};
    const newHeaders = newResp.headers ?? {};
    const headerNames = [...new Set([...Object.keys(oldHeaders), ...Object.keys(newHeaders)])].sort();
    for (const headerName of headerNames) {
      const inOld = Object.prototype.hasOwnProperty.call(oldHeaders, headerName);
      const inNew = Object.prototype.hasOwnProperty.call(newHeaders, headerName);
      const hPath = `${rPath}.headers.${headerName}`;
      if (!inOld && inNew) {
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction: "response",
            fieldPath: hPath,
            change: `response:${code}:header:${headerName}:added`,
            kind: "breaking",
            detail: `Response ${code} header "${headerName}" added`,
            before: null,
            after: normalizeHeaderValue(newHeaders[headerName]),
          }),
        );
      } else if (inOld && !inNew) {
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction: "response",
            fieldPath: hPath,
            change: `response:${code}:header:${headerName}:removed`,
            kind: "breaking",
            detail: `Response ${code} header "${headerName}" removed`,
            before: normalizeHeaderValue(oldHeaders[headerName]),
            after: null,
          }),
        );
      } else if (!deepEqual(normalizeHeaderValue(oldHeaders[headerName]), normalizeHeaderValue(newHeaders[headerName]))) {
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction: "response",
            fieldPath: hPath,
            change: `response:${code}:header:${headerName}:changed`,
            kind: "breaking",
            detail: `Response ${code} header "${headerName}" changed`,
            before: normalizeHeaderValue(oldHeaders[headerName]),
            after: normalizeHeaderValue(newHeaders[headerName]),
          }),
        );
      }
    }

    diffContentMap(
      oldResp.content,
      newResp.content,
      { ...opCtx, direction: "response", fieldPath: rPath, changePrefix: `response:${code}` },
      diffs,
    );

    const extraRespKeys = [...new Set([...Object.keys(oldResp), ...Object.keys(newResp)])]
      .filter((k) => !HANDLED_RESPONSE_KEYS.has(k))
      .sort();
    for (const k of extraRespKeys) {
      if (!deepEqual(oldResp[k], newResp[k])) {
        diffs.push(
          makeDiff({
            baseline: baseline.id,
            operation,
            direction: "response",
            fieldPath: `${rPath}.${k}`,
            change: `response:${code}:${k}-changed`,
            kind: "breaking",
            detail: `Response ${code} field ${k} changed`,
            before: stripDocs(oldResp[k]),
            after: stripDocs(newResp[k]),
          }),
        );
      }
    }
  }

  const extraOpKeys = [...new Set([...Object.keys(oldOp), ...Object.keys(newOp)])]
    .filter((k) => !HANDLED_OP_KEYS.has(k))
    .sort();
  for (const k of extraOpKeys) {
    if (!deepEqual(oldOp[k], newOp[k])) {
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation,
          direction: "operation",
          fieldPath: `${fieldPath}.${k}`,
          change: `${k}-changed`,
          kind: "breaking",
          detail: `Operation field ${k} changed`,
          before: stripDocs(oldOp[k]),
          after: stripDocs(newOp[k]),
        }),
      );
    }
  }
}

function diffAgainstBaseline(baseline, currentDoc) {
  const diffs = [];
  const fromOps = listOperations(baseline.doc);
  const toOps = listOperations(currentDoc);
  const fromOpMap = new Map(fromOps.map((o) => [`${o.method} ${o.path}`, o]));
  const toOpMap = new Map(toOps.map((o) => [`${o.method} ${o.path}`, o]));
  const isSchemaIdentical = createIdenticalSchemaCache(baseline.doc, currentDoc);

  for (const key of [...fromOpMap.keys()].sort()) {
    const oldOp = fromOpMap.get(key);
    const newOp = toOpMap.get(key);
    if (!newOp) {
      const existsPath = Object.prototype.hasOwnProperty.call(currentDoc.paths ?? {}, oldOp.path);
      diffs.push(
        makeDiff({
          baseline: baseline.id,
          operation: oldOp.operationId,
          direction: "operation",
          fieldPath: `paths.${oldOp.path}.${oldOp.methodKey}`,
          change: existsPath ? "method:removed" : "path:removed",
          kind: "breaking",
          detail: `${existsPath ? "Method" : "Path"} ${key} removed`,
          before: stripDocs(oldOp.operation),
          after: null,
        }),
      );
      continue;
    }
    diffOperation(
      oldOp.operation,
      newOp.operation,
      {
        baseline,
        apiPath: oldOp.path,
        method: oldOp.method,
        fromDoc: baseline.doc,
        toDoc: currentDoc,
        isSchemaIdentical,
      },
      diffs,
    );
  }

  return diffs;
}

function normalizeAllowValueForChange(change, value) {
  if (value === null || value === undefined) return null;
  if (/^response:[^:]+:header:[^:]+:(added|removed|changed)$/.test(change)) {
    return normalizeHeaderValue(value);
  }
  if (/^response:[^:]+:(added|removed)$/.test(change)) {
    return normalizeResponseValue(value);
  }
  return stripDocs(value);
}

function evaluateDiffs(allDiffs, allowEntries) {
  const matchedEntries = new Set();
  let rejectedCount = 0;

  for (const diff of allDiffs) {
    if (diff.kind === "compatible") {
      diff.status = "ALLOWED_DEFAULT";
      diff.reason = "Được phép theo ma trận SPEC-V R-1";
      continue;
    }

    const labelMatches = allowEntries.filter(
      (e) => e.baseline === diff.baseline && e.operation === diff.operation && e.change === diff.change,
    );
    if (labelMatches.length > 0) {
      const actualBefore = normalizeAllowValueForChange(diff.change, diff.before);
      const actualAfter = normalizeAllowValueForChange(diff.change, diff.after);
      const exactMatch = labelMatches.find(
        (e) =>
          deepEqual(actualBefore, normalizeAllowValueForChange(diff.change, e.before)) &&
          deepEqual(actualAfter, normalizeAllowValueForChange(diff.change, e.after)),
      );
      if (!exactMatch) {
        const expected = labelMatches[0];
        diff.status = "REJECTED";
        diff.allowEntry = expected;
        diff.reason = `Khớp nhãn allow.json nhưng LỆCH nội dung đã duyệt — duyệt: before=${canonicalJson(normalizeAllowValueForChange(diff.change, expected.before))}, after=${canonicalJson(normalizeAllowValueForChange(diff.change, expected.after))} | thực tế: before=${canonicalJson(actualBefore)}, after=${canonicalJson(actualAfter)}`;
        rejectedCount += 1;
        continue;
      }
      matchedEntries.add(exactMatch);
      diff.status = "ALLOWED_LIST";
      diff.allowEntry = exactMatch;
      const testLabel = Array.isArray(exactMatch.test) ? exactMatch.test.join(", ") : exactMatch.test;
      diff.reason = `allow.json: ${exactMatch.reason} (test: ${testLabel})`;
      continue;
    }

    diff.status = "REJECTED";
    diff.reason = "Phá vỡ tương thích theo ma trận SPEC-V R-1 và không có mục khớp trong allow.json";
    rejectedCount += 1;
  }

  const staleEntries = allowEntries.filter((e) => !matchedEntries.has(e));
  return { rejectedCount, staleEntries };
}

function printReport(baselines, allDiffs, staleEntries) {
  for (const b of baselines) {
    const bDiffs = allDiffs.filter((d) => d.baseline === b.id);
    const rejected = bDiffs.filter((d) => d.status === "REJECTED");
    const allowedList = bDiffs.filter((d) => d.status === "ALLOWED_LIST");
    const allowedDefault = bDiffs.filter((d) => d.status === "ALLOWED_DEFAULT");
    console.log(
      `\n=== Mốc ${b.id} (${b.platform} build=${b.build} v${b.version}, toleratesUnknown=${b.toleratesUnknown}) ===`,
    );
    if (bDiffs.length === 0) {
      console.log("  (không có chênh lệch)");
      continue;
    }
    for (const d of bDiffs) {
      if (d.status === "ALLOWED_DEFAULT") continue;
      const tag = d.status === "REJECTED" ? "REJECTED" : "ALLOWED(allow.json)";
      console.log(`  [${tag}] mốc=${d.baseline} | thao_tác=${d.operation} | trường=${d.fieldPath} | thay_đổi=${d.change}`);
      console.log(`      chi tiết: ${d.detail}`);
      console.log(`      lý do:    ${d.reason}`);
    }
    console.log(
      `  Tóm tắt ${b.id}: ${allowedDefault.length} được mặc định, ${allowedList.length} allow.json, ${rejected.length} từ chối.`,
    );
  }

  if (staleEntries.length > 0) {
    console.log(`\n=== Mục thừa trong allow.json (${staleEntries.length}) ===`);
    for (const e of staleEntries) {
      console.log(
        `  [MỤC THỪA] mốc=${e.baseline} | thao_tác=${e.operation} | thay_đổi=${e.change} — không còn khớp thay đổi phá vỡ nào`,
      );
    }
  }
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  const baselines = loadBaselines(opts.baselinesDir);
  const currentDoc = readJsonStrict(opts.contractPath, "current contract");
  validateOpenApiDoc(currentDoc, opts.contractPath);
  const allowEntries = loadAllowlist(opts.allowPath, opts.explicitAllow);

  console.log(`COMPAT-GATE`);
  console.log(`  contract:  ${opts.contractPath}`);
  console.log(`  baselines: ${opts.baselinesDir} (${baselines.map((b) => b.id).join(", ")})`);
  if (allowEntries.length > 0) {
    console.log(`  allow:     ${opts.allowPath} (${allowEntries.length} mục)`);
  }

  const allDiffs = [];
  for (const b of baselines) {
    allDiffs.push(...diffAgainstBaseline(b, currentDoc));
  }

  const { rejectedCount, staleEntries } = evaluateDiffs(allDiffs, allowEntries);
  printReport(baselines, allDiffs, staleEntries);

  const failed = rejectedCount > 0 || staleEntries.length > 0;
  console.log(
    `\nTỔNG KẾT: ${baselines.length} mốc, ${rejectedCount} phá vỡ bị từ chối, ${staleEntries.length} mục thừa.`,
  );
  process.exit(failed ? 1 : 0);
}

try {
  main();
} catch (err) {
  console.error(`ERROR: ${err.message}`);
  process.exit(2);
}
