alter table restaurant_settings add column early_check_in_minutes integer default 60 not null;
alter table restaurant_settings add constraint ck_restaurant_settings_early_check_in_minutes check (early_check_in_minutes between 0 and 180);
