alter table approval_requests drop constraint ck_approval_requests_type;
alter table approval_requests add constraint ck_approval_requests_type check (type in ('DISCOUNT', 'CANCEL_ITEM', 'RESERVATION', 'BILL_ADJUSTMENT', 'PAYMENT_VOID', 'MENU_STATUS', 'MERGE_TABLE', 'SPLIT_TABLE'));

alter table approval_requests add column source_session_id uuid;
alter table approval_requests add column target_session_id uuid;
alter table approval_requests add column target_table_id uuid;
alter table approval_requests add column guest_count integer;
alter table approval_requests add constraint fk_approval_requests_source_session foreign key (source_session_id) references table_sessions (id);
alter table approval_requests add constraint fk_approval_requests_target_session foreign key (target_session_id) references table_sessions (id);
alter table approval_requests add constraint fk_approval_requests_target_table foreign key (target_table_id) references restaurant_tables (id);
create index idx_approval_requests_source_session_id on approval_requests (source_session_id);
create index idx_approval_requests_target_session_id on approval_requests (target_session_id);
create index idx_approval_requests_target_table_id on approval_requests (target_table_id);

create table approval_request_items (
    approval_request_id uuid not null,
    order_item_id uuid not null,
    constraint pk_approval_request_items primary key (approval_request_id, order_item_id),
    constraint fk_approval_request_items_request foreign key (approval_request_id) references approval_requests (id),
    constraint fk_approval_request_items_item foreign key (order_item_id) references order_items (id)
);
create index idx_approval_request_items_order_item_id on approval_request_items (order_item_id);
