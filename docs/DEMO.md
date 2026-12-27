# Kịch bản demo bảo vệ đồ án

Thời lượng khoảng 12 đến 15 phút. Demo chạy trên database riêng `restosphere_demo`, không đụng tới database dev.

## 1. Chuẩn bị (làm ngay trước giờ demo)

Mở Docker Desktop, rồi mở 3 cửa sổ PowerShell.

Cửa sổ 1, backend (xóa database demo và tạo lại):

```powershell
cd D:\Project\RestoSphere\restosphere-be-springboot; .\scripts\demo-backend.ps1 -Reset
```

Cửa sổ 2, nạp dữ liệu mẫu, chạy khi cửa sổ 1 đã báo `Started`:

```powershell
cd D:\Project\RestoSphere\restosphere-be-springboot; python scripts\seed-demo.py
```

Cửa sổ 2, web:

```powershell
cd D:\Project\RestoSphere\restophere-fe-web; npm run dev
```

Cửa sổ 3, mobile (điện thoại cùng Wi-Fi, `.env` để `EXPO_PUBLIC_API_URL=auto`):

```powershell
cd D:\Project\RestoSphere\restosphere-fe-mobile; npm start
```

Seed phải chạy **trong vòng 1 giờ trước demo**: lịch đặt số 1 hẹn sau lúc seed 45 phút, lễ tân chỉ check-in sớm tối đa 60 phút, và quá giờ hẹn lâu thì thành khách không đến. Nếu trễ, chạy lại hai lệnh đầu.

## 2. Tài khoản

Mật khẩu chung: `Demo@123456`. Web nhân viên: `http://localhost:5173/staff/login`.

| Vai trò | Email | Dùng trên |
| --- | --- | --- |
| Quản trị | admin@restosphere.demo | Web |
| Quản lý | manager@restosphere.demo | Web |
| Thu ngân | thungan@restosphere.demo | Web |
| Bếp | bep@restosphere.demo | Web |
| Lễ tân | letan@restosphere.demo | Mobile |
| Phục vụ | phucvu@restosphere.demo (và phucvu2) | Mobile |

Mỗi vai trò web nên mở ở một trình duyệt hoặc một cửa sổ ẩn danh riêng, đăng nhập sẵn trước khi vào demo.

## 3. Dữ liệu có sẵn sau khi seed

- Khu A (A01 đến A06), khu B (B01 đến B06), khu C (C01 đến C04) và thực đơn.
- 2 hóa đơn đã thanh toán (để báo cáo có số).
- B01: đang ăn, bếp còn 1 món chờ làm và 1 món đang làm.
- B02: đã ra đủ món, chờ thu tiền.
- Ca thu ngân đã mở, mã giảm giá `DEMO10` (giảm 10%, hóa đơn từ 200.000đ).
- 3 lịch đặt: Nguyễn Hoàng Anh (sắp đến, đã cọc, bàn B03, đặt trước 2 món), Công ty Sao Mai (14 khách, C01 và C04), Trần Bảo Ngọc (đặt web cho tối mai, chờ xác nhận).

## 4. Các bước demo

### Bước 1. Khách đặt bàn (web khách, `http://localhost:5173`)
1. Vào **Đặt tiệc**, chọn thêm 1 đến 2 món đặt trước.
2. Chọn ngày giờ, nhập tên và số điện thoại, bấm **Hoàn tất yêu cầu đặt tiệc**.
3. Ghi lại mã đặt bàn, mở **Tra cứu trạng thái đặt bàn** để cho thấy tiền cọc cần trả.

Nói: đơn có đặt món trước thì phải cọc, quá hạn cọc hệ thống tự hủy. payOS ở bản demo là link giả.

### Bước 2. Lễ tân (mobile)
1. Mở lịch **Trần Bảo Ngọc**, bấm xác nhận để giữ bàn.
2. Mở lịch **Nguyễn Hoàng Anh** (đã cọc), cho xem món đặt trước.

### Bước 3. Bếp chuẩn bị món đặt trước (web bếp)
1. Tab **Đặt trước**: bắt đầu và hoàn tất món của Nguyễn Hoàng Anh.

### Bước 4. Khách đến
1. Lễ tân check-in lịch Nguyễn Hoàng Anh.
2. Phục vụ **Nhận bàn** B03. Món đặt trước đã nằm sẵn trong bàn, bưng ra cho khách.

### Bước 5. Gọi món và bếp
1. Phục vụ **Mở bàn** A01 và A02 (mỗi bàn một lần), gọi vài món rồi gửi bếp.
2. Bếp bấm **Bắt đầu**, rồi báo xong.
3. Phục vụ nhận thông báo và mang món ra.

### Bước 6. Bàn ghép
1. Phục vụ mở A01, vào **Ghép, tách và đổi bàn**, chọn ghép hóa đơn với A02, chọn bàn đại diện, **Gửi yêu cầu ghép**.
2. Thu ngân vào **Yêu cầu**, duyệt.
3. Cho thấy hóa đơn giờ là `A01 + A02`, gọi thêm một món vào nhóm.

### Bước 7. Thu ngân thanh toán
1. Mở bàn **B02** (đã đủ món), áp mã `DEMO10`, thu tiền mặt, in hóa đơn.
2. Mở bàn ghép `A01 + A02`, đợi món ra hết rồi thu tiền.
3. Phục vụ dọn bàn: bấm **Đã dọn xong**, bàn về trạng thái trống.

Muốn trình diễn payOS: tạo link QR ở thu ngân, rồi giả lập khách đã trả (thay `ORDER_CODE` bằng mã trong link `https://pay.payos.vn/fake/ORDER_CODE`):

```powershell
Invoke-RestMethod -Method Post http://localhost:8080/api/dev/payos/fake-paid/ORDER_CODE
```

### Bước 8. Quản lý
1. **Tổng quan**: doanh thu hôm nay, bàn đang phục vụ.
2. **Bàn & khu vực**: sơ đồ mặt bằng, thử **Chỉnh sửa mặt bằng** (kéo thả bàn).
3. **Doanh thu & báo cáo**.
4. **Chờ duyệt**: nếu muốn demo, thu ngân gửi yêu cầu giảm giá trước rồi quản lý duyệt (cần nhập lý do từ 5 ký tự).

### Bước 9. Quản trị
1. **Tài khoản** và **Phân quyền** theo 6 vai trò.
2. **Thông tin nhà hàng**, **Cài đặt**, **Nhật ký hoạt động**.

## 5. Nếu có sự cố

- Web báo không kết nối: kiểm tra cửa sổ backend còn chạy, Docker Desktop còn mở.
- Mobile không đăng nhập được: điện thoại phải cùng Wi-Fi và firewall cho phép Java, Node.
- Dữ liệu bị rối giữa chừng: dừng backend (`Ctrl + C`), chạy lại `demo-backend.ps1 -Reset` rồi `seed-demo.py` (khoảng 1 đến 2 phút).
