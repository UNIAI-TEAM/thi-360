-- Paid-day ranges span fulfilled and refunded orders; the PAID-state index cannot serve these reads.
CREATE INDEX idx_order_receipt_time ON commerce.purchase_order (paid_at) WHERE paid_at IS NOT NULL AND amount_due_vnd > 0;
