alter table order_items add column preorder_item_id uuid;
alter table order_items add constraint fk_order_items_preorder foreign key (preorder_item_id) references reservation_items (id) on delete set null;
create index idx_order_items_preorder_item_id on order_items (preorder_item_id);
