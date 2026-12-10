"use client";

import { useEffect, useMemo, useRef, useSyncExternalStore } from "react";
import { cn } from "../lib/cn";
import { annotateContentImages } from "../lib/image-ink";
import { renderMath } from "./math-render";
import { sanitizeQuestionHtml } from "./sanitize";
import "./rich-text.css";

export interface RichTextViewProps {
  /** HTML nội dung (đã lọc khi lưu); view vẫn lọc lại phòng dữ liệu cũ hoặc mock viết tay. */
  html: string;
  /** `false` coi mọi `img` là vi phạm và bỏ khỏi hiển thị (mirror hướng dẫn làm bài của bài thi). */
  allowImages?: boolean;
  /**
   * Số thứ tự hiển thị (`displayNo`) của từng câu con theo thứ tự trong câu chùm: chỗ trống thứ n
   * hiện `blankNumbers[n - 1]`, thiếu thì `blankNumbers[0] + (n - 1)`. Không truyền / rỗng: đánh 1, 2, 3…
   */
  blankNumbers?: readonly number[];
  className?: string;
}

const subscribe = () => () => {};
const clientSnapshot = () => true;
const serverSnapshot = () => false;

/** Tính số hiển thị cho chỗ trống thứ `ordinal` (1-based) từ danh sách `displayNo` của câu con. */
export function resolveBlankNumber(ordinal: number, blankNumbers?: readonly number[]): number {
  const direct = blankNumbers?.[ordinal - 1];
  if (typeof direct === "number" && Number.isInteger(direct) && direct > 0) return direct;
  const first = blankNumbers?.[0];
  if (typeof first === "number" && Number.isInteger(first) && first > 0) return first + ordinal - 1;
  return ordinal;
}

/** Chỗ trống hiện "(số) ____" theo vị trí câu con trong đề (không có danh sách thì 1, 2, 3…). */
function renderBlanks(container: HTMLElement, blankNumbers?: readonly number[]) {
  for (const span of [...container.querySelectorAll<HTMLElement>("span.blank")]) {
    const n = Number.parseInt(span.getAttribute("data-blank") ?? "", 10);
    if (!Number.isInteger(n)) continue;
    span.textContent = `(${resolveBlankNumber(n, blankNumbers)}) ____`;
  }
}

/**
 * Đoạn trích thơ `data-line-numbers="5"`: mỗi dòng (ngắt bằng `br`) thành một hàng lưới
 * `quote-line`, cột số bên trái chỉ điền ở dòng 5, 10, 15… Số đếm liên tục qua các khổ.
 */
function renderQuoteLineNumbers(container: HTMLElement) {
  for (const quote of [...container.querySelectorAll<HTMLElement>('blockquote.quote[data-line-numbers="5"]')]) {
    // Dựng một lần: effect chạy lại (StrictMode, đổi `blankNumbers`) trên DOM đã dựng không được bọc dòng lần nữa.
    if (quote.querySelector(".quote-line")) continue;
    let lineNumber = 0;
    for (const paragraph of [...quote.querySelectorAll<HTMLElement>(":scope > p:not(.figure-source)")]) {
      // Dòng thuộc về khổ hiện tại, tách tại mỗi <br>.
      const lines: Node[][] = [[]];
      for (const child of [...paragraph.childNodes]) {
        if (child.nodeType === Node.ELEMENT_NODE && (child as Element).tagName === "BR") {
          lines.push([]);
        } else {
          lines.at(-1)!.push(child);
        }
      }
      const rows = lines.map((lineNodes) => {
        lineNumber += 1;
        const row = document.createElement("span");
        row.className = "quote-line";
        const marker = document.createElement("span");
        marker.className = "quote-line-number";
        if (lineNumber % 5 === 0) marker.textContent = String(lineNumber);
        const content = document.createElement("span");
        content.className = "quote-line-text";
        content.append(...lineNodes);
        row.append(marker, content);
        return row;
      });
      paragraph.replaceChildren(...rows);
    }
  }
}

/**
 * Hiển thị HTML nội dung câu hỏi/bài thi (spec 3/5): lọc theo danh sách cho phép rồi dựng
 * công thức bằng KaTeX + mhchem, chỗ trống đánh số và số dòng của đoạn trích thơ.
 * Không dùng cho nhập liệu — xem `RichTextEditor` của web-admin.
 */
export function RichTextView({ html, allowImages = true, blankNumbers, className }: RichTextViewProps) {
  const rootRef = useRef<HTMLDivElement>(null);
  const mounted = useSyncExternalStore(subscribe, clientSnapshot, serverSnapshot);
  const sanitized = mounted ? sanitizeQuestionHtml(html, { allowImages }).html : "";
  const blankNumbersKey = blankNumbers?.join(",") ?? "";
  const resolvedBlankNumbers = useMemo(
    () => (blankNumbersKey === "" ? undefined : blankNumbersKey.split(",").map(Number)),
    [blankNumbersKey],
  );

  useEffect(() => {
    if (!rootRef.current) return;
    renderMath(rootRef.current);
    renderBlanks(rootRef.current, resolvedBlankNumbers);
    renderQuoteLineNumbers(rootRef.current);
    return annotateContentImages(rootRef.current);
  }, [sanitized, resolvedBlankNumbers]);

  // Cùng một đối tượng `__html` giữa các lần render: React 19 gán lại innerHTML nếu đối tượng mới, xóa công thức KaTeX
  // đã dựng và mọi thay đổi DOM của nơi dùng (effect bên dưới chỉ chạy lại khi `sanitized` đổi).
  const innerHtml = useMemo(() => ({ __html: sanitized }), [sanitized]);

  return <div ref={rootRef} className={cn("rich-text-body", className)} dangerouslySetInnerHTML={innerHtml} />;
}
