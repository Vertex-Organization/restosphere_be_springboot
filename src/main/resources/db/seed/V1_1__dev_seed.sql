-- Du lieu mau: khu vuc, ban, thuc don (chi nap o profile dev).
CREATE OR REPLACE FUNCTION pg_temp.q(key text) RETURNS uuid LANGUAGE sql IMMUTABLE AS
$$ SELECT md5('restosphere:seed:qa:' || key)::uuid $$;


INSERT INTO areas (id, name, active, sort_order, created_at, updated_at)
SELECT pg_temp.q('area:' || k), name, active, sort_order, now(), now()
FROM (VALUES
('A', 'Khu A · Trong nhà', true, 1),
('B', 'Khu B · Ngoài trời', true, 2),
('C', 'Khu C · Phòng riêng', true, 3),
('D', 'Khu D · Sân thượng (đã đóng)', false, 4)
) AS a(k, name, active, sort_order)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, active = EXCLUDED.active, sort_order = EXCLUDED.sort_order;

INSERT INTO restaurant_tables (id, code, area_id, capacity, status, created_at, updated_at)
SELECT pg_temp.q('table:' || t.code), t.code, pg_temp.q('area:' || left(t.code, 1)),
       t.capacity, t.status, now(), now()
FROM (VALUES
('A01', 2, 'AVAILABLE'), ('A02', 2, 'AVAILABLE'), ('A03', 2, 'AVAILABLE'), ('A04', 2, 'AVAILABLE'),
('A05', 2, 'AVAILABLE'), ('A06', 2, 'AVAILABLE'), ('A07', 4, 'AVAILABLE'), ('A08', 4, 'AVAILABLE'),
('A09', 6, 'AVAILABLE'),
('B01', 4, 'AVAILABLE'), ('B02', 4, 'AVAILABLE'), ('B03', 4, 'AVAILABLE'), ('B04', 6, 'AVAILABLE'),
('B05', 8, 'AVAILABLE'), ('B06', 2, 'AVAILABLE'),
('C01', 10, 'AVAILABLE'), ('C02', 20, 'AVAILABLE'), ('C03', 8, 'AVAILABLE'), ('C04', 6, 'AVAILABLE'),
('D01', 4, 'AVAILABLE'), ('D02', 8, 'AVAILABLE')
) AS t(code, capacity, status)
ON CONFLICT (id) DO UPDATE SET code = EXCLUDED.code, capacity = EXCLUDED.capacity, status = EXCLUDED.status,
    area_id = EXCLUDED.area_id;

INSERT INTO menu_categories (id, name, sort_order, visible, created_at, updated_at)
SELECT md5('restosphere:category:' || slug)::uuid, name, sort_order, true, now(), now()
FROM (VALUES
('signature', 'Đặc sản', 1), ('crab-prawn', 'Cua & tôm', 2),
('squid-fish', 'Mực & cá', 3), ('sharing', 'Món dùng chung', 4),
('rice', 'Cơm & mì', 5), ('hotpot', 'Lẩu', 6), ('main', 'Món khác', 7),
('coffee-tea', 'Cà phê & trà', 8), ('juice', 'Nước ép', 9), ('soft', 'Bia & nước suối', 10)
) AS categories(slug, name, sort_order)
ON CONFLICT DO NOTHING;

INSERT INTO menu_items (id, name, category_id, price, description, image_url, status, created_at, updated_at)
SELECT md5('restosphere:menu:' || slug)::uuid, dishes.name, c.id, price,
       description, NULL, status, now(), now()
FROM (VALUES
('king-crab', 'Cua hoàng đế', 'Đặc sản', 2490000, 'Giá/kg. Thịt chân cua chắc, ngọt đậm; phù hợp 3–5 người.', 'AVAILABLE'),
('lobster', 'Tôm hùm bông', 'Đặc sản', 1890000, 'Giá/kg. Tôm hùm tươi sống, thịt dai ngọt.', 'AVAILABLE'),
('garlic-prawns', 'Tôm sốt tỏi', 'Đặc sản', 320000, 'Giá/phần. Tôm sú áp chảo với bơ tỏi, ăn cùng bánh mì.', 'AVAILABLE'),
('steamed-crab', 'Cua hấp', 'Cua & tôm', 890000, 'Giá/kg. Cua thịt Cà Mau hấp bia.', 'AVAILABLE'),
('grilled-shrimp', 'Tôm nướng', 'Cua & tôm', 280000, 'Giá/phần. Tôm nướng than hoa, phết sa tế nhẹ.', 'AVAILABLE'),
('grilled-squid', 'Mực nướng', 'Mực & cá', 260000, 'Giá/phần. Mực ống một nắng nướng thơm.', 'AVAILABLE'),
('steamed-squid', 'Mực hấp gừng', 'Mực & cá', 240000, 'Giá/phần. Mực tươi hấp gừng sả.', 'AVAILABLE'),
('grilled-fish', 'Cá nướng', 'Mực & cá', 350000, 'Giá/phần. Cá chẽm nguyên con nướng giấy bạc.', 'AVAILABLE'),
('seafood-platter', 'Mâm hải sản', 'Món dùng chung', 1590000, 'Giá/phần. Tôm, cua, mực, nghêu và sò điệp cho 4–6 người.', 'AVAILABLE'),
('seafood-ceviche', 'Gỏi hải sản chanh', 'Món dùng chung', 210000, 'Giá/phần. Tôm, mực tái chanh với hành tím, ớt và rau thơm.', 'AVAILABLE'),
('seafood-rice', 'Cơm chiên hải sản', 'Cơm & mì', 150000, 'Giá/phần. Cơm chiên với tôm, mực và trứng.', 'AVAILABLE'),
('noodles', 'Mì xào hải sản', 'Cơm & mì', 140000, 'Giá/phần. Mì trứng xào với hải sản và rau cải.', 'AVAILABLE'),
('thai-pot', 'Lẩu Thái hải sản', 'Lẩu', 450000, 'Giá/phần. Lẩu chua cay sả, lá chanh với tôm, mực, nghêu.', 'AVAILABLE'),
('old-pot', 'Lẩu nấm', 'Lẩu', 380000, 'Giá/phần. Lẩu nấm thanh ngọt.', 'DISCONTINUED'),
('beef', 'Bò lúc lắc', 'Món khác', 220000, 'Giá/phần. Thăn bò xào với ớt chuông và hành tây.', 'AVAILABLE'),
('chicken', 'Gà nướng muối ớt', 'Món khác', 260000, 'Giá/phần. Gà ta nướng muối ớt.', 'AVAILABLE'),
('peach-tea', 'Trà đào', 'Cà phê & trà', 55000, 'Giá/ly. Trà đen ủ lạnh với đào miếng và sả.', 'AVAILABLE'),
('lemonade', 'Nước chanh', 'Nước ép', 45000, 'Giá/ly. Chanh tươi vắt, ít đường theo yêu cầu.', 'AVAILABLE'),
('orange-juice', 'Nước cam', 'Nước ép', 60000, 'Giá/ly. Cam sành ép tươi mỗi ngày.', 'AVAILABLE'),
('iced-coffee', 'Cà phê sữa đá', 'Cà phê & trà', 45000, 'Giá/ly. Cà phê phin pha với sữa đặc.', 'AVAILABLE'),
('ginger-tea', 'Trà gừng', 'Cà phê & trà', 40000, 'Giá/ly. Gừng tươi với mật ong.', 'AVAILABLE'),
('water', 'Nước suối', 'Bia & nước suối', 20000, 'Giá/chai 500 ml.', 'AVAILABLE'),
('beer', 'Bia tươi', 'Bia & nước suối', 35000, 'Giá/ly. Chỉ phục vụ khách từ 18 tuổi.', 'AVAILABLE')
) AS dishes(slug, name, category_name, price, description, status)
JOIN menu_categories c ON c.name = dishes.category_name
ON CONFLICT DO NOTHING;

UPDATE menu_categories SET menu_group = 'drink'
WHERE id IN (md5('restosphere:category:coffee-tea')::uuid, md5('restosphere:category:juice')::uuid, md5('restosphere:category:soft')::uuid);

UPDATE menu_items SET price_unit = CASE
WHEN description LIKE 'Giá/ly.%' THEN 'glass'
WHEN description LIKE 'Giá/chai%' THEN 'bottle'
ELSE 'portion' END
WHERE id IN (SELECT md5('restosphere:menu:' || slug)::uuid FROM unnest(ARRAY[
'king-crab','lobster','garlic-prawns','steamed-crab','grilled-shrimp','grilled-squid','steamed-squid','grilled-fish',
'seafood-platter','seafood-ceviche','seafood-rice','noodles','thai-pot','old-pot','beef','chicken',
'peach-tea','lemonade','orange-juice','iced-coffee','ginger-tea','water','beer']) AS slug);

UPDATE menu_items m
SET image_url = 'https://res.cloudinary.com/dkm4rdx48/image/upload/v' || photos.version || '/restosphere/menu/' || photos.slug || '.jpg',
    updated_at = now()
FROM (VALUES
('king-crab', '1794883926'), ('lobster', '1794883929'),
('garlic-prawns', '1794883932'), ('steamed-crab', '1794883934'),
('grilled-shrimp', '1794883937'), ('grilled-squid', '1794883940'),
('steamed-squid', '1794883942'), ('grilled-fish', '1794883945'),
('seafood-platter', '1794883948'), ('seafood-ceviche', '1794883951'),
('seafood-rice', '1794883954'), ('noodles', '1794883957'),
('thai-pot', '1794883959'), ('beef', '1794883962'),
('chicken', '1794883964'), ('peach-tea', '1794883966'),
('lemonade', '1794883968'), ('orange-juice', '1794883970'),
('iced-coffee', '1794883972'), ('ginger-tea', '1794883974'),
('water', '1794883976'), ('beer', '1794883978'), ('old-pot', '1794883980')
) AS photos(slug, version)
WHERE m.id = md5('restosphere:menu:' || photos.slug)::uuid AND m.image_url IS NULL;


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

