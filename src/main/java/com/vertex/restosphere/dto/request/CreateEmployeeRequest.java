package com.vertex.restosphere.dto.request;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateEmployeeRequest(
        @NotBlank @Size(min = 2, max = 150) String fullName,
        @NotBlank @Email @Size(max = 254) String email,
        @Size(max = 30) String phone,
        @NotNull Role role,
        @NotBlank @Size(min = 6, max = 128) String password) {

    public CreateEmployeeRequest {
        email = email == null ? null : email.strip();
        phone = phone == null || phone.isBlank() ? null : Values.normalizePhone(phone.strip());
    }
}
