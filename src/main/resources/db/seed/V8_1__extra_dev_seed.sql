-- Dữ liệu mẫu bổ sung cho V3 (ngày nghỉ), V7 (yêu cầu ghép/tách bàn), V8 (quy tắc đặt cọc). Chỉ nạp ở profile dev.
INSERT INTO customers (id, birthday, enabled, marketing_consent, phone, full_name, email, note, created_at, updated_at)
SELECT md5('restosphere:seed:customer:' || k)::uuid, birthday, true, k % 2 = 1, phone, full_name,
       'customer' || k || '@restosphere.test', note, now(), now()
FROM (VALUES
(1, date '1990-05-12', '0911000001', 'Nguyễn Văn An', 'Khách thân thiết'),
(2, date '1995-12-03', '0911000002', 'Trần Thị Bích', 'Dị ứng hải sản vỏ cứng'),
(3, NULL::date, '0911000003', 'Lê Quốc Cường', NULL)
) AS c(k, birthday, phone, full_name, note)
ON CONFLICT DO NOTHING;

INSERT INTO closed_days (id, start_date, end_date, reason, created_at, updated_at)
SELECT md5('restosphere:seed:closed:' || k)::uuid, current_date + s, current_date + e, reason, now(), now()
FROM (VALUES
(1, 14, 14, 'Bảo trì hệ thống bếp'),
(2, 30, 32, 'Nghỉ lễ')
) AS d(k, s, e, reason)
ON CONFLICT DO NOTHING;

UPDATE restaurant_settings SET deposit_rate_percent = 30, group_guest_threshold = 10, group_deposit_amount = 2000000
WHERE id = md5('restosphere:seed:settings')::uuid;

INSERT INTO approval_requests
(id, type, status, requested_by, decided_by, target_type, target_id, reason, decision_note, payload, decided_at, created_at, updated_at)
SELECT md5('restosphere:seed:approval:' || k)::uuid, type, status, md5('restosphere:demo:' || requester)::uuid,
       CASE WHEN status = 'REJECTED' THEN md5('restosphere:demo:manager')::uuid END,
       'TABLE_SESSION', md5('restosphere:seed:session:' || session_no)::uuid, reason,
       CASE WHEN status = 'REJECTED' THEN 'Bàn A10 đang dọn, chưa tách được' END,
       payload::text,
       CASE WHEN status = 'REJECTED' THEN anchor - interval '15 minutes' END,
       anchor - interval '25 minutes', anchor - interval '15 minutes'
FROM (SELECT created_at AS anchor, 1 AS n FROM audit_logs WHERE id = md5('restosphere:seed:anchor')::uuid) demo_cases CROSS JOIN LATERAL (VALUES
(5, 'MERGE_TABLE', 'PENDING', 'admin', 19, 'Khách xin ghép chung hóa đơn',
 jsonb_build_object('otherSessionId', md5('restosphere:seed:session:20')::uuid)),
(6, 'SPLIT_TABLE', 'REJECTED', 'waiter2', 20, 'Một khách ngồi sang bàn khác',
 jsonb_build_object('targetTableId', md5('restosphere:table:A10')::uuid, 'guestCount', 1,
  'items', jsonb_build_array(jsonb_build_object('itemId', md5('restosphere:seed:item:20:2')::uuid, 'quantity', 2))))
) requests(k, type, status, requester, session_no, reason, payload)
WHERE n = 1
ON CONFLICT DO NOTHING;

INSERT INTO notifications (id, title, body, kind, path, audience_role, created_at, updated_at)
SELECT md5('restosphere:seed:notification:' || (6 + r))::uuid, 'Yêu cầu ghép bàn', 'Ghép bàn B01 vào bàn B02',
       'TABLE_CHANGE_REQUEST', md5('restosphere:seed:approval:5')::text, role, anchor - interval '25 minutes', anchor - interval '25 minutes'
FROM (SELECT created_at AS anchor, 1 AS n FROM audit_logs WHERE id = md5('restosphere:seed:anchor')::uuid) demo_cases CROSS JOIN (VALUES (1, 'CASHIER'), (2, 'MANAGER')) roles(r, role) WHERE n = 1
ON CONFLICT DO NOTHING;
