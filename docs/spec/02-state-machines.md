# 02. Máy trạng thái

Nguồn: code backend ngày 09/12/2026 (gồm phần chưa commit). Mỗi bước chuyển ghi: **ai kích hoạt**, **điều kiện (guard)**, **ai nhận thông báo**. Dòng có nhãn **[QUYẾT ĐỊNH MỚI]** là chỗ nhóm đã chốt khác với code hiện tại, cần sửa code cho khớp. Dòng có nhãn **[CHỜ CHỐT]** là đề xuất chưa được nhóm duyệt.

Ký hiệu: `Hệ thống` = scheduler chạy nền (đặt bàn mỗi 60 giây, đối soát payOS mỗi 5 giây).

---

## 1. Reservation (đặt bàn)

Entity: `entity/Reservation.java`, enum `Reservation.Status`. Logic: `service/impl/ReservationWorkflowImpl.java`.

```
            ┌──────── REJECTED
            │
PENDING ────┼──────── CANCELLED ◄────┐
   │        │                        │
   └──► CONFIRMED ──► SEATED ──► COMPLETED
            │
            └──────── NO_SHOW
```

| Từ → Đến | Ai kích hoạt | Điều kiện | Thông báo |
| --- | --- | --- | --- |
| (mới) → PENDING | Khách (web), Lễ tân (điện thoại, tại quầy) | Trong giờ mở cửa, không phải ngày nghỉ, trong `bookingWindowDays`, còn chỗ trong khu, đoàn ≥ 20 khách (web) đặt trước 24 giờ. Web cần cọc mà payOS lỗi thì từ chối đặt. | Lễ tân (`NEW_WEB_RESERVATION`, chỉ với đơn web) |
| PENDING → CONFIRMED | Lễ tân (`confirm`), hoặc Hệ thống sau khi nhận đủ cọc | Không còn chờ cọc. Chưa có bàn thì tự xếp; không xếp được thì không xác nhận. | Email khách. Lễ tân (`DEPOSIT_PAID_NO_TABLE`) nếu đã nhận cọc mà không xếp được bàn |
| PENDING → REJECTED | Lễ tân | Bắt buộc ghi lý do. Chặn nếu đã nhận cọc. | Email khách |
| PENDING / CONFIRMED → CANCELLED | Khách (tra cứu bằng mã + SĐT), Lễ tân, Hệ thống (hết hạn cọc) | Bắt buộc ghi lý do. Cọc đã trả: xem quy tắc hoàn cọc ở `03-business-rules.md` mục 4 **[CHỜ CHỐT]**. | Email khách; Lễ tân (`RESERVATION_CANCELLED` khi khách tự hủy hoặc hệ thống hủy đơn quá giờ chưa xác nhận, `DEPOSIT_EXPIRED` khi hết hạn cọc) |
| CONFIRMED → SEATED (check-in) | Lễ tân | Không sớm hơn 60 phút trước giờ hẹn. Đã gán bàn, bàn AVAILABLE, không có phiên mở, đủ chỗ cho số khách thực tế. Mở một phiên cho mỗi bàn, chung một bill, cọc gắn vào bill. | Waiter của khu đó và waiter không gán khu (`RESERVATION_ARRIVED`) |
| CONFIRMED → NO_SHOW | Lễ tân, Hệ thống | Đã quá `noShowMinutes` (30) sau giờ hẹn | Lễ tân (`AUTO_NO_SHOW`) |
| SEATED → COMPLETED | Hệ thống | Mọi phiên của đơn đã CLOSED (bill PAID) | (không có) |
| COMPLETED → SEATED | Hệ thống | Quản lý duyệt hủy giao dịch (PAYMENT_VOID) làm bill mở lại | (không có) |

Các sự kiện không đổi trạng thái:
- **Nhả bàn:** đơn CONFIRMED trễ quá `holdMinutes` (15) thì gỡ bàn đã gán, chờ đến lúc NO_SHOW. Thông báo Lễ tân (`HOLD_EXPIRED`).
- **Tự xếp bàn:** 30 phút trước giờ hẹn, đơn chưa có bàn sẽ được xếp bàn trống. Thông báo Lễ tân (`TABLE_AUTO_ASSIGNED`, `TABLES_COMBINED`, hoặc `NO_TABLE_SOON` nếu không còn bàn).

**[ĐÃ LÀM, T3]** Đơn PENDING **không có cọc** đã quá giờ hẹn + `noShowMinutes` thì Hệ thống chuyển sang CANCELLED (lý do "Quá giờ chưa xác nhận"), Lễ tân nhận `RESERVATION_CANCELLED`, bàn không còn bị giữ. Đơn PENDING chờ cọc đi theo luồng hết hạn cọc (`DEPOSIT_EXPIRED`), không bị hủy hai lần. Đơn PENDING đã trả cọc không bị tự hủy (cọc không hoàn, để lễ tân xếp bàn và xác nhận).

### Trạng thái ARRIVED là gì?

`ARRIVED` nằm trong enum `Reservation.Status` (file `entity/Reservation.java`) và trong ràng buộc CHECK của bảng `reservations`. Ý định ban đầu là **"khách đã đến nhà hàng nhưng chưa ngồi vào bàn"**, ví dụ khách đứng chờ ở quầy vì bàn chưa dọn xong.

Thực tế trong code hiện tại **không có chỗ nào chuyển đơn sang ARRIVED**: check-in đi thẳng từ CONFIRMED sang SEATED. ARRIVED chỉ còn xuất hiện trong vài câu lọc (báo cáo, màn quản lý, màn waiter), nên các câu lọc đó thừa nhưng vô hại.

**Đề xuất: giữ trong enum, ghi rõ "không dùng", không xây thêm luồng.** Lý do:
- Bỏ khỏi enum phải viết migration sửa CHECK constraint và sửa các câu lọc, tốn công mà không thêm giá trị.
- Trường hợp "khách đến mà bàn chưa sẵn sàng" đã có cách xử lý: lễ tân đổi bàn (`assign`) rồi check-in.
- Nếu sau này muốn có hàng chờ ở quầy, khi đó mới dùng ARRIVED: `CONFIRMED → ARRIVED` (lễ tân bấm "khách đã đến", bàn chưa sẵn) rồi `ARRIVED → SEATED` (bàn sẵn sàng).

---

## 1b. ReservationItem (món đặt trước) **[QUY TẮC ĐÃ CHỐT, THIẾT KẾ CHỜ CHỐT]**

**Quy tắc đã chốt:** món đặt trước không xử lý như món gọi tại chỗ; khách đến là món đã sẵn sàng.

**Thiết kế đề xuất** (chi tiết, ai kích hoạt, thông báo: `05-preorder-design.md` mục 3.3):
```
WAITING ──► PREPARING ──► READY ──(check-in)──► OrderItem READY trên bàn đầu tiên
   └──► REJECTED / CANCELLED
```
Bếp thấy đơn CONFIRMED trong 3 giờ tới; giờ bắt đầu làm = giờ hẹn − `preorderLeadMinutes` (30).

**[ĐÃ LÀM, T4]** `reservation_items` có trạng thái; bếp bắt đầu, xong, từ chối qua API `/kitchen/preorders/...`; scheduler gửi `PREORDER_FIRE` và `PREORDER_WAITING`.

**[ĐÃ LÀM, T5]** Check-in tạo Order đợt 1 trên bàn đầu tiên với món READY/PREPARING/WAITING (REJECTED/CANCELLED không chuyển). Đơn bị hủy, từ chối hoặc NO_SHOW: món WAITING → CANCELLED; món PREPARING/READY giữ nguyên (đã làm, cọc không hoàn). Bếp nhận `PREORDER_CANCELLED` nếu đơn đã nằm trên màn bếp (CONFIRMED, giờ hẹn trong 3 giờ).

**[ĐÃ LÀM, T8]** Màn bếp web có tab "Đặt trước" (bắt đầu, xong, từ chối từng món hoặc cả đơn). Lễ tân (mobile) thấy trạng thái bếp từng món và được nhắc gọi khách khi bếp từ chối.

---

## 2. RestaurantTable (bàn)

Entity: `entity/RestaurantTable.java`, enum `common/enums/TableStatus.java`.

| Từ → Đến | Ai kích hoạt | Điều kiện | Thông báo |
| --- | --- | --- | --- |
| AVAILABLE → OCCUPIED | Waiter (mở bàn vãng lai), Lễ tân (check-in), Waiter (đổi/tách sang bàn này) | Không có phiên mở. Với khách vãng lai: đúng khu của waiter, không có đơn PENDING hoặc CONFIRMED đã gán bàn trong 2 giờ 15 phút tới **[ĐÃ LÀM, T18]**. Không thể đặt OCCUPIED bằng tay. | (xem check-in) |
| OCCUPIED → CLEANING | Hệ thống | Bill PAID, hoặc waiter đổi bàn (bàn cũ sang CLEANING) | Waiter (`PAYMENT`) |
| CLEANING → AVAILABLE | Waiter (`clean`, phải xác nhận) | Phiên cuối của bàn đã CLOSED | Lễ tân (`TABLE_READY`) |
| CLEANING → OCCUPIED | Hệ thống | Quản lý duyệt hủy giao dịch và bàn chưa có khách mới | (không có) |
| bất kỳ ↔ OUT_OF_SERVICE | Quản lý (sửa bàn), Quản lý/Lễ tân/Waiter (`PATCH /tables/{id}/status`) | Bàn không có phiên mở và không có đơn đặt đang hoạt động | (không có) |

## 3. TableSession (phiên phục vụ một bàn)

Entity: `entity/TableSession.java`.

| Từ → Đến | Ai kích hoạt | Điều kiện | Thông báo |
| --- | --- | --- | --- |
| (mới) → OPEN | Waiter (mở bàn, có người phụ trách ngay) hoặc Lễ tân (check-in, chưa có waiter) | Như bàn → OCCUPIED | Waiter khu (`RESERVATION_ARRIVED`) |
| OPEN (chưa có waiter) → OPEN (có waiter) | Waiter (`accept`) | Đúng khu hoặc waiter không gán khu. Món đặt trước đã vào đợt 1 khi check-in (T5), nhận bàn không tạo giỏ nháp. **[ĐÃ CHỐT]** một nhóm ghép = một hóa đơn = một waiter: nhận một bàn của đơn nhiều bàn thì nhận luôn mọi bàn còn chờ của cùng hóa đơn, một giao dịch, cùng `acceptedAt` **[ĐÃ LÀM, T17]**. Sau thanh toán mọi bàn của nhóm cùng sang CLEANING rồi về AVAILABLE khi dọn xong. | (không có) |
| ~~OPEN → PAYMENT_REQUESTED~~ | **Đã chốt: không có tính năng waiter yêu cầu thanh toán. [ĐÃ LÀM, T16]** Đã xóa lệnh `request-payment`/`withdraw-payment-request` và API `return-payment-request`. Giá trị `PAYMENT_REQUESTED` chỉ còn trong enum và CHECK của DB (không dùng, không cần migration). | | |
| OPEN → CLOSED | Hệ thống | Bill PAID (đóng mọi phiên của bill cùng lúc) | Waiter (`PAYMENT`) |
| CLOSED → OPEN | Hệ thống | Quản lý duyệt hủy giao dịch: các phiên của hóa đơn về `OPEN` **[ĐÃ LÀM, T16]**, bàn về `OCCUPIED`. Chỉ khi bàn chưa được dọn hoặc cấp cho khách khác | (không có) |

Thu ngân thu tiền khi mọi món của hóa đơn đã phục vụ; không có bước waiter yêu cầu thanh toán.

## 4. OrderItem (món trong đơn)

Entity: `entity/OrderItem.java`. Mỗi lần waiter "gửi bếp" tạo một `Order` (một đợt gọi, có `roundNumber`).

| Từ → Đến | Ai kích hoạt | Điều kiện | Thông báo |
| --- | --- | --- | --- |
| (mới) → SUBMITTED / PREPARING / READY **[ĐÃ LÀM, T5]** | Hệ thống khi check-in | Món đặt trước chuyển thẳng thành Order đợt 1 trên bàn đầu tiên, giữ trạng thái bếp, giá lúc đặt, không qua giỏ nháp (`05-preorder-design.md` mục 3.4). Order tạm đứng tên lễ tân thực hiện check-in, waiter nhận bàn thì thành của waiter đó | Waiter của khu (`RESERVATION_ARRIVED`, kèm số món sẵn sàng) |
| (mới) → DRAFT | Waiter (thêm vào giỏ riêng của mình). Món đặt trước không còn qua giỏ (T5) | Phiên OPEN, chưa rời bàn, bill chưa có thanh toán; món AVAILABLE và danh mục đang hiện | (không có) |
| DRAFT → (xóa) | Waiter chủ giỏ | Món đặt trước phải chọn lý do "Khách bỏ" hoặc "Hết món" | (không có) |
| DRAFT → SUBMITTED | Waiter chủ giỏ (`submit`) | Mọi món trong giỏ còn bán. Giá chốt lại theo thực đơn (món đặt trước giữ giá lúc đặt). | Bếp (`NEW_ORDER`) |
| SUBMITTED → PREPARING | Bếp (`start`) | Đúng version | (không có) |
| PREPARING → READY | Bếp (`complete`) | Đúng version | Waiter (`READY`) |
| READY → SERVED | Waiter bất kỳ | Phiên chưa đóng. Ghi `servedBy` là người bưng. | Waiter phụ trách (nếu người khác bưng) |
| SUBMITTED → CANCELLED | Waiter phụ trách | **Không cần duyệt** (quyết định của nhóm, khớp code). Chỉ hủy được khi bếp chưa bắt đầu; đã PREPARING/READY thì không hủy được **[ĐÃ CHỐT]**. | Bếp (`ITEM_CANCELLED`) |
| SUBMITTED / PREPARING → REJECTED | Bếp | Lý do 5–200 ký tự. Hủy QR payOS đang chờ của bill. | Waiter và Quản lý (`ITEM_REJECTED`) |
| bất kỳ (trừ đã bỏ) → VOIDED | Quản lý duyệt BILL_ADJUSTMENT | Bill chưa có thanh toán (trừ cọc) | (không có) |

Món ở trạng thái DRAFT, CANCELLED, REJECTED, VOIDED **không tính tiền**.

## 5. Bill (hóa đơn)

Entity: `entity/Bill.java`. Một bill có thể gồm nhiều bàn (check-in nhiều bàn, hoặc ghép bàn).

| Từ → Đến | Ai kích hoạt | Điều kiện | Thông báo |
| --- | --- | --- | --- |
| (mới) → OPEN | Hệ thống khi mở bàn, check-in, tách bàn | | |
| OPEN → PAID | Thu ngân (tiền mặt, đóng bill 0đ), Hệ thống (payOS báo đã trả) | Mọi món đã phục vụ; tổng đã nhận (gồm cọc) ≥ total. Ghi nhận lượt dùng mã giảm giá. | Waiter (`PAYMENT`) |
| OPEN → VOIDED | Hệ thống | Bill bị ghép vào bill khác | (không có) |
| PAID → OPEN | Quản lý duyệt PAYMENT_VOID | Ca thu ngân của giao dịch còn mở; bàn chưa có khách mới | (không có) |

## 6. Payment (giao dịch)

Entity: `entity/Payment.java`. Một giao dịch gắn với bill hoặc với đặt bàn (cọc).

| Từ → Đến | Ai kích hoạt | Điều kiện | Thông báo |
| --- | --- | --- | --- |
| (mới) → COMPLETED | Thu ngân (tiền mặt; không nhận chuyển khoản thủ công [ĐÃ CHỐT]) | Có ca đang mở; đúng version bill; số tiền ≤ còn nợ; không có QR payOS đang chờ; `idempotencyKey` chưa dùng. Cọc tiền mặt chỉ khi lễ tân đã chuyển sang thu ngân. | Waiter khi bill PAID |
| (mới) → PENDING | Thu ngân (QR bill), Khách/Lễ tân (link cọc) | Chỉ với payOS. In lại cùng số tiền thì dùng lại link cũ. | |
| PENDING → COMPLETED | Hệ thống (webhook hoặc đối soát) | Số tiền payOS báo phải khớp; lệch thì giữ PENDING | Quản lý (`PAYOS_AMOUNT_MISMATCH`) nếu lệch |
| PENDING → CANCELLED | Thu ngân hủy QR, Hệ thống (bill đổi số tiền, món bị từ chối, hết hạn cọc) | | Quản lý (`PAYOS_CANCEL_FAILED`) nếu không hủy được bên payOS |
| PENDING → CANCELLED / FAILED | Hệ thống (payOS báo hết hạn, hủy, lỗi) | | |
| CANCELLED → (vẫn CANCELLED) | Hệ thống | payOS báo tiền về sau khi đã hủy: không khôi phục, ghi chú vào payment | Quản lý (`LATE_PAYMENT`, `LATE_DEPOSIT`) |
| COMPLETED → VOIDED | Quản lý duyệt PAYMENT_VOID | Không phải cọc; ca còn mở | (không có) |

## 7. ApprovalRequest (yêu cầu duyệt)

Entity: `entity/ApprovalRequest.java`. Trạng thái: `PENDING → APPROVED / REJECTED / WITHDRAWN`. Người duyệt không được tự duyệt yêu cầu của mình. Quản lý chỉ duyệt được số tiền ≤ `managerApprovalLimit`.

| Loại | Ai tạo | Ai duyệt | Khi duyệt thì | Ghi chú |
| --- | --- | --- | --- | --- |
| DISCOUNT | Thu ngân (mọi khoản giảm ngoài mã, đã chốt thu ngân không tự giảm) | Quản lý | Áp giảm giá vào bill | Chưa có UI ở thu ngân và quản lý |
| BILL_ADJUSTMENT | Thu ngân | Quản lý | Món chuyển VOIDED | Không làm giai đoạn này [ĐÃ CHỐT] |
| PAYMENT_VOID | Thu ngân | Quản lý | Giao dịch VOIDED, bill mở lại, phiên về `OPEN`, bàn về `OCCUPIED` **[ĐÃ LÀM, T21]** | Chỉ giao dịch tiền mặt; web thu ngân có nút xin hủy |
| MENU_STATUS | Bếp | Quản lý | Đổi trạng thái món | Bếp đã gửi được; **quản lý chưa có UI duyệt** |
| MERGE_TABLE / SPLIT_TABLE | Waiter | Thu ngân hoặc Quản lý | Thực hiện ghép/tách | Thông báo thu ngân và quản lý (`TABLE_CHANGE_REQUEST`), kết quả về waiter (`TABLE_CHANGE_DECIDED`) |
| CANCEL_ITEM | (không ai) | | | **Không dùng.** Waiter hủy món chưa làm trực tiếp. Giữ trong enum vì có CHECK constraint. |
| RESERVATION | (không ai) | | | **Không dùng.** |

**Incident (sự cố, không qua ApprovalRequest) [ĐÃ LÀM, T13]:** `OPEN → ACKNOWLEDGED → RESOLVED → CLOSED`. `RESOLVED` chỉ đi tiếp được sang `CLOSED`, giữ nguyên người xử lý, cách xử lý và giờ xử lý. `CLOSED` không mở lại. Chỉ quản lý đổi trạng thái.

**[QUYẾT ĐỊNH MỚI, cần sửa code]** Màn duyệt của quản lý phải tải **mọi loại** yêu cầu PENDING (bỏ lọc `type=CANCEL_ITEM` ở `restophere-fe-web/src/api/manager/itemCancels.ts`).

**[ĐÃ LÀM, T6] Ghép/tách bàn:**
- **Ghép:** nếu **cả hai bàn đều đã gọi món** (có món không thuộc DRAFT/CANCELLED/REJECTED/VOIDED) thì waiter gửi yêu cầu chờ duyệt. Ngược lại waiter ghép trực tiếp.
- **Tách:** nếu bàn gốc **đã gọi món** thì gửi yêu cầu chờ duyệt. Ngược lại tách trực tiếp.
- Ghép khi chỉ một trong hai bàn đã gọi món: **không cần duyệt** (phiếu T6 ghi "ngược lại ghép ngay"), vì không có hai hóa đơn có tiền bị gộp.
- Cách chạy: waiter gọi `merge-requests` / `split-requests`; backend tự chọn. Cần duyệt → 201, tạo yêu cầu PENDING (`executed: false`). Không cần duyệt → 200, làm ngay, không tạo yêu cầu (`executed: true`, kèm `billId`, `billCode`). API trực tiếp `/merge`, `/split` cho WAITER khi không cần duyệt, cần duyệt thì 409; ADMIN luôn làm trực tiếp được. Đổi bàn (move) thì waiter làm trực tiếp, không cần duyệt.
- Luật chặn giữ nguyên trong mọi trường hợp: không ghép/tách khi bill đã giảm giá, đã có thanh toán (trừ cọc), đang có QR chờ, hoặc đang có yêu cầu giảm giá chờ duyệt.
- **[ĐÃ LÀM] Bàn đại diện:** sau khi ghép, hóa đơn giữ `representative_session_id` (bàn đã chọn; không chọn thì bàn có món, rồi bàn đại diện cũ, rồi bàn đầu tiên). Đổi bằng `POST /table-sessions/{id}/representative`, không cần duyệt, không đổi trạng thái hóa đơn hay phiên. Giỏ nháp của các bàn khác trong nhóm dồn về bàn đại diện. Món của hóa đơn ghép không gắn với bàn: mọi đợt gọi mới nằm ở bàn đại diện.
