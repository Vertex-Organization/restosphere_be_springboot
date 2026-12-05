create table discount_codes (
    id uuid not null,
    code varchar(30) not null,
    mode varchar(20) not null,
    value numeric(14,2) not null,
    min_subtotal numeric(14,0) default 0 not null,
    max_discount numeric(14,0),
    starts_at timestamptz not null,
    ends_at timestamptz not null,
    usage_limit integer,
    used_count integer default 0 not null,
    member_only boolean default false not null,
    active boolean default true not null,
    created_by_id uuid,
    version bigint default 0 not null,
    created_at timestamptz not null,
    updated_at timestamptz not null
);

create table discount_code_redemptions (
    id uuid not null,
    discount_code_id uuid not null,
    bill_id uuid not null,
    customer_id uuid,
    redeemed_at timestamptz not null
);

alter table bills add column discount_code_id uuid;
alter table bills add column discount_customer_id uuid;

alter table discount_codes add constraint pk_discount_codes primary key (id);
alter table discount_code_redemptions add constraint pk_discount_code_redemptions primary key (id);

alter table discount_codes add constraint uq_discount_codes_code unique (code);
alter table discount_codes add constraint ck_discount_codes_code check (code ~ '^[A-Z0-9]{3,30}$');
alter table discount_codes add constraint ck_discount_codes_mode check (mode in ('PERCENT', 'AMOUNT'));
alter table discount_codes add constraint ck_discount_codes_rules check (
    value > 0
    and (mode <> 'PERCENT' or value <= 100)
    and ends_at > starts_at
    and min_subtotal >= 0
    and (max_discount is null or max_discount > 0)
    and (usage_limit is null or usage_limit > 0)
    and used_count >= 0
);

alter table discount_codes add constraint fk_discount_codes_created_by foreign key (created_by_id) references employees (id);
alter table discount_code_redemptions add constraint fk_discount_code_redemptions_code foreign key (discount_code_id) references discount_codes (id);
alter table discount_code_redemptions add constraint fk_discount_code_redemptions_bill foreign key (bill_id) references bills (id);
alter table discount_code_redemptions add constraint fk_discount_code_redemptions_customer foreign key (customer_id) references customers (id);
alter table bills add constraint fk_bills_discount_code foreign key (discount_code_id) references discount_codes (id);
alter table bills add constraint fk_bills_discount_customer foreign key (discount_customer_id) references customers (id);

create unique index uq_discount_code_redemptions_code_customer
    on discount_code_redemptions (discount_code_id, customer_id)
    where customer_id is not null;
create unique index uq_discount_code_redemptions_bill on discount_code_redemptions (bill_id);
