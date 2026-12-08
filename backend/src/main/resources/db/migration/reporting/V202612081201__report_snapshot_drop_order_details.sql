-- Báo cáo không còn đường chi tiết đơn hàng; bỏ cờ và bảng dòng đơn không ai đọc.
DROP TABLE reporting.applied_order_line;
ALTER TABLE reporting.applied_snapshot DROP COLUMN has_order_details;
