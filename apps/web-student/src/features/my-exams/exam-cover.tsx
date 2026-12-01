import { useState } from "react";
import type { MyExamCardData } from "./api";

const diagrams = [
  <g key="orbits" transform="translate(51 78)">
    <ellipse rx="31" ry="11" transform="rotate(-25)" />
    <ellipse rx="31" ry="11" transform="rotate(33)" />
    <ellipse rx="12" ry="27" />
  </g>,
  <path key="triangle" d="m19 94 34-38 30 39H19Zm34-38-7 39M30 82l39-8m-30-5 22 26" />,
  <path key="curve" d="M17 86h68M39 103V54M17 96c16 0 16-30 30-26s16 25 37 0" />,
  <path key="plot" d="M15 96h71M22 91V78h8v13zm16 0V67h8v24zm16 0V72h8v19zm16 0V58h8v33z" />,
];

export function ExamCover({ card }: { card: MyExamCardData }) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const ink = Array.from(card.code).reduce((sum, ch) => sum + ch.charCodeAt(0), 0) % diagrams.length;
  return (
    <div aria-hidden className="workspace-cover shadow-xs" data-ink={ink}>
      {card.coverUrl && failedUrl !== card.coverUrl ? (
        // eslint-disable-next-line @next/next/no-img-element -- authenticated same-origin cover, with an illustrated fallback.
        <img alt="" loading="lazy" src={card.coverUrl} onError={() => setFailedUrl(card.coverUrl ?? null)} />
      ) : (
        <svg viewBox="0 0 100 125" focusable="false">
          <g fill="none" stroke="currentColor">
            <path opacity=".3" d="M6 2v120M14 13h72m-72 92h72" />
            {diagrams[ink]}
          </g>
          <g fill="currentColor" fontFamily="inherit">
            <text x="14" y="26" fontSize="7" letterSpacing="1.1">
              THI 360
            </text>
            <text x="13" y="46" fontWeight="700" fontSize={card.examKind.code.length > 5 ? 16 : 21}>
              {card.examKind.code}
            </text>
            <text x="14" y="116" fontSize="7">
              {card.format}
            </text>
          </g>
        </svg>
      )}
    </div>
  );
}
