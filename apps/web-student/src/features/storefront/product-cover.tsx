"use client";

import { focusToObjectPosition } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useState, type ReactNode } from "react";
import { isBundleProduct } from "./format";
import styles from "./product-cover.module.css";
import type { FocusPoint, ProductCard } from "./types";

type CoverProduct = Pick<ProductCard, "examKind" | "format" | "productType"> & {
  coverUrl?: string | null;
  coverFocus?: FocusPoint | null;
};

const inks = {
  deep: ["var(--art-deep)", "var(--art-paper)"],
  gold: ["var(--art-glow)", "var(--art-ink)"],
  soft: ["var(--art-soft)", "var(--art-ink)"],
  umber: ["var(--art-umber)", "var(--art-paper)"],
  light: ["var(--art-light)", "var(--art-umber)"],
} as const;

type Motif = "orbit" | "plates" | "waves";
const examPrints = {
  HSA: ["orbit", inks.deep],
  QDA: ["plates", inks.gold],
  THPTQG: ["waves", inks.soft],
  "HSA/PART": ["orbit", inks.umber],
  BCA: ["plates", inks.light],
  VACT: ["waves", inks.deep],
  SPT: ["orbit", inks.gold],
  SP2E: ["plates", inks.soft],
  HSCA: ["waves", inks.umber],
  VSAT: ["orbit", inks.light],
  TSA: ["plates", inks.umber],
} as const satisfies Record<string, readonly [Motif, readonly [string, string]]>;

const prints = { ...examPrints, DEFAULT: ["orbit", inks.deep], BUNDLE: ["plates", inks.deep] } as const;

function hasExamPrint(key: string): key is keyof typeof examPrints {
  return Object.hasOwn(examPrints, key);
}

function printFor(product: CoverProduct): keyof typeof prints {
  if (isBundleProduct(product)) return "BUNDLE";
  const kind = product.examKind.code.trim().toUpperCase();
  const kindAndFormat = `${kind}/${product.format.trim().toUpperCase()}`;
  if (hasExamPrint(kindAndFormat)) return kindAndFormat;
  return hasExamPrint(kind) ? kind : "DEFAULT";
}

const hatching = Array.from({ length: 37 }, (_, n) => `M${-370 + n * 28} 360l420 -360`).join(" ");
const motifs: Record<Motif, ReactNode> = {
  orbit: (
    <>
      {Array.from({ length: 11 }, (_, n) => (
        <ellipse key={n} cx="70" cy="65" rx={8 + n * 4.25} ry="49" transform="rotate(-24 70 65)" />
      ))}
      <ellipse cx="70" cy="65" rx="66" ry="18" transform="rotate(-29 70 65)" />
    </>
  ),
  plates: Array.from({ length: 13 }, (_, n) => (
    <path key={n} d={`m7 ${64 + n * 2.5} 48 -45 60 22 -48 45z`} />
  )),
  waves: Array.from({ length: 16 }, (_, n) => (
    <path key={n} d={`M-3 ${27 + n * 4} C42 ${100 - n} 57 ${69 - n * 3} 84 ${25 + n * 0.5} S140 ${68 + n * 3} 147 ${19 + n * 3}`} />
  )),
};

function PrintedCover({ product }: { product: CoverProduct }) {
  const t = useTranslations("storefront");
  const preset = printFor(product);
  const [motif, [stock, ink]] = prints[preset];
  const label = preset === "BUNDLE" ? t("format.BUNDLE")
    : preset === "DEFAULT" ? t("cover.exam")
    : product.examKind.code.trim().toUpperCase();
  const wide = label.length > 5;
  return (
    <svg viewBox="0 0 640 360" preserveAspectRatio="xMidYMid slice" focusable="false" data-cover-preset={preset}>
      <rect width="640" height="360" fill={stock} />
      <path d={hatching} stroke="var(--art-paper)" strokeWidth="2.2" opacity=".047" />
      <g transform={wide ? "translate(394 44) scale(1.83)" : "translate(323 31) scale(2.15)"}>
        <g className={wide ? styles.wideEtch : styles.etch} stroke={ink} strokeWidth=".95" fill="none" opacity=".83">
          {motifs[motif]}
        </g>
      </g>
      <text x="34" y="207" fontSize={wide ? Math.min(72, 580 / label.length) : 87}
        fontWeight="700" letterSpacing="-4" fill={ink}>
        {label}
      </text>
    </svg>
  );
}

function UploadedCover({
  src,
  focus,
  eager,
  fallback,
}: {
  src: string;
  focus?: FocusPoint | null;
  eager: boolean;
  fallback: ReactNode;
}) {
  const [failed, setFailed] = useState(false);
  if (failed) return fallback;
  // The public same-origin asset proxy serves the admin upload; keep its original URL.
  return (
    // eslint-disable-next-line @next/next/no-img-element
    <img
      ref={(img) => {
        if (img?.complete && img.naturalWidth === 0) setFailed(true);
      }}
      src={src}
      alt=""
      width={640}
      height={360}
      style={{ objectPosition: focusToObjectPosition(focus) }}
      loading={eager ? "eager" : "lazy"}
      decoding="async"
      onError={() => setFailed(true)}
    />
  );
}

/** Both the catalog and the detail page decorate an already named product. */
export function ProductCover({ product, detail = false }: { product: CoverProduct; detail?: boolean }) {
  const src = product.coverUrl?.trim();
  const print = <PrintedCover product={product} />;
  return (
    <div aria-hidden="true" className={detail ? styles.detailCover : styles.cardCover}>
      {src ? <UploadedCover key={src} src={src} focus={product.coverFocus} eager={detail} fallback={print} /> : print}
    </div>
  );
}
