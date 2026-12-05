package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record ReservationRulesRequest(
        @NotNull(message = "Số ngày cho phép đặt trước phải từ 1 đến 365.")
                @Min(value = 1, message = "Số ngày cho phép đặt trước phải từ 1 đến 365.")
                @Max(value = 365, message = "Số ngày cho phép đặt trước phải từ 1 đến 365.")
                Integer bookingWindowDays,
        @NotNull(message = "Tỷ lệ cọc phải từ 0 đến 100%.")
                @Min(value = 0, message = "Tỷ lệ cọc phải từ 0 đến 100%.")
                @Max(value = 100, message = "Tỷ lệ cọc phải từ 0 đến 100%.")
                Integer depositRatePercent,
        @NotNull(message = "Ngưỡng khách đoàn phải từ 2 đến 200.")
                @Min(value = 2, message = "Ngưỡng khách đoàn phải từ 2 đến 200.")
                @Max(value = 200, message = "Ngưỡng khách đoàn phải từ 2 đến 200.")
                Integer groupGuestThreshold,
        @NotNull(message = "Tiền cọc khách đoàn phải từ 0 đến 50.000.000đ.")
                @Min(value = 0, message = "Tiền cọc khách đoàn phải từ 0 đến 50.000.000đ.")
                @Max(value = 50_000_000, message = "Tiền cọc khách đoàn phải từ 0 đến 50.000.000đ.")
                Long groupDepositAmount) {}
