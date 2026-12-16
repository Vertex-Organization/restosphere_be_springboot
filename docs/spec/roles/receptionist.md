# RECEPTIONIST (lễ tân)

## 1. Mục tiêu và phạm vi

Lễ tân quản lý toàn bộ vòng đời đặt bàn **trước khi khách ngồi**: nhận đơn web, tạo đơn qua điện thoại hoặc tại quầy, xác nhận, gán bàn, thu cọc (qua link payOS hoặc chuyển thu ngân), đón khách (check-in), xử lý khách không đến.

Ngoài phạm vi: **không mở bàn cho khách vãng lai** (việc của Waiter), không gọi món, không thu tiền mặt (chuyển cho Thu ngân).

## 2. Màn hình và API

Giao diện: mobile `restosphere-fe-mobile/src/app/reception/`. Mọi lệnh gửi qua **một endpoint** `POST /workspaces/staff/commands` với `type` khác nhau; dữ liệu màn hình tải bằng `GET /workspaces/staff`.

| Màn hình | File | Lệnh / API |
| --- | --- | --- |
| Tổng quan ca | `(tabs)/overview.tsx` | `GET /workspaces/staff` |
| Danh sách đặt bàn | `(tabs)/bookings.tsx` | `GET /workspaces/staff` |
| Tạo / sửa đặt bàn | `reservations/form.tsx` | `create`, `edit` |
| Chi tiết đặt bàn | `reservations/[id].tsx` | `confirm`, `reject`, `cancel`, `no-show`, `deposit-link`, `deposit-cash` |
| Gán bàn | `reservations/assign.tsx` | `assign` |
| Check-in | `check-in.tsx` | `check-in` |
| Sơ đồ bàn | `(tabs)/tables.tsx`, `tables/[id].tsx` | `GET /workspaces/staff`, `PATCH /tables/{id}/status` |
| Thông báo | `notifications.tsx` | `read` |
| Hồ sơ | `(tabs)/profile.tsx` | |
| Kiểm tra lại payOS | (trong chi tiết đặt bàn) | `POST /payments/{id}/refresh` |

## 3. Luồng nghiệp vụ

### 3.1 Tạo đặt bàn (điện thoại hoặc tại quầy)
**Đầu vào:** như khách đặt web (xem `guest.md` mục 3.1), thêm: thời lượng (15–720 phút, mặc định 120), có thể chọn bàn ngay, cờ `counter` nếu khách đang đứng ở quầy đặt cho hôm khác.
**Khác với web:** không giới hạn đoàn lớn phải đặt trước 24 giờ; không hỏi trùng số điện thoại; payOS lỗi thì **vẫn giữ đơn** (ghi lịch sử "chưa tạo được link").
**Kết quả:**
- Nguồn `PHONE`: nếu cần cọc thì tạo link payOS ngay để gửi khách.
- Nguồn `WALK_IN` (tại quầy): chỉ tạo link khi lễ tân bấm.
- Không cần cọc: lịch **tự thành `CONFIRMED`** (hệ thống tự xếp bàn nếu lễ tân chưa chọn), lễ tân không phải bấm xác nhận lại [ĐÃ LÀM 15/12]. Không còn bàn trống thì lịch ở `PENDING` để lễ tân xếp.
- Cần cọc: ở `PENDING` đến khi nhận cọc, rồi tự `CONFIRMED` như đơn web.
- Giờ đến muộn nhất giống web: giờ đóng cửa trừ 120 phút (21:30 khi đóng 23:30). Mobile chọn giờ bằng bánh xe cuộn (cả Android) [ĐÃ LÀM 15/12].

**Lỗi:** gửi `walkIn = true` sẽ bị từ chối với thông báo "Lễ tân không xếp bàn cho khách vãng lai. Hãy nhờ Phục vụ mở bàn."

### 3.2 Thu cọc
- **Link payOS** (`deposit-link`): dùng lại link còn sống nếu có. Chỉ khi đơn PENDING, còn chờ cọc, chưa quá hạn.
- **Tiền mặt** (`deposit-cash`): hủy link payOS (để khách không trả hai lần), đánh dấu "chờ thu ngân thu". Thu ngân thấy đơn trong danh sách "Cọc chờ thu".


### 3.3 Xác nhận (`confirm`)
**Điều kiện:** đơn PENDING, không còn chờ cọc.
**Thao tác:** chưa có bàn thì hệ thống tự xếp (bàn nhỏ nhất đủ chỗ; không có thì ghép ít bàn nhất trong một khu).
**Kết quả:** `CONFIRMED`, email khách.
**Lỗi:** chưa trả cọc; không còn bàn trống đủ chỗ.

### 3.4 Từ chối (`reject`)
**Điều kiện:** đơn PENDING, **chưa nhận cọc**, có lý do. **Kết quả:** `REJECTED`, email khách kèm lý do.
Đơn đã nhận cọc thì không từ chối được, phải xếp bàn hoặc nhờ quản lý. **⚠ CHƯA ĐÁP ỨNG:** không có luồng nào cho quản lý xử lý trường hợp này; xem chính sách hoàn cọc **[CHỜ CHỐT]**.

### 3.5 Sửa (`edit`)
**Điều kiện:** đơn PENDING hoặc CONFIRMED. Đơn CONFIRMED phải giữ ít nhất một bàn.
**Thao tác:** sửa thông tin khách, giờ, số khách, khu, món đặt trước, bàn. Đổi giờ thì kiểm tra lại giờ mở cửa, ngày nghỉ, sức chứa.
**Cọc:** đơn PENDING chưa trả cọc được tính lại số tiền và hạn cọc sau khi sửa; link payOS cũ bị hủy nếu số tiền đổi (lễ tân tạo link mới). Đơn đã trả cọc giữ nguyên số cọc. Đơn CONFIRMED chỉ thêm được món đặt trước (không bớt), đến trước giờ hẹn max(120 phút, `preorderLeadMinutes` + 30); thêm món thì cọc yêu cầu tăng theo, trang chi tiết hiện "Cọc yêu cầu / Đã nhận / Còn thiếu" và lễ tân thu phần còn thiếu bằng link payOS hoặc chuyển thu ngân (`deposit-link`, `deposit-cash`). Đổi giờ chỉ khi mọi món còn WAITING.

### 3.6 Gán bàn (`assign`)
**Điều kiện:** đơn PENDING hoặc CONFIRMED; bàn cùng khu khách chọn (nếu có), khu đang mở, bàn không tạm ngưng; tổng ghế ≥ số khách; nhiều bàn thì mỗi bàn ít nhất 1 khách; không trùng lịch với đơn khác (tính cả khoảng đệm).
**⚠ CHƯA ĐÁP ỨNG (lỗi #8):** không kiểm tra bàn đang có khách vãng lai ngồi.

### 3.7 Check-in (`check-in`)
**Điều kiện:** đơn CONFIRMED; không sớm hơn 60 phút trước giờ hẹn; đã có bàn; bàn đang AVAILABLE và không có phiên mở; tổng ghế đủ cho **số khách thực tế**; không trùng lịch đơn khác trong khoảng thời gian ngồi tính từ bây giờ.
**Thao tác:** nhập số khách thực tế.
**Kết quả:** mỗi bàn một phiên phục vụ, tất cả chung một hóa đơn; khách chia theo sức chứa (mỗi bàn ít nhất 1); cọc gắn vào hóa đơn; bàn sang `OCCUPIED`; đơn sang `SEATED`; waiter của khu nhận `RESERVATION_ARRIVED` và phải bấm nhận bàn.
**Lỗi thường gặp:** bàn còn khách cũ hoặc đang dọn: lễ tân gán bàn khác rồi check-in lại. Bàn bị nhả vì khách trễ: gán lại bàn trước khi check-in.

### 3.7b Món đặt trước **[QUY TẮC ĐÃ CHỐT, THIẾT KẾ CHỜ CHỐT]**
Khách đặt trước đến nơi là món đã sẵn sàng (`../05-preorder-design.md`). Với lễ tân:
- Trước khi đơn CONFIRMED: sửa món tự do, hệ thống tính lại cọc.
- Sau khi CONFIRMED: **không đổi danh sách món đặt trước (đã chốt): không thêm, không bớt, không đổi số lượng**, vì bếp đã giữ nguyên liệu; muốn gọi thêm thì khách gọi tại bàn. Đổi giờ được nếu mọi món còn WAITING.
- Chi tiết đơn hiện trạng thái bếp của từng món (chờ, đang làm, xong, bị từ chối).
- Nhận `PREORDER_READY`, `PREORDER_REJECTED` (gọi báo khách), `PREORDER_WAITING` (khách trễ, món đã xong).
- Check-in tự chuyển món sang bàn đầu tiên, waiter được báo có món sẵn sàng để bưng.
- **⚠ CHƯA ĐÁP ỨNG:** toàn bộ mục này chưa có trong code.

### 3.8 Khách không đến (`no-show`)
**Điều kiện:** đơn CONFIRMED, đã quá `noShowMinutes` sau giờ hẹn. Hệ thống cũng tự làm việc này mỗi phút.
Đơn PENDING không cọc mà chưa được xác nhận quá `noShowMinutes` sau giờ hẹn thì hệ thống tự **hủy** (lý do "Quá giờ chưa xác nhận", thông báo `RESERVATION_CANCELLED`), không chuyển NO_SHOW.
**Kết quả:** `NO_SHOW`, cọc không hoàn.

### 3.9 Hủy (`cancel`)
**Điều kiện:** PENDING hoặc CONFIRMED, có lý do. **Kết quả:** `CANCELLED`, email khách. Có cọc thì ghi lịch sử "Không hoàn cọc".
**[CHỜ CHỐT]:** nhà hàng hủy thì phải hoàn cọc.

### 3.10 Đổi trạng thái bàn
Lễ tân đổi được trạng thái bàn (trừ sang OCCUPIED) khi bàn không có phiên mở và không có đơn đặt đang hoạt động.

## 4. Quy tắc và ràng buộc
- Mỗi lệnh lấy khóa toàn nhà hàng và tăng `revision`; mobile tải lại dữ liệu sau mỗi lệnh.
- Mọi thao tác trên đơn ghi lịch sử vào `audit_logs` (target `RESERVATION`), xem được trong chi tiết đơn.
- Hệ thống tự động (mỗi phút): nhả bàn khi khách trễ quá `holdMinutes`, đánh dấu không đến, hủy đơn quá hạn cọc, tự xếp bàn 30 phút trước giờ hẹn.

## 5. Thông báo

| Nhận | Khi nào |
| --- | --- |
| `NEW_WEB_RESERVATION` | Có đơn web mới |
| `RESERVATION_CANCELLED` | Khách tự hủy |
| `DEPOSIT_EXPIRED` | Hệ thống hủy vì quá hạn cọc |
| `DEPOSIT_PAID_NO_TABLE` | Đã nhận cọc nhưng không xếp được bàn |
| `AUTO_NO_SHOW` | Hệ thống đánh dấu không đến |
| `HOLD_EXPIRED` | Khách trễ, bàn đã được nhả |
| `TABLE_AUTO_ASSIGNED`, `TABLES_COMBINED` | Hệ thống tự xếp hoặc ghép bàn |
| `NO_TABLE_SOON` | Sắp đến giờ mà chưa có bàn |
| `TABLE_READY` | Waiter dọn xong bàn |

| Gửi | Đến |
| --- | --- |
| `RESERVATION_ARRIVED` (khi check-in) | Waiter của khu và waiter không gán khu |
| Email | Khách |

## 6. Tương tác với vai trò khác
- **Khách** đặt bàn web → Lễ tân xác nhận.
- Lễ tân **chuyển cọc tiền mặt** cho **Thu ngân**.
- Lễ tân **check-in** → **Waiter** nhận bàn.
- Waiter dọn bàn xong → Lễ tân nhận `TABLE_READY` để xếp khách tiếp.
- **Quản lý** có thể đổi bàn cho đơn.

## 7. Chỗ code chưa đáp ứng

| # | Mô tả | Lỗi |
| --- | --- | --- |
| R4 | Gán bàn / tự xếp không xét khách vãng lai đang ngồi | #8 |
| R5 | Đơn đã cọc không có đường xử lý khi nhà hàng muốn từ chối | Hoàn cọc **[CHỜ CHỐT]** |
| R7 | Món đặt trước chưa được bếp làm trước, sửa đơn chưa khóa sau CONFIRMED | `05-preorder-design.md` |
| R6 | Trạng thái ARRIVED không dùng; check-in đi thẳng SEATED | Giữ nguyên, ghi rõ |
