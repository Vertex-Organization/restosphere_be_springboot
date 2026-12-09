ALTER TABLE areas ADD COLUMN floor_zone integer;
ALTER TABLE areas ADD CONSTRAINT areas_floor_zone_range CHECK (floor_zone BETWEEN 1 AND 3);
ALTER TABLE areas ADD CONSTRAINT areas_floor_zone_unique UNIQUE (floor_zone);

WITH ranked AS (
    SELECT id, row_number() OVER (ORDER BY sort_order, name, id) AS zone FROM areas
)
UPDATE areas a SET floor_zone = ranked.zone FROM ranked WHERE a.id = ranked.id AND ranked.zone <= 3;

ALTER TABLE restaurant_tables ADD COLUMN floor_slot integer;
ALTER TABLE restaurant_tables ADD CONSTRAINT restaurant_tables_floor_slot_range CHECK (floor_slot BETWEEN 0 AND 11);
WITH ranked AS (
    SELECT t.id, a.floor_zone, row_number() OVER (PARTITION BY area_id ORDER BY code, t.id) - 1 AS slot
    FROM restaurant_tables t JOIN areas a ON a.id = t.area_id
)
UPDATE restaurant_tables t SET floor_slot = ranked.slot FROM ranked
WHERE t.id = ranked.id AND ranked.floor_zone IS NOT NULL
AND ranked.slot < CASE WHEN ranked.floor_zone = 3 THEN 12 ELSE 4 END;
ALTER TABLE restaurant_tables ADD CONSTRAINT restaurant_tables_floor_position_unique
    UNIQUE (area_id, floor_slot) DEFERRABLE INITIALLY DEFERRED;
