"use client";

import { useState } from "react";
import { cn } from "../lib/cn";

export interface UserAvatarProps {
  /** Ảnh đại diện (đường dẫn qua proxy API, cần đăng nhập); null khi chưa có ảnh. */
  src?: string | null;
  /** Chữ viết tắt hiện khi chưa có ảnh hoặc ảnh không tải được. */
  initials: string;
  /** Kích thước, nền và màu chữ của vòng tròn. */
  className?: string;
}

/** Vòng tròn ảnh đại diện ở menu tài khoản; chỉ để trang trí, tên tài khoản do nút chứa nó đọc. */
export function UserAvatar({ src, initials, className }: UserAvatarProps) {
  const [failedSrc, setFailedSrc] = useState<string | null>(null);
  const showImage = Boolean(src) && failedSrc !== src;
  return (
    <span aria-hidden className={cn("flex shrink-0 items-center justify-center overflow-hidden rounded-full", className)}>
      {showImage ? (
        <img src={src!} alt="" className="size-full object-cover" onError={() => setFailedSrc(src!)} />
      ) : (
        initials
      )}
    </span>
  );
}
