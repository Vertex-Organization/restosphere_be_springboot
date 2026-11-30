alter table approval_requests drop constraint ck_approval_requests_type;
alter table approval_requests add constraint ck_approval_requests_type check (type in ('DISCOUNT', 'CANCEL_ITEM', 'RESERVATION', 'BILL_ADJUSTMENT', 'PAYMENT_VOID', 'MENU_STATUS', 'MERGE_TABLE', 'SPLIT_TABLE'));
alter table approval_requests add column payload text;
