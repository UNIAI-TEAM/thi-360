"use client";

import { useRouter } from "next/navigation";
import { useCallback } from "react";

/**
 * Chuyển trang từ code (sau khi gọi API xong): đích cùng origin đi bằng router của Next, không tải lại cả trang (SPA);
 * đích khác origin (cổng thanh toán, trang quản trị) mới chuyển hẳn bằng `location.assign` (UNI-3172).
 */
export function useAppNavigate(): (url: string) => void {
  const router = useRouter();
  return useCallback(
    (url: string) => {
      const target = new URL(url, window.location.href);
      if (target.origin === window.location.origin) router.push(`${target.pathname}${target.search}${target.hash}`);
      else window.location.assign(target.href);
    },
    [router],
  );
}
