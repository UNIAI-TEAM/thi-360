"use client";

import { cn } from "@thi360/ui";
import { useState, type ReactNode } from "react";

export interface StepTransitionProps {
  /** Khóa duy nhất của bước hiện tại (dùng làm React `key` để kích hoạt hiệu ứng vào khi đổi bước). */
  stepKey: string | number;
  /** Chỉ số thứ tự bước (tăng = đi tới từ phải 8px; giảm = lùi về từ trái 8px). */
  stepIndex: number;
  className?: string;
  children: ReactNode;
}

type Direction = "none" | "forward" | "backward";

/**
 * Chuyển bước theo hướng cho các luồng nhiều bước (Trình tạo đề, Nhập câu hỏi, Cấp tài khoản hàng loạt,
 * Nhập Excel danh mục):
 * - Không chạy khi tải lần đầu (`direction === "none"`).
 * - Bước tới (`stepIndex > prev`): hiện dần + dịch từ phải 8px theo `smooth`.
 * - Bước lùi (`stepIndex < prev`): hiện dần + dịch từ trái 8px theo `smooth`.
 * - Giảm chuyển động: chỉ hiện dần 150ms (khai báo ở `globals.css`).
 */
export function StepTransition({ stepKey, stepIndex, className, children }: StepTransitionProps) {
  const [prev, setPrev] = useState({ key: stepKey, index: stepIndex });
  const [direction, setDirection] = useState<Direction>("none");

  if (stepKey !== prev.key || stepIndex !== prev.index) {
    const nextDirection: Direction =
      stepIndex > prev.index ? "forward" : stepIndex < prev.index ? "backward" : "forward";
    setPrev({ key: stepKey, index: stepIndex });
    setDirection(nextDirection);
  }

  return (
    <div
      key={stepKey}
      data-step-direction={direction}
      className={cn(
        direction === "forward" && "admin-step-in-forward",
        direction === "backward" && "admin-step-in-backward",
        className,
      )}
    >
      {children}
    </div>
  );
}
