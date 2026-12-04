package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;

/**
 * The QA sample data covers the agreed scenarios, is internally consistent and can be reapplied.
 */
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("dev")
@SpringBootTest(
        properties = {
            "spring.config.import=",
            "spring.docker.compose.enabled=false",
            "app.mail.enabled=false",
            "app.security.bootstrap-admin.email=",
            "app.security.bootstrap-admin.password="
        })
class QaSeedTests {
    private static final String SEED_SCRIPT = "db/seed/V10_1__qa_seed.sql";
    private static final String TABLES =
            "employees,areas,restaurant_tables,menu_categories,menu_items,customers,discount_codes,"
                    + "discount_code_redemptions,shifts,shift_assignments,cashier_shifts,reservations,"
                    + "reservation_tables,reservation_items,table_sessions,orders,order_items,bills,"
                    + "payments,approval_requests,notifications,notification_reads,closed_days";

    @Autowired DataSource dataSource;

    private String assignedArea(String account) {
        return new JdbcTemplate(dataSource)
                .queryForObject(
                        "select coalesce(a.name,'') from employees e left join areas a on"
                                + " a.id=e.assigned_area_id where e.email=?",
                        String.class,
                        account + "@restosphere.test");
    }

    // Bill codes are generated like the app does, so tests find a bill through the table it sits
    // on.
    private static String billOn(String tableCode) {
        return "(select s.bill_id from table_sessions s join restaurant_tables t on t.id=s.table_id"
                + " where t.code='"
                + tableCode
                + "' order by s.started_at desc limit 1)";
    }

    private static final String SAMPLE_BILLS =
            "(select distinct s.bill_id from table_sessions s join restaurant_tables t on"
                    + " t.id=s.table_id where t.code ~ '^[ABCD][0-9]{2}$')";

    private long count(String sql) {
        return new JdbcTemplate(dataSource).queryForObject(sql, Long.class);
    }

    @Test
    void everyRoleHasTwoAccountsAndOneAccountIsLocked() {
        for (var role : new String[] {"ADMIN", "MANAGER", "RECEPTIONIST", "KITCHEN", "CASHIER"}) {
            assertTrue(
                    count("select count(*) from employees where role='" + role + "' and enabled")
                            >= 2,
                    role);
        }
        assertEquals(3, count("select count(*) from employees where role='WAITER' and enabled"));
        assertEquals(1, count("select count(*) from employees where not enabled"));
        assertEquals("Khu A · Trong nhà", assignedArea("waiter"));
        assertEquals("Khu B · Ngoài trời", assignedArea("waiter2"));
        assertEquals("", assignedArea("waiter3"));
        assertEquals(
                1,
                count(
                        "select count(*) from shifts where name='Ca sắp bắt đầu' and"
                                + " starts_at between now() and now() + interval '30 minutes'"));
        assertEquals(
                1,
                count(
                        "select count(*) from shifts s where s.name in ('Ca trưa','Ca tối','Ca sắp bắt đầu') and"
                                + " s.minimum_staff > (select count(*) from shift_assignments a"
                                + " where a.shift_id=s.id)"));
        assertEquals(
                2,
                count(
                        "select count(*) from shifts where name in ('Ca trưa', 'Ca"
                                + " tối') and (starts_at at time zone 'Asia/Ho_Chi_Minh')::date ="
                                + " (now() at time zone 'Asia/Ho_Chi_Minh')::date"));
    }

    @Test
    void areasTablesAndMenuCoverTheAgreedStates() {
        assertEquals(3, count("select count(*) from areas where active and name like 'Khu %'"));
        assertEquals(1, count("select count(*) from areas where not active"));
        assertEquals(
                "2,4,6,8,10,20",
                String.join(
                        ",",
                        new JdbcTemplate(dataSource)
                                .queryForList(
                                        "select distinct capacity from restaurant_tables order by"
                                                + " capacity",
                                        String.class)));
        assertEquals(
                4,
                count(
                        "select count(distinct status) from restaurant_tables where code ~"
                                + " '^[ABCD][0-9]{2}$'"));
        assertEquals(
                6,
                count(
                        "select count(*) from restaurant_tables where capacity=2 and area_id in"
                                + " (select id from areas where name like '%Khu A%')"));
        assertEquals(1, count("select count(*) from menu_categories where not visible"));
        assertEquals(3, count("select count(distinct status) from menu_items"));
        assertEquals(3, count("select count(distinct price_unit) from menu_items"));
        assertTrue(count("select count(*) from menu_items where status='AVAILABLE'") >= 8);
        assertTrue(count("select count(*) from menu_items where price >= 4000000") >= 1);
        assertTrue(
                count("select count(*) from menu_items where description ilike '%dị ứng%'") >= 1);
        assertEquals(0, count("select count(*) from menu_items where description like '%Giá/kg%'"));
    }

    @Test
    void discountCodesCoverEveryCase() {
        assertEquals(
                1,
                count(
                        "select count(*) from discount_codes where code='GIAM10' and"
                                + " mode='PERCENT' and max_discount=100000 and min_subtotal=300000"));
        assertEquals(
                1,
                count(
                        "select count(*) from discount_codes where mode='AMOUNT' and code='GIAM50K'"));
        assertEquals(
                1, count("select count(*) from discount_codes where mode='PERCENT' and value=100"));
        assertEquals(
                1,
                count(
                        "select count(*) from discount_codes where code='KHAITRUONG' and"
                                + " usage_limit-used_count=1"));
        assertEquals(
                1,
                count(
                        "select count(*) from discount_codes where code='SINHNHAT50K' and"
                                + " used_count>=usage_limit"));
        assertEquals(1, count("select count(*) from discount_codes where not active"));
        assertEquals(1, count("select count(*) from discount_codes where starts_at > now()"));
        assertEquals(1, count("select count(*) from discount_codes where ends_at < now()"));
        assertEquals(1, count("select count(*) from discount_codes where member_only"));
        assertEquals(
                1,
                count(
                        "select count(*) from customers c join discount_code_redemptions r on"
                                + " r.customer_id=c.id"));
        assertEquals(
                2, count("select count(*) from customers where enabled and email is not null"));
        assertEquals(2, count("select count(*) from customers where enabled and email is null"));
        assertEquals(
                1, count("select count(*) from customers where not enabled and email is not null"));
        assertEquals(
                1, count("select count(*) from customers where not enabled and email is null"));
    }

    @Test
    void reservationsCoverEveryStatusChannelAndEdgeCase() {
        // Check-in opens the sessions at once, so no booking stays in ARRIVED any more.
        assertEquals(7, count("select count(distinct status) from reservations"));
        assertEquals(3, count("select count(distinct source) from reservations"));
        // Waiting-for-deposit bookings carry no payOS link: links are created by the app against
        // the
        // real payOS, and a made-up one makes the background job fail when it asks payOS about it.
        assertEquals(
                1,
                count(
                        "select count(*) from reservations r where status='PENDING' and"
                                + " deposit_due_at > now() + interval '10 minutes' and"
                                + " deposit_cash_requested_at is null and not exists"
                                + " (select 1 from payments p where p.reservation_id=r.id)"));
        assertEquals(
                0,
                count("select count(*) from payments where method='PAYOS' and status='PENDING'"));
        assertEquals(
                1,
                count(
                        "select count(*) from reservations where status='PENDING' and"
                                + " deposit_due_at between now() and now() + interval '5 minutes'"
                                + " and deposit_cash_requested_at is null"));
        assertEquals(
                1,
                count(
                        "select count(*) from reservations where status='PENDING' and"
                                + " deposit_cash_requested_at is not null"));
        assertEquals(
                1,
                count(
                        "select count(*) from reservations where status='CONFIRMED' and"
                                + " deposit_amount is null and phone='0976284153'"));
        assertEquals(
                1,
                count(
                        "select count(*) from reservations where phone='0945738261' and status="
                                + "'CONFIRMED' and deposit_amount > 0"));
        assertEquals(
                "1000000",
                new JdbcTemplate(dataSource)
                        .queryForObject(
                                "select deposit_amount::text from reservations where phone="
                                        + "'0918352746'",
                                String.class));
        assertEquals(
                2,
                count(
                        "select count(*) from reservations r where guest_count >= 20 and (select"
                                + " count(*) from reservation_tables t where t.reservation_id=r.id)"
                                + " >= 2"));
        assertEquals(
                3,
                count("select count(*) from table_sessions where bill_id=" + billOn("C01") + ""));
        assertEquals(
                9,
                count(
                        "select count(*) from reservations r where exists (select 1 from"
                                + " reservation_items i where i.reservation_id=r.id)"
                                + " and deposit_amount is not null"));
        assertEquals(
                "1,1,1",
                new JdbcTemplate(dataSource)
                                .queryForList(
                                        """
                                select count(*) from reservations
                                where status='CANCELLED' and deposit_amount is not null
                                group by case
                                  when (updated_at-created_at) < 0.25*(starts_at-created_at) then 1
                                  when (updated_at-created_at) <= 0.75*(starts_at-created_at) then 2
                                  else 3 end
                                order by 1
                                """,
                                        String.class)
                                .stream()
                                .reduce((x, y) -> x + "," + y)
                                .orElse(""));
        assertEquals(1, count("select count(*) from reservations where status='NO_SHOW'"));
        assertEquals(1, count("select count(*) from reservations where status='REJECTED'"));
        assertEquals(
                1,
                count(
                        "select count(*) from reservations where (starts_at at time zone"
                                + " 'Asia/Ho_Chi_Minh')::date = (now() at time zone"
                                + " 'Asia/Ho_Chi_Minh')::date + 7 and status='CONFIRMED'"));
        assertEquals(
                1,
                count(
                        "select count(*) from (select phone, starts_at from reservations where"
                                + " status='PENDING' group by phone, starts_at having count(*)=2) d"));
        assertEquals(
                1,
                count(
                        "select count(*) from reservations where status='CONFIRMED' and starts_at"
                                + " between now() - interval '15 minutes' and now() - interval"
                                + " '10 minutes'"));
        assertEquals(
                1,
                count(
                        "select count(*) from reservations where status='CONFIRMED' and starts_at"
                                + " between now() - interval '30 minutes' and now() - interval"
                                + " '25 minutes'"));
        assertEquals(
                0,
                count("select count(*) from reservations where code !~ '^RS-[0-9]{6}-[0-9]{3}$'"));
    }

    @Test
    void serviceScenariosAreLoaded() {
        assertEquals(
                "CANCELLED,DRAFT,PREPARING,READY,REJECTED,SERVED,SUBMITTED",
                String.join(
                        ",",
                        new JdbcTemplate(dataSource)
                                .queryForList(
                                        "select distinct status from order_items i where exists"
                                                + " (select 1 from orders o join table_sessions s"
                                                + " on s.id=o.session_id join bills b on"
                                                + " b.id=s.bill_id where o.id=i.order_id and"
                                                + " b.id="
                                                + billOn("A07")
                                                + ") order by 1",
                                        String.class)));
        assertEquals(
                "CANCEL_ITEM,MERGE_TABLE,SPLIT_TABLE",
                String.join(
                        ",",
                        new JdbcTemplate(dataSource)
                                .queryForList(
                                        "select type from approval_requests where status='PENDING'"
                                                + " order by type",
                                        String.class)));
        assertEquals(
                1,
                count(
                        "select count(*) from bills where id="
                                + billOn("A08")
                                + " and discount_code_id"
                                + " is not null and requested_at is not null and status='OPEN'"));
        assertEquals(
                1,
                count(
                        "select count(*) from bills b where id="
                                + billOn("B02")
                                + " and (select"
                                + " sum(amount) from payments p where p.bill_id=b.id and"
                                + " p.status='COMPLETED') < b.total"));
        assertEquals(
                1,
                count(
                        "select count(*) from cashier_shifts where closed_at is null and"
                                + " opening_cash > 0"));
        assertEquals(
                0,
                count("select count(*) from incidents")
                        + count("select count(*) from payments where method='MANUAL_TRANSFER'")
                        + count(
                                "select count(*) from approval_requests where type in"
                                        + " ('DISCOUNT','PAYMENT_VOID')")
                        + count(
                                "select count(*) from notifications where title like '%duyệt giảm"
                                        + " giá%'")
                        + count(
                                "select count(*) from restaurant_settings where bank_name is not"
                                        + " null or bank_account_number is not null or bank_bin is"
                                        + " not null"));
        assertEquals(
                6,
                count(
                        "select count(distinct audience_role) from notifications where audience_role"
                                + " is not null"));
        assertTrue(count("select count(*) from notification_reads") >= 3);
        assertTrue(
                count(
                                "select count(*) from notifications n where not exists (select 1"
                                        + " from notification_reads r where r.notification_id=n.id)")
                        >= 3);
    }

    // The data must look like a real restaurant: no DEMO / SEED marker in any text a user can see.
    @Test
    void noRowCarriesASampleMarker() {
        var columns =
                List.of(
                        "employees.full_name",
                        "areas.name",
                        "restaurant_tables.code",
                        "menu_categories.name",
                        "menu_items.name",
                        "menu_items.description",
                        "customers.full_name",
                        "customers.email",
                        "customers.note",
                        "discount_codes.code",
                        "shifts.name",
                        "cashier_shifts.note",
                        "reservations.code",
                        "reservations.customer_name",
                        "reservations.email",
                        "reservations.note",
                        "bills.code",
                        "bills.discount_reason",
                        "payments.note",
                        "payments.transaction_reference",
                        "payments.checkout_url",
                        "payments.qr_code",
                        "approval_requests.reason",
                        "notifications.title",
                        "notifications.body",
                        "audit_logs.action",
                        "audit_logs.description",
                        "closed_days.reason",
                        "restaurant_settings.name",
                        "restaurant_settings.facebook",
                        "restaurant_settings.instagram",
                        "restaurant_settings.tiktok");
        for (var column : columns) {
            var parts = column.split("\\.");
            assertEquals(
                    0,
                    count(
                            "select count(*) from "
                                    + parts[0]
                                    + " where "
                                    + parts[1]
                                    + " ilike '%demo%' or "
                                    + parts[1]
                                    + " ilike '%seed%'"),
                    column);
        }
    }

    @Test
    void settingsMatchTheAgreedDefaults() {
        assertEquals(
                1,
                count(
                        "select count(*) from restaurant_settings where deposit_rate_percent=50"
                                + " and group_guest_threshold=20 and group_deposit_amount=1000000"
                                + " and booking_window_days=7 and hold_minutes=15 and"
                                + " no_show_minutes=30 and buffer_minutes=15 and"
                                + " service_charge_rate=5 and vat_rate=8 and online_reservations"
                                + " and facebook like 'https://%' and instagram like 'https://%'"
                                + " and tiktok like 'https://%' and logo_url is null and"
                                + " email is not null and phone is not null"));
        assertEquals(
                1,
                count(
                        "select count(*) from closed_days where start_date > (now() at time zone"
                                + " 'Asia/Ho_Chi_Minh')::date + 7"));
    }

    @Test
    void billsFollowTheAppFormulaAndPaymentsMatchTheShifts() {
        assertEquals(
                0,
                count(
                        """
                        select count(*) from bills b cross join restaurant_settings s
                        left join discount_codes dc on dc.id=b.discount_code_id
                        cross join lateral (select coalesce(sum(round(i.quantity*i.unit_price)),0) sub
                          from order_items i join orders o on o.id=i.order_id
                          join table_sessions t on t.id=o.session_id
                          where t.bill_id=b.id
                          and i.status not in ('DRAFT','CANCELLED','REJECTED','VOIDED')) x
                        where b.id in %1$s and (b.subtotal<>x.sub
                          or b.service_charge<>round((b.subtotal-b.discount)*s.service_charge_rate/100)
                          or b.tax_amount<>round((b.subtotal-b.discount+b.service_charge)*s.vat_rate/100)
                          or b.total<>b.subtotal-b.discount+b.service_charge+b.tax_amount
                          or b.discount<>least(b.subtotal, case
                              when b.discount_value is null then 0
                              when b.discount_mode='PERCENT' then least(
                                round(b.subtotal*b.discount_value/100),
                                coalesce(dc.max_discount, round(b.subtotal*b.discount_value/100)))
                              else b.discount_value end))
                        """
                                .formatted(SAMPLE_BILLS)));
        assertEquals(
                0,
                count(
                        """
                        select count(*) from bills b where b.id in %1$s and
                        ((b.status='PAID' and b.total <> (select coalesce(sum(amount),0)
                            from payments p where p.bill_id=b.id and p.status='COMPLETED'))
                         or (b.status='OPEN' and b.total > 0 and b.total <= (select coalesce(sum(amount),0)
                            from payments p where p.bill_id=b.id and p.status='COMPLETED')))
                        """
                                .formatted(SAMPLE_BILLS)));
        assertEquals(
                0,
                count(
                        """
                        select count(*) from payments p join cashier_shifts cs on cs.id=p.cashier_shift_id
                        where p.created_at<cs.opened_at or p.created_at>coalesce(cs.closed_at, now())
                        or (p.method='CASH' and p.tendered<p.amount)
                        """));
        assertEquals(
                0,
                count(
                        """
                        select count(*) from cashier_shifts cs where cs.expected_cash <>
                        cs.opening_cash + coalesce((select sum(amount) from payments p
                          where p.cashier_shift_id=cs.id and p.method='CASH' and p.status='COMPLETED'),0)
                        """));
        assertEquals(
                0,
                count(
                        "select count(*) from restaurant_tables t where t.status='OCCUPIED' and"
                                + " not exists (select 1 from table_sessions s where"
                                + " s.table_id=t.id and s.status<>'CLOSED')"));
    }

    @Test
    void reapplyingTheDataKeepsTheSameRowsAndDropsTesterRowsOnSampleTables() throws Exception {
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update(
                "insert into employees (id,email,password_hash,full_name,role,enabled,created_at,"
                        + "updated_at) values (gen_random_uuid(), 'tester.extra@restosphere.test',"
                        + " 'x', 'Tester', 'WAITER', true, now(), now())");
        jdbc.update(
                "insert into customers (id,full_name,phone,enabled,marketing_consent,created_at,"
                        + "updated_at) values (gen_random_uuid(), 'Tester Customer', '0988000111',"
                        + " true, false, now(), now())");
        var before = snapshot(jdbc);
        jdbc.update(
                "insert into reservations (id,code,customer_name,phone,guest_count,starts_at,"
                        + "ends_at,status,source,created_at,updated_at) values"
                        + " ('00000000-0000-0000-0000-0000000000a1','TESTER-R-1','Tester','0988000222',"
                        + "2, now() + interval '3 days', now() + interval '3 days 2 hours',"
                        + " 'CONFIRMED','WEB', now(), now())");
        jdbc.update(
                "insert into reservation_tables (id,reservation_id,table_id,created_at) values"
                        + " (gen_random_uuid(),'00000000-0000-0000-0000-0000000000a1',"
                        + "md5('restosphere:seed:qa:table:A03')::uuid, now())");
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                ScriptUtils.executeSqlScript(connection, new ClassPathResource(SEED_SCRIPT));
                connection.commit();
            } finally {
                connection.setAutoCommit(true);
            }
        }
        assertEquals(before, snapshot(jdbc));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "select count(*) from reservations where code='TESTER-R-1'", Long.class));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "select count(*) from employees where email='tester.extra@restosphere.test'",
                        Long.class));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "select count(*) from customers where phone='0988000111'", Long.class));
        jdbc.update("delete from employees where email='tester.extra@restosphere.test'");
        jdbc.update("delete from customers where phone='0988000111'");
    }

    private Map<String, String> snapshot(JdbcTemplate jdbc) {
        var result = new LinkedHashMap<String, String>();
        for (var table : TABLES.split(",")) {
            result.put(
                    table,
                    jdbc.queryForObject(
                            "select coalesce(string_agg(id::text, ',' order by id),'') from "
                                    + table,
                            String.class));
        }
        return result;
    }
}
