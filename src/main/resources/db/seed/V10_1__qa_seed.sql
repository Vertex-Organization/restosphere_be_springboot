-- Dữ liệu mẫu cho đội QA (chỉ nạp ở profile dev). Mọi mốc thời gian tính theo thời điểm chạy script.
-- Script tự chứa và chạy lặp lại được: phần 1 gỡ dữ liệu mẫu cũ (theo id cố định, cộng dữ liệu của V1_1)
-- cùng dữ liệu phụ thuộc, phần 2 dựng lại. Dữ liệu tester tự tạo không gắn với dữ liệu mẫu được giữ nguyên.
-- Mật khẩu 123456 của các tài khoản @restosphere.test chỉ dành cho dữ liệu mẫu. Không có khóa bí mật nào ở đây.

CREATE OR REPLACE FUNCTION pg_temp.q(key text) RETURNS uuid LANGUAGE sql IMMUTABLE AS
$$ SELECT md5('restosphere:seed:qa:' || key)::uuid $$;

-- Mã hóa đơn như ứng dụng sinh: B- cộng 8 ký tự hex in hoa.
CREATE OR REPLACE FUNCTION pg_temp.bc(key text) RETURNS text LANGUAGE sql IMMUTABLE AS
$$ SELECT 'B-' || upper(substr(md5('restosphere:bill:' || key), 1, 8)) $$;

-- Mã giao dịch ngân hàng dạng FT + 14 chữ số.
CREATE OR REPLACE FUNCTION pg_temp.ref(key text) RETURNS text LANGUAGE sql IMMUTABLE AS
$$ SELECT 'FT' || substr(regexp_replace(md5(key), '[a-f]', '', 'g') || '00000000000000', 1, 14) $$;

DROP TABLE IF EXISTS tmp_ctx, tmp_codes, tmp_table_codes, tmp_gone_tables, tmp_gone_reservations, tmp_gone_bills,
    tmp_gone_sessions, tmp_gone_items, tmp_gone_shifts, tmp_gone_cashier, tmp_gone_payments, tmp_gone_approvals,
    tmp_gone_notifications, tmp_sess, tmp_lines, tmp_res, tmp_preorder;

CREATE TEMP TABLE tmp_ctx AS
SELECT now() AS t0, (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS today;

-- Mã giảm giá của bộ dữ liệu này, cộng HETHAN của V6_1 (cùng mã nên phải gỡ trước khi dựng lại).
CREATE TEMP TABLE tmp_codes AS
SELECT c AS code FROM unnest(ARRAY['GIAM10', 'GIAM50K', 'TRIAN100', 'KHAITRUONG', 'SINHNHAT50K', 'MUAHE10',
                                   'XUAN2026', 'THANHVIEN20', 'HETHAN']) c;

CREATE TEMP TABLE tmp_table_codes AS
SELECT c AS code FROM unnest(ARRAY['A01', 'A02', 'A03', 'A04', 'A05', 'A06', 'A07', 'A08', 'A09', 'B01', 'B02', 'B03',
                                   'B04', 'B05', 'B06', 'C01', 'C02', 'C03', 'C04', 'D01', 'D02']) c;

-- ===== 1. Gỡ dữ liệu mẫu cũ =====
-- Dữ liệu của V1_1 mang mã DEMO-* và id md5('restosphere:...'); dữ liệu của script này nhận ra bằng id cố định.

CREATE TEMP TABLE tmp_gone_tables AS
SELECT id FROM restaurant_tables
WHERE id IN (SELECT pg_temp.q('table:' || code) FROM tmp_table_codes) OR code LIKE 'SEED-%'
   OR id IN (SELECT md5('restosphere:table:' || z || n)::uuid
             FROM unnest(ARRAY['A', 'B']) z CROSS JOIN generate_series(1, 12) n);

CREATE TEMP TABLE tmp_gone_reservations AS
SELECT id FROM reservations
WHERE code LIKE 'DEMO-R-%' OR code LIKE 'SEED-R-%'
   OR id IN (SELECT pg_temp.q('res:' || k) FROM generate_series(1, 22) k)
UNION SELECT reservation_id FROM reservation_tables WHERE table_id IN (SELECT id FROM tmp_gone_tables)
UNION SELECT reservation_id FROM table_sessions
      WHERE reservation_id IS NOT NULL AND table_id IN (SELECT id FROM tmp_gone_tables);

CREATE TEMP TABLE tmp_gone_bills AS
SELECT id FROM bills
WHERE code LIKE 'DEMO-B-%' OR code LIKE 'SEED-B-%'
   OR id IN (SELECT pg_temp.q('bill:' || pg_temp.bc(k)) FROM unnest(ARRAY['001', '002', '003', '004', '005', '006',
                                                              '007', '008', 'H01', 'H02']) k)
   OR id IN (SELECT pg_temp.q('bill:' || pg_temp.bc('D' || d || k)) FROM generate_series(2, 6) d CROSS JOIN generate_series(1, 2) k)
UNION SELECT bill_id FROM table_sessions
      WHERE table_id IN (SELECT id FROM tmp_gone_tables)
         OR reservation_id IN (SELECT id FROM tmp_gone_reservations);

CREATE TEMP TABLE tmp_gone_sessions AS
SELECT id FROM table_sessions WHERE bill_id IN (SELECT id FROM tmp_gone_bills);

CREATE TEMP TABLE tmp_gone_items AS
SELECT i.id FROM order_items i JOIN orders o ON o.id = i.order_id
WHERE o.session_id IN (SELECT id FROM tmp_gone_sessions);

CREATE TEMP TABLE tmp_gone_shifts AS
SELECT id FROM shifts
WHERE name LIKE 'DEMO%' OR name LIKE 'SEED%' OR id IN (SELECT pg_temp.q('shift:' || k) FROM unnest(ARRAY['lunch', 'evening', 'soon']) k);

CREATE TEMP TABLE tmp_gone_cashier AS
SELECT id FROM cashier_shifts
WHERE scheduled_shift_id IN (SELECT id FROM tmp_gone_shifts) OR note LIKE 'DEMO%' OR note LIKE 'SEED%'
   OR id IN (SELECT pg_temp.q('cashier:' || k) FROM unnest(ARRAY['open', 'prev', 'D2', 'D3', 'D4', 'D5', 'D6']) k);

CREATE TEMP TABLE tmp_gone_payments AS
SELECT id FROM payments
WHERE bill_id IN (SELECT id FROM tmp_gone_bills)
   OR reservation_id IN (SELECT id FROM tmp_gone_reservations)
   OR cashier_shift_id IN (SELECT id FROM tmp_gone_cashier);

CREATE TEMP TABLE tmp_gone_approvals AS
SELECT id FROM approval_requests
WHERE reason LIKE 'SEED%' OR id IN (SELECT pg_temp.q('approval:' || k) FROM generate_series(1, 3) k)
   OR id IN (SELECT md5('restosphere:seed:approval:' || k)::uuid FROM generate_series(1, 10) k)
   OR target_id IN (SELECT id FROM tmp_gone_items UNION SELECT id FROM tmp_gone_bills
                    UNION SELECT id FROM tmp_gone_payments UNION SELECT id FROM tmp_gone_sessions);

CREATE TEMP TABLE tmp_gone_notifications AS
SELECT id FROM notifications
-- Gồm cả thông báo ứng dụng tự sinh từ các lần chạy trước, nội dung nhắc mã DEMO-/SEED- của dữ liệu đã gỡ.
WHERE title ~ '(DEMO|SEED)' OR body ~ '(DEMO|SEED)-' OR id IN (SELECT pg_temp.q('notification:' || k) FROM generate_series(1, 14) k)
   OR id IN (SELECT md5('restosphere:seed:notification:' || k)::uuid FROM generate_series(1, 10) k);

DELETE FROM notification_reads WHERE notification_id IN (SELECT id FROM tmp_gone_notifications);
DELETE FROM notifications WHERE id IN (SELECT id FROM tmp_gone_notifications);

DELETE FROM incidents
WHERE order_item_id IN (SELECT id FROM tmp_gone_items)
   OR id IN (SELECT md5('restosphere:seed:incident:' || k)::uuid FROM generate_series(1, 10) k);

DELETE FROM discount_code_redemptions
WHERE bill_id IN (SELECT id FROM tmp_gone_bills)
  OR discount_code_id IN (SELECT id FROM discount_codes WHERE code IN (SELECT code FROM tmp_codes) OR code LIKE 'SEED%')
  OR customer_id IN (SELECT md5('restosphere:seed:customer:' || k)::uuid FROM generate_series(1, 3) k);

UPDATE bills SET discount_code_id = NULL
WHERE discount_code_id IN (SELECT id FROM discount_codes WHERE code IN (SELECT code FROM tmp_codes) OR code LIKE 'SEED%');
UPDATE bills SET discount_customer_id = NULL
WHERE discount_customer_id IN (SELECT md5('restosphere:seed:customer:' || k)::uuid FROM generate_series(1, 3) k);

DELETE FROM payments WHERE id IN (SELECT id FROM tmp_gone_payments);
DELETE FROM order_items WHERE id IN (SELECT id FROM tmp_gone_items);
DELETE FROM orders WHERE session_id IN (SELECT id FROM tmp_gone_sessions);
DELETE FROM table_sessions WHERE id IN (SELECT id FROM tmp_gone_sessions);
DELETE FROM bills WHERE id IN (SELECT id FROM tmp_gone_bills);
UPDATE bills SET approval_request_id = NULL WHERE approval_request_id IN (SELECT id FROM tmp_gone_approvals);
DELETE FROM approval_requests WHERE id IN (SELECT id FROM tmp_gone_approvals);

DELETE FROM reservation_items WHERE reservation_id IN (SELECT id FROM tmp_gone_reservations);
DELETE FROM reservation_tables WHERE reservation_id IN (SELECT id FROM tmp_gone_reservations);
DELETE FROM audit_logs
WHERE target_id IN (SELECT id FROM tmp_gone_reservations UNION SELECT id FROM tmp_gone_bills
                    UNION SELECT id FROM tmp_gone_payments)
   OR id IN (SELECT pg_temp.q('audit:' || k) FROM generate_series(1, 4) k)
   OR description LIKE 'DEMO%' OR description LIKE 'SEED%' OR action IN ('DEMO_SEED', 'SEED_APPLIED');
DELETE FROM reservations WHERE id IN (SELECT id FROM tmp_gone_reservations);

DELETE FROM shift_assignments WHERE shift_id IN (SELECT id FROM tmp_gone_shifts);
DELETE FROM cashier_shifts WHERE id IN (SELECT id FROM tmp_gone_cashier);
DELETE FROM shifts WHERE id IN (SELECT id FROM tmp_gone_shifts);

UPDATE employees SET assigned_area_id = NULL
WHERE assigned_area_id IN ('10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002');
UPDATE reservations SET area_id = NULL
WHERE area_id IN ('10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002');
DELETE FROM restaurant_tables
WHERE id IN (SELECT md5('restosphere:table:' || z || n)::uuid
             FROM unnest(ARRAY['A', 'B']) z CROSS JOIN generate_series(1, 12) n);
DELETE FROM areas WHERE id IN ('10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002');

DELETE FROM customers WHERE id IN (SELECT md5('restosphere:seed:customer:' || k)::uuid FROM generate_series(1, 3) k);
DELETE FROM discount_codes WHERE code IN (SELECT code FROM tmp_codes) OR code LIKE 'SEED%';
DELETE FROM closed_days
WHERE reason LIKE 'SEED%' OR id IN (SELECT pg_temp.q('closed:1')) OR id IN (SELECT md5('restosphere:seed:closed:' || k)::uuid FROM generate_series(1, 5) k);
-- ===== 2. Cấu hình nhà hàng =====

UPDATE restaurant_settings SET
    name = 'RestoSphere',
    description = 'Hải sản tươi ngon mỗi ngày',
    address = '12 Nguyễn Huệ, Quận 1, TP. Hồ Chí Minh',
    phone = '028 3822 4567',
    email = 'lienhe@restosphere.vn',
    facebook = 'https://www.facebook.com/restosphere.vn',
    instagram = 'https://www.instagram.com/restosphere.vn',
    tiktok = 'https://www.tiktok.com/@restosphere.vn',
    logo_url = NULL,
    cover_url = NULL,
    opening_hours = '10:00 - 22:00',
    online_reservations = true,
    booking_window_days = 7,
    hold_minutes = 15,
    no_show_minutes = 30,
    buffer_minutes = 15,
    deposit_rate_percent = 50,
    group_guest_threshold = 20,
    group_deposit_amount = 1000000,
    service_charge_rate = 5,
    vat_rate = 8,
    bank_name = NULL, bank_bin = NULL, bank_account_number = NULL, bank_account_name = NULL,
    revision = revision + 1,
    updated_at = now()
WHERE singleton_key = 1;

INSERT INTO closed_days (id, start_date, end_date, reason, created_at, updated_at)
SELECT pg_temp.q('closed:1'), today + 10, today + 10, 'Nghỉ bảo trì định kỳ', t0, t0 FROM tmp_ctx;

-- ===== 3. Tài khoản =====

INSERT INTO employees (id, email, password_hash, full_name, role, enabled, created_at, updated_at)
SELECT md5('restosphere:demo:' || a.account)::uuid, a.account || '@restosphere.test',
       '$2b$10$LTsVxyCfFG2CRk86pJ6HKO9vBqu9FVik7RgWPNgT0jYZPLvPxU54W',
       a.full_name, a.role, a.enabled, now(), now()
FROM (VALUES
('admin', 'Nguyễn Quốc Bảo', 'ADMIN', true),
('manager', 'Trần Minh Châu', 'MANAGER', true),
('cashier', 'Lê Thu Hà', 'CASHIER', true),
('kitchen', 'Phạm Văn Đức', 'KITCHEN', true),
('receptionist', 'Võ Ngọc Anh', 'RECEPTIONIST', true),
('waiter', 'Hoàng Minh Tuấn', 'WAITER', true),
('waiter2', 'Đặng Thị Lan', 'WAITER', true),
('admin2', 'Bùi Anh Tú', 'ADMIN', true),
('manager2', 'Ngô Thanh Hương', 'MANAGER', true),
('cashier2', 'Đỗ Hồng Nhung', 'CASHIER', true),
('kitchen2', 'Vũ Đình Khoa', 'KITCHEN', true),
('receptionist2', 'Phan Mai Linh', 'RECEPTIONIST', true),
('waiter3', 'Trương Quốc Việt', 'WAITER', true),
('locked', 'Lý Gia Huy', 'WAITER', false)
) AS a(account, full_name, role, enabled)
ON CONFLICT (id) DO UPDATE
SET password_hash = EXCLUDED.password_hash, enabled = EXCLUDED.enabled, role = EXCLUDED.role,
    full_name = EXCLUDED.full_name
WHERE employees.email = EXCLUDED.email;

-- ===== 4. Khu vực và bàn =====

INSERT INTO areas (id, name, active, sort_order, created_at, updated_at)
SELECT pg_temp.q('area:' || k), name, active, sort_order, now(), now()
FROM (VALUES
('A', 'Khu A · Trong nhà', true, 1),
('B', 'Khu B · Ngoài trời', true, 2),
('C', 'Khu C · Phòng riêng', true, 3),
('D', 'Khu D · Sân thượng (đã đóng)', false, 4)
) AS a(k, name, active, sort_order)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, active = EXCLUDED.active, sort_order = EXCLUDED.sort_order;

UPDATE employees SET assigned_area_id = CASE email
    WHEN 'waiter@restosphere.test' THEN pg_temp.q('area:A')
    WHEN 'waiter2@restosphere.test' THEN pg_temp.q('area:B')
    END
WHERE email IN ('waiter@restosphere.test', 'waiter2@restosphere.test', 'waiter3@restosphere.test');

INSERT INTO restaurant_tables (id, code, area_id, capacity, status, created_at, updated_at)
SELECT pg_temp.q('table:' || t.code), t.code, pg_temp.q('area:' || left(t.code, 1)),
       t.capacity, t.status, now(), now()
FROM (VALUES
('A01', 2, 'AVAILABLE'), ('A02', 2, 'AVAILABLE'), ('A03', 2, 'AVAILABLE'), ('A04', 2, 'OCCUPIED'),
('A05', 2, 'AVAILABLE'), ('A06', 2, 'AVAILABLE'), ('A07', 4, 'OCCUPIED'), ('A08', 4, 'OCCUPIED'),
('A09', 6, 'CLEANING'),
('B01', 4, 'OCCUPIED'), ('B02', 4, 'OCCUPIED'), ('B03', 4, 'OCCUPIED'), ('B04', 6, 'OCCUPIED'),
('B05', 8, 'AVAILABLE'), ('B06', 2, 'OUT_OF_SERVICE'),
('C01', 10, 'OCCUPIED'), ('C02', 20, 'AVAILABLE'), ('C03', 8, 'OCCUPIED'), ('C04', 6, 'OCCUPIED'),
('D01', 4, 'AVAILABLE'), ('D02', 8, 'AVAILABLE')
) AS t(code, capacity, status)
ON CONFLICT (id) DO UPDATE SET code = EXCLUDED.code, capacity = EXCLUDED.capacity, status = EXCLUDED.status,
    area_id = EXCLUDED.area_id;

-- ===== 5. Thực đơn =====
-- Món cũ giữ nguyên tên để giao diện bếp suy ra trạm bếp theo tên món; chỉ sửa nhãn "Giá/kg".

UPDATE menu_items SET description = replace(description, 'Giá/kg.', 'Giá/phần.')
WHERE description LIKE 'Giá/kg.%';

INSERT INTO menu_categories (id, name, sort_order, visible, menu_group, created_at, updated_at)
SELECT pg_temp.q('category:' || k), name, sort_order, visible, menu_group, now(), now()
FROM (VALUES
('dessert', 'Tráng miệng', 11, true, 'food'),
('wine', 'Rượu vang', 12, true, 'drink'),
('hidden', 'Món theo mùa', 13, false, 'food')
) AS c(k, name, sort_order, visible, menu_group)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, visible = EXCLUDED.visible, menu_group = EXCLUDED.menu_group;

INSERT INTO menu_items (id, name, category_id, price, price_unit, status, description, image_url, created_at, updated_at)
SELECT pg_temp.q('menu:' || d.slug), d.name, d.category_id, d.price, d.unit, d.status, d.description, NULL, now(), now()
FROM (VALUES
('s-alaska', 'Tôm hùm Alaska nguyên con', md5('restosphere:category:signature')::uuid, 4990000, 'portion', 'AVAILABLE',
 'Giá/phần. Nguyên con khoảng 1,5 kg, hấp bia hoặc nướng phô mai. Lưu ý dị ứng: hải sản có vỏ, sữa.'),
('s-lotus-salad', 'Gỏi ngó sen tôm thịt', md5('restosphere:category:sharing')::uuid, 180000, 'portion', 'AVAILABLE',
 'Giá/phần. Ngó sen giòn, tôm, thịt ba chỉ, rắc đậu phộng. Lưu ý dị ứng: đậu phộng, tôm.'),
('s-lotus-dessert', 'Chè hạt sen long nhãn', pg_temp.q('category:dessert'), 65000, 'portion', 'AVAILABLE',
 'Giá/phần. Chè thanh mát dùng lạnh.'),
('s-wine', 'Vang đỏ Chile', pg_temp.q('category:wine'), 890000, 'bottle', 'AVAILABLE',
 'Giá/chai 750 ml. Chỉ phục vụ khách từ 18 tuổi.'),
('s-sparkling', 'Nước khoáng có ga', md5('restosphere:category:soft')::uuid, 35000, 'bottle', 'AVAILABLE',
 'Giá/chai 330 ml.'),
('s-coconut', 'Nước dừa tươi', md5('restosphere:category:juice')::uuid, 50000, 'glass', 'SOLD_OUT',
 'Giá/ly. Tạm hết, bếp chưa nhập dừa.'),
('s-scallop', 'Sò điệp nướng mỡ hành', md5('restosphere:category:squid-fish')::uuid, 120000, 'portion', 'SOLD_OUT',
 'Giá/phần. Tạm hết do chờ hàng. Lưu ý dị ứng: nhuyễn thể.'),
('s-eel', 'Lươn nướng riềng mẻ', md5('restosphere:category:main')::uuid, 240000, 'portion', 'DISCONTINUED',
 'Giá/phần. Ngừng bán.'),
('s-chef-test', 'Cua lột sốt trứng muối', pg_temp.q('category:hidden'), 99000, 'portion', 'AVAILABLE',
 'Giá/phần. Món theo mùa, chưa mở bán cho khách.')
) AS d(slug, name, category_id, price, unit, status, description)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, category_id = EXCLUDED.category_id, price = EXCLUDED.price,
    price_unit = EXCLUDED.price_unit, status = EXCLUDED.status, description = EXCLUDED.description;

-- ===== 6. Thành viên =====

INSERT INTO customers (id, full_name, phone, email, birthday, enabled, marketing_consent, note, created_at, updated_at)
SELECT pg_temp.q('customer:' || k), full_name, phone, email, birthday, enabled, k % 2 = 1, note, now(), now()
FROM (VALUES
(1, 'Nguyễn Văn An', '0913652847', 'an.nguyen@example.com', date '1990-05-12', true, 'Khách thân thiết, hay đặt bàn cuối tuần'),
(2, 'Trần Thị Bích', '0904287361', NULL, date '1995-12-03', true, 'Dị ứng hải sản vỏ cứng'),
(3, 'Lê Quốc Cường', '0977416258', 'cuong.le@example.com', NULL::date, false, 'Tài khoản bị khóa do đăng ký trùng'),
(4, 'Phạm Thu Dung', '0936581472', NULL, NULL::date, false, 'Tài khoản bị khóa theo yêu cầu của khách'),
(5, 'Hoàng Minh Em', '0983264715', 'em.hoang@example.com', date '1988-08-20', true, 'Thích ngồi gần cửa sổ'),
(6, 'Vũ Hải Giang', '0948137526', NULL, NULL::date, true, NULL)
) AS c(k, full_name, phone, email, birthday, enabled, note)
ON CONFLICT (id) DO UPDATE SET full_name = EXCLUDED.full_name, phone = EXCLUDED.phone, email = EXCLUDED.email, enabled = EXCLUDED.enabled,
    note = EXCLUDED.note;

-- ===== 7. Mã giảm giá =====

INSERT INTO discount_codes
(id, code, mode, value, min_subtotal, max_discount, starts_at, ends_at, usage_limit, used_count,
 member_only, active, created_by_id, version, created_at, updated_at)
SELECT pg_temp.q('code:' || d.code), d.code, d.mode, d.value, d.min_subtotal, d.max_discount,
       c.t0 + d.starts, c.t0 + d.ends, d.usage_limit, 0, d.member_only, d.active,
       md5('restosphere:demo:manager')::uuid, 0, c.t0, c.t0
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
('GIAM10', 'PERCENT', 10, 300000, 100000, interval '-30 days', interval '365 days', 100, false, true),
('GIAM50K', 'AMOUNT', 50000, 200000, NULL::int, interval '-30 days', interval '365 days', 50, false, true),
('TRIAN100', 'PERCENT', 100, 0, NULL::int, interval '-30 days', interval '365 days', 5, false, true),
('KHAITRUONG', 'PERCENT', 15, 0, NULL::int, interval '-30 days', interval '365 days', 1, false, true),
('SINHNHAT50K', 'AMOUNT', 50000, 0, NULL::int, interval '-30 days', interval '365 days', 1, false, true),
('MUAHE10', 'PERCENT', 10, 0, NULL::int, interval '-30 days', interval '365 days', NULL::int, false, false),
('XUAN2026', 'PERCENT', 10, 0, NULL::int, interval '3 days', interval '30 days', NULL::int, false, true),
('HETHAN', 'PERCENT', 15, 0, NULL::int, interval '-60 days', interval '-1 day', NULL::int, false, true),
('THANHVIEN20', 'PERCENT', 20, 0, 200000, interval '-30 days', interval '365 days', NULL::int, true, true)
) AS d(code, mode, value, min_subtotal, max_discount, starts, ends, usage_limit, member_only, active)
ON CONFLICT (code) DO UPDATE SET mode = EXCLUDED.mode, value = EXCLUDED.value, min_subtotal = EXCLUDED.min_subtotal,
    max_discount = EXCLUDED.max_discount, starts_at = EXCLUDED.starts_at, ends_at = EXCLUDED.ends_at,
    usage_limit = EXCLUDED.usage_limit, member_only = EXCLUDED.member_only, active = EXCLUDED.active, version = discount_codes.version + 1;

-- ===== 8. Ca làm hôm nay =====

INSERT INTO shifts (id, name, starts_at, ends_at, minimum_staff, created_at, updated_at)
SELECT pg_temp.q('shift:' || s.k), s.name, s.starts_at, s.ends_at, s.minimum_staff, c.t0, c.t0
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
('lunch', 'Ca trưa', (c.today + time '10:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', (c.today + time '15:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 5),
('evening', 'Ca tối', (c.today + time '17:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', (c.today + time '22:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 7),
('soon', 'Ca sắp bắt đầu', c.t0 + interval '20 minutes', c.t0 + interval '4 hours', 2)
) AS s(k, name, starts_at, ends_at, minimum_staff);

INSERT INTO shift_assignments (id, shift_id, employee_id, created_at)
SELECT pg_temp.q('assign:' || a.shift || ':' || a.account), pg_temp.q('shift:' || a.shift),
       md5('restosphere:demo:' || a.account)::uuid, now()
FROM (VALUES
('lunch', 'manager'), ('lunch', 'receptionist'), ('lunch', 'waiter'), ('lunch', 'waiter2'),
('lunch', 'kitchen'), ('lunch', 'cashier'),
('evening', 'manager2'), ('evening', 'receptionist2'), ('evening', 'waiter3'), ('evening', 'kitchen2'),
('evening', 'cashier2'),
('soon', 'waiter'), ('soon', 'kitchen')
) AS a(shift, account);

-- ===== 9. Đặt bàn =====
-- Khách đặt đã đến nằm ở SEATED: check-in mở phiên ngay trên bàn đã gán; phiên chưa có Phục vụ
-- cho tới khi Phục vụ khu nhận bàn.

CREATE TEMP TABLE tmp_res AS
SELECT r.k, r.area, r.guests, r.starts_at, r.status, r.source, r.created_at, r.updated_at, r.customer_name, r.phone,
       r.email, r.note, r.occasion, r.special, r.due_at, r.cash_at, r.arrived_at, r.preorder, r.tables
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
(1, 'A', 4, (c.today + 1 + time '19:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'PENDING', 'WEB', c.t0 - interval '30 minutes', c.t0 - interval '30 minutes', 'Nguyễn Hoài Anh', '0912846573', 'hoaianh.nguyen@gmail.com', 'Cho mình bàn gần cửa sổ nếu có', 'Bữa ăn gia đình', 'Ít cay', NULL::timestamptz, NULL::timestamptz, NULL::timestamptz, NULL::text, ''),
(2, 'B', 6, (c.today + 2 + time '12:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'PENDING', 'WEB', c.t0 - interval '3 minutes', c.t0 - interval '3 minutes', 'Trần Khánh Bình', '0987213465', 'khanhbinh.tran@gmail.com', 'Nhóm có hai bé nhỏ, cần ghế trẻ em', 'Họp mặt bạn bè', NULL, c.t0 + interval '12 minutes', NULL, NULL, 'A', ''),
(3, 'A', 4, (c.today + 1 + time '20:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'PENDING', 'WEB', c.t0 - interval '13 minutes', c.t0 - interval '13 minutes', 'Lê Chí Công', '0938472615', NULL, NULL, NULL, NULL, c.t0 + interval '2 minutes', NULL, NULL, 'A', ''),
(4, 'A', 4, (c.today + 2 + time '18:30') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'PENDING', 'PHONE', c.t0 - interval '4 minutes', c.t0 - interval '4 minutes', 'Phạm Diệu Dung', '0903615284', NULL, 'Nhờ nhà hàng cắm nến lên bánh kem khách mang theo', 'Sinh nhật', NULL, c.t0 + interval '11 minutes', c.t0 - interval '4 minutes', NULL, 'A', ''),
(5, 'A', 2, (c.today + 1 + time '12:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'CONFIRMED', 'PHONE', c.t0 - interval '1 day', c.t0 - interval '20 hours', 'Hoàng Gia Huy', '0976284153', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'A01'),
(6, 'B', 4, (c.today + 2 + time '19:30') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'CONFIRMED', 'WEB', c.t0 - interval '1 day', c.t0 - interval '23 hours', 'Vũ Hà Giang', '0945738261', 'hagiang.vu@gmail.com', 'Kỷ niệm 5 năm ngày cưới, xin bàn yên tĩnh', 'Kỷ niệm', NULL, NULL, NULL, NULL, 'A', 'B05'),
(7, 'C', 24, (c.today + 3 + time '19:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'CONFIRMED', 'PHONE', c.t0 - interval '2 days', c.t0 - interval '2 days', 'Đặng Hữu Hưng', '0918352746', 'huuhung.dang@outlook.com', 'Tiệc tất niên công ty, cần micro không dây', 'Tiệc công ty', 'Cần máy chiếu', NULL, NULL, NULL, 'G', 'C01,C03,C04'),
(8, 'A', 4, (c.today + 7 + time '19:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'CONFIRMED', 'WEB', c.t0 - interval '6 hours', c.t0 - interval '5 hours', 'Kiều Ngọc Khánh', '0962471835', 'ngockhanh.kieu@gmail.com', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'A05'),
(9, 'A', 2, c.t0 - interval '5 hours', 'COMPLETED', 'WALK_IN', c.t0 - interval '5 hours', c.t0 - interval '3 hours', 'Lâm Minh Long', '0933582614', NULL, NULL, NULL, NULL, NULL, NULL, c.t0 - interval '5 hours', NULL, 'A05'),
(10, 'A', 4, c.t0 - interval '27 hours', 'COMPLETED', 'PHONE', c.t0 - interval '3 days', c.t0 - interval '25 hours', 'Mai Thị Nhàn', '0908163527', NULL, NULL, NULL, NULL, NULL, NULL, c.t0 - interval '27 hours', NULL, 'A06'),
(11, 'A', 4, c.t0 - interval '50 minutes', 'SEATED', 'PHONE', c.t0 - interval '1 day', c.t0 - interval '50 minutes', 'Ngô Phương Mai', '0989472351', NULL, NULL, NULL, NULL, NULL, NULL, c.t0 - interval '52 minutes', NULL, 'A07'),
(12, 'C', 22, c.t0 - interval '70 minutes', 'SEATED', 'WEB', c.t0 - interval '2 days', c.t0 - interval '70 minutes', 'Bùi Quốc Nam', '0915628374', 'quocnam.bui@gmail.com', 'Họp lớp 12A3 sau 20 năm', 'Họp lớp', NULL, NULL, NULL, c.t0 - interval '72 minutes', 'G', 'C01,C03,C04'),
(13, 'A', 2, c.t0 - interval '5 minutes', 'SEATED', 'WEB', c.t0 - interval '1 day', c.t0 - interval '2 minutes', 'Đinh Ngọc Oanh', '0972834516', 'ngocoanh.dinh@gmail.com', NULL, NULL, NULL, NULL, NULL, c.t0 - interval '2 minutes', NULL, 'A04'),
(14, 'A', 4, c.t0 - interval '1 day', 'CANCELLED', 'WEB', c.t0 - interval '11 days', c.t0 - interval '9 days', 'Phan Quang Phúc', '0934617285', 'quangphuc.phan@gmail.com', NULL, NULL, NULL, NULL, NULL, NULL, 'A', ''),
(15, 'B', 4, c.t0 - interval '1 day', 'CANCELLED', 'PHONE', c.t0 - interval '11 days', c.t0 - interval '6 days', 'Quách Thanh Quyên', '0906382145', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'A', ''),
(16, 'A', 2, c.t0 - interval '1 day', 'CANCELLED', 'WEB', c.t0 - interval '11 days', c.t0 - interval '60 hours', 'Lương Văn Sơn', '0947251863', 'vanson.luong@gmail.com', NULL, NULL, NULL, NULL, NULL, NULL, 'A', ''),
(17, 'A', 4, c.t0 - interval '3 hours', 'NO_SHOW', 'PHONE', c.t0 - interval '1 day', c.t0 - interval '2 hours', 'Tôn Thất Tín', '0919483726', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, ''),
(18, 'B', 4, (c.today - 1 + time '19:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'REJECTED', 'WEB', c.t0 - interval '2 days', c.t0 - interval '47 hours', 'Hồ Văn Út', '0965173842', 'vanut.ho@gmail.com', NULL, NULL, NULL, NULL, NULL, NULL, NULL, ''),
(19, 'A', 4, (c.today + 2 + time '20:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'PENDING', 'WEB', c.t0 - interval '20 minutes', c.t0 - interval '20 minutes', 'Đặng Văn Hùng', '0937264851', 'vanhung.dang@gmail.com', NULL, NULL, NULL, NULL, NULL, NULL, NULL, ''),
(20, 'A', 4, (c.today + 2 + time '20:00') AT TIME ZONE 'Asia/Ho_Chi_Minh', 'PENDING', 'PHONE', c.t0 - interval '10 minutes', c.t0 - interval '10 minutes', 'Đặng Văn Hùng', '0937264851', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, ''),
(21, 'A', 4, c.t0 - interval '12 minutes', 'CONFIRMED', 'PHONE', c.t0 - interval '1 day', c.t0 - interval '20 hours', 'Trịnh Công Vinh', '0902846375', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'A02'),
(22, 'B', 4, c.t0 - interval '27 minutes', 'CONFIRMED', 'WEB', c.t0 - interval '1 day', c.t0 - interval '20 hours', 'Dương Thị Yến', '0983517264', 'thiyen.duong@gmail.com', NULL, NULL, NULL, NULL, NULL, NULL, NULL, ''),
(23, 'A', 2, c.t0 + interval '90 minutes', 'CONFIRMED', 'WEB', c.t0 - interval '2 days', c.t0 - interval '2 days', 'Châu Minh Khôi', '0914736285', 'minhkhoi.chau@gmail.com', 'Đến đúng giờ, hai người', NULL, NULL, NULL, NULL, NULL, NULL, 'A03'),
(24, 'A', 2, c.t0 + interval '6 hours', 'CONFIRMED', 'PHONE', c.t0 - interval '1 day', c.t0 - interval '1 day', 'Tạ Bích Ngọc', '0975382416', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'A06')
) AS r(k, area, guests, starts_at, status, source, created_at, updated_at, customer_name, phone, email, note, occasion, special, due_at, cash_at, arrived_at, preorder, tables);

-- Mã đặt bàn như ứng dụng sinh: RS-ddMMyy-NNN theo ngày tạo, nối tiếp số đã có trong ngày.
CREATE TEMP TABLE tmp_res_code AS
SELECT n.k, 'RS-' || n.p || '-' || lpad((n.rn + coalesce((SELECT max(substr(o.code, 11)::int) FROM reservations o
        WHERE o.code ~ ('^RS-' || n.p || '-[0-9]+$')), 0))::text, 3, '0') AS code
FROM (SELECT k, to_char(created_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DDMMYY') AS p,
             row_number() OVER (PARTITION BY to_char(created_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DDMMYY') ORDER BY k) AS rn
      FROM tmp_res) n;

INSERT INTO reservations
(id, code, customer_name, phone, email, area_id, guest_count, actual_guests, starts_at, ends_at, status, source,
 arrived_at, deposit_due_at, deposit_cash_requested_at, occasion, note, special_requests,
 created_at, updated_at)
SELECT pg_temp.q('res:' || r.k), rc.code, r.customer_name, r.phone, r.email, pg_temp.q('area:' || r.area),
       r.guests, CASE WHEN r.status IN ('SEATED', 'COMPLETED') THEN r.guests END, r.starts_at,
       r.starts_at + CASE WHEN r.guests >= 20 THEN interval '3 hours' ELSE interval '2 hours' END,
       r.status, r.source, r.arrived_at, r.due_at, r.cash_at, r.occasion, r.note, r.special, r.created_at, r.updated_at
FROM tmp_res r JOIN tmp_res_code rc ON rc.k = r.k;

INSERT INTO reservation_tables (id, reservation_id, table_id, created_at)
SELECT pg_temp.q('restable:' || r.k || ':' || t.code), pg_temp.q('res:' || r.k), pg_temp.q('table:' || t.code), r.created_at
FROM tmp_res r CROSS JOIN LATERAL unnest(string_to_array(r.tables, ',')) AS t(code)
WHERE r.tables <> '';

CREATE TEMP TABLE tmp_preorder AS
SELECT * FROM (VALUES
('A', 'seafood-rice', 2), ('A', 'grilled-fish', 1), ('G', 'seafood-rice', 6)
) AS p(kind, slug, qty);

INSERT INTO reservation_items (id, reservation_id, menu_item_id, quantity, unit_price, note, created_at, updated_at)
SELECT pg_temp.q('preorder:' || r.k || ':' || p.slug), pg_temp.q('res:' || r.k), m.id, p.qty, m.price, 'Ít cay',
       r.created_at, r.created_at
FROM tmp_res r JOIN tmp_preorder p ON p.kind = r.preorder
JOIN menu_items m ON m.id = md5('restosphere:menu:' || p.slug)::uuid;

UPDATE reservations r SET deposit_amount = x.deposit
FROM (SELECT i.reservation_id,
             greatest(round(sum(i.quantity * i.unit_price) * st.deposit_rate_percent / 100),
                      CASE WHEN rs.guest_count >= st.group_guest_threshold THEN st.group_deposit_amount ELSE 0 END) AS deposit
      FROM reservation_items i JOIN reservations rs ON rs.id = i.reservation_id
      CROSS JOIN restaurant_settings st
      WHERE rs.id IN (SELECT pg_temp.q('res:' || k) FROM tmp_res) AND st.singleton_key = 1
      GROUP BY i.reservation_id, rs.guest_count, st.deposit_rate_percent, st.group_guest_threshold, st.group_deposit_amount) x
WHERE r.id = x.reservation_id;

-- Lịch sử đặt bàn dùng đúng nhãn của ứng dụng (ReservationWorkflowImpl.HISTORY_LABELS).
INSERT INTO audit_logs (id, target_type, target_id, actor_id, action, description, created_at)
SELECT pg_temp.q('hist:' || r.k || ':' || step.n), 'RESERVATION', pg_temp.q('res:' || r.k),
       CASE WHEN step.n = 0 AND r.source = 'WEB' THEN NULL ELSE md5('restosphere:demo:receptionist')::uuid END,
       CASE WHEN step.n = 0 THEN 'CREATED' ELSE CASE r.status WHEN 'CONFIRMED' THEN 'confirm' WHEN 'REJECTED' THEN 'reject'
            WHEN 'CANCELLED' THEN 'cancel' WHEN 'NO_SHOW' THEN 'no-show' ELSE 'check-in' END END,
       CASE WHEN step.n = 0 THEN CASE r.source WHEN 'WEB' THEN 'Khách đặt bàn qua web' ELSE 'Tạo lịch đặt' END
            ELSE CASE r.status WHEN 'CONFIRMED' THEN 'Xác nhận'
                 WHEN 'REJECTED' THEN 'Từ chối: Hết bàn theo yêu cầu của khách'
                 WHEN 'CANCELLED' THEN 'Hủy lịch: ' || CASE r.k WHEN 14 THEN 'Khách báo bận việc đột xuất'
                      WHEN 15 THEN 'Khách muốn dời sang tuần sau' ELSE 'Khách liên hệ hủy sát giờ hẹn' END
                 WHEN 'NO_SHOW' THEN 'Không đến' ELSE 'Khách đã đến' END END,
       CASE WHEN step.n = 0 THEN r.created_at ELSE r.updated_at END
FROM tmp_res r CROSS JOIN generate_series(0, 1) AS step(n)
WHERE step.n = 0 OR r.status <> 'PENDING';

-- ===== 10. Phiên phục vụ, đơn bếp và hóa đơn =====
-- Mã hóa đơn do pg_temp.bc sinh theo dạng của ứng dụng (B- và 8 ký tự hex in hoa).

CREATE TEMP TABLE tmp_sess AS
SELECT s.key, s.table_code, s.bill_code, s.waiter, s.guests, s.started_at, s.ended_at, s.status, s.res_k, s.requested_at,
       s.paid_at, s.dmode, s.dvalue, s.dcode, s.dcust
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
('S1', 'A07', pg_temp.bc('001'), 'waiter', 4, c.t0 - interval '50 minutes', NULL::timestamptz, 'OPEN', 11, NULL::timestamptz, NULL::timestamptz, NULL::text, NULL::numeric, NULL::text, NULL::int),
('S2', 'A08', pg_temp.bc('002'), 'waiter', 3, c.t0 - interval '80 minutes', NULL, 'PAYMENT_REQUESTED', NULL, c.t0 - interval '5 minutes', NULL, 'PERCENT', 10, 'GIAM10', NULL),
('S3', 'B01', pg_temp.bc('003'), 'waiter2', 2, c.t0 - interval '70 minutes', NULL, 'PAYMENT_REQUESTED', NULL, c.t0 - interval '4 minutes', NULL, NULL, NULL, NULL, NULL),
('S4', 'B02', pg_temp.bc('004'), 'waiter2', 4, c.t0 - interval '90 minutes', NULL, 'PAYMENT_REQUESTED', NULL, c.t0 - interval '6 minutes', NULL, NULL, NULL, NULL, NULL),
('S5', 'C01', pg_temp.bc('005'), 'waiter3', 10, c.t0 - interval '70 minutes', NULL, 'PAYMENT_REQUESTED', 12, c.t0 - interval '2 minutes', NULL, NULL, NULL, NULL, NULL),
('S6', 'C03', pg_temp.bc('005'), 'waiter3', 8, c.t0 - interval '70 minutes' + interval '1 millisecond', NULL, 'PAYMENT_REQUESTED', 12, c.t0 - interval '2 minutes', NULL, NULL, NULL, NULL, NULL),
('S7', 'C04', pg_temp.bc('005'), 'waiter3', 4, c.t0 - interval '70 minutes' + interval '2 milliseconds', NULL, 'PAYMENT_REQUESTED', 12, c.t0 - interval '2 minutes', NULL, NULL, NULL, NULL, NULL),
('S8', 'B03', pg_temp.bc('006'), 'waiter2', 2, c.t0 - interval '25 minutes', NULL, 'OPEN', NULL, NULL, NULL, NULL, NULL, NULL, NULL),
('S9', 'B04', pg_temp.bc('007'), 'waiter2', 3, c.t0 - interval '15 minutes', NULL, 'OPEN', NULL, NULL, NULL, NULL, NULL, NULL, NULL),
('S10', 'A04', pg_temp.bc('008'), NULL, 2, c.t0 - interval '2 minutes', NULL, 'OPEN', 13, NULL, NULL, NULL, NULL, NULL, NULL),
('H1', 'A05', pg_temp.bc('H01'), 'waiter', 2, c.t0 - interval '5 hours', c.t0 - interval '3 hours 40 minutes', 'CLOSED', 9, c.t0 - interval '3 hours 45 minutes', c.t0 - interval '3 hours 40 minutes', 'PERCENT', 20, 'THANHVIEN20', 1),
('H2', 'A06', pg_temp.bc('H02'), 'waiter2', 4, c.t0 - interval '27 hours', c.t0 - interval '26 hours', 'CLOSED', 10, c.t0 - interval '26 hours 5 minutes', c.t0 - interval '26 hours', 'AMOUNT', 50000, 'SINHNHAT50K', NULL)
) AS s(key, table_code, bill_code, waiter, guests, started_at, ended_at, status, res_k, requested_at, paid_at, dmode, dvalue, dcode, dcust)
UNION ALL
-- Lịch sử 5 ngày gần nhất cho báo cáo: mỗi ngày 2 hóa đơn đã thanh toán.
SELECT 'D' || d || k, 'A0' || k, pg_temp.bc('D' || d || k), CASE WHEN k = 1 THEN 'waiter' ELSE 'waiter2' END, 2,
       c.t0 - d * interval '1 day' - interval '4 hours' + k * interval '30 minutes',
       c.t0 - d * interval '1 day' - interval '4 hours' + k * interval '30 minutes' + interval '75 minutes', 'CLOSED',
       NULL::int, c.t0 - d * interval '1 day' - interval '4 hours' + k * interval '30 minutes' + interval '70 minutes',
       c.t0 - d * interval '1 day' - interval '4 hours' + k * interval '30 minutes' + interval '75 minutes',
       NULL::text, NULL::numeric, NULL::text, NULL::int
FROM tmp_ctx c CROSS JOIN generate_series(2, 6) d CROSS JOIN generate_series(1, 2) k;

INSERT INTO bills
(id, version, code, subtotal, discount, service_charge, tax_amount, total, status, discount_mode, discount_value,
 discount_reason, discount_applied_by_id, discount_applied_at, discount_code_id, discount_customer_id,
 requested_at, paid_at, created_at, updated_at)
SELECT pg_temp.q('bill:' || bill_code), 0, bill_code, 0, 0, 0, 0, 0,
       CASE WHEN max(paid_at) IS NOT NULL THEN 'PAID' ELSE 'OPEN' END,
       max(dmode), max(dvalue), CASE WHEN max(dcode) IS NOT NULL THEN 'Mã giảm giá ' || max(dcode) END,
       CASE WHEN max(dcode) IS NOT NULL THEN md5('restosphere:demo:cashier')::uuid END,
       CASE WHEN max(dcode) IS NOT NULL THEN min(started_at) + interval '30 minutes' END,
       CASE WHEN max(dcode) IS NOT NULL THEN pg_temp.q('code:' || max(dcode)) END,
       CASE WHEN max(dcust) IS NOT NULL THEN pg_temp.q('customer:' || max(dcust)) END,
       max(requested_at), max(paid_at), min(started_at), min(started_at)
FROM tmp_sess GROUP BY bill_code;

-- Phiên chưa có Phục vụ (waiter NULL) là bàn khách đặt vừa check-in, chờ Phục vụ khu nhận.
INSERT INTO table_sessions
(id, bill_id, table_id, reservation_id, waiter_id, guest_count, guest_name, started_at, accepted_at, ended_at,
 guest_left_at, status, created_at, updated_at)
SELECT pg_temp.q('sess:' || key), pg_temp.q('bill:' || bill_code), pg_temp.q('table:' || table_code),
       CASE WHEN res_k IS NOT NULL THEN pg_temp.q('res:' || res_k) END,
       CASE WHEN waiter IS NOT NULL THEN md5('restosphere:demo:' || waiter)::uuid END, guests,
       CASE key WHEN 'S2' THEN 'Chị Phương' WHEN 'S4' THEN 'Anh Tuấn' WHEN 'S9' THEN 'Chị Lan' END,
       started_at, CASE WHEN waiter IS NOT NULL THEN started_at + interval '2 minutes' END, ended_at,
       ended_at, status, started_at, started_at
FROM tmp_sess;

CREATE TEMP TABLE tmp_lines AS
SELECT l.sess, l.rnd, l.k, l.slug, l.qty, l.status, l.note, c.t0 - l.mins * interval '1 minute' AS at
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
('S1', 1, 'i1', 'grilled-squid', 1, 'SERVED', NULL::text, 45),
('S1', 1, 'i2', 'water', 4, 'SERVED', NULL, 45),
('S1', 2, 'i3', 'seafood-rice', 2, 'PREPARING', 'Ít cay', 20),
('S1', 2, 'i4', 'beef', 1, 'READY', NULL, 20),
('S1', 2, 'i5', 'noodles', 1, 'SUBMITTED', NULL, 18),
('S1', 2, 'i6', 'thai-pot', 1, 'REJECTED', 'Hết nguyên liệu nước lẩu', 20),
('S1', 3, 'i7', 'peach-tea', 2, 'CANCELLED', 'Khách đổi món', 8),
('S1', 3, 'i8', 'grilled-shrimp', 1, 'SUBMITTED', NULL, 8),
('S1', 0, 'd1', 'lemonade', 2, 'DRAFT', 'Không đường, chưa gửi bếp', 5),
('S2', 1, 'a', 'seafood-rice', 2, 'SERVED', NULL, 75),
('S2', 1, 'b', 'grilled-fish', 1, 'SERVED', NULL, 75),
('S2', 1, 'c', 'peach-tea', 3, 'SERVED', NULL, 70),
('S3', 1, 'a', 'garlic-prawns', 1, 'SERVED', NULL, 65),
('S3', 1, 'b', 'iced-coffee', 2, 'SERVED', NULL, 65),
('S4', 1, 'a', 'thai-pot', 2, 'SERVED', NULL, 85),
('S4', 1, 'b', 'beer', 4, 'SERVED', NULL, 80),
('S4', 1, 'c', 'water', 2, 'SERVED', NULL, 80),
('S5', 1, 'a', 'seafood-platter', 4, 'SERVED', NULL, 65),
('S5', 1, 'b', 's-alaska', 1, 'SERVED', 'Hấp bia', 65),
('S5', 1, 'c', 'beer', 20, 'SERVED', NULL, 60),
('S5', 1, 'd', 'seafood-rice', 6, 'SERVED', NULL, 60),
('S8', 1, 'a', 'garlic-prawns', 1, 'SERVED', NULL, 22),
('S8', 1, 'b', 'lemonade', 2, 'SUBMITTED', NULL, 5),
('S9', 1, 'a', 'noodles', 2, 'PREPARING', NULL, 14),
('S9', 1, 'b', 'water', 3, 'SERVED', NULL, 14),
('H1', 1, 'a', 'seafood-rice', 2, 'SERVED', NULL, 295),
('H1', 1, 'b', 'grilled-squid', 1, 'SERVED', NULL, 295),
('H1', 1, 'c', 'steamed-squid', 1, 'SERVED', NULL, 290),
('H2', 1, 'a', 'beef', 2, 'SERVED', NULL, 1610),
('H2', 1, 'b', 'chicken', 1, 'SERVED', NULL, 1610)
) AS l(sess, rnd, k, slug, qty, status, note, mins)
UNION ALL
SELECT s.key, 1, x.k, x.slug, x.qty, 'SERVED', NULL, s.started_at + interval '5 minutes'
FROM tmp_sess s
CROSS JOIN LATERAL (VALUES ('a', 'seafood-rice', 2, true), ('b', 'grilled-squid', 1, true), ('c', 'beer', 4, s.key LIKE 'D_2')) AS x(k, slug, qty, used)
WHERE s.key LIKE 'D_%' AND x.used;

INSERT INTO orders (id, session_id, waiter_id, status, round_number, submitted_at, created_at, updated_at)
SELECT pg_temp.q('order:' || l.sess || ':' || l.rnd), s.id, s.waiter_id,
       CASE WHEN l.rnd = 0 THEN 'DRAFT' ELSE 'SUBMITTED' END, NULLIF(l.rnd, 0),
       CASE WHEN l.rnd = 0 THEN NULL ELSE min(l.at) END, min(l.at), min(l.at)
FROM tmp_lines l JOIN table_sessions s ON s.id = pg_temp.q('sess:' || l.sess)
GROUP BY l.sess, l.rnd, s.id, s.waiter_id;

INSERT INTO order_items
(id, version, order_id, menu_item_id, item_name, unit, quantity, unit_price, status, chef_id, started_at, ready_at,
 served_at, rejection_reason, note, created_at, updated_at)
SELECT pg_temp.q('item:' || l.sess || ':' || l.k), 0, pg_temp.q('order:' || l.sess || ':' || l.rnd), m.id, m.name,
       m.price_unit, l.qty, m.price, l.status,
       CASE WHEN l.status IN ('PREPARING', 'READY', 'SERVED') THEN md5('restosphere:demo:kitchen')::uuid END,
       CASE WHEN l.status IN ('PREPARING', 'READY', 'SERVED') THEN l.at + interval '3 minutes' END,
       CASE WHEN l.status IN ('READY', 'SERVED') THEN least(l.at + interval '12 minutes', c.t0 - interval '1 minute') END,
       CASE WHEN l.status = 'SERVED' THEN least(l.at + interval '18 minutes', c.t0 - interval '1 minute') END,
       CASE WHEN l.status IN ('REJECTED', 'CANCELLED') THEN l.note END,
       CASE WHEN l.status IN ('REJECTED', 'CANCELLED') THEN NULL ELSE l.note END,
       l.at, l.at
FROM tmp_lines l CROSS JOIN tmp_ctx c
JOIN menu_items m ON m.id = CASE WHEN l.slug LIKE 's-%' THEN pg_temp.q('menu:' || l.slug)
                                 ELSE md5('restosphere:menu:' || l.slug)::uuid END;

-- Hóa đơn tính lại đúng công thức của ứng dụng: làm tròn từng dòng, giảm giá rồi phí dịch vụ rồi VAT.
UPDATE bills b SET subtotal = x.subtotal, discount = x.discount, service_charge = x.service, tax_amount = x.tax,
       total = x.subtotal - x.discount + x.service + x.tax
FROM (SELECT b2.id, sums.subtotal, discounts.discount, charges.service, taxes.tax
      FROM bills b2 CROSS JOIN restaurant_settings st
      LEFT JOIN discount_codes dc ON dc.id = b2.discount_code_id
      CROSS JOIN LATERAL (SELECT coalesce(sum(round(i.quantity * i.unit_price)), 0) AS subtotal
                          FROM order_items i JOIN orders o ON o.id = i.order_id
                          JOIN table_sessions s ON s.id = o.session_id
                          WHERE s.bill_id = b2.id AND i.status NOT IN ('DRAFT', 'CANCELLED', 'REJECTED', 'VOIDED')) sums
      CROSS JOIN LATERAL (SELECT least(sums.subtotal, CASE
              WHEN b2.discount_value IS NULL THEN 0
              WHEN b2.discount_mode = 'PERCENT' THEN least(round(sums.subtotal * b2.discount_value / 100),
                                                           coalesce(dc.max_discount, round(sums.subtotal * b2.discount_value / 100)))
              ELSE b2.discount_value END) AS discount) discounts
      CROSS JOIN LATERAL (SELECT round((sums.subtotal - discounts.discount) * st.service_charge_rate / 100) AS service) charges
      CROSS JOIN LATERAL (SELECT round((sums.subtotal - discounts.discount + charges.service) * st.vat_rate / 100) AS tax) taxes
      WHERE b2.id IN (SELECT pg_temp.q('bill:' || bill_code) FROM tmp_sess) AND st.singleton_key = 1) x
WHERE b.id = x.id;

-- ===== 11. Ca thu ngân và thanh toán =====

INSERT INTO cashier_shifts
(id, scheduled_shift_id, cashier_id, opened_at, closed_at, opening_cash, expected_cash, counted_cash, note, created_at, updated_at)
SELECT pg_temp.q('cashier:' || k), NULL::uuid, md5('restosphere:demo:' || account)::uuid, opened, closed, 2000000, NULL::numeric, NULL::numeric,
       '', opened, opened
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
-- Mỗi thu ngân chỉ được một ca mở: nếu cashier@ đã tự mở ca ngoài dữ liệu mẫu thì ca mẫu giao cho cashier2@.
('open', CASE WHEN EXISTS (SELECT 1 FROM cashier_shifts x WHERE x.closed_at IS NULL
                           AND x.cashier_id = md5('restosphere:demo:cashier')::uuid) THEN 'cashier2' ELSE 'cashier' END,
 c.t0 - interval '6 hours', NULL::timestamptz),
('prev', 'cashier2', c.t0 - interval '30 hours', c.t0 - interval '20 hours')
) AS s(k, account, opened, closed)
UNION ALL
SELECT pg_temp.q('cashier:D' || d), NULL::uuid, md5('restosphere:demo:' || CASE WHEN d % 2 = 0 THEN 'cashier' ELSE 'cashier2' END)::uuid,
       c.t0 - d * interval '1 day' - interval '5 hours', c.t0 - d * interval '1 day' + interval '3 hours', 2000000, NULL::numeric, NULL::numeric,
       '', c.t0 - d * interval '1 day' - interval '5 hours', c.t0 - d * interval '1 day' - interval '5 hours'
FROM tmp_ctx c CROSS JOIN generate_series(2, 6) d;

-- Tiền cọc đặt bàn. Không có link payOS đang chờ: link do ứng dụng tạo bằng payOS thật khi lễ tân bấm tạo link
-- thu cọc hoặc thu ngân tạo QR; link giả sẽ bị payOS từ chối khi tác vụ nền hỏi trạng thái.
INSERT INTO payments
(id, bill_id, reservation_id, cashier_shift_id, amount, method, status, tendered, created_by_id, transaction_reference,
 payos_order_code, checkout_url, qr_code, idempotency_key, paid_at, note, created_at, updated_at)
SELECT pg_temp.q('pay:res:' || p.k), CASE WHEN p.k = 12 THEN pg_temp.q('bill:' || pg_temp.bc('005')) END, pg_temp.q('res:' || p.k),
       CASE WHEN p.method = 'CASH' THEN pg_temp.q('cashier:open') END, r.deposit_amount, p.method, p.status,
       CASE WHEN p.method = 'CASH' THEN r.deposit_amount END,
       CASE WHEN p.method = 'CASH' THEN md5('restosphere:demo:cashier')::uuid END,
       CASE WHEN p.method = 'PAYOS' AND p.status = 'COMPLETED' THEN pg_temp.ref('res:' || p.k) END,
       CASE WHEN p.method = 'PAYOS' THEN 1793000000000000 + p.k * 1000 + 7 END,
       NULL, NULL,
       pg_temp.q('idem:res:' || p.k)::text,
       CASE WHEN p.status = 'COMPLETED' THEN p.paid_at END,
       NULL, p.created_at, p.created_at
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
(6, 'PAYOS', 'COMPLETED', c.t0 - interval '23 hours', c.t0 - interval '23 hours'),
(7, 'CASH', 'COMPLETED', c.t0 - interval '90 minutes', c.t0 - interval '90 minutes'),
(12, 'CASH', 'COMPLETED', c.t0 - interval '75 minutes', c.t0 - interval '75 minutes'),
(14, 'PAYOS', 'COMPLETED', c.t0 - interval '11 days' + interval '1 hour', c.t0 - interval '11 days' + interval '1 hour'),
(15, 'PAYOS', 'COMPLETED', c.t0 - interval '11 days' + interval '1 hour', c.t0 - interval '11 days' + interval '1 hour'),
(16, 'PAYOS', 'COMPLETED', c.t0 - interval '11 days' + interval '1 hour', c.t0 - interval '11 days' + interval '1 hour')
) AS p(k, method, status, paid_at, created_at)
JOIN reservations r ON r.id = pg_temp.q('res:' || p.k);

-- Thanh toán hóa đơn
INSERT INTO payments
(id, bill_id, cashier_shift_id, amount, method, status, tendered, created_by_id, transaction_reference, payos_order_code,
 checkout_url, qr_code, idempotency_key, paid_at, note, created_at, updated_at)
SELECT pg_temp.q('pay:bill:' || p.key), b.id,
       CASE WHEN p.method = 'CASH' THEN pg_temp.q('cashier:' || p.shift) END,
       CASE WHEN p.part THEN floor(b.total / 2) ELSE b.total END, p.method, p.status,
       CASE WHEN p.method = 'CASH' THEN ceil((CASE WHEN p.part THEN floor(b.total / 2) ELSE b.total END) / 100000.0) * 100000 END,
       CASE WHEN p.method = 'CASH' THEN md5('restosphere:demo:cashier')::uuid END,
       CASE WHEN p.method = 'PAYOS' AND p.status = 'COMPLETED' THEN pg_temp.ref('bill:' || p.key) END,
       CASE WHEN p.method = 'PAYOS' THEN p.code END,
       NULL, NULL,
       pg_temp.q('idem:bill:' || p.key)::text, CASE WHEN p.status = 'COMPLETED' THEN p.paid_at END,
       NULL, p.paid_at, p.paid_at
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
('B004', pg_temp.bc('004'), 'CASH', 'COMPLETED', true, NULL::bigint, 'open', c.t0 - interval '4 minutes'),
('H01', pg_temp.bc('H01'), 'CASH', 'COMPLETED', false, NULL, 'open', c.t0 - interval '3 hours 40 minutes'),
('H02', pg_temp.bc('H02'), 'CASH', 'COMPLETED', false, NULL, 'prev', c.t0 - interval '26 hours')
) AS p(key, bill_code, method, status, part, code, shift, paid_at)
JOIN bills b ON b.code = p.bill_code
UNION ALL
SELECT pg_temp.q('pay:bill:' || s.bill_code), b.id,
       CASE WHEN s.key LIKE 'D_1' THEN pg_temp.q('cashier:D' || substring(s.key from 2 for 1)) END, b.total,
       CASE WHEN s.key LIKE 'D_1' THEN 'CASH' ELSE 'PAYOS' END, 'COMPLETED',
       CASE WHEN s.key LIKE 'D_1' THEN ceil(b.total / 100000.0) * 100000 END,
       CASE WHEN s.key LIKE 'D_1' THEN md5('restosphere:demo:cashier')::uuid END,
       CASE WHEN s.key LIKE 'D_2' THEN pg_temp.ref('bill:' || s.bill_code) END,
       CASE WHEN s.key LIKE 'D_2' THEN 1793100000000000 + substring(s.key from 2 for 1)::bigint * 10 + 2 END, NULL, NULL,
       pg_temp.q('idem:bill:' || s.bill_code)::text, s.paid_at, NULL, s.paid_at, s.paid_at
FROM tmp_sess s JOIN bills b ON b.code = s.bill_code WHERE s.key LIKE 'D_%';

UPDATE cashier_shifts cs SET expected_cash = cs.opening_cash + x.cash,
       counted_cash = CASE WHEN cs.closed_at IS NOT NULL THEN cs.opening_cash + x.cash END
FROM (SELECT s.id, coalesce(sum(p.amount) FILTER (WHERE p.method = 'CASH' AND p.status = 'COMPLETED'), 0) AS cash
      FROM cashier_shifts s LEFT JOIN payments p ON p.cashier_shift_id = s.id
      WHERE s.id IN (SELECT pg_temp.q('cashier:' || k) FROM unnest(ARRAY['open', 'prev', 'D2', 'D3', 'D4', 'D5', 'D6']) k)
      GROUP BY s.id) x
WHERE cs.id = x.id;

-- Mã đã dùng: hóa đơn H01 dùng mã thành viên, H02 dùng mã chỉ còn một lượt.
INSERT INTO discount_code_redemptions (id, discount_code_id, bill_id, customer_id, redeemed_at)
SELECT pg_temp.q('redeem:' || b.code), b.discount_code_id, b.id, b.discount_customer_id, b.paid_at
FROM bills b WHERE b.id IN (SELECT pg_temp.q('bill:' || bill_code) FROM tmp_sess)
  AND b.status = 'PAID' AND b.discount_code_id IS NOT NULL;

UPDATE discount_codes d SET used_count = (SELECT count(*) FROM discount_code_redemptions r WHERE r.discount_code_id = d.id)
WHERE d.code IN (SELECT code FROM tmp_codes);

-- ===== 12. Yêu cầu chờ duyệt =====

INSERT INTO approval_requests
(id, type, status, requested_by, target_type, target_id, amount, reason, payload, created_at, updated_at)
SELECT pg_temp.q('approval:' || a.k), a.type, 'PENDING', md5('restosphere:demo:' || a.requester)::uuid, a.target_type,
       a.target_id, a.amount, a.reason, a.payload::text, c.t0 - a.mins * interval '1 minute', c.t0 - a.mins * interval '1 minute'
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
(1, 'CANCEL_ITEM', 'waiter', 'ORDER_ITEM', pg_temp.q('item:S1:i3'), 300000::numeric,
  'Khách đổi ý, xin hủy món đang chế biến', NULL::jsonb, 12),
(2, 'MERGE_TABLE', 'waiter2', 'TABLE_SESSION', pg_temp.q('sess:S8'), NULL,
  'Hai bàn cùng một nhóm khách, xin ghép hóa đơn', jsonb_build_object('otherSessionId', pg_temp.q('sess:S9')), 10),
(3, 'SPLIT_TABLE', 'waiter', 'TABLE_SESSION', pg_temp.q('sess:S1'), NULL,
  'Một khách ngồi sang bàn khác',
  jsonb_build_object('targetTableId', pg_temp.q('table:A06'), 'guestCount', 1,
    'items', jsonb_build_array(jsonb_build_object('itemId', pg_temp.q('item:S1:i2'), 'quantity', 2))), 8)
) AS a(k, type, requester, target_type, target_id, amount, reason, payload, mins);

-- ===== 13. Thông báo và nhật ký =====
-- path của thông báo cho Phục vụ là id phiên. Khi check-in, ứng dụng gửi riêng cho từng Phục vụ của khu (và Phục vụ
-- chưa phân khu), nên thông báo "chờ nhận bàn A04" có hai bản gửi cho waiter và waiter3.

INSERT INTO notifications (id, title, body, kind, path, audience_role, recipient_id, created_at, updated_at)
SELECT pg_temp.q('notification:' || n.k), n.title, n.body, n.kind, n.path, n.role,
       CASE WHEN n.personal IS NOT NULL THEN md5('restosphere:demo:' || n.personal)::uuid END,
       c.t0 - n.mins * interval '1 minute', c.t0 - n.mins * interval '1 minute'
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
(1, 'Tài khoản bị khóa', 'Tài khoản locked@restosphere.test đang bị khóa', 'ACCOUNT', '/admin/employees', 'ADMIN', NULL::text, 60),
(2, 'Cập nhật cấu hình nhà hàng', 'Quản trị viên vừa cập nhật giờ mở cửa', 'SETTINGS_UPDATED', '/admin/audit-logs', 'ADMIN', NULL, 55),
(3, 'Yêu cầu hủy món chờ duyệt', 'Bàn A07 xin hủy món cơm chiên hải sản', 'APPROVAL', '/manager/approvals', 'MANAGER', NULL, 12),
(4, 'Yêu cầu ghép bàn chờ duyệt', 'Ghép bàn B03 và B04', 'TABLE_CHANGE_REQUEST', '/manager/approvals', 'MANAGER', NULL, 10),
(5, 'Đặt bàn mới từ web', (SELECT code FROM tmp_res_code WHERE k = 1) || ' · Nguyễn Hoài Anh', 'NEW_WEB_RESERVATION', pg_temp.q('res:1')::text, 'RECEPTIONIST', NULL, 30),
(6, 'Cọc sắp hết hạn', (SELECT code FROM tmp_res_code WHERE k = 3) || ' còn 2 phút để thanh toán cọc', 'DEPOSIT_EXPIRING', pg_temp.q('res:3')::text, 'RECEPTIONIST', NULL, 13),
(7, 'Món sẵn sàng', 'Bàn A07 có món bò lúc lắc sẵn sàng phục vụ', 'ORDER_READY', pg_temp.q('sess:S1')::text, 'WAITER', NULL, 3),
(8, 'Khách xin thêm nước', 'Bàn B03 cần xác nhận món nháp', 'ORDER', pg_temp.q('sess:S8')::text, 'WAITER', 'waiter2', 5),
(9, 'Món mới cần chế biến', 'Bàn A07 vừa gửi thêm 2 món', 'NEW_ORDER', pg_temp.q('order:S1:3')::text, 'KITCHEN', NULL, 8),
(10, 'Thiếu nguyên liệu', 'Lẩu Thái hải sản bị từ chối ở bàn A07', 'ITEM_REJECTED', pg_temp.q('order:S1:2')::text, 'KITCHEN', NULL, 20),
(11, 'Khách yêu cầu thanh toán', 'Bàn B02 đã thanh toán một phần', 'PAYMENT_REQUEST', pg_temp.q('bill:' || pg_temp.bc('004'))::text, 'CASHIER', NULL, 4),
(12, 'Cọc tiền mặt chờ thu', (SELECT code FROM tmp_res_code WHERE k = 4) || ' chờ thu cọc tại quầy', 'DEPOSIT_CASH', pg_temp.q('res:4')::text, 'CASHIER', NULL, 4),
(13, 'Khách đặt đã đến, chờ nhận bàn A04', (SELECT code FROM tmp_res_code WHERE k = 13) || ' · 2 khách', 'RESERVATION_ARRIVED', pg_temp.q('sess:S10')::text, NULL, 'waiter', 2),
(14, 'Khách đặt đã đến, chờ nhận bàn A04', (SELECT code FROM tmp_res_code WHERE k = 13) || ' · 2 khách', 'RESERVATION_ARRIVED', pg_temp.q('sess:S10')::text, NULL, 'waiter3', 2)
) AS n(k, title, body, kind, path, role, personal, mins);

INSERT INTO notification_reads (id, notification_id, employee_id, read_at, created_at)
SELECT pg_temp.q('read:' || r.k), pg_temp.q('notification:' || r.k), md5('restosphere:demo:' || r.account)::uuid,
       c.t0 - interval '1 minute', c.t0 - interval '1 minute'
FROM tmp_ctx c CROSS JOIN (VALUES (2, 'admin'), (4, 'manager'), (6, 'receptionist'), (10, 'kitchen'), (12, 'cashier')) AS r(k, account);

INSERT INTO audit_logs (id, actor_id, action, target_type, target_id, description, created_at)
SELECT pg_temp.q('audit:' || a.k), md5('restosphere:demo:' || a.actor)::uuid, a.action, a.target_type, a.target_id,
       a.description, c.t0 - a.mins * interval '1 minute'
FROM tmp_ctx c CROSS JOIN LATERAL (VALUES
(1, 'admin', 'SETTINGS_UPDATED', 'RESTAURANT', md5('restosphere:demo:admin')::uuid, 'Cập nhật giờ mở cửa', 55),
(2, 'cashier', 'PAYMENT_COMPLETED', 'BILL', pg_temp.q('bill:' || pg_temp.bc('004')), 'Thu một phần hóa đơn ' || pg_temp.bc('004'), 4),
(3, 'cashier', 'DISCOUNT_CODE_APPLIED', 'BILL', pg_temp.q('bill:' || pg_temp.bc('002')), 'Áp mã GIAM10 cho hóa đơn ' || pg_temp.bc('002'), 6),
(4, 'cashier', 'PAYMENT_COMPLETED', 'BILL', pg_temp.q('bill:' || pg_temp.bc('H01')), 'Thu đủ hóa đơn ' || pg_temp.bc('H01'), 220)
) AS a(k, actor, action, target_type, target_id, description, mins);

DROP TABLE tmp_ctx, tmp_codes, tmp_table_codes, tmp_gone_tables, tmp_gone_reservations, tmp_gone_bills, tmp_gone_sessions,
    tmp_gone_items, tmp_gone_shifts, tmp_gone_cashier, tmp_gone_payments, tmp_gone_approvals, tmp_gone_notifications,
    tmp_sess, tmp_lines, tmp_res, tmp_res_code, tmp_preorder;
