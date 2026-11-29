alter table approval_requests add column payload varchar(4000);
alter table approval_requests drop constraint ck_approval_requests_type;
alter table approval_requests add constraint ck_approval_requests_type check (type in ('DISCOUNT', 'CANCEL_ITEM', 'RESERVATION', 'BILL_ADJUSTMENT', 'PAYMENT_VOID', 'MENU_STATUS', 'TABLE_MERGE', 'TABLE_SPLIT'));

update approval_requests
set status = 'REJECTED', decision_note = 'Tính năng đã gỡ', decided_at = now(), updated_at = now()
where status = 'PENDING' and type not in ('TABLE_MERGE', 'TABLE_SPLIT');
