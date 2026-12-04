package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Phục vụ mở bàn cho khách vãng lai; nhiều bàn dùng chung một hóa đơn. */
public record OpenTableRequest(
        @NotEmpty(message = "Chọn ít nhất một bàn.")
                @Size(max = 20, message = "Mở tối đa 20 bàn cùng lúc.")
                List<@NotNull(message = "Mã bàn không hợp lệ.") UUID> tableIds,
        @Min(value = 1, message = "Số khách tối thiểu là 1.")
                @Max(value = 200, message = "Số khách tối đa là 200.")
                int guests,
        @Size(max = 150, message = "Tên khách tối đa 150 ký tự.") String guestName) {}
