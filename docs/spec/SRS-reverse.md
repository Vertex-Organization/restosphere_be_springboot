# RestoSphere: SRS rút gọn dựng lại từ code + danh sách lỗi logic

Ngày rà soát: 09/12/2026. Nguồn: code thật trong `D:\Project\RestoSphere` (backend `restosphere-be-springboot` gồm cả phần chưa commit, web `restophere-fe-web`, mobile `restosphere-fe-mobile`). Tài liệu này mô tả **hệ thống đang làm gì**, không phải hệ thống nên làm gì. Dùng nó để đối chiếu với ý định ban đầu: chỗ nào lệch là chỗ cần sửa code hoặc sửa SRS.

> Lưu ý: backend đang có ~20 file sửa/thêm chưa commit (V12 floor positions, BillingWorkflowImpl, KitchenServiceImpl, WaiterServiceImpl...). Nên commit hoặc stash trước khi sửa thêm gì.

---

## Phần A. SRS rút gọn

### A1. Vai trò và kênh sử dụng

| Vai trò | Kênh | Việc chính |
| --- | --- | --- |
| Khách (không đăng nhập) | Web storefront | Xem thực đơn, đặt bàn, tra cứu/hủy đặt bàn, trả cọc payOS, đăng ký thành viên |
| ADMIN | Web | Nhân viên (tạo, khóa, đổi vai trò), thông tin nhà hàng, cài đặt (VAT, phí phục vụ, giờ mở cửa), quy tắc đặt bàn, ngày nghỉ, hạn mức giảm giá, nhật ký |
| MANAGER | Web | Khu vực, bàn, sơ đồ tầng, thực đơn, ca làm, khách hàng, mã giảm giá, duyệt yêu cầu, báo cáo, xem phiên/đơn/thanh toán |
| RECEPTIONIST | Mobile | Tạo/sửa/xác nhận/từ chối/hủy đặt bàn, gán bàn, check-in, tạo link cọc hoặc chuyển thu ngân thu cọc |
| WAITER | Mobile | Mở bàn khách vãng lai, nhận bàn, giỏ món, gửi bếp, phục vụ, hủy món chưa làm, yêu cầu thanh toán, dọn bàn, đổi/ghép/tách bàn |
| KITCHEN | Web | Hàng đợi món, bắt đầu/xong/từ chối món, đổi trạng thái món, báo sự cố |
| CASHIER | Web | Ca thu ngân, thu tiền mặt, QR payOS, mã giảm giá, thu cọc, duyệt ghép/tách bàn |

### A2. Thực thể chính và quan hệ

```
Area 1─n RestaurantTable (floorZone 1..3, floorSlot 0..11)
Reservation n─n RestaurantTable (qua ReservationTable) ; Reservation 1─n ReservationItem (món đặt trước) ; Reservation 1─n Payment (cọc)
TableSession n─1 RestaurantTable ; n─1 Bill ; n─1 Reservation (tùy chọn) ; n─1 Employee (waiter)
Bill 1─n TableSession (một hóa đơn có thể nhiều bàn) ; Bill 1─n Payment ; Bill n─1 DiscountCode
Order (một "đợt gọi") n─1 TableSession ; Order 1─n OrderItem ; OrderItem n─1 MenuItem ; OrderItem n─1 ReservationItem (preorder)
CashierShift 1─n Payment ; ApprovalRequest (DISCOUNT, CANCEL_ITEM, BILL_ADJUSTMENT, PAYMENT_VOID, MENU_STATUS, MERGE_TABLE, SPLIT_TABLE, RESERVATION)
Incident, Notification(+NotificationRead), AuditLog, Customer, DiscountCode(+Redemption), Shift(+ShiftAssignment), ClosedDay, RestaurantSettings (1 dòng duy nhất)
```

### A3. Máy trạng thái

**Reservation:** `PENDING → CONFIRMED → SEATED → COMPLETED`; nhánh: `PENDING → REJECTED`, `PENDING/CONFIRMED → CANCELLED`, `CONFIRMED → NO_SHOW`. `ARRIVED` có trong enum nhưng **không có chỗ nào gán** (check-in đi thẳng CONFIRMED → SEATED).
- Cần cọc khi: tiền món đặt trước × `depositRatePercent` (mặc định 50%) > 0, hoặc số khách ≥ `groupGuestThreshold` (mặc định 20, cọc tối thiểu `groupDepositAmount`).
- Hạn cọc: **15 phút kể từ lúc tạo**, cho mọi nguồn (web, điện thoại, tại quầy). Hết hạn mà chưa trả thì scheduler (mỗi 60 giây) hủy.
- Trả cọc xong: tự xếp bàn rồi CONFIRMED. Cọc không hoàn trong mọi trường hợp.
- Giữ bàn: trễ quá `holdMinutes` (15) thì nhả bàn; trễ quá `noShowMinutes` (30) thì NO_SHOW (chỉ áp cho CONFIRMED).
- Tự xếp bàn 30 phút trước giờ hẹn nếu chưa có bàn. Check-in sớm tối đa 60 phút.
- Web: đoàn ≥ 20 khách phải đặt trước 24 giờ; trùng SĐT và trùng giờ thì hỏi xác nhận; chỉ nhận trong `bookingWindowDays` (7) ngày, không nhận ngày nghỉ, phải nằm trong giờ mở cửa. Thời lượng mặc định 120 phút.

**TableSession:** `OPEN → PAYMENT_REQUESTED → CLOSED` (đóng khi bill PAID). Có thể quay lại `PAYMENT_REQUESTED` khi hủy giao dịch (void).

**RestaurantTable:** `AVAILABLE → OCCUPIED` (chỉ qua mở bàn hoặc check-in) `→ CLEANING` (khi bill PAID hoặc đổi bàn) `→ AVAILABLE` (waiter dọn). `OUT_OF_SERVICE` do quản lý.

**OrderItem:** `DRAFT → SUBMITTED → PREPARING → READY → SERVED`; `SUBMITTED → CANCELLED` (waiter hủy ngay, không cần duyệt); `SUBMITTED/PREPARING → REJECTED` (bếp); `→ VOIDED` (BILL_ADJUSTMENT được duyệt).

**Bill:** `OPEN → PAID`; `OPEN → VOIDED` (bị ghép vào bill khác); `PAID → OPEN` (PAYMENT_VOID được duyệt, khi ca còn mở và bàn chưa có khách mới).

**Payment:** `PENDING (chỉ payOS) → COMPLETED / CANCELLED / FAILED`; `COMPLETED → VOIDED`. Tiền mặt và chuyển khoản thủ công tạo thẳng COMPLETED.

### A4. Luồng nghiệp vụ chính

1. **Đặt bàn web:** khách nhập form → kiểm tra giờ, sức chứa khu (cộng tổng khách theo khu, không xét từng bàn) → nếu cần cọc tạo link payOS (payOS lỗi thì từ chối đặt) → lễ tân nhận thông báo → webhook/đối soát payOS → CONFIRMED + tự xếp bàn.
2. **Đặt bàn qua điện thoại/tại quầy (lễ tân, mobile):** như trên, payOS lỗi vẫn giữ đơn; lễ tân có thể "chuyển thu ngân thu cọc tiền mặt".
3. **Check-in:** lễ tân nhập số khách thực tế → mở một phiên cho mỗi bàn đã gán, chung MỘT bill, gắn cọc vào bill → báo waiter khu đó → waiter nhận bàn, món đặt trước tự vào giỏ.
4. **Khách vãng lai:** waiter mở bàn (chặn nếu bàn khác khu, đang dùng, hoặc có lịch CONFIRMED trong 2 giờ 15 phút tới).
5. **Gọi món:** giỏ riêng theo từng waiter → gửi bếp thành một "đợt" (round) → bếp start/complete/reject → waiter (bất kỳ) phục vụ món READY.
6. **Thanh toán:** chỉ khi mọi món đã phục vụ. Thu ngân thu tiền mặt (cho trả nhiều lần), tạo QR payOS (đổi tiền thì hủy QR cũ), áp mã giảm giá, đóng bill 0đ. Đủ tiền thì PAID, đóng mọi phiên, bàn sang CLEANING, reservation sang COMPLETED.
7. **Đổi/ghép/tách bàn:** waiter làm trực tiếp, hoặc gửi yêu cầu để thu ngân/quản lý duyệt. Không ghép/tách khi bill đã giảm giá, đã có thanh toán, hoặc đang có QR chờ.
8. **Ca thu ngân:** mở ca (tiền đầu ca) → đóng ca (không cho đóng khi còn QR payOS chờ) → tiền dự kiến = đầu ca + tiền mặt COMPLETED.

### A5. Công thức tiền

```
subtotal = Σ round(unitPrice × quantity) của món không thuộc {DRAFT, CANCELLED, REJECTED, VOIDED}
discount = PERCENT: round(subtotal × %)  (mã giảm giá có maxDiscount thì lấy min) | AMOUNT: giá trị; luôn ≤ subtotal
service  = round((subtotal − discount) × serviceChargeRate%)
tax      = round((subtotal − discount + service) × vatRate%)
total    = subtotal − discount + service + tax         (DB có CHECK ràng buộc đúng công thức này)
outstanding = max(0, total − Σ payment COMPLETED của bill − cọc của reservation gắn với bill)
```
Thu ngân tự giảm tối đa `cashierDiscountPercent` (10%) subtotal; vượt mức phải xin quản lý duyệt; quản lý duyệt tối đa `managerApprovalLimit` (10 triệu).

### A6. Cơ chế chống tranh chấp (đã có)

Mọi thao tác ghi (và cả nhiều thao tác đọc) lấy **một khóa advisory toàn nhà hàng** (`pg_advisory_xact_lock`), nên hai người không thể cùng sửa một thứ. Bill và món có `version` để chặn thao tác trên dữ liệu cũ. Thanh toán có `idempotencyKey`. DB có unique index: một ca mở mỗi thu ngân, một phiên mở mỗi bàn, một giỏ nháp mỗi waiter mỗi phiên. Có 58 file test tích hợp.

### A7. Giới hạn đang ngầm định trong code (cần ghi rõ vào SRS)

- Sơ đồ tầng chỉ có 3 vùng (floorZone 1..3), sức chứa 4 / 4 / 12 vị trí, tức **tối đa 20 bàn**. Khu chưa gán vùng thì không tạo được bàn.
- Mỗi bàn chỉ có một phiên mở; một bill có thể gồm nhiều bàn.
- Không có hoàn cọc. Cọc lớn hơn tổng bill thì phần dư mất (không ghi trên hóa đơn).
- Báo cáo doanh thu tính theo thời điểm nhận tiền (cọc tính vào ngày trả cọc).

---

## Phần B. Danh sách vấn đề

Mức độ: **Cao** = sai tiền, kẹt nghiệp vụ hoặc chức năng không dùng được khi demo; **TB** = sai trong tình huống cụ thể; **Thấp** = làm gọn. Độ dễ: **Dễ** ≈ dưới 2 giờ, **Vừa** ≈ nửa ngày, **Khó** ≈ 1 ngày trở lên.

### B1. Lệch giữa frontend và backend (ảnh hưởng demo nhiều nhất)

| # | Vấn đề | Bằng chứng | Mức | Độ dễ |
| --- | --- | --- | --- | --- |
| 1 | Màn duyệt của quản lý chỉ tải yêu cầu `type=CANCEL_ITEM`, nhưng backend **không bao giờ tạo** CANCEL_ITEM (waiter hủy món SUBMITTED trực tiếp). Màn duyệt luôn trống. Trong khi đó yêu cầu đổi trạng thái món từ bếp (MENU_STATUS) và các yêu cầu DISCOUNT / BILL_ADJUSTMENT / PAYMENT_VOID không có chỗ nào để quản lý duyệt, nên **kẹt PENDING mãi**; bếp gửi lại thì bị "A request is already pending". | `fe-web/src/api/manager/itemCancels.ts:49`; `KitchenMenuServiceImpl.java:83-95`; `WaiterServiceImpl.requestCancel` | Cao | Vừa |
| 2 | Backend có đủ API và test cho: thu ngân tự giảm giá (`PUT bills/{id}/discount`), xin duyệt giảm giá, điều chỉnh bill, xin hủy giao dịch, xác nhận chuyển khoản thủ công (bill và cọc). **Web thu ngân không gọi API nào trong số này.** | `fe-web/src/api/billing/service.ts:386-495` chỉ có remove-discount, discount-code, pay-cash, payos-link, close-zero, deposit-cash... | Cao | Vừa (mỗi màn) |
| 3 | Bếp báo sự cố (`POST kitchen/incidents`) nhưng web quản lý **không có màn xem/xử lý** `manager/incidents`. Sự cố gửi đi rồi không ai thấy. | grep `manager/incidents` trong fe-web: 0 kết quả | Cao | Vừa |
| 4 | `WaiterOrderController` cho phép `ADMIN` nhưng service chỉ nhận `WAITER` (trả 403). Không sai dữ liệu, chỉ là không nhất quán. | `WaiterOrderController.java:24`, `WorkspaceServiceImpl.waiter()` | Thấp | Dễ |

Với #2: không cần làm hết. Chọn 1 hoặc 2 luồng có giá trị demo (gợi ý: tự giảm giá ≤10% và xin hủy giao dịch), phần còn lại đưa ra khỏi phạm vi trong SRS.

### B2. Đặt bàn

| # | Vấn đề | Bằng chứng | Mức | Độ dễ |
| --- | --- | --- | --- | --- |
| 5 | **Cọc tiền mặt bị tự hủy sau 15 phút.** Hạn cọc luôn là "tạo + 15 phút" cho mọi nguồn. Lễ tân bấm "chuyển thu ngân thu cọc" chỉ ghi `depositCashRequestedAt`, không gia hạn; scheduler hủy không loại trừ trường hợp này; danh sách chờ của thu ngân cũng ẩn khi quá hạn. Hệ quả: khách gọi điện đặt bàn tuần sau, hẹn mai qua đóng cọc, thì 15 phút sau đơn tự hủy. | `ReservationWorkflowImpl.java` `requireDepositForPreorder` (~dòng 240), `cancelUnpaidDeposits` (~675), case `deposit-cash` (~971); `ReservationRepository.findAwaitingCashDeposit` | Cao | Dễ–Vừa |
| 6 | **Sửa đặt bàn không tính lại cọc.** Lệnh `edit` gọi `fill` và `replaceItems` nhưng không gọi `requireDepositForPreorder`. Thêm món đặt trước hoặc tăng khách vượt ngưỡng đoàn sau khi tạo thì không phải cọc; bớt món thì cọc vẫn giữ số cũ. | case `edit` trong `ReservationWorkflowImpl.command` | TB | Dễ |
| 7 | **Đơn PENDING không bao giờ hết hạn.** Đơn không cần cọc mà lễ tân quên xác nhận sẽ nằm PENDING mãi sau giờ hẹn (scheduler chỉ xử lý CONFIRMED). Đơn PENDING còn tính là "đang giữ bàn", nên `TableServiceImpl.requireIdle` chặn sửa, xóa, đổi trạng thái bàn đó vĩnh viễn. | `expireNoShows` chỉ lọc `CONFIRMED`; `TableServiceImpl.ACTIVE_RESERVATION` | TB | Dễ |
| 8 | Tự xếp bàn và kiểm tra trùng chỉ xét các đặt bàn khác, **không xét khách vãng lai đang ngồi**. Bàn đang có khách vẫn có thể được tự gán cho đơn sắp đến; tới lúc check-in mới báo "Bàn đang có khách". Kiểm tra sức chứa theo khu cũng bỏ sót các đơn không chọn khu và chưa có bàn. | `autoAssign`, `clashes`, `fill` (phần capacity) | TB | Vừa |
| 9 | Chặn mở bàn vãng lai chỉ xét đơn CONFIRMED. Đơn PENDING đã gán bàn (đang chờ cọc hoặc chờ xác nhận) vẫn bị waiter lấy mất bàn. | `WaiterTableServiceImpl.HOLDING` | Thấp | Dễ |
| 10 | Trạng thái `ARRIVED` không bao giờ được gán nhưng vẫn được tham chiếu ở báo cáo, màn quản lý và waiter. Hoặc bỏ khỏi SRS, hoặc dùng thật. | grep `Status.ARRIVED` | Thấp | Dễ |

### B3. Thanh toán và giảm giá

| # | Vấn đề | Bằng chứng | Mức | Độ dễ |
| --- | --- | --- | --- | --- |
| 11 | **Mã giảm giá dành cho thành viên áp được vào 2 bill đang mở của cùng một người.** Lượt dùng chỉ được ghi khi bill PAID, nên bill thứ hai trả tiền sẽ đụng unique index `(discount_code_id, customer_id)` và giao dịch lỗi sau khi thu ngân đã cầm tiền. `usageLimit` cũng có thể bị vượt vì chỉ kiểm tra lúc áp mã. | `CashierDiscountCodeServiceImpl.requireUsable/findMember`, `DiscountCodes.redeem`, `V6__discount_codes.sql` | TB | Dễ |
| 12 | Thu ngân tự giảm giá sẽ **ghi đè** mã giảm giá hoặc giảm giá đã được quản lý duyệt mà không báo (luồng áp mã có `requireNoDiscount`, luồng này không có). Hiện chưa có UI nên chưa xảy ra, nhưng sẽ xảy ra khi làm #2. | `CashierDiscountServiceImpl.apply` | Thấp | Dễ |
| 13 | Báo cáo: doanh thu cộng cả tiền trả một phần của bill chưa PAID, nhưng "số bill" và "trung bình/bill" chỉ đếm bill PAID, nên trung bình bị lệch. Cọc tính vào ngày trả cọc, không phải ngày ăn. | `ManagerReportServiceImpl.summary` | Thấp | Dễ |
| 14 | Cọc lớn hơn tổng bill (khách bỏ bớt món đặt trước) thì phần dư không hiện ở đâu trên hóa đơn. Cần ghi rõ chính sách vào SRS và hiển thị dòng "cọc không hoàn". | `BillingWorkflowImpl.outstanding` | Thấp | Dễ |

Phần tính tiền cốt lõi (công thức, làm tròn, idempotency, version, hủy QR khi đổi tiền, không đóng ca khi còn QR chờ) **đã đúng và có test**. Không cần viết lại.

### B4. Hiệu năng và vận hành (dễ lộ khi demo kéo dài)

| # | Vấn đề | Bằng chứng | Mức | Độ dễ |
| --- | --- | --- | --- | --- |
| 15 | Bộ đối soát payOS chạy **mỗi 5 giây**, giữ khóa toàn nhà hàng trong lúc gọi payOS (timeout 10 giây). payOS chậm thì cả hệ thống đứng: không ai gọi món, thanh toán được. Nhiều thao tác đọc (load workspace, settings công khai) cũng lấy khóa này. | `PayosScheduler` (5000ms), `PayosPaymentsImpl.reconcilePending`, `WorkspaceServiceImpl.load` | TB | Vừa (gọi gateway ngoài khóa, hoặc tăng chu kỳ lên 30–60 giây) |
| 16 | Màn bếp tải **mọi Order SUBMITTED từ trước tới nay**, kể cả của phiên đã đóng. Dữ liệu càng nhiều thì màn bếp càng chậm. | `KitchenServiceImpl.listOrders` → `orders.findAllWithTable(SUBMITTED)` | TB | Dễ (lọc phiên chưa CLOSED hoặc 24 giờ gần nhất) |
| 17 | Giới hạn sơ đồ tầng 3 khu / 20 bàn; khu thứ 4 trở đi không tạo được bàn. Phải chuẩn bị dữ liệu demo theo giới hạn này hoặc ghi vào SRS. | `TableServiceImpl.slotLimit`, `V12__floor_positions.sql` | TB | Ghi rõ là đủ |
| 18 | Xóa bàn là xóa cứng; bàn đã có lịch sử phiên sẽ vướng khóa ngoại. Nên đổi thành "tạm ngưng". | `TableServiceImpl.delete` | Thấp | Dễ |
| 19 | DB mặc định trong `application.yaml` là `restosphere`, README ghi `restosphere_v2`. | `application.yaml` | Thấp | Dễ |

---

## Phần C. Lịch 7 ngày đề xuất

Nguyên tắc: backend đã chắc. Rủi ro lớn nhất là **chức năng có ở backend nhưng không có đường đi trên UI**, và vài luồng đặt bàn bị kẹt. Không thêm tính năng mới; cái gì không kịp làm UI thì cắt khỏi SRS.

| Ngày | Việc | Vấn đề |
| --- | --- | --- |
| 1 | Commit phần đang dở (V12, floor plan). Sửa luồng đặt bàn ở backend: hạn cọc theo nguồn và gia hạn khi chuyển thu ngân, tính lại cọc khi sửa, tự hủy/no-show đơn PENDING quá giờ. Thêm test cho từng lỗi. | #5, #6, #7 |
| 2 | Màn duyệt của quản lý: tải mọi loại yêu cầu (bỏ lọc `CANCEL_ITEM`), hiện đúng nhãn và nút duyệt cho MENU_STATUS, DISCOUNT, PAYMENT_VOID. Thêm màn sự cố cho quản lý. | #1, #3 |
| 3 | Web thu ngân: thêm tự giảm giá và xin duyệt giảm giá (có chặn ghi đè), xin hủy giao dịch. Quyết định cắt chuyển khoản thủ công và điều chỉnh bill khỏi SRS nếu không kịp. | #2, #12 |
| 4 | Sửa nhanh: mã thành viên dùng 2 lần, màn bếp lọc đơn cũ, giảm chu kỳ hoặc tách khóa payOS, tự xếp bàn bỏ qua bàn đang có khách. | #11, #16, #15, #8 |
| 5 | Chạy tay 6 kịch bản demo đầu-cuối trên web + mobile (mục D), ghi lại mọi lỗi. | |
| 6 | Sửa lỗi phát sinh từ ngày 5. Chốt SRS chính thức từ file này: cập nhật máy trạng thái, giới hạn, phần cắt bỏ. | #10, #13, #14, #17 |
| 7 | Dự phòng. Chuẩn bị dữ liệu demo, tập trình bày. Không thêm tính năng. | |

## Phần D. Kịch bản kiểm thử đầu-cuối (thay cho việc đọc lại toàn bộ SRS)

1. Khách đặt bàn web có món đặt trước → trả cọc payOS (fake) → lễ tân thấy CONFIRMED và bàn đã gán → check-in → waiter nhận bàn, món đặt trước vào giỏ → gửi bếp → bếp làm xong → phục vụ → thu ngân thu phần còn lại → bàn CLEANING → dọn → AVAILABLE.
2. Lễ tân tạo đặt bàn qua điện thoại có cọc → chuyển thu ngân thu tiền mặt → đợi qua 15 phút → kiểm tra đơn còn sống không (đang lỗi #5).
3. Khách vãng lai 2 bàn → gọi món 2 đợt → bếp từ chối 1 món → tách 1 bàn → mỗi bill thanh toán riêng.
4. Bill có mã giảm giá thành viên → thanh toán 2 lần (tiền mặt một phần + QR payOS) → báo cáo quản lý khớp số.
5. Bếp yêu cầu đổi món sang "hết" → quản lý duyệt → waiter không gọi được món đó (đang lỗi #1).
6. Đặt bàn rồi không đến → sau 15 phút nhả bàn, sau 30 phút NO_SHOW, báo cáo có dòng cọc không hoàn.
