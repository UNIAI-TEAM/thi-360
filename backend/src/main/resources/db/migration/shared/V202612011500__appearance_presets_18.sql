-- UNI-2966: 9 bộ phối màu cũ thay bằng 18 bộ mới. Cấu hình đang lưu một mã cũ chuyển về bộ mặc định ocean-balanced,
-- giữ chế độ sáng/tối và màu Tự tùy chỉnh đã lưu; tăng version để ETag đổi. Không ghi nhật ký kiểm toán (D-58 Q4).
-- Chạy lại không đổi gì vì chỉ chạm hàng còn mã cũ.
UPDATE shared.system_setting
SET value = jsonb_set(value, '{palette,presetId}', '"ocean-balanced"'),
    version = version + 1,
    updated_at = now(),
    updated_by = NULL
WHERE key = 'appearance'
  AND value #>> '{palette,presetId}' IN (
      'thi360-green',
      'emerald-gold',
      'charcoal-teal',
      'navy-teal',
      'blue-silver',
      'sky-orange',
      'indigo-amber',
      'indigo-coral',
      'slate-crimson'
  );
