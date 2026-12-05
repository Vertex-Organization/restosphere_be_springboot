alter table restaurant_settings add column booking_window_days integer default 7 not null;
alter table restaurant_settings add constraint ck_restaurant_settings_booking_window_days check (booking_window_days between 1 and 365);
