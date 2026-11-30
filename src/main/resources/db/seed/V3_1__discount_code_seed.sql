INSERT INTO discount_codes
(id, code, mode, value, min_subtotal, max_discount, starts_at, ends_at, usage_limit, used_count,
 member_only, active, created_by_id, version, created_at, updated_at)
SELECT md5('restosphere:seed:discount-code:' || c.code)::uuid, c.code, c.mode, c.value, c.min_subtotal,
       c.max_discount, c.starts_at, c.ends_at, c.usage_limit, 0, c.member_only, true,
       (SELECT id FROM employees WHERE id = md5('restosphere:demo:manager')::uuid), 0, now(), now()
FROM (VALUES
 ('GIAM10', 'PERCENT', 10, 300000, 100000, timestamptz '2026-11-30 00:00:00+07', timestamptz '2027-12-31 23:59:59+07', 100, false),
 ('GIAM50K', 'AMOUNT', 50000, 200000, NULL, timestamptz '2026-11-30 00:00:00+07', timestamptz '2027-12-31 23:59:59+07', 50, false),
 ('THANHVIEN20', 'PERCENT', 20, 0, 200000, timestamptz '2026-11-30 00:00:00+07', timestamptz '2027-12-31 23:59:59+07', NULL, true),
 ('HETHAN', 'PERCENT', 15, 0, NULL, timestamptz '2026-01-01 00:00:00+07', timestamptz '2026-06-30 23:59:59+07', NULL, false)
) AS c(code, mode, value, min_subtotal, max_discount, starts_at, ends_at, usage_limit, member_only)
ON CONFLICT DO NOTHING;
