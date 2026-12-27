-- How the cashier settled a deposit bigger than the bill. REFUND_CASH is paid back from the drawer
-- and is taken off the shift's expected cash; VOLUNTARY means the guest chose to leave it.
-- Null when there was no surplus. The amount and shift are kept so the shift can balance later.
alter table bills add column deposit_surplus_method varchar(20);
alter table bills add column deposit_surplus_amount numeric(14,0);
alter table bills add column deposit_surplus_shift_id uuid;
alter table bills add constraint ck_bills_deposit_surplus_method
    check (deposit_surplus_method is null or deposit_surplus_method in ('REFUND_CASH', 'VOLUNTARY'));
alter table bills add constraint fk_bills_deposit_surplus_shift
    foreign key (deposit_surplus_shift_id) references cashier_shifts (id);
