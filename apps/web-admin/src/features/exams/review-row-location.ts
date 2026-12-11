import { findBlockContext } from "./check";
import { examTabHref, isFromReview, REVIEW_ROW_PARAM } from "./editor-tabs";
import type { CheckIssue } from "./review-types";
import { childPositionField, isTsaTargetField, ROW_TARGET_EVENT, toolbarScrollMargin } from "./subject-forms/navigation";
import type { ExamPart } from "./types";

export function reviewRowHref(examId: string, issue: CheckIssue, parts: readonly ExamPart[]): string | null {
  const blockId = issue.blockId ?? issue.blockIds?.[0];
  const params = new URLSearchParams();
  if (issue.rowId && issue.sectionId) {
    // Lỗi dòng bảng chuyên đề của bản TSA lưu theo cách cũ (UNI-3060): môn mở bằng thiết lập đầy đủ, không có ô của dòng để tới.
    params.set("section", issue.sectionId);
  } else if (blockId) {
    const parent = findBlockContext({ parts }, blockId);
    const sectionId = issue.sectionId ?? parent?.section?.id;
    if (sectionId) params.set("section", sectionId);
    const partId = issue.partId ?? parent?.part.id;
    const optionId = issue.optionId ?? parent?.optionId;
    if (!parent?.section && optionId && partId) {
      params.set("part", partId);
      params.set("option", optionId);
    }
    params.set(REVIEW_ROW_PARAM, blockId);
    if (issue.childPosition) params.set("field", childPositionField(issue.childPosition));
  } else {
    return null;
  }
  return `${examTabHref(examId, "structure")}?${params}`;
}

export interface ReviewRowLocation { row: string | null; field: string | null }

export function readReviewRow(params: URLSearchParams): ReviewRowLocation | null {
  if (!isFromReview(params)) return null;
  const row = params.get(REVIEW_ROW_PARAM);
  const field = params.get("field");
  return row ? { row, field: isTsaTargetField(field) ? field : null } : null;
}

/** Sau khi vùng soạn đã vẽ: dùng ID trong cấu trúc, không dùng nội dung câu báo lỗi hoặc chỉ số DOM. */
export function revealReviewRow(
  panel: HTMLElement, toolbar: HTMLElement | null, location: ReviewRowLocation, missing: () => void,
): () => void {
  const controller = new AbortController();
  const { signal } = controller;
  let highlight: HTMLElement | null = null;
  let timer: number | undefined;
  let observer: MutationObserver | undefined;
  const clear = () => {
    controller.abort();
    observer?.disconnect();
    window.clearTimeout(timer);
    highlight?.removeAttribute("data-review-highlight");
  };
  const show = (el: HTMLElement) => {
    // Ô có thể nằm trong bảng cuộn hoặc trong nhóm đang thu gọn.
    for (let fold = el.closest("details"); fold; fold = fold.parentElement?.closest("details") ?? null) fold.open = true;
    highlight = el;
    el.setAttribute("data-review-highlight", "");
    const control = location.field ? el.querySelector<HTMLElement>("input:not(:disabled), button:not(:disabled), select:not(:disabled)") ?? el : el;
    if (control === el && el.tabIndex < 0) el.tabIndex = -1;
    control.focus({ preventScroll: true });
    const margin = control.style.scrollMarginTop;
    control.style.scrollMarginTop = `${toolbarScrollMargin(toolbar)}px`;
    control.scrollIntoView({ block: "center", inline: "nearest", behavior: "instant" });
    control.style.scrollMarginTop = margin;
    timer = window.setTimeout(clear, 3500);
    document.addEventListener("pointerdown", clear, { capture: true, signal });
    document.addEventListener("keydown", clear, { capture: true, signal });
  };
  const frame = requestAnimationFrame(() => {
    const key = CSS.escape(location.row ?? "");
    const row = panel.querySelector<HTMLElement>(`[data-form-row="${key}"], [data-matrix-row="${key}"]`);
    if (!location.field) { if (row) show(row); else missing(); return; }
    const selector = `[data-form-field="${CSS.escape(location.field)}"]`;
    if (!location.row) {
      const cell = panel.querySelector<HTMLElement>(selector);
      if (cell) show(cell); else missing();
      return;
    }
    if (!row) { missing(); return; }
    // Các vị trí con chỉ được vẽ khi mở dòng chùm. Chờ đúng lần mount đó, không dựa vào độ trễ mạng.
    const inEditor = () => {
      const editor = panel.querySelector<HTMLElement>(`[data-form-row-editor="${key}"]`);
      if (!editor) return false;
      observer?.disconnect();
      const field = editor.querySelector<HTMLElement>(selector);
      if (field) show(field); else missing();
      return true;
    };
    if (inEditor()) return;
    observer = new MutationObserver(inEditor);
    observer.observe(panel, { childList: true, subtree: true });
    if (row.dispatchEvent(new CustomEvent(ROW_TARGET_EVENT, {
      bubbles: true, cancelable: true, detail: { blockId: location.row, field: location.field },
    }))) {
      observer.disconnect();
      show(row);
    }
  });
  return () => { cancelAnimationFrame(frame); clear(); };
}
