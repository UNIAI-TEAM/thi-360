/**
 * Vòng focus nhìn thấy được cho mọi điều khiển (DESIGN.md mục 8). Màu đặc (không alpha):
 * `primary-text` đạt >= 3:1 (WCAG 1.4.11) trên nền trang, bề mặt và nền phụ ở cả hai chế độ.
 *
 * Vòng vẽ bằng `box-shadow`, mà chế độ tương phản cao của hệ điều hành (`forced-colors: active`) bỏ mọi
 * bóng đổ. Vì vậy dùng `outline-hidden` chứ không dùng `outline-none`: bình thường viền ngoài tắt, còn ở chế
 * độ đó Tailwind đặt `outline: 2px solid transparent; outline-offset: 2px` và trình duyệt tô viền trong suốt
 * bằng màu hệ thống. Không thêm `outline-none` phía sau hằng này (C-13, S-04).
 */
export const focusRing =
  "focus-visible:outline-hidden focus-visible:ring-3 focus-visible:ring-primary-text";

/**
 * Vòng focus vẽ vào trong, cho vùng tự cuộn nằm sát mép một khung cắt tràn (bảng trong thẻ `overflow-hidden`):
 * vòng ngoài của `focusRing` bị khung đó cắt mất, còn `ring-inset` là bóng đổ nằm dưới nội dung nên bị nền của
 * ô tiêu đề và dòng đang chọn che. `outline` vẽ đè lên nội dung và không bị bỏ ở chế độ tương phản cao.
 * Cùng màu và cùng độ dày với `focusRing`.
 */
export const focusRingInset =
  "focus-visible:outline-3 focus-visible:-outline-offset-3 focus-visible:outline-primary-text";

/**
 * Nền chung của ô nhập, vùng nhập và nút chọn (DESIGN.md mục 5.2). Lỗi hiển thị theo `aria-invalid`.
 *
 * Focus: viền `primary-text` kèm quầng 3px cùng màu ở 15%. Viền là dấu hiệu chính nên phải đạt >= 3:1 trên
 * bề mặt với mọi bộ màu; `primary-600` không được chỉnh theo bộ màu (2,21:1 với một bộ có sẵn ở chế độ sáng,
 * 1,2–1,8:1 với các bộ tối), còn `primary-text` thì có (S-10). Chế độ tương phản cao: `outline-hidden` như
 * `focusRing`.
 */
export const fieldBase =
  "w-full rounded-md border border-border bg-surface text-body text-text shadow-xs transition-[color,background-color,border-color,box-shadow] duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none placeholder:text-text-placeholder hover:border-border-strong focus:outline-hidden focus:border-primary-text focus:ring-3 focus:ring-primary-text/15 aria-[invalid=true]:border-danger aria-[invalid=true]:focus:ring-danger/15 disabled:cursor-not-allowed disabled:bg-subtle disabled:opacity-60";
