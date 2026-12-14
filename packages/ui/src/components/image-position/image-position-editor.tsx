"use client";

import { lazy, Suspense, useRef, useState } from "react";
import type { ImagePositionEditorBodyProps } from "./image-position-editor-body";

export type ImagePositionEditorProps = Omit<
  ImagePositionEditorBodyProps,
  "open" | "returnFocusTo"
> & {
  open?: boolean;
};

const LazyEditorBody = lazy(() => import("./image-position-editor-body"));

export function ImagePositionEditor({ open = true, ...rest }: ImagePositionEditorProps) {
  const openerRef = useRef<HTMLElement | null>(null);
  const [wasOpen, setWasOpen] = useState(false);

  if (open && !wasOpen) {
    setWasOpen(true);
    if (typeof document !== "undefined" && document.activeElement instanceof HTMLElement) {
      openerRef.current = document.activeElement;
    }
  } else if (!open && wasOpen) {
    setWasOpen(false);
  }

  if (!open) return null;

  return (
    <Suspense fallback={null}>
      <LazyEditorBody open={open} returnFocusTo={openerRef.current} {...rest} />
    </Suspense>
  );
}
