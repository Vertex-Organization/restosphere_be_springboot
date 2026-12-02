package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** The dev profile loads the sample data through Flyway, once, after the schema migration. */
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
class DevSeedFlywayTests {
    @Autowired DataSource dataSource;

    @Test
    void seedRunsAfterTheSchemaAndOnlyOnce() {
        var jdbc = new JdbcTemplate(dataSource);
        assertEquals(
                "1,1.1,2,3,4,5,6,6.1,7,8",
                String.join(
                        ",",
                        jdbc.queryForList(
                                "select version from flyway_schema_history where success order by"
                                        + " installed_rank",
                                String.class)));
        assertEquals(
                7,
                jdbc.queryForObject(
                        "select count(*) from employees where email like '%@restosphere.test'",
                        Integer.class));
        assertEquals(26, jdbc.queryForObject("select count(*) from bills", Integer.class));
    }

    @Test
    void discountCodeSeedHasTheSampleCodes() {
        var jdbc = new JdbcTemplate(dataSource);
        assertEquals(
                "GIAM10,GIAM50K,HETHAN,THANHVIEN20",
                String.join(
                        ",",
                        jdbc.queryForList(
                                "select code from discount_codes order by code", String.class)));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "select count(*) from discount_codes where code = 'HETHAN'"
                                + " and ends_at < now()",
                        Integer.class));
        assertEquals(
                3,
                jdbc.queryForObject(
                        "select count(*) from discount_codes where ends_at > now()"
                                + " and starts_at <= now() and active",
                        Integer.class));
        assertEquals(
                "200000",
                jdbc.queryForObject(
                        "select max_discount::text from discount_codes where code ="
                                + " 'THANHVIEN20' and member_only and value = 20",
                        String.class));
    }

    @Test
    void kgUnitAndFractionalQuantitiesAreGoneAfterTheMigration() {
        var jdbc = new JdbcTemplate(dataSource);
        assertEquals(
                0,
                jdbc.queryForObject(
                        "select count(*) from menu_items where price_unit = 'kg'", Integer.class));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "select count(*) from order_items where unit = 'kg'", Integer.class));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "select count(*) from order_items where quantity <> trunc(quantity)",
                        Integer.class));
        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("update order_items set quantity = 1.5"));
        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("update reservation_items set quantity = 1.5"));
        assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbc.update("update menu_items set price_unit = 'kg'"));
    }
}
