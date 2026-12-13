INSERT INTO identity.role (id, code, code_normalized, name, description, access, is_system, status)
VALUES (
    '00000000-0000-7000-8000-000000000005',
    'GRADER',
    'grader',
    'Người chấm',
    'Vai trò chấm bài tự luận',
    1,
    true,
    1
)
ON CONFLICT (code_normalized) DO NOTHING;

INSERT INTO identity.role_permission (role_id, permission_id, granted_at)
SELECT r.id, p.id, now()
FROM identity.role r
JOIN identity.permission p ON p.code IN ('GRADING.VIEW', 'GRADING.MODIFY')
WHERE r.code_normalized = 'grader'
ON CONFLICT (role_id, permission_id) DO NOTHING;
