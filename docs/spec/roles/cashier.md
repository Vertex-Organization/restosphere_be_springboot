# CASHIER (thu ngân)

## 1. Mục tiêu và phạm vi

Thu ngân giữ tiền của nhà hàng trong ca: mở ca với tiền đầu ca, thu tiền hóa đơn (tiền mặt, QR payOS), áp mã giảm giá, thu cọc tiền mặt cho đặt bàn, duyệt yêu cầu ghép/tách bàn của waiter, đóng ca và đối chiếu tiền mặt.

Ngoài phạm vi: hoàn tiền, sửa thực đơn, gọi món.

## 2. Màn hình và API

Giao diện: web `restophere-fe-web/src/pages/internal/billing/`. Dữ liệu tổng tải bằng `GET /workspaces/cashier` cùng các API riêng.

| Màn hình | File | API |
| --- | --- | --- |
| Quầy (danh sách bill) | `CashierPosPage.tsx` | `GET /cashier/bills` |
| Chi tiết bill | `CashierBillPage.tsx` | `GET /cashier/bills/{id}`, `POST .../discount-code`, `DELETE .../discount` |
| Thanh toán | `CashierPaymentPage.tsx` | `POST .../payments/cash`, `POST .../payos-link`, `POST .../payos-link/cancel`, `POST .../close-zero`, `POST /payments/{id}/refresh` |
| Hóa đơn in | `CashierReceiptPage.tsx` | `GET /cashier/bills/{id}/receipt` |
| Cọc chờ thu | `CashierDepositsPage.tsx`, `CashierDepositReceiptPage.tsx` | `GET /cashier/deposits/pending`, `POST /cashier/reservations/{id}/deposit/cash` |
| Giao dịch | `CashierTransactionsPage.tsx`, `CashierTransactionPage.tsx` | `GET /cashier/payments` |
| Yêu cầu | `CashierRequestsPage.tsx` | `GET /cashier/requests`, `POST /cashier/requests/{id}/decision`, `POST /cashier/requests/{id}/withdraw` |
| Ca | `CashierShiftPage.tsx` | `GET /cashier/shifts`, `GET /cashier/scheduled-shifts`, `POST /cashier/shifts/open`, `POST /cashier/shifts/{id}/close` |
| Thông báo, hồ sơ | `CashierNotificationsPage.tsx`, `CashierProfilePage.tsx` | `GET /cashier/notifications`, `POST .../read`, `GET /cashier/me`, `GET /cashier/config` |

Web gọi `POST .../discount-requests` (T10). `PUT /cashier/bills/{id}/discount` luôn 403 (thu ngân không tự giảm). API có sẵn nhưng **web chưa gọi**: `POST .../adjustment-requests` (không làm), `POST /cashier/payments/{id}/void-requests` (T21). (API `.../payments/manual-transfer` và `.../deposit/manual-transfer` cũng có nhưng **không dùng**, xem 3.7.)

## 3. Luồng nghiệp vụ

### 3.1 Mở ca
**Điều kiện:** chưa có ca đang mở. Nếu chọn ca đã xếp: phải được xếp vào ca đó và đang trong khung giờ (mở sớm tối đa 30 phút).
**Đầu vào:** tiền đầu ca (đồng nguyên ≥ 0).
**Kết quả:** ca mở. **Mọi thao tác thu tiền đều cần ca đang mở.**

### 3.2 Thu tiền hóa đơn
**Điều kiện chung:** hóa đơn `OPEN`, có ít nhất một bàn; **mọi món đã bưng**; version khớp; hóa đơn không có QR payOS đang chờ (với tiền mặt). Không cần chờ waiter yêu cầu thanh toán.

**Tiền mặt:**
1. Nhập số tiền thu (> 0, ≤ số còn nợ) và tiền khách đưa (≥ số tiền thu).
2. Hệ thống tạo giao dịch `COMPLETED` với `idempotencyKey` (bấm hai lần không thu hai lần).
3. Đủ tiền: hóa đơn `PAID`, mọi phiên `CLOSED`, bàn `CLEANING`, đơn đặt `COMPLETED`, ghi lượt dùng mã giảm giá, waiter nhận `PAYMENT`. Chưa đủ: hóa đơn vẫn OPEN, thu tiếp được.

**QR payOS:**
1. Tạo link cho đúng số còn nợ. In lại cùng số tiền thì dùng lại link cũ; số tiền khác thì hủy link cũ, tạo link mới. Link sống 30 phút.
2. Khách quét, trả. Webhook hoặc bộ đối soát (15 giây, hỏi payOS ngoài khóa nhà hàng, T11) cập nhật. Thu ngân có nút "Kiểm tra lại".
3. Hóa đơn thay đổi (thêm món, bếp từ chối món) thì QR cũ tự hủy.

**Đóng bill 0đ** (`close-zero`): khi số còn nợ = 0, ví dụ cọc đã đủ trả. Cùng điều kiện chung. **[ĐÃ LÀM, T11]** Nếu cọc lớn hơn tổng hóa đơn thì thu ngân **bắt buộc chọn** `REFUND_CASH` (hoàn tiền mặt, trừ vào két ca đang mở) hoặc `VOLUNTARY` (khách tự nguyện để lại) trước khi đóng; không chọn thì 400. Hóa đơn và phiếu in hiện "Cọc dư cần hoàn: X đ"; quản lý nhận `DEPOSIT_REFUND_DUE`. Không hoàn qua payOS. Chi tiết `03-business-rules.md` mục 4a.

### 3.3 Áp mã giảm giá
**Điều kiện:** hóa đơn chưa có thanh toán (ngoài cọc), không có QR chờ, chưa có giảm giá nào; mã đang bật, trong thời gian hiệu lực, còn lượt, subtotal ≥ đơn tối thiểu. Mã thành viên: nhập số điện thoại thành viên đang hoạt động, chưa dùng mã này.
**Kết quả:** hóa đơn tính lại. Gỡ giảm giá (`DELETE .../discount`) để đổi mã khác.
**[ĐÃ LÀM, T9]** Mã đang nằm trên hóa đơn mở khác của cùng thành viên, hoặc (đã dùng + đang nằm trên hóa đơn mở) ≥ `usageLimit`, thì bị từ chối ngay lúc áp mã.

### 3.4 Giảm giá ngoài mã: chỉ qua quản lý duyệt **[ĐÃ CHỐT]**
- **Thu ngân không tự giảm giá.** Ngoài mã giảm giá (mục 3.3), mọi khoản giảm phải gửi yêu cầu DISCOUNT (phần trăm ≤ 100 hoặc số tiền, có lý do) cho quản lý; quản lý duyệt tối đa `managerApprovalLimit`.
- Khi quản lý duyệt: giảm giá áp vào bill. Bill đang có mã giảm giá thì phải gỡ mã trước khi gửi yêu cầu.
- **[ĐÃ LÀM, T10]** `PUT /cashier/bills/{id}/discount` luôn trả 403. Quyền `discounts.apply` bị bỏ; `discountLimitPercent` của thu ngân là 0. `POST .../discount-requests` từ chối (409) khi bill đang có mã giảm giá. Web thu ngân có nút **Xin giảm giá** (phần trăm hoặc số tiền, lý do bắt buộc). Trang Admin chỉ còn `managerApprovalLimit`; cột `cashier_discount_percent` vẫn còn trong DB (không cần migration), API admin vẫn nhận giá trị cũ.

### 3.5 Không có "yêu cầu thanh toán" **[ĐÃ CHỐT]**
Waiter **không** gửi yêu cầu thanh toán. Khách muốn trả tiền thì ra quầy hoặc gọi thu ngân; thu ngân thu ngay khi mọi món của hóa đơn đã bưng (mục 3.2). Vì vậy cũng không có thao tác "trả yêu cầu thanh toán".
**[ĐÃ LÀM, T16]** Đã xóa: lệnh waiter `request-payment`/`withdraw-payment-request`, API `POST /cashier/bills/{id}/return-payment-request`, thông báo `PAYMENT_REQUEST`/`PAYMENT_REQUEST_WITHDRAWN`, nút "trả yêu cầu" và nhãn/tab "Chờ thanh toán" ở web thu ngân (`CashierPosPage.tsx`), âm báo bàn chờ thanh toán. Trạng thái bill của thu ngân chỉ còn `UNPAID`/`PAID`. Giá trị `PAYMENT_REQUESTED` của phiên bàn giữ trong enum và CHECK, ghi chú "không dùng".

### 3.6 Thu cọc tiền mặt
**Điều kiện:** lễ tân đã chuyển đơn sang thu ngân; đơn PENDING, còn chờ cọc, chưa quá hạn; ca đang mở; tiền khách đưa ≥ số cọc.
**Thao tác:** số tiền cọc do hệ thống quyết định, thu ngân không nhập.
**Kết quả:** link payOS (nếu có) bị hủy; giao dịch `COMPLETED` gắn với đơn đặt; hệ thống tự xếp bàn và chuyển đơn sang `CONFIRMED`.

### 3.7 Không nhận chuyển khoản thủ công [ĐÃ CHỐT]
Nhà hàng chỉ nhận **tiền mặt** và **QR payOS** (cả hóa đơn lẫn cọc). Khách tự chuyển khoản theo số tài khoản thì không ghi nhận trên hệ thống.
**⚠ CODE THỪA:** backend còn `POST /cashier/bills/{id}/payments/manual-transfer` và `POST /cashier/reservations/{id}/deposit/manual-transfer` (quản lý nhập mật khẩu tại quầy). Web không gọi nên không ảnh hưởng; nếu còn thời gian thì chặn hoặc xóa endpoint (phiếu T16).

### 3.8 Xin hủy giao dịch (hủy bill đã thu) [ĐÃ CHỐT đưa lại vào phạm vi]
**Cách hiểu đã chọn:** "hủy bill" = **hủy giao dịch thu tiền hóa đơn đã ghi nhận** (PAYMENT_VOID), dùng khi thu nhầm số tiền hoặc nhầm hóa đơn. Bill chưa thu tiền thì không cần hủy (còn món sai thì bỏ món trước khi thu; ghép nhầm thì xử lý theo ghép/tách). **Điều chỉnh bill** (bỏ món khỏi bill đã thu) vẫn **không làm**.
- **Thu ngân xin, quản lý duyệt** (lý do bắt buộc). Chỉ giao dịch thu hóa đơn (không phải cọc), ca của giao dịch còn mở.
- **[ĐÃ CHỐT, T21]** chỉ hủy được giao dịch **tiền mặt**. Giao dịch payOS tiền đã vào tài khoản nên bị từ chối (409 "Chỉ hủy được giao dịch tiền mặt. Giao dịch payOS tiền đã vào tài khoản.") và web ẩn nút.
- **Kết quả khi quản lý duyệt:** giao dịch `VOIDED`, hóa đơn mở lại (`OPEN`), các phiên của hóa đơn về **`OPEN`** (không về `PAYMENT_REQUESTED`, xem T16), bàn về `OCCUPIED`; thu ngân thu lại đúng số tiền.
- **Giới hạn:** chỉ hủy được khi mọi bàn của hóa đơn còn `CLEANING` và chưa có khách mới. Bàn đã dọn xong (`AVAILABLE`) thì từ chối khi duyệt với thông báo "Không hủy được giao dịch: bàn đã dọn, hãy xử lý ngoài hệ thống và ghi chú khi đóng ca."
- Rút yêu cầu chưa duyệt: `POST /cashier/requests/{id}/withdraw` (đã có UI).
**[ĐÃ LÀM, T21]** Web: nút "Xin hủy giao dịch" ở `CashierTransactionPage` (lý do ≥ 5 ký tự), ẩn khi không phải tiền mặt, ca đã đóng hoặc đã có yêu cầu chờ duyệt; quản lý duyệt ở màn Yêu cầu (T12).

### 3.9 Ghép/tách bàn và duyệt hủy món **[ĐÃ LÀM 12/12]**
- Ghép/tách: waiter tự làm, không chờ duyệt. Thu ngân nhận `TABLE_CHANGED` (đường dẫn là hóa đơn còn lại hoặc hóa đơn mới) để theo kịp. Yêu cầu ghép/tách cũ còn treo vẫn duyệt được như trước.
- Hủy món đã ra (SERVED): waiter gửi `CANCEL_ITEM` kèm lý do; thu ngân nhận `CANCEL_ITEM_REQUEST`, thấy yêu cầu trong màn Yêu cầu ("Hủy N× tên món"), duyệt hoặc từ chối (từ chối cần lý do 5–200 ký tự) qua `POST /cashier/requests/{id}/decision`. Duyệt thì món `CANCELLED`, hóa đơn trừ món đó. Quản lý cũng duyệt được, ai bấm trước thì có hiệu lực.

### 3.10 Đóng ca
**Điều kiện:** ca của chính mình, đang mở; **không còn giao dịch payOS PENDING** trong ca.
**Đầu vào:** tiền mặt đếm được, ghi chú.
**Kết quả:** tiền dự kiến = tiền đầu ca + tổng tiền mặt `COMPLETED` trong ca; lưu cả hai số để đối chiếu.
**⚠ CHƯA ĐÁP ỨNG:** không bắt buộc ghi chú khi tiền đếm lệch tiền dự kiến; không báo quản lý khi lệch.

## 4. Quy tắc và ràng buộc
- Công thức tiền: `03-business-rules.md` mục 3.
- Thu ngân thấy được ca của mọi thu ngân khác (`GET /cashier/shifts` trả tất cả).
- Mọi thao tác ghi lấy khóa toàn nhà hàng và tăng `revision`.

## 5. Thông báo

| Nhận | Khi nào |
| --- | --- |
| `TABLE_CHANGE_REQUEST` | Yêu cầu ghép/tách cũ (admin) |
| `TABLE_CHANGED` | Waiter đã ghép/tách bàn |
| `CANCEL_ITEM_REQUEST` | Waiter xin hủy món đã ra (SERVED) |
| `REQUEST_DECIDED` | Quản lý quyết định yêu cầu của thu ngân |

| Gửi | Đến |
| --- | --- |
| `PAYMENT` (khi hóa đơn PAID) | Waiter |
| `APPROVAL` (yêu cầu duyệt) | Quản lý |
| `TABLE_CHANGE_DECIDED` | Waiter |

## 6. Tương tác với vai trò khác
- **Waiter** bưng hết món → Thu ngân thu tiền → Waiter dọn bàn.
- **Lễ tân** chuyển cọc tiền mặt → Thu ngân thu.
- Thu ngân xin giảm giá, xin hủy giao dịch → **Quản lý** duyệt.
- **Khách** trả QR trực tiếp qua payOS.

## 7. Chỗ code chưa đáp ứng

| # | Mô tả | Lỗi |
| --- | --- | --- |
| C1 | ~~Chưa có UI xin duyệt giảm giá~~ Đã làm (T10). Còn thiếu: xin hủy giao dịch (T21); điều chỉnh bill: không làm | #2 |
| C2 | Mã thành viên dùng ở hai hóa đơn mở gây lỗi khi thanh toán | #11 |
| C3 | ~~API tự giảm giá vẫn mở~~ Đã chặn (T10) | #12 |
| C5 | ~~Code thừa của luồng "yêu cầu thanh toán"~~ Đã dọn (T16) | mục 3.5 |
| C6 | Đóng ca lệch tiền không bắt ghi chú, không báo quản lý | |
| C7 | Đối soát payOS giữ khóa toàn hệ thống khi gọi payOS, payOS chậm thì quầy bị treo | #15 |
