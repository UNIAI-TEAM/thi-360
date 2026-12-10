"use client";

import Link from "next/link";
import type { ComponentProps } from "react";
import { useListReturnHref } from "@/lib/list-return";

/**
 * Client-side Link wrapper that resolves its `href` to the last saved filtered URL for `listPath`.
 * Allows Server Component detail views to preserve list return URLs without becoming client bundles.
 */
export function ListReturnLink({
  listPath,
  ...props
}: Omit<ComponentProps<typeof Link>, "href"> & { listPath: string }) {
  const href = useListReturnHref(listPath);
  return <Link {...props} href={href} />;
}
