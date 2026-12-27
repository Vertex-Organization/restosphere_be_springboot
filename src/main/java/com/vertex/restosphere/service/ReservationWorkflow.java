package com.vertex.restosphere.service;

import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationTable;
import java.util.List;
import java.util.Map;

/** Đặt bàn: tạo, tra cứu, gán bàn, đổi trạng thái và lịch sử. */
public interface ReservationWorkflow {

    Map<String, Object> settings();

    Map<String, Object> createPublic(Map<String, Object> input);

    /**
     * Form web hỏi trước khu nào đã kín cho ngày giờ + số khách (cùng cách tính với lúc tạo đơn),
     * không giữ chỗ. Kèm mã + số điện thoại thì bỏ qua chính lịch đó (khách đang tự đổi lịch).
     */
    Map<String, Object> availability(Map<String, Object> input);

    Reservation create(Map<String, Object> input, Employee actor, boolean web);

    Map<String, Object> lookup(Map<String, Object> input);

    Map<String, Object> cancelPublic(Map<String, Object> input);

    /**
     * Lịch khách muốn tự đổi: theo mã + số điện thoại, hoặc theo số điện thoại + khung giờ bị trùng
     * (khách vừa bị chặn đặt trùng nên chưa biết mã).
     */
    Reservation findForChange(Map<String, Object> input);

    /** Ném lỗi nếu khách không còn được tự đổi lịch này online. */
    void requireGuestChangeAllowed(Reservation r);

    /** Khách tự đổi lịch (đã xác thực OTP qua email). Trả về thông tin công khai mới. */
    Map<String, Object> changePublic(Reservation r, Map<String, Object> input);

    /**
     * Khách tra cứu bằng mã đặt bàn (ra đúng lịch đó) hoặc số điện thoại (ra mọi lịch của số đó,
     * lịch sắp tới gần nhất trước). Chỉ trả thông tin an toàn để hiện công khai.
     */
    Map<String, Object> search(Map<String, Object> input);

    /** Khách tự hủy lịch sau khi xác thực OTP. */
    Map<String, Object> cancelByGuest(Reservation r, String reason);

    int expireNoShows();

    /**
     * Xác nhận đặt bàn ngay khi cọc đã trả đủ (PENDING -> CONFIRMED), tự xếp bàn nếu chưa có. Không
     * ném lỗi khi hết bàn: đặt bàn giữ PENDING và lễ tân được báo xếp tay.
     */
    boolean confirmAfterDeposit(Reservation r);

    void assign(Reservation r, String tableId);

    /** Gán một hoặc nhiều bàn (đặt bàn đông người); thay toàn bộ bàn đang giữ. */
    void assign(Reservation r, List<String> tableIds);

    List<ReservationTable> assignments(Reservation r);

    boolean active(Reservation r);

    void command(String type, Map<String, Object> c, Employee actor);

    /** Quản lý đã duyệt yêu cầu hủy của lễ tân: hủy đặt bàn thật sự (món đặt trước, email, cọc). */
    void cancelApproved(Reservation r, String reason, Employee manager);

    ReservationTable assignment(Reservation r);

    void history(Reservation r, Employee actor, String action, String description);

    Map<String, Object> publicView(Reservation r);
}
