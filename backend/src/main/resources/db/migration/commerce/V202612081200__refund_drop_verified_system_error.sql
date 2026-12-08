-- Lệnh hoàn giờ dựa trên quyết định đã duyệt (decision_id); cờ cũ không còn được đọc.
ALTER TABLE commerce.refund DROP COLUMN verified_system_error;
