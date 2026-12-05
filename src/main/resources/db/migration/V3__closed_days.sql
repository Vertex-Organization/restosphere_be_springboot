create table closed_days (
    id uuid not null,
    start_date date not null,
    end_date date not null,
    reason varchar(150),
    created_at timestamptz not null,
    updated_at timestamptz not null
);
alter table closed_days add constraint pk_closed_days primary key (id);
alter table closed_days add constraint ck_closed_days_range check (end_date >= start_date);
create index idx_closed_days_end_date on closed_days (end_date);
