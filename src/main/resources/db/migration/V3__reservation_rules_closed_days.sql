alter table restaurant_settings add column booking_window_days integer default 365 not null;
alter table restaurant_settings add column deposit_rate_percent integer default 50 not null;
alter table restaurant_settings add column group_guest_threshold integer default 20 not null;
alter table restaurant_settings add column group_deposit_amount bigint default 0 not null;
alter table restaurant_settings add constraint ck_restaurant_settings_reservation_rules check (booking_window_days between 1 and 365 and deposit_rate_percent between 0 and 100 and group_guest_threshold between 2 and 200 and group_deposit_amount between 0 and 50000000);

create table closed_days (
    id uuid not null,
    day date not null,
    reason varchar(255),
    created_by uuid,
    created_at timestamptz not null,
    updated_at timestamptz not null
);
alter table closed_days add constraint pk_closed_days primary key (id);
alter table closed_days add constraint uq_closed_days_day unique (day);
alter table closed_days add constraint fk_closed_days_created_by foreign key (created_by) references employees (id);
