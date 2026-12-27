package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V13: migrate a DB that is still at V12 (old data) up to the latest version. */
class PreorderPrepMigrationTests {

    private static final String SETTINGS =
            "insert into restaurant_settings (id, buffer_minutes, email_notifications,"
                    + " hold_minutes, no_show_minutes, online_reservations, service_charge_rate,"
                    + " singleton_key, vat_rate, revision, name, deposit_rate_percent, created_at,"
                    + " updated_at) values (gen_random_uuid(), 15, true, 15, 30, true, 0, 1, 0, 0,"
                    + " 'R', %d, now(), now())";

    private static Flyway flyway(PostgreSQLContainer pg, String target) {
        return Flyway.configure()
                .dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    private static long one(Statement st, String sql) throws Exception {
        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void upgradeFromV12(int oldRate, Checker check) throws Exception {
        try (PostgreSQLContainer pg =
                new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))) {
            pg.start();
            flyway(pg, "12").migrate();
            try (Connection c =
                            DriverManager.getConnection(
                                    pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                    Statement st = c.createStatement()) {
                st.execute(SETTINGS.formatted(oldRate));
                flyway(pg, "latest").migrate();
                check.run(st);
            }
        }
    }

    interface Checker {
        void run(Statement st) throws Exception;
    }

    @Test
    void upgradesOldDataAndSwitchesDefaultDepositFrom50To100() throws Exception {
        upgradeFromV12(
                50,
                st -> {
                    assertThat(one(st, "select deposit_rate_percent from restaurant_settings"))
                            .isEqualTo(100);
                    assertThat(one(st, "select preorder_lead_minutes from restaurant_settings"))
                            .isEqualTo(30);

                    // Column default for new rows.
                    st.execute("delete from restaurant_settings");
                    st.execute(SETTINGS.replace(", deposit_rate_percent", "").replace(", %d", ""));
                    assertThat(one(st, "select deposit_rate_percent from restaurant_settings"))
                            .isEqualTo(100);

                    assertThatThrownBy(
                                    () ->
                                            st.execute(
                                                    "update restaurant_settings set"
                                                            + " preorder_lead_minutes = 9"))
                            .hasMessageContaining("preorder_lead_minutes");
                    assertThatThrownBy(
                                    () ->
                                            st.execute(
                                                    "update restaurant_settings set"
                                                            + " preorder_lead_minutes = 181"))
                            .hasMessageContaining("preorder_lead_minutes");
                    st.execute("update restaurant_settings set preorder_lead_minutes = 10");
                    st.execute("update restaurant_settings set preorder_lead_minutes = 180");
                });
    }

    @Test
    void keepsCustomDepositRate() throws Exception {
        upgradeFromV12(
                70,
                st ->
                        assertThat(one(st, "select deposit_rate_percent from restaurant_settings"))
                                .isEqualTo(70));
    }

    @Test
    void reservationItemsGetStatusColumnsDefaultingToWaiting() throws Exception {
        try (PostgreSQLContainer pg =
                new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))) {
            pg.start();
            flyway(pg, "12").migrate();
            try (Connection c =
                            DriverManager.getConnection(
                                    pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                    Statement st = c.createStatement()) {
                flyway(pg, "latest").migrate();
                assertThat(
                                one(
                                        st,
                                        "select count(*) from information_schema.columns where"
                                                + " table_name = 'reservation_items' and"
                                                + " column_name in ('status','chef_id','started_at',"
                                                + "'ready_at','rejection_reason','version')"))
                        .isEqualTo(6);
                assertThat(
                                one(
                                        st,
                                        "select count(*) from pg_constraint where conname ="
                                                + " 'ck_reservation_items_status'"))
                        .isEqualTo(1);
                assertThat(
                                one(
                                        st,
                                        "select count(*) from information_schema.columns where"
                                                + " table_name = 'reservation_items' and"
                                                + " column_name = 'status' and column_default"
                                                + " like '%WAITING%'"))
                        .isEqualTo(1);
            }
        }
    }
}
