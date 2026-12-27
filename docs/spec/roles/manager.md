# MANAGER (quản lý nhà hàng)

## 1. Mục tiêu và phạm vi

Quản lý điều hành nhà hàng hằng ngày: thiết lập khu, bàn, sơ đồ tầng, thực đơn; xếp ca và gán khu cho nhân viên; quản lý khách thành viên và mã giảm giá; **duyệt các yêu cầu vượt quyền** của thu ngân, bếp, waiter; xử lý sự cố và tiền lệch; theo dõi hoạt động và báo cáo doanh thu.

Ngoài phạm vi: tạo tài khoản, đổi vai trò, cài đặt thuế/phí (việc của Admin). Quản lý không trực tiếp thu tiền, gọi món hay đón khách.

## 2. Màn hình và API

Giao diện: `restophere-fe-web/src/pages/manager/`. Dữ liệu tải chung qua `api/manager/service.ts`.

| Màn hình | File | API |
| --- | --- | --- |
| Tổng quan | `ManagerDashboardPage.tsx` | `GET /manager/me`, `/manager/sessions`, `/manager/payments`, `/manager/activity` |
| Bàn và sơ đồ tầng | `TablesPage.tsx` | `GET /manager/tables`, `POST/PUT/DELETE /tables`, `PATCH /tables/{id}/position`, `PATCH /tables/{id}/status`, `GET/POST/PUT/DELETE /areas`, `GET/PUT /manager/floor-plan`, `POST/DELETE /manager/floor-plan/image` (trình chỉnh sửa: `FloorPlanEditor.tsx`, `floorLayout.ts`) |
| Đặt bàn | `ReservationsPage.tsx` | `GET /manager/reservations`, `PATCH /manager/reservations/{id}/table` |
| Đơn gọi món | `OrdersPage.tsx` | `GET /manager/orders` |
| Theo dõi bếp | `KitchenMonitorPage.tsx` | Dùng dữ liệu `manager/orders` |
| Thực đơn | `MenuPage.tsx`, `MenuItemPage.tsx`, `MenuCategoriesPage.tsx` | `GET /menu/categories?all=true`, `GET /menu/items?all=true`, `POST/PUT/DELETE /menu/categories`, `POST/PUT/DELETE /menu/items`, `PATCH /menu/items/{id}/status`, `POST /menu/images` |
| Banner | `BannersPage.tsx` | Upload ảnh qua `POST /menu/images`; danh sách lưu server: `GET/POST/PUT/DELETE /storefront/manage/banners`, `POST .../{id}/move`; cờ nổi bật/nháp: `PATCH /storefront/manage/menu-meta/{id}` **[ĐÃ LÀM, T22]** |
| Nhân viên **(ẩn giai đoạn này)** | `EmployeesPage.tsx` | `GET /manager/employees`, `PATCH /manager/employees/{id}/area` |
| Ca làm **(ẩn giai đoạn này)** | `ShiftsPage.tsx` | `GET/POST /manager/shifts`, `PUT /manager/shifts/{id}` |
| Khách hàng | `CustomersPage.tsx` | `GET/POST /manager/customers`, `GET/PUT /manager/customers/{id}`, `PATCH .../status` |
| Mã giảm giá | `DiscountCodesPage.tsx` | `GET/POST /manager/discount-codes`, `PUT/DELETE .../{id}`, `PATCH .../{id}/active` |
| Duyệt yêu cầu | `ApprovalsPage.tsx` | `GET /manager/approvals` (mọi loại), `POST /manager/approvals/{id}/decision`, `GET /table-change-requests`, `POST /table-change-requests/{id}/decision` |
| Báo cáo | `ReportsPage.tsx` | `GET /manager/reports?from&to&shift&method` |
| Thông báo | `NotificationsPage.tsx` | `GET /manager/notifications`, `POST /manager/notifications/read` |
| Hồ sơ | `ProfilePage.tsx` | `GET /manager/me` |
| Đổi tình trạng món | `MenuItemPage.tsx`, `MenuPage.tsx` | `GET /menu/items/{id}/preorder-impact` (T14: cảnh báo trước khi chuyển SOLD_OUT/DISCONTINUED khi món có trong đơn đặt trước CONFIRMED) |
| Sự cố | `IncidentsPage.tsx` | `GET /manager/incidents`, `PATCH /manager/incidents/{id}` |

## 3. Luồng nghiệp vụ

### 3.1 Khu vực và bàn
1. Tạo khu: tên duy nhất, tối đa 3 khu; mỗi khu nhận một vùng vật lý trống (`floorZone` 1–3).
2. Tạo bàn: mã duy nhất, số ghế, khu. Vùng 1 và 2 chứa tối đa 6 bàn, vùng 3 chứa 12 (tổng 24). Đủ bàn thì không thêm được, kể cả trong trình chỉnh sửa (thêm, nhân bản hay kéo bàn sang khu đã đủ đều bị chặn khi lưu).
3. Chỉnh sửa mặt bằng (nút "Chỉnh sửa mặt bằng"): kéo thả bàn (dính lưới 1%, tắt được), chọn nhiều bằng Shift hoặc kéo khung, nhích bằng phím mũi tên, đổi kích thước và xoay bằng tay nắm, đổi mã/số ghế/hình dạng/khu ở bảng bên phải, kéo mẫu bàn vào khu để thêm, nhân bản (Ctrl+D), xóa (Delete), kéo nhãn khu để di chuyển cả khu và bàn bên trong, kéo góc khu để đổi cỡ, bấm đúp nhãn để đổi tên, thu phóng (Ctrl + lăn chuột), kéo mặt bằng bằng Space hoặc nút giữa chuột, hoàn tác/làm lại (Ctrl+Z / Ctrl+Y). Kéo bàn vào khu khác thì bàn đổi khu. Mọi thay đổi chỉ gửi khi nhấn "Lưu mặt bằng" (một yêu cầu, tất cả hoặc không), rời trang khi chưa lưu thì có cảnh báo. Thêm/xóa khu và đổi ảnh nền lưu ngay. Ghi `FLOOR_PLAN_UPDATED`.
4. Sửa bàn: chỉ khi bàn không có khách, không đang dọn, không có đơn đặt đang hoạt động. Có thể đánh dấu tạm ngưng (`OUT_OF_SERVICE`).
5. Xóa bàn: cùng điều kiện như sửa. Xóa khu: khu phải không còn bàn.

### 3.2 Thực đơn
- Danh mục: tên duy nhất, thứ tự, nhóm (đồ ăn / đồ uống), ẩn/hiện. Không xóa được danh mục còn món.
- Món: tên, giá (đồng nguyên), đơn vị (phần, ly, chai), mô tả, ảnh, trạng thái (`AVAILABLE`, `SOLD_OUT`, `DISCONTINUED`).
- Món đã có trong đơn thì **không xóa được**, phải chuyển `DISCONTINUED`.
- Đổi giá chỉ ảnh hưởng món gửi bếp sau đó; món đặt trước giữ giá lúc khách đặt.
- Đổi trạng thái món: waiter nhận `MENU_AVAILABILITY`.

### 3.3 Nhân viên và ca làm
**[ĐÃ CHỐT 10/12: ngoài phạm vi giai đoạn này]** Hai trang ẩn khỏi menu web và gõ thẳng đường dẫn thì báo "Không tìm thấy". API backend giữ nguyên; web vẫn tải `GET /manager/employees` để hiện tên phục vụ ở Đơn hàng và Giám sát bếp. Vì không còn chỗ gán khu, waiter nào đã có khu thì giữ khu đó (dữ liệu mẫu không gán khu cho ai).

- Gán khu cho waiter: waiter có khu chỉ mở và nhận bàn trong khu đó; waiter không có khu làm "nổi" mọi bàn.
- Tạo ca: tên, giờ bắt đầu, giờ kết thúc, số người tối thiểu, danh sách nhân viên. Không xếp người vào hai ca trùng giờ; không quá 12 giờ mỗi ngày; không xếp người đã bị khóa.
- Thu ngân mở ca thu ngân có thể gắn với ca đã xếp (được mở sớm tối đa 30 phút).

### 3.4 Đổi bàn cho đặt bàn
Quản lý chọn bàn khác cho một đơn PENDING/CONFIRMED, bắt buộc ghi lý do. Cùng kiểm tra như lễ tân gán bàn (đúng khu nếu khách đã chọn khu, đủ chỗ, không trùng lịch, bàn không tạm ngưng). Ghi lịch sử `reservation.move`.

### 3.5 Duyệt yêu cầu
Điều kiện chung: không tự duyệt yêu cầu của mình; từ chối phải có lý do; yêu cầu có số tiền > `managerApprovalLimit` thì quản lý không duyệt được.

| Loại | Người gửi | Khi duyệt | Trạng thái UI |
| --- | --- | --- | --- |
| MERGE_TABLE, SPLIT_TABLE | Waiter | Thực hiện ghép/tách | ✓ Có |
| MENU_STATUS | Bếp | Đổi trạng thái món | ✓ Có (T12) |
| DISCOUNT | Thu ngân | Áp giảm giá vào bill | ✓ Có (T12); thu ngân gửi từ T10 |
| BILL_ADJUSTMENT | Thu ngân | Bỏ món khỏi bill (VOIDED) | Không làm giai đoạn này [ĐÃ CHỐT] |
| PAYMENT_VOID | Thu ngân | Hủy giao dịch, mở lại bill và bàn | ✓ Màn duyệt có (T12); nút xin hủy của thu ngân làm ở T21 |
| CANCEL_ITEM, RESERVATION | (không ai gửi) | | Không hiển thị trên màn duyệt |

Duyệt ghép/tách: thu ngân hoặc quản lý, ai bấm trước thì người kia thấy yêu cầu đã xử lý.

### 3.6 Sự cố
Bếp báo sự cố (loại, mức độ LOW/MEDIUM/HIGH/CRITICAL, mô tả, món liên quan). Quản lý nhận `INCIDENT`, chuyển trạng thái `OPEN → ACKNOWLEDGED → RESOLVED → CLOSED`, ghi cách xử lý; bếp nhận `INCIDENT_REPLY`. Màn `IncidentsPage` lọc theo trạng thái và mức độ. `RESOLVED → CLOSED` được phép, giữ nguyên người xử lý và cách xử lý (không gửi `assigneeId`, `reply`); không mở lại sau `CLOSED`. **[ĐÃ LÀM, T13]**

### 3.7 Mã giảm giá
Mã viết hoa 3–30 ký tự; loại phần trăm (≤ 100, có thể đặt giảm tối đa) hoặc số tiền; đơn tối thiểu; thời gian hiệu lực; giới hạn lượt; chỉ cho thành viên. Bật/tắt bất kỳ lúc nào. Xem quy tắc dùng ở `03-business-rules.md` mục 5.

### 3.8 Báo cáo
Chọn khoảng ngày (tối đa 366 ngày, mặc định 7 ngày gần nhất), ca (trưa: thanh toán trước 16h; tối: từ 16h), phương thức. Gồm: doanh thu, số giao dịch, số bill đã thanh toán, trung bình mỗi bill, số khách, cọc không hoàn, doanh thu theo ngày, món bán chạy, số liệu vận hành.

**⚠ CHƯA ĐÁP ỨNG (lỗi #13):** doanh thu cộng cả tiền trả một phần của bill chưa xong, nhưng trung bình chỉ chia cho bill đã PAID; cọc tính theo ngày trả cọc chứ không theo ngày ăn.

### 3.9 Xử lý tiền lệch
Quản lý nhận và xử lý tay (đối soát sao kê, liên hệ khách):

| Thông báo | Tình huống |
| --- | --- |
| `PAYOS_AMOUNT_MISMATCH` | payOS báo số tiền khác số cần thu |
| `LATE_PAYMENT` | Tiền về cho QR bill đã hủy |
| `LATE_DEPOSIT` | Tiền cọc về cho đơn đã đóng |
| `PAYOS_CANCEL_FAILED` | Không hủy được link payOS, link có thể vẫn trả được |

## 4. Quy tắc và ràng buộc
- Mọi thao tác ghi lấy khóa toàn nhà hàng, nên hai quản lý thao tác cùng lúc sẽ được xử lý lần lượt.

## 5. Thông báo

| Nhận | Từ |
| --- | --- |
| `APPROVAL` | Thu ngân / bếp gửi yêu cầu duyệt |
| `TABLE_CHANGE_REQUEST` | Waiter xin ghép/tách |
| `ITEM_REJECTED` | Bếp từ chối món |
| `INCIDENT` | Bếp báo sự cố |
| `PAYOS_AMOUNT_MISMATCH`, `LATE_PAYMENT`, `LATE_DEPOSIT`, `PAYOS_CANCEL_FAILED` | Hệ thống |

| Gửi | Đến |
| --- | --- |
| `TABLE_CHANGE_DECIDED`, `REQUEST_DECIDED` | Người gửi yêu cầu |
| `INCIDENT_REPLY` | Bếp |
| `MENU_AVAILABILITY` | Waiter (khi đổi trạng thái món) |

## 6. Tương tác với vai trò khác
- **Admin** tạo tài khoản; **Quản lý** gán khu, xếp ca.
- **Thu ngân, Bếp, Waiter** gửi yêu cầu lên; Quản lý duyệt hoặc từ chối.
- **Lễ tân** xử lý đặt bàn hằng ngày; Quản lý chỉ can thiệp đổi bàn.

## 7. Chỗ code chưa đáp ứng

| # | Mô tả | Lỗi |
| --- | --- | --- |
| M1 | ~~Màn duyệt chỉ tải `CANCEL_ITEM`~~ Đã sửa (T12): tải mọi loại, hiển thị MENU_STATUS, DISCOUNT, PAYMENT_VOID kèm nút duyệt/từ chối (từ chối và duyệt đều cần lý do 5-1000 ký tự) | #1 |
| M2 | ~~Không có màn sự cố~~ Đã sửa (T13) | #3 |
| M3 | ~~Banner lưu `localStorage`~~ Đã sửa (T22): lưu server | A2 |
| M4 | ~~Báo cáo: trung bình/bill lệch~~ Đã sửa (T15); cọc tính theo ngày trả (giữ, có chú thích) | #13 |
| M5 | ~~Sơ đồ tầng tối đa 3 khu, 20 bàn~~ Đã sửa (11/12): mặt bằng tự do, 3 khu, 6 / 6 / 12 bàn | #17 |
| M6 | Xóa bàn đã có lịch sử phiên có thể lỗi khóa ngoại; nên chỉ cho tạm ngưng | #18 |
