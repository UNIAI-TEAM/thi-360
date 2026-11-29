import { scriptRowOf, isInPhantom, visibleSigns } from "../../math-render";
import { evaluateFormulaWithRenderMath } from "./render";
import type { FormulaEntry } from "./types";

/** Công thức của bảng R-1 (`docs/specs/2026-11-29-dau-dien-tich-dam.md`), theo dòng 1..11. */
export const R1_TABLE: readonly (readonly string[])[] = [
  ["\\ce{Na+}", "\\ce{Fe^3+}", "\\ce{SO4^2-}", "\\ce{e-}"],
  ["\\ce{A ->[H+] B}"],
  ["\\ce{^{227}_{90}Th+}"],
  ["\\ce{^0_-1n-}", "\\ce{^{0}_{-1}e}"],
  ["E^\\circ_{\\ce{Cu^2+/Cu}}"],
  ["\\ce{H^{\\delta+}-Cl^{\\delta-}}", "\\ce{H3N+-CH2-COO-}", "\\ce{Cu^2+ + 2OH− -> Cu(OH)2}"],
  ["\\pu{1.6e-19 C}", "\\pu{10^-3 mol}", "\\pu{0,082 L atm mol-1 K-1}"],
  ["\\ce{H+} + 10^{-3}", "\\ce{H+}\\ x_{-1}"],
  ["\\ce{A_{-1}}", "\\ce{A <=>[$k_1$][$k_{-1}$] B}"],
  ["\\ce{\\overset{+2}{Fe}}", "\\ce{CH3-\\overset{+}{C}H-CH3}"],
  ["\\ce{$x^{-1}$}", "\\ce{\\pu{10^{-3} mol}}"],
];

export interface ChargeSign {
  char: "+" | "−";
  bold: boolean;
  glyphIndex: number;
  script: "sup" | "sub" | "main";
  size: "text" | "script" | "scriptscript";
  inArrowLabel: "above" | "below" | null;
}

export interface ChargeSignCase {
  id: string;
  latex: string;
  display: boolean;
  glyphs: string;
  signs: ChargeSign[];
}

export interface ChargeSignCasesFile {
  version: 1;
  cases: ChargeSignCase[];
}

const CE_COMMAND = /\\ce(?![A-Za-z])/;
const INVISIBLE_CHAR = /[\s​]/u;

/** Cỡ chữ của mức chỉ số theo lớp `sizeN` trong cùng của KaTeX (cỡ thường là `size6`). */
function sizeOf(node: Element): ChargeSign["size"] {
  const size = Number(/(?:^|\s)size(\d+)(?:\s|$)/.exec(node.closest(".katex-sizing")?.className ?? "")?.[1] ?? 6);
  return size >= 6 ? "text" : size >= 3 ? "script" : "scriptscript";
}

/** Nhãn gần nhất của mũi tên `\xrightarrow` bao dấu; nhãn nằm trên đường cơ sở (`-top` lớn hơn `pstrut`) là nhãn trên. */
function arrowLabelOf(node: Element): ChargeSign["inArrowLabel"] {
  const pad = node.closest(".x-arrow-pad");
  if (!pad) return null;
  const row = pad.parentElement as HTMLElement;
  const top = Number.parseFloat(row.style.top);
  const pstrut = Number.parseFloat(row.querySelector<HTMLElement>(":scope > .pstrut")?.style.height ?? "");
  return -top > pstrut ? "above" : "below";
}

/** Đọc các glyph thấy được và mọi dấu `+`/`−` từ HTML do `renderMath` dựng; `bold` là lớp `math-charge-sign` của web. */
export function describeChargeSigns(renderedHtml: string): Pick<ChargeSignCase, "glyphs" | "signs"> {
  const holder = document.createElement("div");
  holder.innerHTML = renderedHtml;
  const signNodes = new Set<Element>(visibleSigns(holder));
  const glyphs: string[] = [];
  const signs: ChargeSign[] = [];
  const walker = document.createTreeWalker(holder, NodeFilter.SHOW_TEXT);
  while (walker.nextNode()) {
    const text = walker.currentNode as Text;
    const parent = text.parentElement!;
    if (!parent.closest(".katex-html") || isInPhantom(parent)) continue;
    if (signNodes.has(parent)) {
      const script = scriptRowOf(parent);
      signs.push({
        char: parent.textContent === "+" ? "+" : "−",
        bold: parent.classList.contains("math-charge-sign"),
        glyphIndex: glyphs.length,
        script: script.row,
        size: sizeOf(parent),
        inArrowLabel: arrowLabelOf(parent),
      });
    }
    for (const char of text.data) {
      if (!INVISIBLE_CHAR.test(char)) glyphs.push(char);
    }
  }
  return { glyphs: glyphs.join(""), signs };
}

/**
 * Ca dấu điện tích cho hai app (`contracts/mobile/rich-text/charge-sign-cases.json`): mọi mục dựng được có `\ce` của
 * `formulas.json` (`F-<chỉ số>`) và mọi công thức của bảng R-1 (`R1-<dòng>-<n>`), dựng bằng chính `renderMath` của web.
 */
export async function collectChargeSignCases(entries: readonly FormulaEntry[]): Promise<ChargeSignCasesFile> {
  const sources: { id: string; latex: string; display: boolean }[] = [];
  entries.forEach((entry, index) => {
    if (entry.katexRenders && CE_COMMAND.test(entry.latex)) {
      sources.push({ id: `F-${index}`, latex: entry.latex, display: entry.display === "block" });
    }
  });
  R1_TABLE.forEach((row, rowIndex) => {
    row.forEach((latex, n) => sources.push({ id: `R1-${rowIndex + 1}-${n + 1}`, latex, display: false }));
  });

  const cases: ChargeSignCase[] = [];
  for (const source of sources) {
    const { renderedHtml } = await evaluateFormulaWithRenderMath(source.latex, source.display ? "block" : "inline");
    cases.push({ ...source, ...describeChargeSigns(renderedHtml) });
  }
  return { version: 1, cases };
}
