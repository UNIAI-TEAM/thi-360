"use client";

import { type ComponentType, lazy, Suspense, useRef, useState } from "react";
import type { ImagePositionEditorBodyProps } from "./image-position-editor-body";

export type ImagePositionEditorProps = Omit<
  ImagePositionEditorBodyProps,
  "open" | "returnFocusTo"
> & {
  open?: boolean;
  loadBody?: () => Promise<{ default: ComponentType<ImagePositionEditorBodyProps> }>;
};

const DefaultLazyEditorBody = lazy(() => import("./image-position-editor-body"));

export function ImagePositionEditor({
  open = true,
  loadBody,
  ...rest
}: ImagePositionEditorProps) {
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

  const customLoaderRef = useRef(loadBody);
  const CustomLazyRef = useRef<ComponentType<ImagePositionEditorBodyProps> | null>(null);
  if (loadBody && (customLoaderRef.current !== loadBody || !CustomLazyRef.current)) {
    customLoaderRef.current = loadBody;
    CustomLazyRef.current = lazy(loadBody);
  }

  if (!open) return null;

  const BodyComponent = loadBody && CustomLazyRef.current ? CustomLazyRef.current : DefaultLazyEditorBody;

  return (
    <Suspense fallback={null}>
      <BodyComponent open={open} returnFocusTo={openerRef.current} {...rest} />
    </Suspense>
  );
}
