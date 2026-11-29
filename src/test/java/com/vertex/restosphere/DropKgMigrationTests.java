package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

class DropKgMigrationTests {

    private static void insert(JdbcTemplate jdbc, String table, String overrides) {
        var pairs = new ArrayList<String[]>();
        for (String pair : overrides.split(";")) {
            if (!pair.isBlank()) {
                pairs.add(pair.split("=", 2));
            }
        }
        var given = pairs.stream().map(p -> p[0]).toList();
        if (!given.contains("id")) {
            pairs.add(new String[] {"id", "'" + UUID.randomUUID() + "'"});
        }
        var columns =
                jdbc.queryForList(
                        "select column_name, data_type from information_schema.columns"
                                + " where table_name = ? and is_nullable = 'NO'"
                                + " and column_default is null and table_schema = 'public'",
                        table);
        for (var column : columns) {
            String name = (String) column.get("column_name");
            if (!name.equals("id") && !given.contains(name)) {
                pairs.add(new String[] {name, literal((String) column.get("data_type"))});
            }
        }
        jdbc.execute(
                "insert into "
                        + table
                        + " ("
                        + String.join(",", pairs.stream().map(p -> p[0]).toList())
                        + ") values ("
                        + String.join(",", pairs.stream().map(p -> p[1]).toList())
                        + ")");
    }

    private static String literal(String type) {
        return switch (type) {
            case "uuid" -> "'" + UUID.randomUUID() + "'";
            case "integer", "bigint", "smallint", "numeric" -> "1";
            case "boolean" -> "false";
            case "timestamp with time zone", "timestamp without time zone" -> "now()";
            default -> "'x'";
        };
    }

    private static void migrate(DataSource dataSource, String target) {
        var config = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        config.load().migrate();
    }

    private static SingleConnectionDataSource open(PostgreSQLContainer postgres) {
        return new SingleConnectionDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword(), true);
    }

    private static String uuid() {
        return "'" + UUID.randomUUID() + "'";
    }

    @Test
    void migrationConvertsKgDataAndTightensConstraints() {
        try (var postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))) {
            postgres.start();
            var dataSource = open(postgres);
            migrate(dataSource, "1");
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("set session_replication_role = replica");
            insert(jdbc, "menu_items", "price_unit='kg';status='AVAILABLE'");
            insert(jdbc, "order_items", "unit='kg';quantity=1.375;status='SUBMITTED'");
            insert(jdbc, "order_items", "quantity=0.001;status='SUBMITTED'");
            insert(jdbc, "order_items", "quantity=2;status='SUBMITTED'");
            insert(jdbc, "reservation_items", "quantity=2.500");
            insert(jdbc, "reservation_items", "quantity=3");

            migrate(dataSource, null);

            assertEquals(
                    "portion",
                    jdbc.queryForObject("select price_unit from menu_items", String.class));
            assertEquals(
                    "1,2,2",
                    String.join(
                            ",",
                            jdbc.queryForList(
                                    "select quantity::int::text from order_items order by"
                                            + " quantity",
                                    String.class)));
            assertEquals(
                    0,
                    jdbc.queryForObject(
                            "select count(*) from order_items where unit = 'kg'", Integer.class));
            assertEquals(
                    "3,3",
                    String.join(
                            ",",
                            jdbc.queryForList(
                                    "select quantity::int::text from reservation_items",
                                    String.class)));
            assertThrows(
                    Exception.class, () -> jdbc.update("update order_items set quantity = 1.5"));
            assertThrows(
                    Exception.class,
                    () -> jdbc.update("update reservation_items set quantity = 1.5"));
            assertThrows(
                    Exception.class, () -> jdbc.update("update menu_items set price_unit = 'kg'"));
        }
    }

    private static String bill(String id, String status, String extra) {
        return "id="
                + id
                + ";code='B-"
                + UUID.randomUUID()
                + "';status='"
                + status
                + "';subtotal=1;total=1;discount=0;service_charge=0;tax_amount=0;version=0"
                + extra;
    }

    private static void billWithItem(
            JdbcTemplate jdbc, String billId, String quantity, String price, String status) {
        String sessionId = uuid();
        String orderId = uuid();
        insert(
                jdbc,
                "table_sessions",
                "id=" + sessionId + ";bill_id=" + billId + ";status='OPEN'");
        insert(
                jdbc,
                "orders",
                "id="
                        + orderId
                        + ";session_id="
                        + sessionId
                        + ";status='SUBMITTED';round_number=1");
        insert(
                jdbc,
                "order_items",
                "order_id="
                        + orderId
                        + ";quantity="
                        + quantity
                        + ";unit_price="
                        + price
                        + ";status='"
                        + status
                        + "'");
    }

    private static String totals(JdbcTemplate jdbc, String billId) {
        return jdbc.queryForObject(
                "select subtotal || ',' || discount || ',' || service_charge || ',' || tax_amount"
                        + " || ',' || total || ',' || version from bills where id = "
                        + billId,
                String.class);
    }

    @Test
    void unpaidBillsMatchTheirRoundedLinesAfterTheMigration() {
        try (var postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))) {
            postgres.start();
            var dataSource = open(postgres);
            migrate(dataSource, "1");
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("set session_replication_role = replica");
            if (jdbc.queryForObject("select count(*) from restaurant_settings", Integer.class)
                    == 0) {
                insert(
                        jdbc,
                        "restaurant_settings",
                        "singleton_key=1;service_charge_rate=5;vat_rate=10");
            }
            jdbc.update(
                    "update restaurant_settings set service_charge_rate = 5, vat_rate = 10"
                            + " where singleton_key = 1");

            String plain = uuid();
            insert(jdbc, "bills", bill(plain, "OPEN", ""));
            billWithItem(jdbc, plain, "1.375", "100000", "SERVED");
            billWithItem(jdbc, plain, "1", "50000", "REJECTED");
            billWithItem(jdbc, plain, "3", "10000", "SERVED");
            insert(
                    jdbc,
                    "payments",
                    "bill_id=" + plain + ";amount=5;method='PAYOS';status='PENDING'");

            String discounted = uuid();
            insert(
                    jdbc,
                    "bills",
                    bill(discounted, "OPEN", ";discount_mode='PERCENT';discount_value=10"));
            billWithItem(jdbc, discounted, "0.5", "100000", "SERVED");

            String paid = uuid();
            insert(jdbc, "bills", bill(paid, "PAID", ""));
            billWithItem(jdbc, paid, "0.5", "100000", "SERVED");

            String untouched = uuid();
            insert(jdbc, "bills", bill(untouched, "OPEN", ""));
            billWithItem(jdbc, untouched, "2", "100000", "SERVED");

            migrate(dataSource, null);

            assertEquals("230000,0,11500,24150,265650,1", totals(jdbc, plain));
            assertEquals("100000,10000,4500,9450,103950,1", totals(jdbc, discounted));
            assertEquals("1,0,0,0,1,0", totals(jdbc, paid));
            assertEquals("1,0,0,0,1,0", totals(jdbc, untouched));
            assertEquals(
                    "CANCELLED",
                    jdbc.queryForObject(
                            "select status from payments where bill_id = " + plain,
                            String.class));
            assertEquals(
                    0,
                    jdbc.queryForObject(
                            "select count(*) from pg_tables where tablename = 'kg_rounded_bills'",
                            Integer.class));
        }
    }
}
