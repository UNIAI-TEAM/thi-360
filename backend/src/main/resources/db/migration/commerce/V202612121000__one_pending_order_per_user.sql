-- UNI-3234 (T5): Một đơn chờ thanh toán cho mỗi học viên (R-4, B1.1).
-- Gộp các đơn PENDING_PAYMENT trùng học viên (giữ đơn mới nhất theo created_at DESC, id DESC),
-- nhả lượt giữ RESERVED và ghi lịch sử trước khi thay chỉ mục duy nhất.

WITH ranked AS (
    SELECT
        id,
        user_id,
        ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY created_at DESC, id DESC) AS rn,
        FIRST_VALUE(id) OVER (PARTITION BY user_id ORDER BY created_at DESC, id DESC) AS keeper_id
    FROM commerce.purchase_order
    WHERE state = 'PENDING_PAYMENT'
),
demoted AS (
    SELECT id AS old_order_id, keeper_id
    FROM ranked
    WHERE rn > 1
),
updated_orders AS (
    UPDATE commerce.purchase_order o
    SET state = 'REPLACED',
        replaced_by_order_id = d.keeper_id,
        updated_at = now()
    FROM demoted d
    WHERE o.id = d.old_order_id
    RETURNING o.id AS old_order_id
),
inserted_history AS (
    INSERT INTO commerce.order_history (id, order_id, from_state, to_state, actor, reason, at)
    SELECT
        gen_random_uuid(),
        u.old_order_id,
        'PENDING_PAYMENT',
        'REPLACED',
        'SYSTEM',
        'MIGRATION_ONE_PENDING_PER_USER',
        now()
    FROM updated_orders u
    RETURNING id
),
released_redemptions AS (
    UPDATE commerce.promotion_redemption r
    SET state = 'RELEASED',
        updated_at = now()
    FROM updated_orders u
    WHERE r.order_id = u.old_order_id
      AND r.state = 'RESERVED'
    RETURNING r.promotion_id
),
release_counts AS (
    SELECT promotion_id, COUNT(*)::integer AS released_count
    FROM released_redemptions
    GROUP BY promotion_id
)
UPDATE commerce.promotion p
SET used_count = GREATEST(0, p.used_count - rc.released_count),
    updated_at = now()
FROM release_counts rc
WHERE p.id = rc.promotion_id;

DROP INDEX IF EXISTS commerce.uq_purchase_order_pending_user_product;

CREATE UNIQUE INDEX uq_purchase_order_pending_user
    ON commerce.purchase_order (user_id)
    WHERE state = 'PENDING_PAYMENT';
