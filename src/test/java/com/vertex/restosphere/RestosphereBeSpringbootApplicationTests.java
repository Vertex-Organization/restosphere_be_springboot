package com.vertex.restosphere;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        properties = {
            "spring.config.import=",
            "spring.docker.compose.enabled=false",
            "app.mail.enabled=false",
            "app.security.bootstrap-admin.email=",
            "app.security.bootstrap-admin.password="
        })
class RestosphereBeSpringbootApplicationTests {
    @Test
    void contextLoads() {}
}
