"use client";

import { focusToObjectPosition } from "@thi360/ui";
import { useState } from "react";
import type { MyExamCardData } from "./api";

const HATCHING = Array.from({ length: 18 }, (_, index) => `M${-160 + index * 28} 190l210 -200`).join(" ");

const DIAGRAMS = [
  <g key="orbits" transform="translate(238 108)">
    <ellipse rx="50" ry="18" transform="rotate(-25)" />
    <ellipse rx="50" ry="18" transform="rotate(33)" />
    <ellipse rx="18" ry="44" />
  </g>,
  <path key="triangle" d="M188 148 242 62 290 148H188Zm54-86-12 86m-24-28 62-12m-48-8 36 44" />,
  <path key="curve" d="M180 124h114M216 156V62M180 142c24 0 26-50 48-44s26 42 66 0" />,
  <path key="plot" d="M178 148h118M190 140v-22h14v22zm26 0V98h14v42zm26 0v-32h14v32zm26 0V82h14v58z" />,
];

function examCodeFontSize(code: string): number {
  if (code.length <= 4) return 44;
  if (code.length <= 6) return 34;
  return Math.max(20, Math.floor(185 / code.length));
}

export function ExamCover({ card }: { card: MyExamCardData }) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const src = card.coverUrl?.trim() ?? "";
  const ink = Array.from(card.code).reduce((sum, ch) => sum + ch.charCodeAt(0), 0) % DIAGRAMS.length;
  const examCode = card.examKind.code.trim().toUpperCase();

  return (
    <div aria-hidden="true" className="workspace-cover" data-ink={ink}>
      {src && failedUrl !== src ? (
        // eslint-disable-next-line @next/next/no-img-element -- authenticated same-origin cover, with an illustrated fallback.
        <img
          ref={(img) => {
            if (img?.complete && img.naturalWidth === 0) setFailedUrl(src);
          }}
          alt=""
          width={640}
          height={360}
          style={{ objectPosition: focusToObjectPosition(card.coverFocus) }}
          loading="lazy"
          decoding="async"
          src={src}
          onError={() => setFailedUrl(src)}
        />
      ) : (
        <svg viewBox="0 0 320 180" preserveAspectRatio="xMidYMid slice" focusable="false">
          <path d={HATCHING} fill="none" stroke="currentColor" strokeWidth="1.2" opacity=".08" />
          <g fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round">
            <path opacity=".24" d="M12 16v148M24 128h112" />
            <g opacity=".82">{DIAGRAMS[ink]}</g>
          </g>
          <g fill="currentColor" fontFamily="inherit">
            <text x="24" y="42" fontSize="10" fontWeight="600" letterSpacing="1.8">
              THI360
            </text>
            <text x="24" y="102" fontWeight="700" letterSpacing="-1" fontSize={examCodeFontSize(examCode)}>
              {examCode}
            </text>
          </g>
        </svg>
      )}
    </div>
  );
}
