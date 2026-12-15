-- Cashier shifts can be turned off (app.cashier.shifts-enabled=false). A cash or manual-transfer
-- payment then belongs to no shift, so the database no longer requires one. When shifts are on,
-- the service still puts every counter payment into the cashier's open shift.
alter table payments drop constraint ck_payments_rules;
alter table payments add constraint ck_payments_rules check (((amount > 0) AND ((tendered IS NULL) OR (tendered >= 0)) AND ((bill_id IS NOT NULL) OR (reservation_id IS NOT NULL))));
