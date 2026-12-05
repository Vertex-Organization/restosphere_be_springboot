update menu_items set price_unit = 'portion' where price_unit = 'kg';

update order_items set unit = 'portion' where unit = 'kg';

create temporary table kg_rounded_bills as
select distinct s.bill_id
from order_items i
join orders o on o.id = i.order_id
join table_sessions s on s.id = o.session_id
where i.quantity <> trunc(i.quantity);

update order_items set quantity = greatest(1, ceil(quantity)) where quantity <> trunc(quantity);

update reservation_items set quantity = greatest(1, ceil(quantity)) where quantity <> trunc(quantity);

update bills
set subtotal = x.subtotal,
    discount = x.discount,
    service_charge = x.service,
    tax_amount = x.tax,
    total = x.subtotal - x.discount + x.service + x.tax,
    version = bills.version + 1,
    updated_at = now()
from (
    select b.id, sums.subtotal, discounts.discount, charges.service, taxes.tax
    from bills b
    join kg_rounded_bills k on k.bill_id = b.id
    cross join restaurant_settings st
    cross join lateral (
        select coalesce(sum(round(i.quantity * i.unit_price)), 0) as subtotal
        from order_items i
        join orders o on o.id = i.order_id
        join table_sessions s on s.id = o.session_id
        where s.bill_id = b.id
          and i.status not in ('DRAFT', 'CANCELLED', 'REJECTED', 'VOIDED')
    ) sums
    cross join lateral (
        select least(
            sums.subtotal,
            case
                when b.discount_value is null then 0
                when b.discount_mode = 'PERCENT' then round(sums.subtotal * b.discount_value / 100)
                else b.discount_value
            end
        ) as discount
    ) discounts
    cross join lateral (
        select round((sums.subtotal - discounts.discount) * st.service_charge_rate / 100) as service
    ) charges
    cross join lateral (
        select round((sums.subtotal - discounts.discount + charges.service) * st.vat_rate / 100) as tax
    ) taxes
    where b.status = 'OPEN' and st.singleton_key = 1
) x
where bills.id = x.id;

update payments p
set status = 'CANCELLED'
from bills b
join kg_rounded_bills k on k.bill_id = b.id
where p.bill_id = b.id
  and b.status = 'OPEN'
  and p.method = 'PAYOS'
  and p.status = 'PENDING'
  and p.amount <> b.total - coalesce(
      (select sum(c.amount) from payments c where c.bill_id = b.id and c.status = 'COMPLETED'), 0);

drop table kg_rounded_bills;

alter table menu_items drop constraint ck_menu_items_price_unit;
alter table menu_items add constraint ck_menu_items_price_unit check (price_unit in ('glass', 'portion', 'bottle'));

alter table order_items add constraint ck_order_items_whole_quantity check (quantity = trunc(quantity));
alter table reservation_items add constraint ck_reservation_items_whole_quantity check (quantity = trunc(quantity));
