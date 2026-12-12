import fs from "node:fs";
import path from "node:path";
import ts from "typescript";
import { describe, expect, it } from "vitest";
import { ROW_COUNT_READERS_ALLOW, type ReaderAllowEntry } from "./row-counts-readers.allow";

const WEB_ADMIN_ROOT = path.resolve(import.meta.dirname, "../../../..");
const EXAMS_ROOT = path.resolve(import.meta.dirname, "..");

const TARGET_FIELDS = new Set(["questionCount", "setCount", "setSize"]);
const MATRIX_PROP_CALLEES = new Set(["rowMatrixBlock", "subjectMatrixBlock"]);

/** Tập (p) đóng, ghi cứng trong scanner theo kế hoạch B5; PR sau không tự thêm được qua tệp danh sách. */
const PRIMITIVE_READERS: Readonly<Record<string, ReadonlySet<string>>> = {
  "row-counts.ts": new Set(["resolveCounts", "configuredCount", "configuredSets"]),
  "literature-rows.ts": new Set([
    "isRest",
    "rowCount",
    "heldCount",
    "switchedCount",
    "literatureCount",
    "comparedPoints",
    "numbered",
    "countsOf",
    "knownPoints",
  ]),
};

type AllowInput = Omit<ReaderAllowEntry, "kind"> & { kind: string };

interface ReadFinding {
  file: string;
  line: number;
  column: number;
  fn: string;
  field: string;
  kind: "field-read" | "matrix-block-prop";
}

interface InternalSymbol extends ts.Symbol {
  target?: ts.Symbol;
  syntheticOrigin?: ts.Symbol;
  links?: {
    target?: ts.Symbol;
    syntheticOrigin?: ts.Symbol;
  };
}

function normalizePath(filePath: string): string {
  return path.resolve(filePath).replace(/\\/g, "/");
}

function relativeToExams(filePath: string): string {
  return path.relative(EXAMS_ROOT, path.resolve(filePath)).replace(/\\/g, "/");
}

function collectExamSourceFiles(dir: string): string[] {
  const result: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (entry.name === "__tests__") continue;
      result.push(...collectExamSourceFiles(full));
    } else if (/\.(ts|tsx)$/.test(entry.name) && !/\.test\.(ts|tsx)$/.test(entry.name)) {
      result.push(normalizePath(full));
    }
  }
  return result.sort();
}

function loadCompilerOptions(): ts.CompilerOptions {
  const tsconfigPath = path.join(WEB_ADMIN_ROOT, "tsconfig.json");
  const read = ts.readConfigFile(tsconfigPath, (file) => fs.readFileSync(file, "utf8"));
  if (read.error) throw new Error(`Không đọc được tsconfig.json: ${ts.flattenDiagnosticMessageText(read.error.messageText, "\n")}`);
  const parsed = ts.parseJsonConfigFileContent(read.config, ts.sys, WEB_ADMIN_ROOT);
  return {
    ...parsed.options,
    noEmit: true,
    skipLibCheck: true,
  };
}

const COMPILER_OPTIONS = loadCompilerOptions();
const SHARED_LIB_CACHE = new Map<string, ts.SourceFile>();

function createCachedHost(virtualFiles?: ReadonlyMap<string, string>): ts.CompilerHost {
  const host = ts.createCompilerHost(COMPILER_OPTIONS);
  const originalGetSourceFile = host.getSourceFile.bind(host);
  const originalFileExists = host.fileExists.bind(host);
  const originalReadFile = host.readFile.bind(host);

  host.getSourceFile = (fileName, languageVersion, onError, shouldCreateNewSourceFile) => {
    const normalized = normalizePath(fileName);
    const virtualText = virtualFiles?.get(normalized);
    if (virtualText !== undefined) {
      return ts.createSourceFile(normalized, virtualText, languageVersion, true);
    }
    if (!normalized.startsWith(normalizePath(EXAMS_ROOT))) {
      const cached = SHARED_LIB_CACHE.get(normalized);
      if (cached) return cached;
      const loaded = originalGetSourceFile(fileName, languageVersion, onError, shouldCreateNewSourceFile);
      if (loaded) SHARED_LIB_CACHE.set(normalized, loaded);
      return loaded;
    }
    return originalGetSourceFile(fileName, languageVersion, onError, shouldCreateNewSourceFile);
  };

  host.fileExists = (fileName) => {
    const normalized = normalizePath(fileName);
    return virtualFiles?.has(normalized) || originalFileExists(fileName);
  };

  host.readFile = (fileName) => {
    const normalized = normalizePath(fileName);
    const virtualText = virtualFiles?.get(normalized);
    return virtualText !== undefined ? virtualText : originalReadFile(fileName);
  };

  return host;
}

function unwrapParens(node: ts.Expression): ts.Expression {
  let current = node;
  while (ts.isParenthesizedExpression(current)) current = current.expression;
  return current;
}

function resolveAliasedSymbol(checker: ts.TypeChecker, symbol: ts.Symbol | undefined): ts.Symbol | undefined {
  if (!symbol) return undefined;
  if (symbol.flags & ts.SymbolFlags.Alias) {
    try {
      return checker.getAliasedSymbol(symbol);
    } catch {
      return symbol;
    }
  }
  return symbol;
}

function namedFunctionOf(node: ts.Node): string | null {
  if (ts.isFunctionDeclaration(node) && node.name) return node.name.text;
  if (ts.isMethodDeclaration(node) && ts.isIdentifier(node.name)) return node.name.text;
  if ((ts.isGetAccessorDeclaration(node) || ts.isSetAccessorDeclaration(node)) && ts.isIdentifier(node.name)) return node.name.text;
  if ((ts.isArrowFunction(node) || ts.isFunctionExpression(node)) && node.parent) {
    if (ts.isVariableDeclaration(node.parent) && ts.isIdentifier(node.parent.name)) return node.parent.name.text;
    if (ts.isPropertyAssignment(node.parent) && ts.isIdentifier(node.parent.name)) return node.parent.name.text;
  }
  return null;
}

/** Hàm có tên bao ngoài cùng ở mức module cho mọi biểu thức lồng nhau. */
function enclosingTopLevelFnName(node: ts.Node): string {
  let outermost: string | null = null;
  let current: ts.Node | undefined = node;
  while (current && !ts.isSourceFile(current)) {
    const name = namedFunctionOf(current);
    if (name) outermost = name;
    current = current.parent;
  }
  return outermost ?? "<module>";
}

function isAssignmentTarget(expr: ts.Expression): boolean {
  let current: ts.Node = expr;
  while (current.parent && ts.isParenthesizedExpression(current.parent)) {
    current = current.parent;
  }
  const parent = current.parent;
  if (!parent) return false;
  if (ts.isBinaryExpression(parent) && parent.operatorToken.kind === ts.SyntaxKind.EqualsToken && parent.left === current) {
    return true;
  }
  // Ví dụ `({ a: block.questionCount } = rhs)` hoặc `[block.questionCount] = rhs`: bên trong destructuring assignment target.
  let ancestor: ts.Node | undefined = current;
  while (ancestor && ancestor.parent) {
    const p: ts.Node = ancestor.parent;
    if (ts.isPropertyAssignment(p) && p.initializer === ancestor && ts.isObjectLiteralExpression(p.parent)) {
      ancestor = p.parent;
      continue;
    }
    if (ts.isArrayLiteralExpression(p) && p.elements.includes(ancestor as ts.Expression)) {
      ancestor = p;
      continue;
    }
    if (ts.isParenthesizedExpression(p)) {
      ancestor = p;
      continue;
    }
    if (ts.isBinaryExpression(p) && p.operatorToken.kind === ts.SyntaxKind.EqualsToken && p.left === ancestor) {
      return ancestor !== current;
    }
    break;
  }
  return false;
}

function destructuringAssignTargetType(
  checker: ts.TypeChecker,
  objLiteral: ts.ObjectLiteralExpression,
): ts.Type | null {
  let current: ts.Node = objLiteral;
  const pathKeys: Array<{ kind: "prop"; name: string } | { kind: "index" }> = [];
  while (current.parent) {
    const p = current.parent;
    if (ts.isParenthesizedExpression(p)) {
      current = p;
      continue;
    }
    if (ts.isPropertyAssignment(p) && p.initializer === current && ts.isObjectLiteralExpression(p.parent)) {
      const key =
        ts.isIdentifier(p.name) || ts.isStringLiteral(p.name) || ts.isNoSubstitutionTemplateLiteral(p.name) ? p.name.text : null;
      if (!key) return null;
      pathKeys.unshift({ kind: "prop", name: key });
      current = p.parent;
      continue;
    }
    if (ts.isArrayLiteralExpression(p)) {
      pathKeys.unshift({ kind: "index" });
      current = p;
      continue;
    }
    if (ts.isBinaryExpression(p) && p.operatorToken.kind === ts.SyntaxKind.EqualsToken && p.left === current) {
      let type = checker.getTypeAtLocation(p.right);
      for (const step of pathKeys) {
        const nonNull = checker.getNonNullableType(type);
        if (step.kind === "prop") {
          const next = checker.getPropertyOfType(nonNull, step.name);
          if (!next) return null;
          type = checker.getTypeOfSymbolAtLocation(next, objLiteral);
        } else {
          const indexType = checker.getIndexTypeOfType(nonNull, ts.IndexKind.Number);
          if (!indexType) return null;
          type = indexType;
        }
      }
      return type;
    }
    return null;
  }
  return null;
}

function findQuestionBlockDeclarations(program: ts.Program, checker: ts.TypeChecker): Set<ts.Declaration> {
  const typesPath = normalizePath(path.join(EXAMS_ROOT, "types.ts"));
  const typesFile = program.getSourceFile(typesPath);
  if (!typesFile) throw new Error(`Không tìm thấy ${typesPath}`);

  let qbInterface: ts.InterfaceDeclaration | undefined;
  ts.forEachChild(typesFile, (stmt) => {
    if (ts.isInterfaceDeclaration(stmt) && stmt.name.text === "QuestionBlock") qbInterface = stmt;
  });
  if (!qbInterface) throw new Error("Không tìm thấy interface QuestionBlock trong types.ts");

  const qbSymbol = checker.getSymbolAtLocation(qbInterface.name);
  if (!qbSymbol?.members) throw new Error("Không lấy được members của QuestionBlock");

  const decls = new Set<ts.Declaration>();
  for (const field of TARGET_FIELDS) {
    const member = qbSymbol.members.get(ts.escapeLeadingUnderscores(field));
    for (const decl of member?.getDeclarations() ?? []) decls.add(decl);
  }
  return decls;
}

function isTargetSymbol(
  checker: ts.TypeChecker,
  symbol: ts.Symbol | undefined,
  targetDecls: ReadonlySet<ts.Declaration>,
  seen = new Set<ts.Symbol>(),
): boolean {
  if (!symbol || seen.has(symbol)) return false;
  seen.add(symbol);

  if ((symbol.getDeclarations() ?? []).some((decl) => targetDecls.has(decl))) return true;
  if (symbol.flags & ts.SymbolFlags.Alias) {
    const aliased = resolveAliasedSymbol(checker, symbol);
    if (aliased && isTargetSymbol(checker, aliased, targetDecls, seen)) return true;
  }
  const internal = symbol as InternalSymbol;
  if (internal.target && isTargetSymbol(checker, internal.target, targetDecls, seen)) return true;
  if (internal.links?.target && isTargetSymbol(checker, internal.links.target, targetDecls, seen)) return true;
  if (internal.syntheticOrigin && isTargetSymbol(checker, internal.syntheticOrigin, targetDecls, seen)) return true;
  if (internal.links?.syntheticOrigin && isTargetSymbol(checker, internal.links.syntheticOrigin, targetDecls, seen)) return true;
  return false;
}

function typeHasTargetField(
  checker: ts.TypeChecker,
  type: ts.Type,
  field: string,
  targetDecls: ReadonlySet<ts.Declaration>,
): boolean {
  const nonNull = checker.getNonNullableType(type);
  const parts = nonNull.isUnion() ? nonNull.types : [nonNull];
  for (const part of parts) {
    const prop = checker.getPropertyOfType(part, field);
    if (isTargetSymbol(checker, prop, targetDecls)) return true;
  }
  return false;
}

function findExportedSymbols(
  program: ts.Program,
  checker: ts.TypeChecker,
  relFile: string,
  names: readonly string[],
): Map<string, ts.Symbol> {
  const sf = program.getSourceFile(normalizePath(path.join(EXAMS_ROOT, relFile)));
  const out = new Map<string, ts.Symbol>();
  if (!sf) return out;
  const moduleSym = checker.getSymbolAtLocation(sf);
  if (!moduleSym) return out;
  for (const exp of checker.getExportsOfModule(moduleSym)) {
    if (names.includes(exp.name)) {
      out.set(exp.name, resolveAliasedSymbol(checker, exp) ?? exp);
    }
  }
  return out;
}

function scanProgram(
  program: ts.Program,
  filesToScan: readonly string[],
  allowList: readonly AllowInput[],
): {
  findings: ReadFinding[];
  violations: string[];
} {
  const checker = program.getTypeChecker();
  const targetDecls = findQuestionBlockDeclarations(program, checker);
  const rowCountsExports = findExportedSymbols(program, checker, "row-counts.ts", [...MATRIX_PROP_CALLEES]);
  const matrixEditorExports = findExportedSymbols(program, checker, "components/block-matrix-editor.tsx", ["BlockMatrixEditor"]);
  const matrixEditorSym = matrixEditorExports.get("BlockMatrixEditor");
  const validMatrixCallees = new Set(rowCountsExports.values());

  const findings: ReadFinding[] = [];
  const violations: string[] = [];

  for (const filePath of filesToScan) {
    const sf = program.getSourceFile(filePath);
    if (!sf) continue;
    const rel = relativeToExams(filePath);

    const record = (node: ts.Node, field: string, kind: ReadFinding["kind"]) => {
      const { line, character } = sf.getLineAndCharacterOfPosition(node.getStart(sf));
      findings.push({
        file: rel,
        line: line + 1,
        column: character + 1,
        fn: enclosingTopLevelFnName(node),
        field,
        kind,
      });
    };

    const visit = (node: ts.Node) => {
      if (ts.isPropertyAccessExpression(node) && TARGET_FIELDS.has(node.name.text)) {
        if (!isAssignmentTarget(node)) {
          const sym = checker.getSymbolAtLocation(node.name);
          const receiverType = checker.getTypeAtLocation(node.expression);
          if (isTargetSymbol(checker, sym, targetDecls) || typeHasTargetField(checker, receiverType, node.name.text, targetDecls)) {
            record(node.name, node.name.text, "field-read");
          }
        }
      } else if (ts.isElementAccessExpression(node)) {
        const arg = unwrapParens(node.argumentExpression);
        if ((ts.isStringLiteral(arg) || ts.isNoSubstitutionTemplateLiteral(arg)) && TARGET_FIELDS.has(arg.text)) {
          if (!isAssignmentTarget(node)) {
            const receiverType = checker.getTypeAtLocation(node.expression);
            if (typeHasTargetField(checker, receiverType, arg.text, targetDecls)) {
              record(arg, arg.text, "field-read");
            }
          }
        }
      } else if (ts.isBindingElement(node) && ts.isObjectBindingPattern(node.parent)) {
        const propName = node.propertyName
          ? ts.isIdentifier(node.propertyName) || ts.isStringLiteral(node.propertyName) || ts.isNoSubstitutionTemplateLiteral(node.propertyName)
            ? node.propertyName.text
            : null
          : ts.isIdentifier(node.name)
            ? node.name.text
            : null;
        if (propName && TARGET_FIELDS.has(propName)) {
          const patternType = checker.getTypeAtLocation(node.parent);
          if (typeHasTargetField(checker, patternType, propName, targetDecls)) {
            record(node, propName, "field-read");
          }
        }
      } else if (ts.isObjectLiteralExpression(node)) {
        const rhsType = destructuringAssignTargetType(checker, node);
        if (rhsType) {
          for (const prop of node.properties) {
            let key: string | null = null;
            if (ts.isShorthandPropertyAssignment(prop)) key = prop.name.text;
            else if (ts.isPropertyAssignment(prop)) {
              if (ts.isIdentifier(prop.name) || ts.isStringLiteral(prop.name) || ts.isNoSubstitutionTemplateLiteral(prop.name)) {
                key = prop.name.text;
              }
            }
            if (key && TARGET_FIELDS.has(key) && typeHasTargetField(checker, rhsType, key, targetDecls)) {
              record(prop, key, "field-read");
            }
          }
        }
      }

      if ((ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) && matrixEditorSym) {
        const tagSym = resolveAliasedSymbol(checker, checker.getSymbolAtLocation(node.tagName));
        if (tagSym === matrixEditorSym) {
          const blockAttr = node.attributes.properties.find(
            (attr): attr is ts.JsxAttribute => ts.isJsxAttribute(attr) && ts.isIdentifier(attr.name) && attr.name.text === "block",
          );
          let ok = false;
          if (blockAttr?.initializer && ts.isJsxExpression(blockAttr.initializer) && blockAttr.initializer.expression) {
            const expr = unwrapParens(blockAttr.initializer.expression);
            if (ts.isCallExpression(expr)) {
              const calleeSym = resolveAliasedSymbol(checker, checker.getSymbolAtLocation(expr.expression));
              if (calleeSym && validMatrixCallees.has(calleeSym)) ok = true;
            }
          }
          if (!ok) {
            record(blockAttr ?? node, "block", "matrix-block-prop");
          }
        }
      }

      ts.forEachChild(node, visit);
    };

    visit(sf);
  }

  // Kiểm tra luật của danh sách cho phép trước.
  const matchedAllow = new Set<number>();
  allowList.forEach((entry, index) => {
    if (entry.kind === "p") {
      violations.push(`Mục cấm tự khai loại (p): (${entry.file}, ${entry.fn})`);
    } else if (entry.kind === "a" && !entry.until) {
      violations.push(`Mục loại (a) thiếu until: (${entry.file}, ${entry.fn})`);
    } else if (entry.kind !== "a" && entry.kind !== "b" && entry.kind !== "c") {
      violations.push(`Loại mục không hợp lệ (${entry.kind}): (${entry.file}, ${entry.fn})`);
    }
    // Khớp với tập findings để phát hiện mục thừa.
    const hits = findings.some((f) => f.file === entry.file && f.fn === entry.fn);
    if (!hits) {
      violations.push(`Mục thừa trong danh sách cho phép (không còn chỗ đọc): (${entry.file}, ${entry.fn}, ${entry.kind})`);
    } else {
      matchedAllow.add(index);
    }
  });

  for (const finding of findings) {
    if (finding.kind === "matrix-block-prop") {
      violations.push(`${finding.file}:${finding.line} (${finding.fn}): prop block của <BlockMatrixEditor> phải là lời gọi trực tiếp rowMatrixBlock(...) hoặc subjectMatrixBlock(...)`);
      continue;
    }
    const isPrimitive = PRIMITIVE_READERS[finding.file]?.has(finding.fn) ?? false;
    if (isPrimitive) continue;

    const allowedIndex = allowList.findIndex(
      (entry) =>
        entry.file === finding.file &&
        entry.fn === finding.fn &&
        (entry.kind === "b" || entry.kind === "c" || (entry.kind === "a" && Boolean(entry.until))),
    );
    if (allowedIndex < 0) {
      violations.push(`${finding.file}:${finding.line} (${finding.fn}): đọc QuestionBlock.${finding.field} ngoài row-counts.ts và ngoài danh sách cho phép`);
    }
  }

  return { findings, violations };
}

function runCanary(
  virtualSources: Record<string, string>,
  allowList: readonly AllowInput[],
  extraFiles: readonly string[] = [],
) {
  const virtualMap = new Map<string, string>();
  for (const [rel, code] of Object.entries(virtualSources)) {
    virtualMap.set(normalizePath(path.join(EXAMS_ROOT, rel)), code);
  }
  const baseFiles = collectExamSourceFiles(EXAMS_ROOT);
  const rootFiles = [...new Set([...baseFiles, ...virtualMap.keys()])];
  const program = ts.createProgram(rootFiles, COMPILER_OPTIONS, createCachedHost(virtualMap));
  const scanFiles = extraFiles.length > 0 ? extraFiles.map((rel) => normalizePath(path.join(EXAMS_ROOT, rel))) : [...virtualMap.keys()];
  return scanProgram(program, scanFiles, allowList);
}

describe("row-counts-readers canary (CompilerHost ảo)", { timeout: 60_000 }, () => {
  const HEADER = `
    import type { BlockMatrix, ExamPart, ExamSection, QuestionBlock } from "./types";
    import { BlockMatrixEditor } from "./components/block-matrix-editor";
    import { configuredCount, rowMatrixBlock, subjectMatrixBlock, type ResolvedCounts } from "./row-counts";
    const dummyMatrix: BlockMatrix = { mode: "SEPARATE", unit: "COUNT", cells: [], byGrade: [], byDifficulty: [] };
    const dummyAxes = { grades: [], difficulties: [] };
    const dummyLabels = { grade: (c: string) => c, difficulty: (c: string) => c };
    const dummyCounts: ResolvedCounts = { of: () => 5, allocated: 5, form: "COUNT", percentTotal: null };
    const noop = () => undefined;
  `;

  it("prop block của <BlockMatrixEditor>: trực tiếp rowMatrixBlock / subjectMatrixBlock xanh; configuredCount, biến trung gian, hàm bọc, spread đều đỏ", () => {
    const ok = runCanary(
      {
        "__canary_props_ok__.tsx": `
          ${HEADER}
          export function OkUsage(block: QuestionBlock) {
            return (
              <>
                <BlockMatrixEditor block={rowMatrixBlock(block, dummyMatrix, dummyCounts)} axes={dummyAxes} labels={dummyLabels} competencies={[]} onChange={noop} available={undefined} availableState="ready" />
                <BlockMatrixEditor block={subjectMatrixBlock(block, dummyMatrix, 9)} axes={dummyAxes} labels={dummyLabels} competencies={[]} onChange={noop} available={undefined} availableState="ready" />
              </>
            );
          }
        `,
      },
      [],
    );
    expect(ok.violations).toEqual([]);

    const fromConfigured = runCanary(
      {
        "__canary_prop_cfg__.tsx": `
          ${HEADER}
          export function BadConfigured(block: QuestionBlock) {
            return <BlockMatrixEditor block={{ ...block, matrix: dummyMatrix, questionCount: configuredCount(block) }} axes={dummyAxes} labels={dummyLabels} competencies={[]} onChange={noop} available={undefined} availableState="ready" />;
          }
        `,
      },
      [],
    );
    expect(fromConfigured.violations.some((v) => v.includes("rowMatrixBlock"))).toBe(true);

    const fromVar = runCanary(
      {
        "__canary_prop_var__.tsx": `
          ${HEADER}
          export function BadVar(block: QuestionBlock) {
            const editableMatrix = rowMatrixBlock(block, dummyMatrix, dummyCounts);
            return <BlockMatrixEditor block={editableMatrix} axes={dummyAxes} labels={dummyLabels} competencies={[]} onChange={noop} available={undefined} availableState="ready" />;
          }
        `,
      },
      [],
    );
    expect(fromVar.violations).toEqual([
      expect.stringContaining("__canary_prop_var__.tsx"),
    ]);

    const fromWrapper = runCanary(
      {
        "__canary_prop_wrap__.tsx": `
          ${HEADER}
          const wrap = (b: QuestionBlock) => subjectMatrixBlock(b, dummyMatrix, 5);
          export function BadWrapper(block: QuestionBlock) {
            return <BlockMatrixEditor block={wrap(block)} axes={dummyAxes} labels={dummyLabels} competencies={[]} onChange={noop} available={undefined} availableState="ready" />;
          }
        `,
      },
      [],
    );
    expect(fromWrapper.violations).toEqual([
      expect.stringContaining("__canary_prop_wrap__.tsx"),
    ]);

    const fromSpread = runCanary(
      {
        "__canary_prop_spread__.tsx": `
          ${HEADER}
          export function BadSpread(block: QuestionBlock) {
            return <BlockMatrixEditor block={{ ...rowMatrixBlock(block, dummyMatrix, dummyCounts), questionCount: 5 }} axes={dummyAxes} labels={dummyLabels} competencies={[]} onChange={noop} available={undefined} availableState="ready" />;
          }
        `,
      },
      [],
    );
    expect(fromSpread.violations).toEqual([
      expect.stringContaining("__canary_prop_spread__.tsx"),
    ]);
  });

  it("chỗ đọc cấu hình có mục (b) xanh; đọc ExamSection / ExamPart / ghi literal xanh", () => {
    const res = runCanary(
      {
        "__canary_safe__.ts": `
          import type { ExamPart, ExamSection, QuestionBlock } from "./types";
          export function configReader(block: QuestionBlock) {
            return block.questionCount === null;
          }
          export function sectionAndWrite(section: ExamSection, part: ExamPart, block: QuestionBlock) {
            const s = section.questionCount;
            const p = part.questionCount;
            const patch: Partial<QuestionBlock> = { questionCount: 5, setCount: 1, setSize: 5 };
            block.questionCount = 5;
            return { s, p, patch };
          }
        `,
      },
      [{ file: "__canary_safe__.ts", fn: "configReader", kind: "b", owner: "T9" }],
    );
    expect(res.violations).toEqual([]);
  });

  it("tập (p): phép đọc trong configuredCount xanh; phép đọc trong hàm mới của row-counts.ts đỏ; tự khai (p) trong component đỏ; (a) thiếu until đỏ; mục thừa đỏ", () => {
    const originalRowCounts = fs.readFileSync(path.join(EXAMS_ROOT, "row-counts.ts"), "utf8");
    const rowCountsGood = runCanary({}, [], ["row-counts.ts"]);
    expect(rowCountsGood.violations).toEqual([]);

    const rowCountsMutated = runCanary(
      {
        "row-counts.ts": `${originalRowCounts}\nexport function sneakyRead(b: { questionCount: number | null } & Parameters<typeof configuredCount>[0]) { return b.questionCount; }\n`,
      },
      [],
      ["row-counts.ts"],
    );
    expect(rowCountsMutated.violations).toEqual([expect.stringContaining("sneakyRead")]);

    const selfClaimedP = runCanary(
      {
        "__canary_claim_p__.ts": `
          import type { QuestionBlock } from "./types";
          export function copyConfigured(b: QuestionBlock) { return (b.setCount ?? 0) * (b.setSize ?? 0); }
        `,
      },
      [{ file: "__canary_claim_p__.ts", fn: "copyConfigured", kind: "p", owner: "T9" }],
    );
    expect(selfClaimedP.violations.some((v) => v.includes("loại (p)"))).toBe(true);

    const aWithoutUntil = runCanary(
      {
        "__canary_a_no_until__.ts": `
          import type { QuestionBlock } from "./types";
          export function readA(b: QuestionBlock) { return b.questionCount; }
        `,
      },
      [{ file: "__canary_a_no_until__.ts", fn: "readA", kind: "a", owner: "T9" }],
    );
    expect(aWithoutUntil.violations.some((v) => v.includes("thiếu until"))).toBe(true);

    const staleEntry = runCanary(
      {
        "__canary_empty__.ts": `export function clean() { return 1; }`,
      },
      [{ file: "__canary_empty__.ts", fn: "goneFn", kind: "b", owner: "T9" }],
    );
    expect(staleEntry.violations.some((v) => v.includes("Mục thừa"))).toBe(true);
  });

  it("bắt đủ mọi dạng đọc TS mới ngoài danh sách: property access, element access, destructure biến & tham số, Pick, Omit, giao kiểu, spread", () => {
    const variants = runCanary(
      {
        "__canary_variants__.ts": `
          import type { QuestionBlock } from "./types";
          type Picked = Pick<QuestionBlock, "questionCount">;
          type WithoutMatrix = Omit<QuestionBlock, "matrix">;
          type Intersected = QuestionBlock & { extra: number };
          export function fProp(b: QuestionBlock) { return b.questionCount; }
          export function fElem(b: QuestionBlock) { return b["setCount"]; }
          export function fDestructVar(b: QuestionBlock) { const { questionCount } = b; return questionCount; }
          export function fDestructParam({ setSize }: Pick<QuestionBlock, "setSize">) { return setSize; }
          export function fPick(p: Picked) { return p.questionCount; }
          export function fOmit(o: WithoutMatrix) { return o.questionCount; }
          export function fIntersect(i: Intersected) { return i.questionCount; }
          export function fSpread(b: QuestionBlock) {
            const nested = () => ({ ...b }).questionCount;
            return nested();
          }
          export function fAssignDestruct(b: QuestionBlock) {
            let q: number | null = 0;
            ({ questionCount: q } = b);
            return q;
          }
        `,
      },
      [],
    );
    const fns = ["fProp", "fElem", "fDestructVar", "fDestructParam", "fPick", "fOmit", "fIntersect", "fSpread", "fAssignDestruct"];
    for (const fn of fns) {
      expect(variants.violations.some((v) => v.includes(`(${fn})`)), `thiếu bắt ${fn}`).toBe(true);
    }
    expect(variants.violations).toHaveLength(fns.length);
  });
});

describe("quét mã sản phẩm dưới apps/web-admin/src/features/exams/**", () => {
  it("không còn chỗ đọc QuestionBlock ngoài row-counts.ts, tập (p) và danh sách cho phép, và không còn mục thừa", () => {
    const files = collectExamSourceFiles(EXAMS_ROOT);
    const program = ts.createProgram(files, COMPILER_OPTIONS, createCachedHost());
    const { violations } = scanProgram(program, files, ROW_COUNT_READERS_ALLOW);
    expect(violations).toEqual([]);
  }, 60_000);
});
