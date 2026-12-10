/** Chữ cái phương án theo vị trí trong `option_order` đã nhận (F22): 0 -> A, 1 -> B… */
export function optionLetter(index: number): string {
  return String.fromCharCode(65 + (index % 26));
}

/** Chữ thường cho cột phải Ghép đôi: 0 -> a, 1 -> b… */
export function matchLetter(index: number): string {
  return String.fromCharCode(97 + (index % 26));
}

/** Chữ thường cho ý Đúng/Sai: 0 -> a, 1 -> b… (cùng bộ với `matchLetter`, giữ tên theo nghĩa). */
export function statementLetter(index: number): string {
  return matchLetter(index);
}

/**
 * Xếp `items` theo `order` (danh sách id đã nhận trong lượt): mục có id trong `order` đứng theo
 * thứ tự đó trước, mục thiếu trong `order` (dữ liệu cũ, xem trước) đứng sau theo thứ tự mảng.
 * `order` thiếu hoặc rỗng: giữ nguyên.
 */
export function orderById<T extends { id: string }>(items: readonly T[], order: readonly string[] | undefined): T[] {
  if (!order || order.length === 0) return [...items];
  const position = new Map(order.map((id, index) => [id, index]));
  return [...items].sort((a, b) => {
    const pa = position.get(a.id);
    const pb = position.get(b.id);
    if (pa === undefined && pb === undefined) return items.indexOf(a) - items.indexOf(b);
    if (pa === undefined) return 1;
    if (pb === undefined) return -1;
    return pa - pb;
  });
}

/** Chữ thuần của đoạn HTML, dùng cho nhãn `option` và `aria-label` (không để HTML vào thuộc tính). */
export function htmlToText(html: string): string {
  if (!html) return "";
  if (typeof DOMParser !== "undefined") {
    const doc = new DOMParser().parseFromString(`<div>${html}</div>`, "text/html");
    for (const el of [...doc.querySelectorAll("script, style, template")]) el.remove();
    return (doc.body.textContent ?? "").replace(/\s+/g, " ").trim();
  }
  return html.replace(/<[^>]*>/g, "").replace(/\s+/g, " ").trim();
}

export {
  formatScore,
  roundScoreValue,
  SCORE_MAX_FRACTION_DIGITS,
} from "../lib/format-score";

const HTML_ESCAPES: Record<string, string> = { "&": "&amp;", "<": "&lt;", ">": "&gt;" };

/**
 * Ô nhập chữ thường của Tự luận -> HTML lưu (`answer.html`, LT 4): mỗi dòng một đoạn, ký tự đặc biệt
 * được thoát. Rỗng (chỉ khoảng trắng) lưu chuỗi rỗng để câu tính là bỏ trống (F14).
 */
export function plainTextToHtml(text: string): string {
  if (text.trim() === "") return "";
  return text
    .split("\n")
    .map((line) => `<p>${line.replace(/[&<>]/g, (ch) => HTML_ESCAPES[ch] ?? ch)}</p>`)
    .join("");
}

/** Ngược lại của `plainTextToHtml`, cho ô nhập chữ thường; HTML từ trình soạn khác thì lấy chữ theo đoạn. */
export function htmlToPlainText(html: string): string {
  if (!html) return "";
  if (!/<[a-z][^>]*>/i.test(html)) return html;
  const spaced = html.replace(/<\/(?:p|div|li|h[1-6]|blockquote)>|<br\s*\/?>/gi, (tag) => `${tag}\n`);
  let text: string;
  if (typeof DOMParser !== "undefined") {
    const doc = new DOMParser().parseFromString(`<div>${spaced}</div>`, "text/html");
    text = doc.body.textContent ?? "";
  } else {
    text = spaced
      .replace(/<[^>]*>/g, "")
      .replace(/&(?:amp|lt|gt|nbsp);/g, (entity) => ({ "&amp;": "&", "&lt;": "<", "&gt;": ">", "&nbsp;": " " })[entity] ?? entity);
  }
  return text.replace(/\n$/, "");
}

/**
 * Đề bài cần hiện riêng: bỏ trống, hoặc với CLOZE/QUESTION_SET khi `content` chỉ là bản sao của `body.passage`
 * (hợp đồng trình soạn: content = passage) thì không in lại, tránh ngữ liệu hiện hai lần.
 */
export function visibleStem(stem: string | null | undefined, passage?: string): string | null {
  if (stem == null || stem.trim() === "") return null;
  const squash = (html: string) => html.replace(/\s+/g, " ").trim();
  if (passage != null && squash(stem) === squash(passage)) return null;
  return stem;
}
