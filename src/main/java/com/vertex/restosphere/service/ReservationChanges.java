package com.vertex.restosphere.service;

import java.util.Map;

/** Khách tự đổi lịch đặt trên web: gửi OTP về email của lịch, xác thực, rồi lưu thay đổi. */
public interface ReservationChanges {

    /** Gửi mã OTP về email của lịch. Trả về email đã che và số giây phải chờ để gửi lại. */
    Map<String, Object> sendCode(Map<String, Object> input);

    /** Kiểm tra OTP. Trả về token đổi lịch và thông tin hiện tại của lịch. */
    Map<String, Object> verify(Map<String, Object> input);

    /** Lưu thay đổi bằng token đã nhận khi xác thực OTP. */
    Map<String, Object> change(Map<String, Object> input);

    /** Hủy lịch bằng token đã nhận khi xác thực OTP. */
    Map<String, Object> cancel(Map<String, Object> input);
}
