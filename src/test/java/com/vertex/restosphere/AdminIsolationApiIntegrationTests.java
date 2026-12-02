package com.vertex.restosphere;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.repository.EmployeeRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminIsolationApiIntegrationTests {
    @Autowired MockMvc mvc;
    @Autowired EmployeeRepository users;

    RequestPostProcessor as(Role role) {
        var u = new Employee();
        u.setEmail(UUID.randomUUID() + "@test.example");
        u.setFullName(role.name());
        u.setPasswordHash("unused");
        u.setRole(role);
        users.save(u);
        return jwt().jwt(j -> j.subject(u.getId().toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void adminCannotUseOperationalAreas() throws Exception {
        var admin = as(Role.ADMIN);
        mvc.perform(get("/api/v1/manager/sessions").with(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/cashier/bills").with(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/workspaces/kitchen").with(admin))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/workspaces/staff").with(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/settings").with(admin)).andExpect(status().isOk());
    }

    @Test
    void operationalRolesStillReachTheirAreas() throws Exception {
        mvc.perform(get("/api/v1/manager/sessions").with(as(Role.MANAGER)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/cashier/bills").with(as(Role.CASHIER))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/workspaces/kitchen").with(as(Role.KITCHEN)))
                .andExpect(status().isOk());
    }
}
