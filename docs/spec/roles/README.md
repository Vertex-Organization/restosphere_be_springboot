# Đặc tả theo vai trò

Mỗi file mô tả một vai trò: mục tiêu, màn hình và API, các luồng từng bước, quy tắc, ngoại lệ, thông báo, và cách phối hợp với vai trò khác. Nội dung khớp với `../01-roles-permissions.md` (ma trận quyền), `../02-state-machines.md` (trạng thái) và `../03-business-rules.md` (con số).

| File | Vai trò | Kênh |
| --- | --- | --- |
| [guest.md](guest.md) | Khách (không đăng nhập) | Web storefront |
| [admin.md](admin.md) | ADMIN | Web `/admin` |
| [manager.md](manager.md) | MANAGER | Web quản lý |
| [receptionist.md](receptionist.md) | RECEPTIONIST | Mobile `reception/` |
| [waiter.md](waiter.md) | WAITER | Mobile `waiter/` |
| [kitchen.md](kitchen.md) | KITCHEN | Web bếp |
| [cashier.md](cashier.md) | CASHIER | Web thu ngân |

Quy ước nhãn:
- **⚠ CHƯA ĐÁP ỨNG:** đặc tả yêu cầu nhưng code hiện tại chưa làm, hoặc làm khác. Mỗi mục ghi số lỗi tương ứng trong `../SRS-reverse.md` nếu có.
- **[CHỜ CHỐT]:** đề xuất, nhóm chưa duyệt.
- Mã thông báo viết dạng `NEW_ORDER` là giá trị `kind` của bảng `notifications`.
- API viết tắt, tất cả có tiền tố `/api/v1` (trừ webhook payOS `/api/payments/payos-webhook`).

## Bản đồ ai giao việc cho ai

```
Khách ──đặt bàn──► Lễ tân ──check-in──► Waiter ──gửi món──► Bếp
  │                  │                    ▲   ◄──món xong──┘
  │                  │                    │
  └──trả cọc payOS   └──thu cọc tiền mặt──┼──► Thu ngân ──thu tiền (món đã bưng hết)── Waiter
                                          │       │
                        yêu cầu ghép/tách─┘       └──xin duyệt giảm giá / hủy giao dịch──► Quản lý
Bếp ──báo sự cố, xin đổi trạng thái món──► Quản lý
Admin ──tạo tài khoản, cài đặt, quy tắc──► mọi vai trò
```
