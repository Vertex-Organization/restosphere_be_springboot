package com.vertex.restosphere.service;

import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bàn nhìn từ Phục vụ và việc mở bàn cho khách vãng lai. */
public interface WaiterTableService {

    /**
     * Mọi bàn kèm {@code reservation} (đơn đặt đã xác nhận trong 24 giờ tới, nếu có), {@code
     * openable}, và {@code blockCode}/{@code blockReason} khi bàn không mở được.
     */
    List<Map<String, Object>> list(Employee waiter);

    /**
     * Mở một phiên trên mỗi bàn, chung một hóa đơn; {@code waiter} trở thành người phụ trách. Điều
     * kiện được kiểm tra dưới khóa nhà hàng nên hai Phục vụ mở cùng bàn chỉ một người thành công.
     */
    Bill open(Employee waiter, List<UUID> tableIds, int guests, String guestName);
}
