import type { useSortable } from "@dnd-kit/sortable";
import { MOTION_DURATION_SPRING_SMOOTH_MS } from "@thi360/ui";

/** Chuyển động dồn chỗ theo lò xo `smooth` cho `@dnd-kit/sortable` (giảm chuyển động truyền `null`). */
export const SORTABLE_SMOOTH_TRANSITION: NonNullable<Parameters<typeof useSortable>[0]["transition"]> = {
  duration: MOTION_DURATION_SPRING_SMOOTH_MS,
  easing: "var(--ease-spring-smooth)",
};
