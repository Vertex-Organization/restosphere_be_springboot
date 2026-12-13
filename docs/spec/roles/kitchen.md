# KITCHEN (bếp)

## 1. Mục tiêu và phạm vi

Bếp nhận món waiter gửi, làm theo thứ tự (ưu tiên đơn được đánh dấu), báo món xong để waiter bưng, từ chối món không làm được, báo món hết hoặc có lại, và báo sự cố cho quản lý.

Ngoài phạm vi: sửa giá, thêm món mới, hủy món theo yêu cầu khách (waiter hủy ngay với lý do khi món SUBMITTED/PREPARING/READY; SERVED cần thu ngân hoặc quản lý duyệt).

## 2. Màn hình và API

Giao diện: web `restophere-fe-web/src/pages/internal/kitchen/`. Dữ liệu tổng tải bằng `GET /workspaces/kitchen` cùng các API riêng.

| Màn hình | File | API |
| --- | --- | --- |
| Bảng món | `KitchenBoardPage.tsx` | `GET /kitchen/orders?status=`, `POST /kitchen/items/start`, `POST /kitchen/items/complete`, `POST /kitchen/items/{id}/reject` |
| Phiếu một đợt gọi | `KitchenTicketPage.tsx` | như trên |
| Lịch sử | `KitchenHistoryPage.tsx` | `GET /kitchen/orders` (chỉ 24 giờ gần nhất, **[ĐÃ LÀM, T7]**; ngày cũ hơn không còn xem được ở đây) |
| Trạng thái món | `KitchenMenuStatusPage.tsx` | `GET /kitchen/menu-items`, `PATCH /kitchen/menu-items/{id}/status`, `GET/POST /kitchen/menu-requests` |
| Báo sự cố | `components/kitchen/ReportManagerDialog.tsx` | `GET/POST /kitchen/incidents` |
| Thông báo | `KitchenNotificationsPage.tsx` | `GET /kitchen/notifications`, `POST /kitchen/notifications/read` |
| Hồ sơ | `KitchenProfilePage.tsx` | `GET /kitchen/me` |

## 3. Luồng nghiệp vụ

### 3.1 Nhận món
Waiter gửi bếp → bếp nhận `NEW_ORDER`. Mỗi đợt gọi hiển thị: bàn, khu, số khách, số thứ tự đợt, giờ gửi, cờ ưu tiên (nếu có, kèm lý do và người yêu cầu), danh sách món kèm ghi chú.

### 3.2 Bắt đầu làm (`start`)
**Điều kiện:** món `SUBMITTED`; version khớp (chọn nhiều món một lúc được, không trùng món).
**Kết quả:** món `PREPARING`, ghi đầu bếp và giờ bắt đầu. Waiter vẫn hủy ngay với lý do khi món SUBMITTED/PREPARING/READY; chỉ món SERVED cần thu ngân hoặc quản lý duyệt.

### 3.3 Làm xong (`complete`)
**Điều kiện:** món `PREPARING`; version khớp.
**Kết quả:** món `READY`, ghi giờ xong; waiter nhận `READY`.

### 3.4 Từ chối món (`reject`)
**Điều kiện:** món `SUBMITTED` hoặc `PREPARING`; lý do 5–200 ký tự; version khớp. Món READY trở đi không từ chối được.
**Kết quả:** món `REJECTED` (không tính tiền); QR payOS đang chờ của hóa đơn bị hủy; hóa đơn tính lại; waiter và quản lý nhận `ITEM_REJECTED`.

### 3.5 Đổi trạng thái món
- **Trực tiếp:** `AVAILABLE ↔ SOLD_OUT`. Không đổi được món `DISCONTINUED` và không đổi sang `DISCONTINUED`. Waiter nhận `MENU_AVAILABILITY`.
- **Xin quản lý duyệt** (`menu-requests`, loại MENU_STATUS): kèm lý do; mỗi món chỉ có một yêu cầu chờ.

**⚠ CHƯA ĐÁP ỨNG (lỗi #1):** quản lý **không có màn duyệt** MENU_STATUS, nên yêu cầu nằm PENDING mãi và bếp gửi lại sẽ bị "A request is already pending". Đề xuất: hoặc làm màn duyệt cho quản lý, hoặc bỏ nút "xin duyệt" ở bếp (vì bếp đã đổi trực tiếp được AVAILABLE/SOLD_OUT).

### 3.5b Món đặt trước **[QUY TẮC ĐÃ CHỐT, THIẾT KẾ CHỜ CHỐT]**
Quy tắc: khách đặt trước đến nơi là món đã sẵn sàng. Thiết kế đề xuất (`../05-preorder-design.md`):
- Cột **"Đặt trước"** trên màn bếp: đơn CONFIRMED có giờ hẹn trong 3 giờ tới, ghi mã đơn, khách, số khách, bàn, giờ hẹn, **giờ bắt đầu làm** (giờ hẹn − 30 phút).
- Đến giờ bắt đầu làm, bếp nhận `PREORDER_FIRE`. Bếp bấm bắt đầu → xong (lễ tân nhận `PREORDER_READY`) hoặc từ chối có lý do (lễ tân và quản lý nhận `PREORDER_REJECTED`).
- Khách trễ quá giờ hẹn + 15 phút mà món đã xong: bếp nhận `PREORDER_WAITING`, tự quyết hâm lại khi khách đến.
- Khách không đến: món chưa làm tự hủy; món đã làm bỏ.
- **[ĐÃ LÀM, T4] API:**
  - `GET /kitchen/preorders`: đơn CONFIRMED có món đặt trước, giờ hẹn trong 3 giờ tới (đơn đã trễ mà chưa NO_SHOW vẫn hiện), sắp theo giờ hẹn. Mỗi đơn: `code`, `customer`, `guests`, `tables`, `startsAt`, `cookFrom` (= giờ hẹn − `preorderLeadMinutes`), `items[]` (`id`, `name`, `quantity`, `note`, `status`, `version`, `startedAt`, `readyAt`, `rejectionReason`).
  - `POST /kitchen/preorders/items/start` và `/complete`: body `{items:[{id, version}]}`. `POST /kitchen/preorders/items/{id}/reject`: body `{version, reason}`, lý do 5–200 ký tự.
  - Chỉ món của đơn CONFIRMED; sai trạng thái hoặc sai `version` trả 409. Từ chối được món WAITING hoặc PREPARING, món READY thì không.
  - Thông báo: bắt đầu làm không báo ai; xong → `PREORDER_READY` cho lễ tân; từ chối → `PREORDER_REJECTED` cho lễ tân và quản lý. Scheduler (mỗi phút) gửi `PREORDER_FIRE` cho bếp một lần khi đến giờ bắt đầu làm mà còn món WAITING; gửi `PREORDER_WAITING` cho bếp và lễ tân một lần khi có món READY mà đơn trễ quá `holdMinutes`. Mốc "đã gửi" lưu ở nhật ký đơn (`preorder-fire`, `preorder-waiting`).
  - Thông báo mang `path` là id đơn đặt bàn.
- **[ĐÃ LÀM, T5]** Check-in chuyển món sang bàn (món đã làm giữ trạng thái READY/PREPARING). Đơn bị hủy, từ chối hoặc không đến: món WAITING tự hủy; bếp nhận `PREORDER_CANCELLED` nếu đơn đã nằm trên màn bếp.
- **[ĐÃ LÀM, T8]** Tab "Đặt trước" trên màn bếp web (`KitchenBoardPage.tsx`): đơn sắp theo giờ bắt đầu làm, đánh dấu "Đã đến giờ làm" và "Khách đã đến giờ", nút Bắt đầu / Xong / Từ chối (lý do 5–200 ký tự) cho từng món và cho cả đơn.

### 3.6 Báo sự cố
**Đầu vào:** loại, mức độ (LOW, MEDIUM, HIGH, CRITICAL), mô tả, có thể gắn đơn hoặc món.
**Kết quả:** sự cố `OPEN`; quản lý nhận `INCIDENT`. Khi quản lý xử lý, bếp nhận `INCIDENT_REPLY`.
**⚠ CHƯA ĐÁP ỨNG (lỗi #3):** quản lý chưa có màn xem sự cố.

## 4. Quy tắc và ràng buộc
- Mọi thao tác kiểm tra `version` của món, nên hai đầu bếp bấm cùng lúc thì người sau phải tải lại.
- Mọi bước ghi lịch sử (start, complete, reject) kèm người làm; phiếu hiển thị lịch sử này.
- Món waiter đã hủy (`CANCELLED`) biến khỏi hàng chờ và bếp nhận `ITEM_CANCELLED`.

## 5. Thông báo

| Nhận | Khi nào |
| --- | --- |
| `NEW_ORDER` | Waiter gửi đợt gọi mới |
| `ITEM_CANCELLED` | Waiter hủy món chưa ra (SUBMITTED/PREPARING/READY) với lý do |
| `PRIORITY` | Waiter đánh dấu ưu tiên |
| `INCIDENT_REPLY` | Quản lý phản hồi sự cố |
| `REQUEST_DECIDED` | Quản lý quyết định yêu cầu đổi trạng thái món |
| `PREORDER_FIRE` | Đến giờ bắt đầu làm món đặt trước (một lần mỗi đơn) |
| `PREORDER_WAITING` | Món đặt trước đã xong mà khách trễ quá `holdMinutes` |
| `PREORDER_CANCELLED` | Đơn đang trên màn bếp bị hủy, từ chối hoặc không đến; món chưa làm đã hủy, món đang làm hoặc đã xong giữ nguyên |

| Gửi | Đến |
| --- | --- |
| `READY` | Waiter |
| `ITEM_REJECTED` | Waiter, Quản lý |
| `PREORDER_READY` | Lễ tân |
| `PREORDER_REJECTED` | Lễ tân, Quản lý |
| `MENU_AVAILABILITY` | Waiter |
| `INCIDENT`, `APPROVAL` | Quản lý |

## 6. Tương tác với vai trò khác
- **Waiter** gửi món, hủy món, đánh dấu ưu tiên → Bếp làm.
- Bếp báo xong → **Waiter** bưng.
- Bếp từ chối món → **Thu ngân** thấy hóa đơn giảm, QR cũ bị hủy.
- Bếp báo sự cố, xin đổi trạng thái món → **Quản lý**.

## 7. Chỗ code chưa đáp ứng

| # | Mô tả | Lỗi |
| --- | --- | --- |
| K1 | Yêu cầu MENU_STATUS không có người duyệt trên UI | #1 |
| K2 | Sự cố không có màn xử lý của quản lý | #3 |
| K4 | ~~Không thấy và không làm trước món đặt trước~~ Đã làm: API (T4), check-in chuyển món sang bàn (T5), tab "Đặt trước" trên web (T8) | `05-preorder-design.md` |
| K3 | ~~Màn bếp tải mọi đợt gọi từ trước tới nay~~ Đã sửa (T7): `GET /kitchen/orders` chỉ trả đơn của phiên chưa đóng, đơn còn món chưa xong, hoặc gửi trong 24 giờ gần nhất | #16 |
