# 01. Vai trò và phân quyền

Nguồn: `@PreAuthorize` ở các controller và `currentUser.require(...)` ở service, ngày 09/12/2026. Khách đặt bàn không đăng nhập, không có role CUSTOMER.

Ký hiệu: **✓** làm trực tiếp · **Y** gửi yêu cầu, chờ người ở cột "Ai duyệt" · **xem** chỉ đọc · trống là không được phép. Dòng có **(chưa có UI)** là backend đã có API nhưng web/mobile chưa gọi tới.

Cột: KH = Khách (web, không đăng nhập) · AD = ADMIN · QL = MANAGER · LT = RECEPTIONIST · PV = WAITER · BẾP = KITCHEN · TN = CASHIER

## 1. Đặt bàn

| Hành động | KH | AD | QL | LT | PV | BẾP | TN | Ai duyệt |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Tạo đặt bàn | ✓ |  |  | ✓ |  |  |  |  |
| Tra cứu đặt bàn (mã + SĐT) | ✓ |  |  |  |  |  |  |  |
| Khách tự hủy | ✓ |  |  |  |  |  |  |  |
| Sửa, gán bàn, xác nhận, từ chối, hủy, đánh dấu không đến, check-in |  |  |  | ✓ |  |  |  |  |
| Quản lý đổi bàn cho đặt bàn |  |  | ✓ |  |  |  |  |  |
| Xem danh sách đặt bàn |  |  | xem | ✓ | xem (bàn sắp tới) |  |  |  |
| Tạo link cọc payOS | ✓ (tự động) |  |  | ✓ |  |  |  |  |
| Chuyển thu ngân thu cọc tiền mặt |  |  |  | ✓ |  |  |  |  |
| Thu cọc tiền mặt |  |  |  |  |  |  | ✓ |  |
| Chuyển khoản thủ công (cọc) |  |  |  |  |  |  |  | Đã chốt: không nhận |

## 2. Bàn và phục vụ

| Hành động | KH | AD | QL | LT | PV | BẾP | TN | Ai duyệt |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Tạo, sửa, xóa bàn và khu vực; xếp sơ đồ tầng |  |  | ✓ |  |  |  |  |  |
| Đổi trạng thái bàn (trừ OCCUPIED) |  |  | ✓ | ✓ | ✓ |  |  |  |
| Mở bàn khách vãng lai |  |  |  |  | ✓ (đúng khu) |  |  |  |
| Nhận bàn khách đặt đã check-in |  |  |  |  | ✓ (đúng khu) |  |  |  |
| Thêm/sửa/xóa món trong giỏ, gửi bếp |  |  |  |  | ✓ (bàn có người phụ trách) |  |  |  |
| Hủy món chưa ra (kèm lý do) |  |  |  |  | ✓ (bàn của mình) |  |  |  |
| Hủy món đã ra (kèm lý do) |  |  |  |  | Y (bàn của mình) |  |  | TN hoặc QL |
| Phục vụ món đã xong |  |  |  |  | ✓ (bất kỳ bàn) |  |  |  |
| Yêu cầu ưu tiên đơn |  |  |  |  | ✓ |  |  |  |
| Dọn bàn |  |  |  |  | ✓ |  |  |  |
| Đổi bàn |  |  |  |  | ✓ |  |  |  |
| Ghép bàn |  |  |  |  | ✓ |  |  |  |
| Tách bàn |  |  |  |  | ✓ |  |  |  |

**Quy tắc ghép/tách [ĐÃ CHỐT, ĐÃ LÀM 12/12]:** waiter tự ghép/tách, không ai duyệt; thu ngân nhận thông báo `TABLE_CHANGED`. Chi tiết trong `02-state-machines.md` mục 7.

## 3. Bếp

| Hành động | KH | AD | QL | LT | PV | BẾP | TN | Ai duyệt |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Xem hàng đợi món |  |  |  |  |  | ✓ |  |  |
| Bắt đầu, hoàn thành, từ chối món |  |  |  |  |  | ✓ |  |  |
| Đổi món AVAILABLE ↔ SOLD_OUT |  |  | ✓ |  |  | ✓ |  |  |
| Xin đổi trạng thái món (MENU_STATUS) |  |  |  |  |  | Y |  | QL (chưa có UI duyệt) |
| Báo sự cố |  |  |  |  |  | ✓ |  |  |
| Xử lý sự cố (chưa có UI) |  |  | ✓ |  |  |  |  |  |

## 4. Thu ngân và thanh toán

| Hành động | KH | AD | QL | LT | PV | BẾP | TN | Ai duyệt |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Mở/đóng ca thu ngân |  |  |  |  |  |  | ✓ |  |
| Thu tiền mặt, tạo/hủy QR payOS, đóng bill 0đ |  |  |  |  |  |  | ✓ (cần ca đang mở) |  |
| Áp mã giảm giá |  |  |  |  |  |  | ✓ |  |
| Giảm giá ngoài mã (chưa có UI). **Đã chốt: thu ngân không tự giảm**, mọi mức đều xin duyệt |  |  |  |  |  |  | Y | QL (≤ 10 triệu) |
| Điều chỉnh bill, bỏ món |  |  |  |  |  |  |  | Đã chốt: không làm giai đoạn này |
| Hủy giao dịch đã thu (chưa có UI) |  |  |  |  |  |  | Y | QL |
| Chuyển khoản thủ công (hóa đơn) |  |  |  |  |  |  |  | Đã chốt: không nhận |
| Bấm "Kiểm tra lại" payOS |  |  | ✓ | ✓ | ✓ |  | ✓ |  |
| Duyệt ghép/tách bàn (chỉ yêu cầu cũ còn treo) |  |  | ✓ |  |  |  | ✓ |  |
| Duyệt hủy món đã ra (SERVED) |  |  | ✓ |  |  |  | ✓ |  |

## 5. Quản lý và quản trị

| Hành động | KH | AD | QL | LT | PV | BẾP | TN | Ai duyệt |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Thực đơn: danh mục, món, ảnh, giá |  |  | ✓ |  |  |  |  |  |
| Xem thực đơn công khai | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |  |
| Ca làm, gán nhân viên vào ca |  |  | ✓ |  |  |  |  |  |
| Gán khu cho nhân viên |  |  | ✓ |  |  |  |  |  |
| Khách hàng thành viên |  | | ✓ |  |  |  |  |  |
| Đăng ký thành viên | ✓ |  |  |  |  |  |  |  |
| Mã giảm giá (tạo, sửa, bật/tắt, xóa) |  |  | ✓ |  |  |  |  |  |
| Duyệt yêu cầu |  |  | ✓ |  |  |  |  |  |
| Báo cáo, xem phiên, đơn, giao dịch, hoạt động |  |  | ✓ |  |  |  |  |  |
| Nhân viên: tạo, khóa/mở khóa, đổi vai trò |  | ✓ |  |  |  |  |  |  |
| Thông tin nhà hàng, ảnh logo/bìa |  | ✓ |  |  |  |  |  |  |
| Cài đặt hệ thống (VAT, phí phục vụ, giờ giữ bàn...) |  | ✓ |  |  |  |  |  |  |
| Quy tắc đặt bàn, ngày nghỉ, hạn mức giảm giá |  | ✓ |  |  |  |  |  |  |
| Nhật ký quản trị |  | ✓ |  |  |  |  |  |  |

## 6. Điểm không nhất quán cần dọn

1. `WaiterOrderController` cho phép `ADMIN` nhưng service chỉ nhận `WAITER`. Đề xuất: bỏ `ADMIN` khỏi annotation.
2. Nhiều service cho phép `ADMIN` (ví dụ thu ngân, bếp) nhưng controller chỉ cho đúng một role, nên ADMIN thực tế không gọi được. Quy ước: **controller là nguồn sự thật**; trong service, `require(...)` phải khớp controller.
3. ~~API ghép/tách trực tiếp (`/table-sessions/{id}/merge`, `/split`) để `hasRole('WAITER')` ở controller nhưng service chỉ nhận `ADMIN`.~~ **Đã sửa, T6:** waiter gọi được khi không cần duyệt; cần duyệt thì trả 409.
4. Lễ tân và waiter gửi lệnh qua `POST /workspaces/staff/commands`; quyền kiểm tra trong `WorkspaceServiceImpl` (danh sách `RECEPTION_COMMANDS`), không qua `@PreAuthorize`. Thêm lệnh mới thì phải thêm vào đúng danh sách.
