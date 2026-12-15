# ADMIN (quản trị hệ thống)

## 1. Mục tiêu và phạm vi

Admin dựng và giữ cấu hình cho cả nhà hàng: tài khoản nhân viên, thông tin nhà hàng, thuế và phí, quy tắc đặt bàn, ngày nghỉ, hạn mức giảm giá. Admin **không tham gia vận hành hằng ngày** (không đặt bàn, gọi món, thu tiền, duyệt yêu cầu); việc đó là của Quản lý.

Tài khoản admin đầu tiên được tạo khi khởi động server từ biến môi trường `ADMIN_EMAIL`, `ADMIN_PASSWORD`. Hệ thống không có trang đăng ký.

## 2. Màn hình và API

Giao diện: `restophere-fe-web/src/pages/admin/`.

| Màn hình | File | API |
| --- | --- | --- |
| Tổng quan | `AdminDashboardPage.tsx` | Tổng hợp từ các API bên dưới |
| Nhân viên | `AdminUsersPage.tsx` | `GET /admin/employees`, `POST /admin/employees`, `PATCH /admin/employees/{id}/status` |
| Vai trò | `AdminRolesPage.tsx` | `PATCH /admin/employees/{id}/role` |
| Thông tin nhà hàng | `AdminRestaurantPage.tsx` | `GET/PUT /admin/restaurant`, `POST/DELETE /admin/restaurant/images/{logo\|cover}`, `POST /admin/restaurant/images/bubble`, `DELETE /admin/restaurant/images/bubble/{index}` |
| Cài đặt hệ thống | `AdminSettingsPage.tsx`, `DiscountLimitsCard.tsx` | `GET/PUT /admin/settings`, `GET/PUT /admin/settings/reservation-rules`, `GET/POST/DELETE /admin/settings/closed-days`, `GET/PUT /admin/settings/discount-limits` |
| Nhật ký quản trị | `AdminAuditLogsPage.tsx` | `GET /admin/audit-logs` |
| Nội dung trang web | `AdminContentPage.tsx` | `GET/POST/PUT/PATCH/DELETE /storefront/manage/pages` (ADMIN); khách đọc `GET /storefront/pages`, `/pages/{slug}` **[ĐÃ LÀM, T22]** |

## 3. Luồng nghiệp vụ

### 3.1 Tạo tài khoản nhân viên
**Đầu vào:** họ tên (2–150 ký tự), email (duy nhất), số điện thoại (duy nhất, không bắt buộc), vai trò, mật khẩu (6–128 ký tự).
**Kết quả:** nhân viên `ACTIVE`, đăng nhập được ngay. Ghi nhật ký `USER_CREATED`.
**Lỗi:** email hoặc số điện thoại đã tồn tại; số điện thoại sai định dạng.

### 3.2 Khóa / mở khóa tài khoản
**Điều kiện:** không tự khóa chính mình; không khóa admin hoạt động cuối cùng; nhân viên **không còn việc đang làm** (ví dụ ca thu ngân đang mở, bàn đang phụ trách).
**Kết quả:** tài khoản bị khóa không đăng nhập được, các refresh token bị vô hiệu. Ghi `ACCOUNT_LOCKED` / `ACCOUNT_UNLOCKED`.

### 3.3 Đổi vai trò
Cùng điều kiện như khóa tài khoản. Ghi `ROLE_CHANGED`. Người dùng phải đăng nhập lại để nhận quyền mới (access token cũ còn hiệu lực tối đa 15 phút).

### 3.4 Cập nhật thông tin nhà hàng
Tên (2–150 ký tự), địa chỉ, điện thoại, email, mô tả, giờ mở cửa, mạng xã hội (phải bắt đầu bằng `https://`), logo và ảnh bìa (lưu trên Cloudinary). Ghi `RESTAURANT_UPDATED`.

**Giờ mở cửa theo ngày trong tuần (15/12):** trang Thông tin nhà hàng có bảng 7 ngày (Thứ Hai đến Chủ Nhật), mỗi ngày bật "Mở cửa" kèm giờ mở và giờ đóng `HH:mm`, hoặc tắt để nghỉ hằng tuần. Giờ đóng bằng hoặc sớm hơn giờ mở là đóng qua đêm (ví dụ `18:00` đến `02:00`); ca qua đêm thuộc ngày bắt đầu ca. Mỗi ngày mở phải dài ít nhất 2 giờ (một lượt khách 120 phút), tuần phải có ít nhất một ngày mở, gửi đủ 7 ngày. Lưu vào `restaurant_settings.weekly_hours` (migration V19, dạng `off;10:00-22:00;...` từ Thứ Hai). Khi lưu bảng 7 ngày, chuỗi `openingHours` được tự sinh làm tóm tắt cho chân trang khách, ví dụ `T2: nghỉ · T3 - T6: 10:00 - 22:00 · T7, CN: 09:00 - 23:00`. Đặt bàn (web và lễ tân) kiểm giờ theo ca của ngày đó: ngày nghỉ hằng tuần bị từ chối khi tạo hoặc dời lịch, giờ đến muộn nhất là giờ đóng trừ 120 phút. `GET /reservations/settings` trả thêm `weeklyHours` (7 mục `dayOfWeek`, `open`, `openMinutes`, `closeMinutes`); `openMinutes`/`closeMinutes` cũ là khung rộng nhất trong tuần cho client cũ.

**Chuỗi giờ mở cửa cũ:** khi chưa lưu bảng 7 ngày (`weekly_hours` null), chuỗi `openingHours` áp dụng cho mọi ngày như trước: để trống hoặc phải chứa một khoảng `giờ mở - giờ đóng`, ví dụ `10:00 - 22:00`, `9h30 – 23h00`, `18:00 - 02:00`; sai mẫu trả 400. Client cũ chỉ gửi chuỗi: chuỗi không đổi thì giữ bảng 7 ngày, chuỗi đổi thì bỏ bảng và chuỗi mới áp dụng cho mọi ngày.

**Ảnh bong bóng chân trang:** tối đa 6 ảnh (PNG, JPG, WebP, tối đa 5 MB), lưu ngay khi tải lên, gỡ theo vị trí. Cột `restaurant_settings.bubble_image_urls` (migration V16, mỗi dòng một URL). Ảnh thứ 7 bị từ chối 400. Mỗi lần thêm/gỡ ghi `RESTAURANT_UPDATED`. Chưa có ảnh thì trang khách dùng logo. Ảnh vuông nền trong suốt hiển thị đẹp nhất; hệ thống không tự tách nền.

### 3.5 Cài đặt hệ thống
| Nhóm | Trường | Giới hạn |
| --- | --- | --- |
| Đặt bàn | Giữ bàn khi khách trễ | 5–60 phút |
| | Tự đánh dấu không đến | 5–120 phút |
| | Khoảng đệm giữa hai lượt | 0–60 phút |
| | Đặt trước tối đa | 1–365 ngày |
| | Bật đặt bàn online | |
| | Bếp làm món đặt trước (`preorderLeadMinutes`) | 10–180 phút, số nguyên |
| Chung | Gửi email cho khách (`emailNotifications`) | bật/tắt |
| Tiền | VAT, phí phục vụ | 0–100%; **không đổi được khi còn bill đang mở** |
| | Đơn vị tiền | chỉ VND |
| | Múi giờ | phải là múi giờ hợp lệ |
| Ngân hàng | Mã BIN (6 số), số tài khoản (6–20 số), tên ngân hàng, tên chủ tài khoản | Dùng cho QR chuyển khoản; để trống số tài khoản là không nhận chuyển khoản; có số tài khoản thì bắt buộc mã BIN (web kiểm) |

Các ô trên đều nằm ở web `AdminSettingsPage.tsx` (thẻ "Chuyển khoản VietQR" ở nhóm Cọc & hóa đơn) và đọc lại được sau khi lưu.

Ghi `SETTINGS_UPDATED`.

### 3.6 Quy tắc đặt bàn
Tỷ lệ cọc theo món đặt trước (0–100%), ngưỡng đoàn (2–200 khách), cọc tối thiểu cho đoàn (0–50 triệu). Ghi `RESERVATION_RULES_UPDATED`. Áp dụng cho đơn tạo sau thời điểm đổi.

### 3.7 Ngày nghỉ
Thêm khoảng ngày (ngày kết thúc ≥ ngày bắt đầu, không chồng với khoảng đã có) kèm lý do; xóa ngày nghỉ. Ghi `CLOSED_DAY_ADDED` / `CLOSED_DAY_DELETED`.

**⚠ CHƯA ĐÁP ỨNG:** thêm ngày nghỉ **không kiểm tra** các đơn đã đặt vào ngày đó. Đơn cũ vẫn giữ nguyên. **[CHỜ CHỐT]** cảnh báo admin số đơn bị ảnh hưởng, hoặc chặn.

### 3.8 Hạn mức giảm giá
Quản lý duyệt giảm giá tối đa Y đồng (mặc định 10 triệu). **Đã chốt:** thu ngân không tự giảm giá, nên ô "thu ngân tự giảm tối đa X%" ở `DiscountLimitsCard.tsx` cần bỏ.

## 4. Quy tắc và ràng buộc
- Luôn phải còn ít nhất một admin đang hoạt động.
- Admin không tự đổi quyền hoặc tự khóa chính mình.
- Mọi thay đổi cấu hình ghi vào nhật ký quản trị (có IP người thao tác).

## 5. Thông báo
Admin không gửi và không nhận thông báo nghiệp vụ.

## 6. Tương tác với vai trò khác
- Tạo tài khoản cho mọi vai trò; Quản lý gán khu và xếp ca cho nhân viên sau đó.
- Các con số Admin cài đặt quyết định hành vi của Lễ tân (giữ bàn, không đến), Thu ngân (hạn mức giảm giá, VAT), Khách (giờ mở cửa, ngày nghỉ, cọc).

## 7. Chỗ code chưa đáp ứng

| # | Mô tả |
| --- | --- |
| A1 | **Không có chức năng đổi mật khẩu**, cả cho nhân viên tự đổi lẫn admin đặt lại. Không sửa được họ tên, email, số điện thoại sau khi tạo. |
| A2 | ~~Trang "Nội dung" và "Banner" lưu `localStorage`~~ Đã sửa (T22): lưu server (`V50__storefront_content.sql`), web gọi API. Giao diện khách đã nối: banner ở trang chủ, trang nội dung ở `/pages/{slug}` và link chân trang (10/12, lần 2). | |
| A3 | Thêm ngày nghỉ không xử lý đơn đã đặt (mục 3.7). |
| A4 | ~~Giờ mở cửa nhập sai mẫu thì đặt bàn không bị giới hạn giờ, không có cảnh báo~~ Đã sửa (10/12, lần 2): backend và web kiểm mẫu (mục 3.4). Dữ liệu cũ sai mẫu vẫn giữ tới lần lưu kế tiếp. |
| A5 | Một số con số vẫn cứng trong code: thời lượng ngồi 120 phút, hạn cọc (15 phút web; 24 giờ hoặc giờ hẹn − 2 giờ cho điện thoại/quầy), check-in sớm 60 phút, đoàn lớn 20 khách / 24 giờ. Admin không chỉnh được. |
