alter table order_items add column served_by uuid;
alter table order_items add constraint fk_order_items_served_by foreign key (served_by) references employees (id) on delete set null;
create index idx_order_items_served_by on order_items (served_by);
