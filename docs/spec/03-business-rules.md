# 03. Quy tắc nghiệp vụ và con số

Mọi con số có thể chỉnh được đều nằm trong bảng `restaurant_settings` (entity `RestaurantSettings`, chỉ có một dòng). Con số cứng trong code thì ghi rõ file. Muốn đổi con số cứng thành cài đặt thì phải thêm migration (xem `04-ownership-git.md`).

## 1. Đặt bàn

| Quy tắc | Giá trị mặc định | Key `RestaurantSettings` / vị trí trong code | Ai chỉnh |
| --- | --- | --- | --- |
| Bật/tắt đặt bàn online | bật | `onlineReservations` | Admin |
| Đặt trước tối đa | 7 ngày (1–365) | `bookingWindowDays` | Admin |
| Giờ mở cửa | theo từng ngày trong tuần, có ngày nghỉ hằng tuần, cho phép qua đêm; chưa cài bảng 7 ngày thì chuỗi `"10:00 - 22:00"` áp dụng mọi ngày | `weeklyHours` (cột `weekly_hours`), dự phòng `openingHours` | Admin |
| Ngày nghỉ | danh sách khoảng ngày | bảng `closed_days` | Admin |
| Khoảng đệm giữa hai lượt đặt cùng bàn | 15 phút | `bufferMinutes` | Admin |
| Giữ bàn khi khách trễ | 15 phút | `holdMinutes` | Admin |
| Tự đánh dấu không đến | 30 phút sau giờ hẹn | `noShowMinutes` | Admin |
| Thời lượng một lượt ngồi | 120 phút (15–720 nếu nhập) | `ReservationWorkflowImpl.SITTING_MINUTES` (cứng) | Code |
| Check-in sớm tối đa | 60 phút (mặc định, 0 đến 180) | `restaurant_settings.early_check_in_minutes` (Admin → Cài đặt) | Setting |
| Tự xếp bàn trước giờ hẹn | 30 phút | `NO_TABLE_WARNING_MINUTES` (cứng) | Code |
| Đoàn lớn trên web phải đặt trước | ≥ 20 khách, trước 24 giờ | `LARGE_GROUP_GUESTS`, `LARGE_GROUP_NOTICE_HOURS` (cứng) | Code |
| Số khách mỗi đặt bàn | 1–200 | `fill()` | Code |
| Trùng SĐT trùng giờ (web) | hỏi khách xác nhận, không chặn | `overlappingSamePhone` | Code |
| Mã đặt bàn | `RS-ddMMyy-NNN` theo ngày tạo | `newCode` | Code |
| Kiểm tra sức chứa | Tổng khách các đơn trùng giờ ≤ tổng ghế các bàn trong khu, và ≤ tổng ghế cả nhà hàng (tính cả đơn không chọn khu chưa gán bàn; không xét từng bàn). Form web hỏi trước `POST /reservations/availability` (cùng hàm đếm, chỉ đọc, không giữ chỗ) để khóa khu đã kín; lúc gửi `fill()` vẫn kiểm lại | `fill()`, `availability()` | Code |

## 2. Cọc

| Quy tắc | Giá trị | Key / vị trí | Ai chỉnh |
| --- | --- | --- | --- |
| Cọc theo món đặt trước | 100% tiền món đặt trước (đã chốt; code hiện là 50%) | `depositRatePercent` (0–100) | Admin |
| Ngưỡng đoàn phải cọc | ≥ 20 khách | `groupGuestThreshold` (2–200) | Admin |
| Cọc tối thiểu cho đoàn | 0đ | `groupDepositAmount` (0–50.000.000) | Admin |
| Công thức | `cọc = max(round(tiền món đặt trước × rate%), cọc đoàn nếu đủ ngưỡng)`; bằng 0 thì không cần cọc | `requireDepositForPreorder` | |
| Hạn trả cọc | Web: 15 phút kể từ lúc tạo. Điện thoại / tại quầy: sớm hơn trong "tạo + 24 giờ" và "giờ hẹn − 2 giờ", nhưng ít nhất 15 phút từ lúc tạo. Xem bên dưới | `ReservationWorkflowImpl.depositDueAt` (cứng) | Code |
| Cọc gắn vào bill | Gắn vào bill đầu tiên khi check-in; các bàn khác của cùng đơn không mang cọc | `attachDepositToBill` | |

**Hạn cọc theo nguồn đặt [ĐÃ CHỐT, đã làm ở phiếu T1].** 15 phút hợp lý cho khách web đang ở trang thanh toán, nhưng không hợp lý cho đơn qua điện thoại hẹn tuần sau mới đến đóng tiền:
- Web: 15 phút kể từ lúc tạo.
- Điện thoại / tại quầy: hạn = sớm hơn trong hai mốc "tạo + 24 giờ" và "giờ hẹn − 2 giờ", nhưng ít nhất 15 phút kể từ lúc tạo.
- Khi lễ tân bấm "chuyển thu ngân thu cọc tiền mặt": hạn mới = muộn hơn trong (hạn hiện tại) và (lúc bấm + 30 phút). Không bao giờ rút ngắn hạn đang có.

**Sửa đặt bàn tính lại cọc [ĐÃ LÀM, T2]** nếu đơn còn PENDING và chưa trả cọc (số tiền và hạn cọc; link payOS cũ bị hủy khi số tiền đổi, không tự tạo link mới). Đơn đã trả cọc thì giữ nguyên số cọc. Đơn CONFIRMED chỉ được **thêm** món đặt trước (thêm món mới hoặc tăng số lượng), không bớt hay bỏ món đã đặt, và chỉ đến trước giờ hẹn max(120 phút, `preorderLeadMinutes` + 30) [ĐÃ CHỐT 15/12/2026, Thái]; dòng món cũ giữ trạng thái bếp và giá, phần thêm là dòng mới theo giá hiện tại. Lễ tân sửa được email khách ở mọi đơn còn mở.

**Cọc bổ sung khi thêm món vào đơn CONFIRMED [ĐÃ LÀM, ĐÃ CHỐT 16/12/2026, PT]:** món thêm cũng được bếp làm trước khi khách đến, nên chịu cùng tỷ lệ cọc. Sau khi lưu, cọc yêu cầu (`depositAmount`) tính lại theo công thức trên với **toàn bộ** món đặt trước; đã nhận là tổng các payment COMPLETED của đơn; còn thiếu = max(0, cọc yêu cầu − đã nhận). Đơn **vẫn CONFIRMED**. Lễ tân thu phần còn thiếu như cọc thường: tạo link payOS (số tiền = phần còn thiếu) hoặc chuyển thu ngân thu tiền mặt; số tiền đổi thì link payOS cũ bị hủy và phải chuyển thu ngân lại. Hạn cọc bổ sung tính như cọc qua điện thoại (sớm hơn trong "lúc thêm + 24 giờ" và "giờ hẹn − 2 giờ", tối thiểu 15 phút). **Quá hạn mà chưa trả** (mặc định đang dùng, có thể đổi): món thêm vẫn làm và tính vào hóa đơn, lễ tân nhận thông báo một lần; muốn đổi sang "bỏ món thêm" chỉ sửa `ReservationWorkflowImpl.topUpOverdue`. Khi check-in mọi khoản cọc đã nhận cùng gắn vào bill đầu tiên.

## 2b. Món đặt trước

**Quy tắc đã chốt:** món đặt trước **không** được xử lý như món gọi tại chỗ. Khách đặt trước thì **khi đến nơi, món đã sẵn sàng**.

Chi tiết ở `05-preorder-design.md`. Các dòng ghi **đã chốt** là đã được duyệt; dòng còn lại là đề xuất:

| Quy tắc | Giá trị đề xuất | Key |
| --- | --- | --- |
| Bếp bắt đầu làm trước giờ hẹn | **Đã chốt:** thời gian làm món cấu hình được, áp chung cho mọi món (`preorderLeadMinutes`, mặc định 30, từ 10 đến 180) | `preorderLeadMinutes` |
| Bếp thấy đơn đặt trước | Đơn CONFIRMED trong 3 giờ tới | |
| Cọc món đặt trước | 100% tiền món (**đã chốt**) | `depositRatePercent` (đổi mặc định) |
| Giá món đặt trước | Giá lúc đặt; không sửa số lượng tại bàn, gọi thêm thì tính giá hiện tại | |
| Sau CONFIRMED | Không đổi danh sách món đặt trước: không thêm, không bớt, không đổi số lượng (**đã chốt**); đổi giờ được nếu mọi món còn WAITING | |
| Món đặt trước bị bếp từ chối / hết | Không tính tiền; phần cọc tương ứng trừ vào hóa đơn, dư thì hoàn (**đã chốt**) | |
| Khách không đến | Món đã làm bỏ, cọc không hoàn | |

## 3. Tính tiền hóa đơn

```
subtotal    = Σ round(unitPrice × quantity)   (bỏ món DRAFT, CANCELLED, REJECTED, VOIDED)
discount    = PERCENT: round(subtotal × value%)  → nếu là mã giảm giá có maxDiscount thì lấy min
              AMOUNT : value
              luôn ≤ subtotal
service     = round((subtotal − discount) × serviceChargeRate%)
tax (VAT)   = round((subtotal − discount + service) × vatRate%)
total       = subtotal − discount + service + tax
outstanding = max(0, total − tổng payment COMPLETED của bill − cọc của đơn đặt gắn với bill)
```
Làm tròn: `HALF_UP` về đồng nguyên (`Values.whole`). DB có CHECK bắt buộc `total = subtotal − discount + tax + service`.

| Quy tắc | Giá trị | Key / vị trí | Ai chỉnh |
| --- | --- | --- | --- |
| Phí phục vụ | 0% (0–100) | `serviceChargeRate` | Admin |
| VAT | 0% (0–100) | `vatRate` | Admin |
| Đơn vị tiền | VND, số nguyên, tối đa 999.999.999.999 | `currency`, `Values.money` | |
| Số lượng mỗi món | số nguyên 1–999 | `Values.validateQuantity` | Code |
| Giá món chốt khi nào | Lúc gửi bếp (món đặt trước giữ giá lúc đặt). ⚠ Hiện waiter tăng số lượng món đặt trước thì phần tăng vẫn giữ giá cũ | `WaiterServiceImpl.submit` | |
| Thu ngân tự giảm | **Không được (đã chốt).** Mọi khoản giảm ngoài mã phải quản lý duyệt. `cashierDiscountPercent` bỏ khỏi UI, API tự giảm cần chặn | `cashierDiscountPercent` (không dùng) | |
| Quản lý duyệt tối đa | 10.000.000đ | `managerApprovalLimit` | Admin |
| Điều kiện thu tiền | Mọi món đã phục vụ; bill OPEN; đúng version | `requirePayable` | |
| Trả nhiều lần | Cho phép, mỗi lần ≤ còn nợ | `CashierPaymentServiceImpl.create` | |
| Tiền khách đưa (tiền mặt) | ≥ số tiền thu | | |
| Hạn link QR bill | 30 phút | biến môi trường `PAYOS_BILL_LINK_TTL` | Dev |
| Bill đổi số tiền | Tự hủy QR cũ, thu ngân tạo QR mới | `cancelStaleLinks` | |
| Đóng ca | Không cho đóng khi còn QR payOS chờ. Tiền dự kiến = tiền đầu ca + tổng tiền mặt COMPLETED trong ca | `CashierShiftServiceImpl.close` | |

## 4. Hoàn cọc

### 4a. Cọc dư trên hóa đơn **[ĐÃ CHỐT, ĐÃ LÀM, T11]**

Mọi trường hợp **cọc lớn hơn tổng hóa đơn** (khách bỏ bớt món, bếp từ chối món, hóa đơn nhỏ hơn cọc...): phần dư không bị treo.
- Hóa đơn và phiếu in hiện dòng **"Cọc dư cần hoàn: X đ"** (`depositRefund` = cọc − tổng, tối thiểu 0).
- Khi đóng hóa đơn (`close-zero`), thu ngân **bắt buộc chọn** một trong hai, thiếu thì từ chối 400 và hóa đơn vẫn mở:
  - `REFUND_CASH`: hoàn tiền mặt cho khách. Tiền ra từ két của ca đang mở nên khi đóng ca, tiền mặt kỳ vọng được trừ phần này.
  - `VOLUNTARY`: ghi nhận khách tự nguyện để lại, không hoàn.
- Lựa chọn được lưu trên hóa đơn (`deposit_surplus_method`, `deposit_surplus_amount`, `deposit_surplus_shift_id`, migration V14) và hiện trên phiếu in.
- Quản lý nhận thông báo `DEPOSIT_REFUND_DUE` một lần khi hóa đơn có cọc dư được đóng.
- **Không hoàn tiền tự động qua payOS.** Hoàn là thao tác tay của thu ngân.
- Hóa đơn không có cọc dư thì không cần chọn gì; nếu vẫn gửi `surplus` thì bị bỏ qua.

### 4b. Hoàn cọc khi hủy đơn **[CHỜ CHỐT]**

**Code hiện tại:** cọc **không bao giờ hoàn**, kể cả khi nhà hàng là bên hủy. Để tránh tình huống này, code chặn lễ tân từ chối đơn đã trả cọc ("nhờ quản lý duyệt"), nhưng lại không có luồng nào cho quản lý xử lý. Lễ tân vẫn có thể bấm **hủy** đơn CONFIRMED đã có cọc, và khách mất tiền.

**Rủi ro nếu giữ "không hoàn trong mọi trường hợp":**
- Nhà hàng hủy vì lý do của mình (hết bàn, sự cố, đóng cửa đột xuất) mà vẫn giữ tiền khách là không công bằng. Đây là điểm dễ bị hỏi khi bảo vệ đồ án.
- Email gửi khách sẽ ghi "tiền cọc không được hoàn lại" ngay cả khi lỗi thuộc về nhà hàng.

**Đề xuất mặc định (chờ nhóm chốt):**

| Ai hủy | Khi nào | Hoàn cọc |
| --- | --- | --- |
| Khách tự hủy | Trước giờ hẹn ≥ 24 giờ | Không hoàn (giữ như code). Có thể nâng cấp thành hoàn 100% sau này. |
| Khách tự hủy | Trước giờ hẹn < 24 giờ | Không hoàn |
| Khách không đến (NO_SHOW) | | Không hoàn **[ĐÃ CHỐT]**: khách đặt trước mà không đến thì mất cọc; cọc món đặt trước là 100% giá món nên nhà hàng không lỗ phần bếp đã làm sẵn |
| Nhà hàng từ chối hoặc hủy | Bất kỳ | **Hoàn 100%** |
| payOS báo tiền về sau khi đơn đã hủy | | Không khôi phục đơn; quản lý hoàn tay (như code hiện tại) |

**Cách làm tối thiểu cho 7 ngày:** không làm hoàn tiền tự động qua payOS. Khi nhà hàng hủy đơn đã cọc: hệ thống ghi lịch sử "Cần hoàn cọc X đ", báo quản lý, email khách ghi "nhà hàng sẽ liên hệ hoàn cọc". Quản lý hoàn tiền ngoài hệ thống (chuyển khoản) rồi bấm "Đã hoàn" (thêm trạng thái hoặc ghi chú cho payment). Báo cáo "cọc không hoàn" phải loại các khoản đã hoàn.

## 5. Mã giảm giá

| Quy tắc | Vị trí |
| --- | --- |
| Mã viết hoa, 3–30 ký tự A–Z 0–9, duy nhất | CHECK `ck_discount_codes_code` |
| PERCENT ≤ 100; có thể đặt giảm tối đa `maxDiscount` | `discount_codes` |
| Điều kiện: đang bật, trong khoảng thời gian, chưa hết lượt, subtotal ≥ `minSubtotal` | `CashierDiscountCodeServiceImpl.requireUsable` |
| Mã chỉ cho thành viên: nhập SĐT thành viên đang hoạt động, mỗi thành viên dùng 1 lần | `findMember`, unique index |
| Một bill chỉ một giảm giá; muốn đổi thì gỡ trước | `requireNoDiscount` |
| Lượt dùng chỉ tính khi bill PAID | `DiscountCodes.redeem` |

**[ĐÃ LÀM, T9]** Chặn ngay lúc áp mã: mã đang nằm trên một bill OPEN khác của cùng thành viên thì từ chối; (số lượt đã dùng + số bill OPEN đang mang mã) ≥ `usageLimit` thì từ chối "đã hết lượt sử dụng". Nhờ vậy thanh toán không còn lỗi sau khi thu ngân đã cầm tiền. Lưu ý: bill đầu thanh toán xong rồi thì thành viên không áp lại được ở bill sau (đã dùng).

## 6. Bàn và sơ đồ tầng

| Quy tắc | Vị trí |
| --- | --- |
| Tối đa 3 khu (mỗi khu một vùng vật lý `floorZone` 1–3). Không giới hạn số bàn trong khu (bỏ 6 / 6 / 12 từ 12/12) | `AreaServiceImpl.MAX_AREAS` |
| Mặt bằng tự do: bàn lưu tâm, kích thước (% ảnh nền), góc xoay 0–359°, hình dạng `RECT`/`ROUND`; khu lưu vùng chữ nhật (% ảnh nền). Chưa lưu lần nào thì hiện theo ô cũ (`floorZone`/`floorSlot`) | `V17__floor_plan_layout.sql`, `FloorPlanServiceImpl` |
| Lưu mặt bằng là một lần, tất cả hoặc không: bàn đang có phiên, đang dọn hoặc còn lịch giữ chỉ được đổi vị trí, kích thước, góc xoay và khu; không đổi mã, số ghế, không xóa. Số ghế 1–20 | `PUT /manager/floor-plan` |
| Mã bàn duy nhất | `uq_restaurant_tables_code` |
| Mỗi bàn chỉ một phiên mở | unique index `uq_table_sessions_open_per_table` |
| Khách vãng lai không được mở bàn có đơn PENDING, CONFIRMED hoặc ARRIVED đã gán bàn trong 120 + `bufferMinutes` phút tới **[ĐÃ LÀM, T18]**. Tự xếp bàn cho đơn đặt coi bàn đang có phiên chưa đóng hoặc đang dọn là bận nếu giờ hẹn nằm trong 120 + `bufferMinutes` phút tới | `WaiterTableServiceImpl.block`, `ReservationWorkflowImpl.autoAssign` |
| Nhiều bàn cho một nhóm: tổng ghế ≥ số khách và mỗi bàn ít nhất 1 khách | `fits`, `requireSeats` |
| Waiter có khu chỉ mở/nhận bàn trong khu; waiter không gán khu nhận được mọi bàn. **[ĐÃ CHỐT]** đơn nhiều bàn: kiểm tra khu ở bàn đầu tiên, nhận một lần cả hóa đơn, một waiter cho cả nhóm | `accept`, `block` |
| **[ĐÃ CHỐT, ĐÃ LÀM]** Hóa đơn nhiều bàn có **một bàn đại diện** (`bills.representative_session_id`, V15; trống = bàn đầu tiên, tức phiên bắt đầu sớm nhất). Giao diện chỉ hiện "{bàn đại diện} · ghép N bàn", bấm mới xem các bàn. Khi ghép: bàn waiter chọn; không chọn thì bàn đã có món (ưu tiên hóa đơn đích), rồi bàn đại diện đã chọn trước đó, rồi bàn đầu tiên. Đổi được sau đó, không cần duyệt | `Bill.representative`, `TableChanges.merge`, `changeRepresentative` |
| **[ĐÃ CHỐT, ĐÃ LÀM]** Món của hóa đơn ghép thuộc về hóa đơn, không gắn với bàn: gọi món từ bàn nào của nhóm cũng vào giỏ và đợt gọi của bàn đại diện; bếp thấy mã bàn đại diện. Phục vụ không chọn bàn khi gọi món; bưng tới bàn nào nằm ngoài hệ thống | `WaiterServiceImpl.orderingSession`, `OrderMapper` |

## 7. Bảo mật và tài khoản

| Quy tắc | Giá trị | Vị trí |
| --- | --- | --- |
| Access token | 15 phút | `JWT_ACCESS_TOKEN_TTL` |
| Refresh token | 7 ngày, dùng một lần; dùng lại token cũ thì thu hồi cả chuỗi | `JWT_REFRESH_TOKEN_TTL`, `RefreshTokenServiceImpl` |
| Admin đầu tiên | tạo từ `ADMIN_EMAIL` / `ADMIN_PASSWORD` khi khởi động | `AdminBootstrapConfig` |
| Quản lý nhập sai mật khẩu xác nhận chuyển khoản | khóa 15 phút sau 10 lần | `FailureLimiter(10, 15 phút)` |
| Endpoint công khai có giới hạn tốc độ | đặt bàn, tra cứu, hủy, đăng ký thành viên | `PublicRateLimiter` |

## 8. Cập nhật tức thời

| Quy tắc | Vị trí |
| --- | --- |
| Máy chủ báo "có thay đổi" qua STOMP tại `/api/v1/ws` sau khi giao dịch lưu xong; tin chỉ có tên loại dữ liệu, màn hình tải lại qua REST API | `RealtimeChangeListener` |
| Mỗi vai trò một kênh: `/topic/kitchen`, `/topic/cashier`, `/topic/manager`, `/topic/staff` (lễ tân và phục vụ). Quản trị viên chưa có kênh | `RealtimeChannel`, `RealtimeAuthInterceptor` |
| Access token gửi trong khung CONNECT, không đặt trên URL; token hết hạn thì máy chủ đóng kết nối với mã 4001 | `RealtimeSessions` |
| Đang kết nối: tải lại dự phòng mỗi 30 giây. Mất kết nối: web 5 giây (thẻ ẩn 15 giây, riêng quản lý tạm dừng), app 15 giây | `api/realtime/polling.ts` (web), `store/app-store.tsx` (app) |
| Thêm bảng mới cần báo cho màn hình thì thêm vào `AUDIENCE`. Lệnh JPQL cập nhật hàng loạt không được báo | `RealtimeChangeListener` |
