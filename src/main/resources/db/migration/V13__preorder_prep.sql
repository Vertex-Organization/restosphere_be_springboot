alter table reservation_items add column status varchar(20) default 'WAITING' not null;
alter table reservation_items add column chef_id uuid;
alter table reservation_items add column started_at timestamptz;
alter table reservation_items add column ready_at timestamptz;
alter table reservation_items add column rejection_reason varchar(1000);
alter table reservation_items add column version bigint default 0 not null;
alter table reservation_items add constraint fk_reservation_items_chef foreign key (chef_id) references employees (id);
alter table reservation_items add constraint ck_reservation_items_status check (status in ('WAITING', 'PREPARING', 'READY', 'REJECTED', 'CANCELLED'));

alter table restaurant_settings add column preorder_lead_minutes integer default 30 not null;
alter table restaurant_settings add constraint ck_restaurant_settings_preorder_lead_minutes check (preorder_lead_minutes between 10 and 180);

alter table restaurant_settings alter column deposit_rate_percent set default 100;
update restaurant_settings set deposit_rate_percent = 100 where deposit_rate_percent = 50;
