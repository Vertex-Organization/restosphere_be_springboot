alter table restaurant_settings add column deposit_rate_percent integer default 50 not null;
alter table restaurant_settings add column group_guest_threshold integer default 20 not null;
alter table restaurant_settings add column group_deposit_amount bigint default 0 not null;
alter table restaurant_settings add constraint ck_restaurant_settings_reservation_rules check (deposit_rate_percent between 0 and 100 and group_guest_threshold between 2 and 200 and group_deposit_amount between 0 and 50000000);