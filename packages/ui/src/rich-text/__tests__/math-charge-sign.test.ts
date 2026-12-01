import { readFileSync } from "node:fs";
import path from "node:path";
import katex from "katex";
import "katex/contrib/mhchem";
import { beforeAll, describe, expect, it } from "vitest";
import { markChargeSigns, renderMath } from "../math-render";
import { collectChargeSignCases, R1_TABLE, type ChargeSignCasesFile } from "./reference-set/charge-sign-cases";
import { evaluateFormulaWithRenderMath } from "./reference-set/render";
import type { FormulasFile } from "./reference-set/types";

const REPO_ROOT = path.resolve(import.meta.dirname, "../../../../..");
const CONTRACTS_DIR = path.join(REPO_ROOT, "contracts/mobile/rich-text");
const readJson = <T>(file: string) => JSON.parse(readFileSync(path.join(CONTRACTS_DIR, file), "utf8")) as T;

function rendered(latex: string): HTMLElement {
  const host = document.createElement("span");
  katex.render(latex, host, { throwOnError: true });
  markChargeSigns(latex, host);
  return host;
}

const signs = (host: HTMLElement) => [...host.querySelectorAll(".math-charge-sign")].map((node) => node.textContent);

/** Glyph `+`/`−` thấy được (không nằm trong phantom), theo thứ tự cây `.katex-html`. */
function visibleSignNodes(root: Element): Element[] {
  return [...root.querySelectorAll(".katex-html *")].filter(
    (node) => !node.firstElementChild && /^[+−]$/.test(node.textContent ?? "") && !node.closest("[style*='transparent']"),
  );
}

/** Mọi dấu thấy được theo thứ tự cây: `B` đậm, `n` thường. */
const signatureOf = (root: Element) =>
  visibleSignNodes(root)
    .map((node) => `${node.classList.contains("math-charge-sign") ? "B" : "n"}${node.textContent}`)
    .join(" ");

const signature = (latex: string) => signatureOf(rendered(latex));

function parsed(renderedHtml: string): HTMLElement {
  const holder = document.createElement("div");
  holder.innerHTML = renderedHtml;
  return holder;
}

/** Bộ chọn rộng của UNI-2878, giữ làm chuẩn đối chiếu cho AC-2 và AC-3. */
function markLegacyChargeSigns(latex: string, target: Element) {
  if (!/\\(?:ce|pu)(?![A-Za-z])/.test(latex)) return;
  for (const node of target.querySelectorAll(".katex .msupsub .mord.mtight")) {
    if (!node.firstElementChild && /^[+\u2212]$/.test(node.textContent ?? "")) node.classList.add("math-charge-sign");
  }
}

function asLegacy(latex: string, renderedHtml: string): HTMLElement {
  const holder = parsed(renderedHtml);
  for (const node of holder.querySelectorAll(".math-charge-sign")) node.classList.remove("math-charge-sign");
  markLegacyChargeSigns(latex, holder);
  return holder;
}

const R1_EXPECTED: readonly (readonly string[])[] = [
  ["B+", "B+", "B\u2212", "B\u2212"],
  ["B+"],
  ["B+"],
  ["n\u2212 B\u2212", "n\u2212"],
  ["B+"],
  ["B+ n\u2212 B\u2212", "B+ n\u2212 n\u2212 B\u2212", "B+ n+ B\u2212"],
  ["n\u2212", "n\u2212", "n\u2212 n\u2212"],
  ["B+ n+ n\u2212", "B+ n\u2212"],
  ["n\u2212", "n\u2212"],
  ["n+", "n\u2212 n+ n\u2212"],
  ["n\u2212", "n\u2212"],
];

describe("markChargeSigns", () => {
  it("bolds exactly the R-1 table's charge signs (AC-1)", () => {
    const actual = R1_TABLE.map((row) => row.map(signature));
    expect(actual).toEqual(R1_EXPECTED);
  });

  it("never marks a sign hidden in a phantom (row 4: \\ce{^0_-1n-})", () => {
    const host = rendered("\\ce{^0_-1n-}");
    const minus = [...host.querySelectorAll(".katex-html *")].filter((n) => !n.firstElementChild && n.textContent === "\u2212");
    expect(minus).toHaveLength(3);
    expect(signs(host)).toEqual(["\u2212"]);
  });

  it("marks charges in the condition above an arrow, not the leading plus (UNI-2878)", () => {
    const host = rendered("\\ce{A ->[+ Fe^3+] B}");
    expect(host.querySelector(".x-arrow-pad")?.querySelectorAll(".math-charge-sign")).toHaveLength(1);
    expect(signs(host)).toEqual(["+"]);
  });

  it("marks only the charges of a mixed equation (chemistry dialog sample)", () => {
    expect(signs(rendered("\\ce{Fe^3- + SO4^2- + Na+ + Cl-}"))).toEqual(["\u2212", "\u2212", "+", "\u2212"]);
    expect(signs(rendered("\\ce{2H2 + O2 -> 2H2O}"))).toEqual([]);
  });

  it("treats a unit typed straight into \\ce as a charge, as mhchem lifts it onto the charge anchor", () => {
    expect(signature("\\ce{mol.L^{-1}}")).toBe("B\u2212");
  });

  it("leaves plain math untouched", () => {
    expect(signs(rendered("x^{n-1} + y^+"))).toEqual([]);
  });

  it("relies on mhchem expanding a charge onto a {\\vphantom{X}} anchor", () => {
    const html = (latex: string) => {
      const host = document.createElement("span");
      katex.render(latex, host, { throwOnError: true });
      return host.querySelector(".katex-html")!.outerHTML;
    };
    expect(html("\\ce{Na+}")).toBe(html("{\\mathrm{Na}{\\vphantom{X}}^{+}}"));
  });

  it("keeps author-typed HTML extensions untrusted", async () => {
    const host = document.createElement("div");
    host.innerHTML = [
      "\\htmlClass{math-charge-sign}{x}",
      "\\href{javascript:alert(1)}{y}",
      "\\htmlStyle{position:fixed}{z}",
      "\\htmlData{foo=bar}{w}",
    ]
      .map((latex) => `<span class="math-inline">\\(\\ce{A} ${latex}\\)</span>`)
      .join("");
    await renderMathSettled(host);
    expect(host.querySelectorAll(".math-error")).toHaveLength(0);
    expect(host.querySelectorAll(".math-charge-sign")).toHaveLength(0);
    expect(host.querySelector("a")).toBeNull();
    expect(host.querySelector("[style*='position']")).toBeNull();
    expect(host.querySelector("[data-foo]")).toBeNull();
  });

  it("thickens the marked sign with the text colour only (no opacity, no new colour)", () => {
    const css = readFileSync(path.join(import.meta.dirname, "../math-render.css"), "utf8");
    const rule = /\.katex \.math-charge-sign\s*\{([^}]*)\}/.exec(css)?.[1] ?? "";
    // Nét tối thiểu 0,5px để dấu ở cỡ chỉ số rất nhỏ (điều kiện trên mũi tên) vẫn đậm (UNI-2878).
    expect(rule).toMatch(/-webkit-text-stroke:\s*max\([\d.]+em, 0\.5px\) currentColor;/);
    expect(rule).not.toMatch(/opacity|color:/);
  });
});

/** `renderMath` chờ mhchem nạp động rồi mới dựng lại, chỉ khi phần tử còn gắn trong DOM. */
async function renderMathSettled(host: HTMLElement) {
  document.body.append(host);
  renderMath(host);
  for (let i = 0; i < 1000 && host.querySelector("[aria-busy='true']"); i++) {
    await new Promise((resolve) => setTimeout(resolve, 5));
  }
  host.remove();
}

describe("charge signs across the formula corpus", () => {
  const formulas = readJson<FormulasFile>("formulas.json");
  const htmlByIndex = new Map<number, string>();

  beforeAll(async () => {
    const originalWarn = console.warn;
    console.warn = () => {};
    try {
      for (const [index, entry] of formulas.entries.entries()) {
        if (!entry.katexRenders) continue;
        htmlByIndex.set(index, (await evaluateFormulaWithRenderMath(entry.latex, entry.display)).renderedHtml);
      }
    } finally {
      console.warn = originalWarn;
    }
  }, 300_000);

  const sheetEntries = () =>
    formulas.entries.flatMap((entry, index) => (entry.sheetKey === null ? [] : [{ entry, html: htmlByIndex.get(index)! }]));

  it("bolds 210 signs on 99 sheet keys, all of them marked by the UNI-2878 selector on 131 keys (AC-2)", () => {
    let boldKeys = 0;
    let boldSigns = 0;
    let legacyKeys = 0;
    const outsideLegacy: string[] = [];
    for (const { entry, html } of sheetEntries()) {
      const legacy = visibleSignNodes(asLegacy(entry.latex, html)).map((node) => node.classList.contains("math-charge-sign"));
      const current = visibleSignNodes(parsed(html)).map((node) => node.classList.contains("math-charge-sign"));
      const bold = current.filter(Boolean).length;
      if (bold > 0) boldKeys++;
      boldSigns += bold;
      if (legacy.some(Boolean)) legacyKeys++;
      if (current.some((isBold, i) => isBold && !legacy[i])) outsideLegacy.push(entry.sheetKey!);
    }
    expect({ boldKeys, boldSigns, legacyKeys, outsideLegacy }).toEqual({
      boldKeys: 99,
      boldSigns: 210,
      legacyKeys: 131,
      outsideLegacy: [],
    });
  });

  it("changes rendered HTML only in the math-charge-sign class: 38 sheet keys, 25 of them without \\ce (AC-3)", () => {
    const changed: { sheetKey: string; ce: boolean; pu: boolean }[] = [];
    for (const { entry, html } of sheetEntries()) {
      if (parsed(html).innerHTML === asLegacy(entry.latex, html).innerHTML) continue;
      changed.push({
        sheetKey: entry.sheetKey!,
        ce: /\\ce(?![A-Za-z])/.test(entry.latex),
        pu: /\\pu(?![A-Za-z])/.test(entry.latex),
      });
    }
    expect(changed).toHaveLength(38);
    expect(changed.filter((item) => !item.ce)).toHaveLength(25);
    expect(changed.every((item) => item.ce || item.pu)).toBe(true);
    for (const { entry, html } of sheetEntries()) {
      if (!/\\ce(?![A-Za-z])/.test(entry.latex)) expect(html).not.toContain("math-charge-sign");
    }
  });

  it("lists every visible + and − of every case at its code-point index in glyphs (B1)", () => {
    const mismatched = readJson<ChargeSignCasesFile>("charge-sign-cases.json").cases.filter((item) => {
      const glyphs = [...item.glyphs];
      const signCount = glyphs.filter((char) => char === "+" || char === "−").length;
      return signCount !== item.signs.length || item.signs.some((sign) => glyphs[sign.glyphIndex] !== sign.char);
    });
    expect(mismatched.map((item) => item.id)).toEqual([]);
  });

  it("describes script row, size and arrow label of the R-1 signs (B1)", () => {
    const byId = new Map(readJson<ChargeSignCasesFile>("charge-sign-cases.json").cases.map((item) => [item.id, item]));
    expect(byId.get("R1-2-1")).toMatchObject({
      glyphs: "AH+B",
      signs: [{ char: "+", bold: true, glyphIndex: 2, script: "sup", size: "scriptscript", inArrowLabel: "above" }],
    });
    expect(byId.get("R1-3-1")).toMatchObject({
      glyphs: "90227Th+",
      signs: [{ char: "+", bold: true, glyphIndex: 7, script: "sup", size: "script", inArrowLabel: null }],
    });
    expect(byId.get("R1-4-1")).toMatchObject({
      glyphs: "−10n−",
      signs: [
        { char: "−", bold: false, glyphIndex: 0, script: "sub", size: "script", inArrowLabel: null },
        { char: "−", bold: true, glyphIndex: 4, script: "sup", size: "script", inArrowLabel: null },
      ],
    });
    expect(byId.get("R1-9-2")?.signs).toEqual([
      { char: "−", bold: false, glyphIndex: 4, script: "sub", size: "scriptscript", inArrowLabel: "below" },
    ]);
  });

  it("keeps charge-sign-cases.json in sync with the web implementation (AC-9)", async () => {
    const file = readJson<ChargeSignCasesFile>("charge-sign-cases.json");
    const computed = await collectChargeSignCases(formulas.entries);
    expect(computed.cases.filter((item) => item.id.startsWith("F-"))).toHaveLength(845);
    expect(file).toEqual(computed);
  }, 300_000);
});
