# 07 – Rà soát lần 2 (sau các quyết định ngày 09/12/2026)

Mục đích: danh sách chỗ bất hợp lý còn lại, đánh dấu cái nào đã chốt, cái nào chờ chốt, cái nào đã có phiếu trong `06-agent-tasks.md`.

## A. Đã chốt (không cần hỏi lại)
| # | Quyết định | Ghi ở đâu | Phiếu |
| --- | --- | --- | --- |
| 2 | Khách muốn tính tiền thì báo waiter, waiter ra quầy thu ngân lấy bill. Thu tiền tại quầy, không thu tại bàn | `roles/cashier.md` 3.5, `roles/waiter.md` | T16 |
| 3 | Waiter chỉ hủy được món chưa làm (`SUBMITTED`). Món đã `PREPARING`/`READY` không hủy, báo khách nhà hàng đã làm | `roles/waiter.md` 3.4, `02` | T20 |
| 4 | Khách đặt trước không đến thì mất cọc; cọc món là 100% | `03` mục 4 | T3, T5 |
| – | Nhóm ghép = một hóa đơn = một waiter | `roles/waiter.md` 3.2 | T17 |
| – | Không chuyển khoản thủ công; không điều chỉnh bill | `roles/cashier.md` 3.7 | T16 |
| – | **Có hủy giao dịch đã thu (hủy bill)**: thu ngân xin, quản lý duyệt | `roles/cashier.md` 3.8 | T21 |
| – | Không giới hạn mức cọc | `03` | – |
| – | Đổi mật khẩu: chưa phát triển giai đoạn này | – | T19 (không làm) |
| – | Ảnh dùng Cloudinary; banner, nội dung, thông tin món lưu server | – | T22 |

## B. Chờ chốt (kèm ví dụ ngắn)
| # | Vấn đề | Ví dụ | Câu hỏi |
| --- | --- | --- | --- |
| 1 | **Thu nhầm tiền** | Đã giải quyết bằng việc đưa lại hủy giao dịch (T21). Còn lại câu hỏi: chỉ cho hủy giao dịch tiền mặt hay cả payOS (đề xuất: chỉ tiền mặt)? | Chốt phạm vi tiền mặt/payOS |
| 5 | **Xếp trùng bàn** | Bàn 5 đang có khách vãng lai ngồi, lễ tân xác nhận đơn đặt 19h, hệ thống vẫn có thể xếp đúng bàn 5 vì không xét khách đang ngồi. 19h hai nhóm cùng đứng chờ một bàn | Đã đưa vào T18 như đề xuất; nếu không đồng ý thì bỏ phiếu |

## C. Lỗi cũ có phiếu mới
- T18: xếp bàn không trùng khách đang ngồi (#8, #9), Thái.
- T19: đổi mật khẩu, **không làm** giai đoạn này.
- T20: khóa quy tắc hủy món chưa làm, Tâm.
- T21: xin hủy giao dịch (Nghề, Công).
- T22: lưu banner/nội dung/thông tin món lên server (Công).

## D. Chưa có phiếu (chờ quyết định hoặc ưu tiên thấp)
#4 (ADMIN gọi WaiterOrderController bị 403), #10 (ARRIVED không dùng), #17 (tối đa 3 khu, 20 bàn), #18 (xóa bàn là xóa cứng), #19 (tên DB mặc định), xử lý ngày nghỉ khi đã có đơn đặt, chặn khách hủy sau giờ hẹn, chính sách hoàn cọc khi nhà hàng hủy.
