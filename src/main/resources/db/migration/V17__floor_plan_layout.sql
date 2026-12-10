-- Free-form floor plan: positions are percentages of the floor image (center for tables,
-- top-left for areas). Null keeps the legacy zone/slot placement until the plan is saved.
alter table restaurant_tables
    add column plan_x double precision,
    add column plan_y double precision,
    add column plan_w double precision,
    add column plan_h double precision,
    add column plan_rotation integer,
    add column plan_shape varchar(10);
alter table restaurant_tables add constraint restaurant_tables_plan_shape
    check (plan_shape is null or plan_shape in ('RECT', 'ROUND'));

alter table areas
    add column plan_x double precision,
    add column plan_y double precision,
    add column plan_w double precision,
    add column plan_h double precision;

alter table restaurant_settings add column floor_plan_url varchar(500);
