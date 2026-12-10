create table storefront_banners (
    id uuid not null,
    title varchar(80) not null,
    description varchar(500) not null default '',
    image_url varchar(500) not null,
    link varchar(500) not null,
    visible boolean not null default true,
    sort_order integer not null,
    created_at timestamptz not null,
    updated_at timestamptz not null
);
alter table storefront_banners add constraint pk_storefront_banners primary key (id);
create index idx_storefront_banners_sort on storefront_banners (sort_order);

create table content_pages (
    id uuid not null,
    title varchar(120) not null,
    slug varchar(80) not null,
    body text not null default '',
    status varchar(20) not null default 'DRAFT',
    created_at timestamptz not null,
    updated_at timestamptz not null
);
alter table content_pages add constraint pk_content_pages primary key (id);
alter table content_pages add constraint uq_content_pages_slug unique (slug);
alter table content_pages add constraint ck_content_pages_status check (status in ('DRAFT', 'PUBLISHED', 'ARCHIVED'));
alter table content_pages add constraint ck_content_pages_body_len check (char_length(body) <= 20000);

create table menu_item_meta (
    menu_item_id uuid not null,
    featured boolean not null default false,
    hidden boolean not null default false,
    updated_at timestamptz not null
);
alter table menu_item_meta add constraint pk_menu_item_meta primary key (menu_item_id);
alter table menu_item_meta add constraint fk_menu_item_meta_item foreign key (menu_item_id) references menu_items (id) on delete cascade;