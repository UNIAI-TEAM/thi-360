#!/usr/bin/env node
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_REPO = path.resolve(SCRIPT_DIR, "../../..");
const HTTP_METHODS = ["get", "head", "post", "put", "patch", "delete", "options", "trace"];
const DOC_KEYS = new Set(["summary", "description"]);

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    if (!token.startsWith("--")) {
      throw new Error(`Unexpected argument: ${token}`);
    }
    const key = token.slice(2);
    const next = argv[i + 1];
    if (next === undefined || next.startsWith("--")) {
      throw new Error(`Missing value for --${key}`);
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

function readJson(filePath) {
  return JSON.parse(readFileSync(filePath, "utf8"));
}

function loadBaselines(baselinesDir) {
  if (!existsSync(baselinesDir)) {
    throw new Error(`Baselines directory not found: ${baselinesDir}`);
  }
  const dirs = readdirSync(baselinesDir, { withFileTypes: true })
    .filter((d) => d.isDirectory())
    .map((d) => d.name)
    .sort();
  if (dirs.length === 0) {
    throw new Error(`No baseline directories found in ${baselinesDir}`);
  }
  return dirs.map((id) => {
    const dir = path.join(baselinesDir, id);
    const meta = readJson(path.join(dir, "baseline.json"));
    const doc = readJson(path.join(dir, "openapi-mobile.json"));
    return { id, meta, doc };
  });
}

function isPlainObject(v) {
  return Boolean(v) && typeof v === "object" && !Array.isArray(v);
}

function canonicalJson(v) {
  if (v === undefined) return "undefined";
  if (v === null || typeof v !== "object") return JSON.stringify(v);
  if (Array.isArray(v)) return `[${v.map(canonicalJson).join(",")}]`;
  return `{${Object.keys(v).sort().map((k) => `${JSON.stringify(k)}:${canonicalJson(v[k])}`).join(",")}}`;
}

function deepEqual(a, b) {
  return canonicalJson(a) === canonicalJson(b);
}

function stripDocs(v) {
  if (v === undefined) return null;
  if (v === null || typeof v !== "object") return v;
  if (Array.isArray(v)) return v.map(stripDocs);
  const out = {};
  for (const k of Object.keys(v).sort()) {
    if (DOC_KEYS.has(k)) continue;
    out[k] = stripDocs(v[k]);
  }
  return out;
}

function resolveRef(doc, node, seen = new Set()) {
  if (!isPlainObject(node)) return node;
  if (typeof node.$ref === "string" && node.$ref.startsWith("#/components/schemas/")) {
    const name = node.$ref.slice("#/components/schemas/".length);
    if (seen.has(name)) return {};
    seen.add(name);
    return resolveRef(doc, doc.components?.schemas?.[name] ?? {}, seen);
  }
  return node;
}

function diffSchemaLegacy(oldDoc, newDoc, oldRaw, newRaw, ctx, diffs) {
  const oldNode = resolveRef(oldDoc, oldRaw);
  const newNode = resolveRef(newDoc, newRaw);
  if (!isPlainObject(oldNode) || !isPlainObject(newNode)) return;

  const oldProps = oldNode.properties ?? {};
  const newProps = newNode.properties ?? {};
  const oldReq = new Set(oldNode.required ?? []);
  const newReq = new Set(newNode.required ?? []);

  for (const prop of [...new Set([...Object.keys(oldProps), ...Object.keys(newProps)])].sort()) {
    const fieldPath = ctx.fieldPath ? `${ctx.fieldPath}.${prop}` : prop;
    if (!(prop in oldProps)) {
      if (newReq.has(prop)) {
        diffs.push({ ...ctx, fieldPath, change: `property:${prop}:added-required`, kind: "breaking" });
      }
      continue;
    }
    if (!(prop in newProps)) {
      diffs.push({ ...ctx, fieldPath, change: `property:${prop}:removed`, kind: "breaking" });
      continue;
    }
    if (!oldReq.has(prop) && newReq.has(prop)) {
      diffs.push({ ...ctx, fieldPath, change: `required:added:${prop}`, kind: "breaking" });
    }
    if (oldReq.has(prop) && !newReq.has(prop)) {
      diffs.push({ ...ctx, fieldPath, change: `required:removed:${prop}`, kind: "breaking" });
    }
    diffSchemaLegacy(oldDoc, newDoc, oldProps[prop], newProps[prop], { ...ctx, fieldPath }, diffs);
  }

  if (Array.isArray(oldNode.enum) && Array.isArray(newNode.enum)) {
    for (const v of oldNode.enum) {
      if (!newNode.enum.includes(v)) {
        diffs.push({ ...ctx, change: `enum:removed:${v}`, kind: "breaking" });
      }
    }
    for (const v of newNode.enum) {
      if (!oldNode.enum.includes(v)) {
        diffs.push({ ...ctx, change: `enum:added:${v}`, kind: "breaking" });
      }
    }
  } else if (!deepEqual(stripDocs(oldNode.type), stripDocs(newNode.type))) {
    diffs.push({ ...ctx, change: "type:changed", kind: "breaking" });
  }
}

function diffBaselineLegacy(baseline, currentDoc) {
  const diffs = [];
  for (const [apiPath, oldItem] of Object.entries(baseline.doc.paths ?? {})) {
    for (const method of HTTP_METHODS) {
      const oldOp = oldItem?.[method];
      if (!oldOp) continue;
      const newOp = currentDoc.paths?.[apiPath]?.[method];
      const operation = oldOp.operationId || `${method.toUpperCase()} ${apiPath}`;
      if (!newOp) {
        diffs.push({ baseline: baseline.id, operation, fieldPath: `${method.toUpperCase()} ${apiPath}`, change: "operation:removed", kind: "breaking" });
        continue;
      }
      for (const [mt, media] of Object.entries(oldOp.requestBody?.content ?? {})) {
        const newMedia = newOp.requestBody?.content?.[mt];
        if (media?.schema && newMedia?.schema) {
          diffSchemaLegacy(baseline.doc, currentDoc, media.schema, newMedia.schema, { baseline: baseline.id, operation, fieldPath: `requestBody.${mt}` }, diffs);
        }
      }
      for (const [code, resp] of Object.entries(oldOp.responses ?? {})) {
        const newResp = newOp.responses?.[code];
        if (!newResp) {
          diffs.push({ baseline: baseline.id, operation, fieldPath: `response.${code}`, change: `response:${code}:removed`, kind: "breaking" });
          continue;
        }
        for (const [mt, media] of Object.entries(resp.content ?? {})) {
          const newMedia = newResp.content?.[mt];
          if (media?.schema && newMedia?.schema) {
            diffSchemaLegacy(baseline.doc, currentDoc, media.schema, newMedia.schema, { baseline: baseline.id, operation, fieldPath: `response.${code}.${mt}` }, diffs);
          }
        }
      }
    }
  }
  return diffs;
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  const baselines = loadBaselines(opts.baselinesDir);
  const currentDoc = readJson(opts.contractPath);
  const breaking = [];
  for (const b of baselines) {
    for (const d of diffBaselineLegacy(b, currentDoc)) {
      if (d.kind === "breaking") breaking.push(d);
    }
  }
  for (const d of breaking) {
    console.log(`[REJECTED] baseline=${d.baseline} | operation=${d.operation} | path=${d.fieldPath} | change=${d.change}`);
  }
  process.exit(breaking.length > 0 ? 1 : 0);
}

try {
  main();
} catch (err) {
  console.error(`ERROR: ${err.message}`);
  process.exit(2);
}
