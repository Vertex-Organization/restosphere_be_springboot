# Dữ liệu mẫu cho đội QA

File: `src/main/resources/db/seed/V10_1__qa_seed.sql` (Flyway, chỉ nạp ở profile `dev`). Mọi mốc thời gian tính theo lúc chạy. Mật khẩu mọi tài khoản `@restosphere.test` là `123456`.

Dữ liệu được đặt như dữ liệu thật: tên người, tên khu, mã bàn, mã hóa đơn (`B-XXXXXXXX`), mã đặt bàn (`RS-ddMMyy-NNN`), mã giao dịch ngân hàng (`FT…`) và mã đơn payOS của các khoản cọc đã thu đều đúng dạng ứng dụng sinh. Không có chữ DEMO hay SEED ở bất kỳ cột nào người dùng nhìn thấy (`QaSeedTests.noRowCarriesASampleMarker` kiểm tra).

Vì mã đặt bàn và mã hóa đơn do hệ thống sinh nên tài liệu này tra theo **bàn** và **số điện thoại khách**, không theo mã.

## Chạy và reset

- Lần đầu: chạy app với `SPRING_PROFILES_ACTIVE=dev`, Flyway tự nạp một lần.
- Reset về đúng trạng thái mẫu (tính lại mốc thời gian, xóa dữ liệu tester gắn vào bàn, đặt bàn, hóa đơn mẫu; giữ dữ liệu tester không liên quan):
  - Bash: `scripts/reset-qa-seed.sh --yes`
  - PowerShell: `scripts/reset-qa-seed.ps1 -Yes`
  - Cần compose Postgres đang chạy (`docker compose up -d`). Script chỉ nhắm vào DB của `compose.yaml`.
- Các mốc 2, 12, 27 phút phụ thuộc đồng hồ. Khi app chạy, `ReservationScheduler` mỗi phút tự hủy cọc quá hạn, nhả bàn, đánh dấu không đến. Muốn test lại thì reset.
- Nếu DB đã từng nạp bản seed cũ `9.1` (file `V9_1__qa_seed.sql`, chưa từng commit): Flyway báo "applied migration not resolved locally: 9.1". Xóa đúng dòng đó trong `flyway_schema_history` (`delete from flyway_schema_history where version='9.1'`) rồi chạy lại app.

## Tài khoản

| Vai trò | Email | Tên | Ghi chú |
|---|---|---|---|
| Quản trị | `admin@`, `admin2@` | Nguyễn Quốc Bảo, Bùi Anh Tú | |
| Quản lý | `manager@`, `manager2@` | Trần Minh Châu, Ngô Thanh Hương | |
| Lễ tân | `receptionist@`, `receptionist2@` | Võ Ngọc Anh, Phan Mai Linh | Chỉ đón khách, không xếp bàn cho khách vãng lai |
| Phục vụ | `waiter@` (khu A), `waiter2@` (khu B), `waiter3@` (chưa phân khu) | Hoàng Minh Tuấn, Đặng Thị Lan, Trương Quốc Việt | Phục vụ mở bàn cho khách vãng lai |
| Bếp | `kitchen@`, `kitchen2@` | Phạm Văn Đức, Vũ Đình Khoa | |
| Thu ngân | `cashier@`, `cashier2@` | Lê Thu Hà, Đỗ Hồng Nhung | Mỗi thu ngân chỉ một ca mở. Seed giao ca mở (đầu ca 2.000.000đ) cho `cashier@`, nếu `cashier@` đã tự mở ca thì giao cho `cashier2@` |
| Bị khóa | `locked@` | Lý Gia Huy | Phục vụ, `enabled=false` |

Ca hôm nay: Ca trưa 10:00-15:00 (đủ người), Ca tối 17:00-22:00 (5/7 người, thiếu), Ca sắp bắt đầu (bắt đầu sau 20 phút).

## Khu và bàn

Khu A Trong nhà, B Ngoài trời, C Phòng riêng (hoạt động); D Sân thượng (đã đóng, có D01, D02). Mã bàn là `A01`, `B05`...

- A01-A06 sức chứa 2, A07, A08 sức chứa 4, A09 sức chứa 6 (đang dọn).
- B01-B03 sức chứa 4, B04 sức chứa 6, B05 sức chứa 8, B06 sức chứa 2 (tạm ngưng).
- C01 sức chứa 10, C02 sức chứa 20, C03 sức chứa 8, C04 sức chứa 6.
- Đang dùng: A04, A07, A08, B01-B04, C01, C03, C04. Còn lại trống (trừ A09 đang dọn, B06 tạm ngưng).

Mở bàn cho khách vãng lai (`POST /api/v1/waiter/tables/open`), khu A. Kết quả phụ thuộc đồng hồ nên tra lại bằng `GET /api/v1/waiter/tables` thay vì tin bảng này:

| Bàn | Đặt trước | Mở được? |
|---|---|---|
| A03 | Châu Minh Khôi, bắt đầu sau 90 phút | Không, `TABLE_RESERVED` (đơn nằm trong khung 120 phút ngồi + 15 phút đệm) |
| A01 | Hoàng Gia Huy, sáng mai | Được (ngoài khung), nhưng `reservation` vẫn hiện để giao diện báo "Đã đặt" |
| A06 | Tạ Bích Ngọc, bắt đầu sau 6 giờ | Được (đặt tối vẫn mở được buổi chiều), `reservation` vẫn hiện |
| A05 | Kiều Ngọc Khánh, 7 ngày nữa | Được, ngoài cửa sổ 24 giờ nên không có `reservation` |
| A02 | Trịnh Công Vinh, trễ 12 phút lúc nạp | Lúc mới nạp: không mở được (đơn xác nhận đang trong khung). Sau mốc nhả bàn 15 phút app chạy, tác vụ nền `expireNoShows` nhả bàn nên **mở được**; sau 30 phút đơn chuyển "Không đến" |
| A04 | Đinh Ngọc Oanh, đã check-in | Không, `TABLE_IN_USE` (phiên đang mở, chờ Phục vụ nhận) |

Khác khu thì `OTHER_AREA`: `waiter@` (khu A) không mở được bàn khu B, C; `waiter3@` (chưa phân khu) mở được mọi khu.

## Thực đơn

Giữ 10 danh mục và 23 món gốc (ngừng bán: Lẩu nấm), bỏ nhãn "Giá/kg". Thêm 3 danh mục (Tráng miệng, Rượu vang, Món theo mùa đang ẩn) và 9 món: Tôm hùm Alaska nguyên con 4.990.000đ (giá lớn, dị ứng hải sản có vỏ, sữa), Gỏi ngó sen tôm thịt (dị ứng đậu phộng, tôm), Chè hạt sen long nhãn, Vang đỏ Chile (chai), Nước khoáng có ga (chai), Nước dừa tươi (tạm hết), Sò điệp nướng mỡ hành (tạm hết), Lươn nướng riềng mẻ (ngừng bán), Cua lột sốt trứng muối (trong danh mục ẩn). Đơn vị phần, ly, chai.

## Mã giảm giá

`GIAM10` giảm 10%, tối đa 100.000đ, hóa đơn từ 300.000đ. `GIAM50K` giảm 50.000đ, từ 200.000đ. `TRIAN100` giảm 100%. `KHAITRUONG` còn dùng 1 lượt. `SINHNHAT50K` đã hết lượt. `MUAHE10` đã tắt. `XUAN2026` chưa hiệu lực. `HETHAN` đã hết hạn. `THANHVIEN20` giảm 20% dành riêng thành viên, tối đa 200.000đ.

## Thành viên

| Tên | SĐT | Email | Trạng thái |
|---|---|---|---|
| Nguyễn Văn An | 0913652847 | có | hoạt động, đã dùng `THANHVIEN20` |
| Trần Thị Bích | 0904287361 | không | hoạt động, chưa dùng mã |
| Lê Quốc Cường | 0977416258 | có | bị khóa |
| Phạm Thu Dung | 0936581472 | không | bị khóa |
| Hoàng Minh Em | 0983264715 | có | hoạt động, chưa dùng mã |
| Vũ Hải Giang | 0948137526 | không | hoạt động, chưa dùng mã |

## Đặt bàn

Tra theo số điện thoại khách. Khách đã đến (check-in) chuyển ngay sang `SEATED`: check-in mở phiên trên các bàn đã gán, không còn trạng thái chờ bàn giao.

| SĐT | Khách | Trạng thái | Kênh | Tình huống |
|---|---|---|---|---|
| 0912846573 | Nguyễn Hoài Anh | Chờ xác nhận | Web | Không cọc |
| 0987213465 | Trần Khánh Bình | Chờ cọc | Web | Còn hạn 12 phút, chưa có link payOS (lễ tân bấm tạo link thu cọc để có link thật), có món đặt trước |
| 0938472615 | Lê Chí Công | Chờ cọc | Web | Còn 2 phút, chưa có link payOS. Quá hạn thì tác vụ nền tự hủy |
| 0903615284 | Phạm Diệu Dung | Chờ cọc | Điện thoại | Cọc tiền mặt đang chờ thu tại quầy |
| 0976284153 | Hoàng Gia Huy | Đã xác nhận | Điện thoại | Không cọc, bàn A01 |
| 0945738261 | Vũ Hà Giang | Đã xác nhận | Web | Cọc payOS đã thu, có món đặt trước, bàn B05 |
| 0918352746 | Đặng Hữu Hưng | Đã xác nhận | Điện thoại | Đoàn 24 khách, ghép C01+C03+C04, cọc 1.000.000đ tiền mặt đã thu |
| 0962471835 | Kiều Ngọc Khánh | Đã xác nhận | Web | Ngày xa nhất (hôm nay + 7), bàn A05 |
| 0933582614 | Lâm Minh Long | Hoàn tất | Tại quầy | Hóa đơn đã thanh toán có mã thành viên |
| 0908163527 | Mai Thị Nhàn | Hoàn tất | Điện thoại | Hóa đơn có mã `SINHNHAT50K` |
| 0989472351 | Ngô Phương Mai | Đã ngồi | Điện thoại | Bàn A07 |
| 0915628374 | Bùi Quốc Nam | Đã ngồi | Web | Đoàn 22 khách trên C01+C03+C04, một hóa đơn |
| 0972834516 | Đinh Ngọc Oanh | Đã ngồi | Web | Vừa check-in, bàn A04, chờ Phục vụ khu nhận bàn |
| 0934617285 | Phan Quang Phúc | Đã hủy | Web | Hủy ở 20% thời gian (dưới 25%), cọc đã thu |
| 0906382145 | Quách Thanh Quyên | Đã hủy | Điện thoại | Hủy ở 50% (25-75%), cọc đã thu |
| 0947251863 | Lương Văn Sơn | Đã hủy | Web | Hủy ở 85% (trên 75%), cọc đã thu |
| 0919483726 | Tôn Thất Tín | Không đến | Điện thoại | |
| 0965173842 | Hồ Văn Út | Bị từ chối | Web | |
| 0937264851 | Đặng Văn Hùng (2 đơn) | Chờ xác nhận | Web, điện thoại | Cùng SĐT và cùng khung giờ, để test cảnh báo trùng |
| 0902846375 | Trịnh Công Vinh | Đã xác nhận | Điện thoại | Trễ 12 phút, gần mốc nhả bàn 15 phút, bàn A02 |
| 0983517264 | Dương Thị Yến | Đã xác nhận | Web | Trễ 27 phút, gần mốc không đến 30 phút, bàn đã nhả |
| 0914736285 | Châu Minh Khôi | Đã xác nhận | Web | Bắt đầu sau 90 phút, bàn A03: chặn mở bàn vãng lai |
| 0975382416 | Tạ Bích Ngọc | Đã xác nhận | Điện thoại | Bắt đầu sau 6 giờ, bàn A06: vẫn mở được cho khách vãng lai |

Món đặt trước (cơm chiên hải sản ×2, cá nướng ×1; đoàn: cơm chiên ×6) tính cọc 50%, đoàn từ 20 khách tối thiểu 1.000.000đ.

## Đang phục vụ (tra theo bàn)

- Bàn A07 (`waiter`): đơn bếp đủ trạng thái mới, đang làm, xong, đã phục vụ, bị từ chối, đã hủy; giỏ món nháp; yêu cầu hủy món đang làm chờ duyệt; yêu cầu tách bàn chờ duyệt.
- Bàn A08 (`waiter`): chờ thanh toán, đã áp mã `GIAM10`, khách vãng lai "Chị Phương".
- Bàn B01 (`waiter2`): chờ thanh toán, chưa có QR payOS. Thu ngân bấm tạo QR để có link thật.
- Bàn B02 (`waiter2`): đã thu một nửa bằng tiền mặt, khách vãng lai "Anh Tuấn".
- Bàn ghép C01+C03+C04 (`waiter3`): một hóa đơn, đã có cọc 1.000.000đ.
- Bàn B03 và B04 (`waiter2`): đang dùng, có yêu cầu ghép bàn chờ duyệt. B04 là khách vãng lai "Chị Lan".
- Bàn A04: phiên của khách đặt vừa check-in, **chưa có Phục vụ** (`waiter_id` rỗng). `waiter` (khu A) và `waiter3` (chưa phân khu) đều có thông báo "Khách đặt đã đến, chờ nhận bàn A04".
- Lịch sử: 2 hóa đơn đã thanh toán hôm nay/hôm qua (bàn A05, A06) và 10 hóa đơn trong 5 ngày trước (mỗi ngày 1 tiền mặt, 1 payOS) cho báo cáo; mỗi ngày một ca thu ngân đã đóng, khớp tiền.
- 13 thông báo cho đủ 6 vai trò (5 đã đọc) và 4 dòng nhật ký.

## Không có link payOS giả

Dữ liệu mẫu không tạo link hay QR payOS đang chờ (`PENDING`). App chạy payOS thật nên link phải do app tạo: lệnh `deposit-link` của lễ tân cho cọc, nút tạo QR của thu ngân cho hóa đơn.

Lý do: khi cọc quá hạn, tác vụ nền `expireNoShows` hỏi payOS xem khách đã trả chưa. payOS không biết mã đơn giả nên báo lỗi, và lỗi đó đánh dấu transaction của cả tác vụ là chỉ-rollback (`UnexpectedRollbackException`), khiến việc hủy cọc, nhả bàn, đánh dấu không đến không chạy. Cọc payOS **đã thu** (`COMPLETED`) vẫn có mã đơn và mã giao dịch `FT…` để báo cáo; tác vụ nền không hỏi payOS về chúng.

## Cấu hình

Đặt trước tối đa 7 ngày, nhả bàn 15 phút, không đến 30 phút, đệm 15 phút, cọc 50%, đoàn từ 20 khách cọc 1.000.000đ, phí dịch vụ 5%, VAT 8%, bật đặt bàn trực tuyến, giờ mở cửa 10:00 - 22:00, ngày nghỉ `hôm nay + 10`. Trang khách: logo mặc định (để trống), tên, địa chỉ, email, hotline, Facebook, Instagram, TikTok (https).

## Chưa có dữ liệu mẫu

| Tình huống | Lý do |
|---|---|
| Hoàn cọc theo mốc 25%/75% | Code chốt "cọc đã thu không hoàn" (`ReservationWorkflowImpl.depositNote`), schema không có trạng thái hay số tiền hoàn. Chỉ có 3 đơn hủy ở 3 mốc thời gian, cọc giữ nguyên. |
| Món xoay trang chủ, banner, link bản đồ, hỏi đáp | Nằm trong file tĩnh của FE, DB không có cột. |
| Món gán trạm bếp khác nhau | Không có cột trạm bếp; FE suy ra theo tên món và danh mục, nên món và danh mục gốc giữ nguyên tên. |
| Bỏ hạn mức giảm giá và tỉ lệ giảm của thu ngân | `cashier_discount_percent`, `manager_approval_limit` là cột `NOT NULL` có mặc định; giữ giá trị mặc định. |

## Khác biệt cần biết

- Seed cũ `V1_1`, `V6_1`, `V8_1` không bị sửa. `V10_1` gỡ dữ liệu `DEMO-*` cũ (đặt bàn, hóa đơn, thanh toán, yêu cầu giảm giá, báo sự cố, thông báo cũ, 2 khu và 24 bàn cũ, 4 mã cũ, 3 thành viên cũ), dữ liệu của `V9_1` bản trước (mã `SEED-*`) và các thông báo ứng dụng tự sinh nhắc mã cũ, nếu DB đã nạp, rồi dựng lại. Tài khoản `@restosphere.test` được cập nhật tên hiển thị.
- `V10_1` chạy sau `V10` vì dùng cột `table_sessions.guest_name`.
- SĐT và email khách mẫu là giá trị giả (`@example.com`) và cột bắt buộc.
- Không sửa file `V10_1` sau khi đã có người chạy (Flyway kiểm checksum); cần đổi thì thêm file seed mới.
