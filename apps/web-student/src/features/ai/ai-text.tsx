"use client";

import { cn } from "@thi360/ui";
import { renderMath } from "@thi360/ui/rich-text";
import { Fragment, type RefObject, useEffect, useMemo, useRef } from "react";

export type AiTextSegment =
  | { kind: "text"; value: string }
  | { kind: "math"; latex: string; displayMode: boolean; raw: string };

export function parseAiTextSegments(text: string): AiTextSegment[] {
  if (!text) return [];
  const segments: AiTextSegment[] = [];
  let cursor = 0;

  while (cursor < text.length) {
    const openInline = text.indexOf("\\(", cursor);
    const openBlock = text.indexOf("\\[", cursor);
    const index =
      openInline === -1 ? openBlock : openBlock === -1 ? openInline : Math.min(openInline, openBlock);

    if (index === -1) {
      segments.push({ kind: "text", value: text.slice(cursor) });
      break;
    }

    const displayMode = text[index + 1] === "[";
    const close = displayMode ? "\\]" : "\\)";
    const end = text.indexOf(close, index + 2);

    if (end === -1) {
      segments.push({ kind: "text", value: text.slice(cursor) });
      break;
    }

    if (index > cursor) {
      segments.push({ kind: "text", value: text.slice(cursor, index) });
    }
    segments.push({
      kind: "math",
      latex: text.slice(index + 2, end),
      displayMode,
      raw: text.slice(index, end + 2),
    });
    cursor = end + 2;
  }

  return segments;
}

export interface AiTextProps {
  text: string;
  as?: "span" | "p" | "div";
  className?: string;
}

export function AiText({ text, as = "span", className }: AiTextProps) {
  const rootRef = useRef<HTMLElement>(null);
  const segments = useMemo(() => parseAiTextSegments(text), [text]);

  useEffect(() => {
    if (!rootRef.current) return;
    renderMath(rootRef.current);
  }, [text, as]);

  const content = segments.map((segment, index) => {
    if (segment.kind === "text") {
      return <Fragment key={index}>{segment.value}</Fragment>;
    }
    return (
      <span
        key={`${index}:${segment.displayMode ? "b" : "i"}:${segment.latex}`}
        className={segment.displayMode ? "math-block block overflow-x-auto" : "math-inline"}
        data-latex={segment.latex}
      >
        {segment.raw}
      </span>
    );
  });

  const classes = cn("rich-text-body whitespace-pre-wrap wrap-break-word", className);

  if (as === "p") {
    return (
      <p ref={rootRef as RefObject<HTMLParagraphElement | null>} className={classes}>
        {content}
      </p>
    );
  }
  if (as === "div") {
    return (
      <div ref={rootRef as RefObject<HTMLDivElement | null>} className={classes}>
        {content}
      </div>
    );
  }
  return (
    <span ref={rootRef as RefObject<HTMLSpanElement | null>} className={classes}>
      {content}
    </span>
  );
}
