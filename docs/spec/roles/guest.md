# Khách (không đăng nhập)

## 1. Mục tiêu và phạm vi

Khách vào website của nhà hàng để xem thực đơn, đặt bàn, trả cọc nếu cần, tra cứu hoặc hủy đặt bàn, và đăng ký thành viên để dùng mã giảm giá dành cho thành viên. Khách **không có tài khoản**: mọi thao tác sau khi đặt đều dựa vào **mã đặt bàn + số điện thoại**.

Ngoài phạm vi: gọi món online, giao hàng, xem lịch sử ăn uống, đổi lịch giờ đến (khách muốn đổi thì gọi nhà hàng hoặc hủy rồi đặt lại).

## 2. Màn hình và API

Giao diện: `restophere-fe-web/src/components/sites/sea-crown/`.

| Màn hình | File | API |
| --- | --- | --- |
| Trang chủ | `HomePage.tsx`, `featuredSlides.ts` | `GET /menu/categories`, `GET /menu/items`, `GET /storefront/banners` (khung trượt "Đặc sản hải sản" hiện ảnh quảng bá đang hiện; chưa có ảnh nào thì dùng 3 món mặc định trong `homeContent.json`) |
| Thực đơn | `MenuPage.tsx`, `menu/` | `GET /menu/categories`, `GET /menu/items` |
| Đặt bàn | `PalazzoTable.tsx`, `CateringPage.tsx` | `GET /reservations/settings`, `POST /reservations/availability`, `POST /reservations` |
| Kết quả thanh toán cọc | `PaymentResultPage.tsx` | `POST /reservations/payment-status` |
| Tra cứu / hủy đặt bàn | `ReservationStatusPage.tsx` | `POST /reservations/lookup`, `POST /reservations/cancel` |
| Đăng ký thành viên | `MemberSignup.tsx` | `POST /customers/register` |
| Trang chính sách | `LegalPage.tsx` | Nội dung tĩnh; email, tên, địa chỉ, hotline lấy từ `GET /storefront/restaurant` |
| Trang nội dung | `ContentPageView.tsx`, `contentBody.ts` (đường dẫn `/{vi\|en}/pages/{slug}`) | `GET /storefront/pages/{slug}` (chỉ trang đã xuất bản; không có thì hiện "Không tìm thấy trang") |
| Phần chung (đầu trang, chân trang) | `Shared.tsx`, `FooterPlayground.tsx`, `api/storefront/restaurantView.ts` | `GET /storefront/restaurant`, `GET /storefront/pages` |

Đầu trang và chân trang đọc thông tin nhà hàng từ `GET /storefront/restaurant` (công khai, không cần đăng nhập):
- Logo đầu trang là ảnh tròn 76px (56px trên điện thoại), không khung hay nền ép. Dùng logo cấu hình ở Admin › Thông tin nhà hàng; chưa có thì dùng logo cua đỏ mặc định `images/logo.png`. Không xử lý tách nền: ảnh tải lên có nền trong suốt thì hiện trong suốt.
- Bong bóng rơi ở chân trang dùng ảnh bong bóng cấu hình (tối đa 6); chưa có thì dùng logo cấu hình, rồi tới logo mặc định.
- Liên hệ (email, hotline, địa chỉ), giờ mở cửa và mạng xã hội lấy từ cấu hình; mục nào trống thì ẩn. Danh sách link ở chân trang gồm các trang nội dung đã xuất bản. Khối liên hệ trang Đặt tiệc cũng dùng email và hotline này.

Mọi endpoint công khai trên đều có giới hạn tốc độ (`PublicRateLimiter`).

## 3. Luồng nghiệp vụ

### 3.1 Đặt bàn

**Điều kiện đầu vào:** nhà hàng đang bật đặt bàn online (`onlineReservations`).

1. Trang đặt bàn tải cài đặt: giờ mở cửa, ngày nghỉ, số ngày được đặt trước, danh sách khu, ngưỡng đoàn lớn.
2. Khách nhập họ tên (≤ 150 ký tự), số điện thoại (8–15 chữ số, có thể có `+`), email (không bắt buộc), số khách (1–200), ngày, giờ, khu mong muốn (không bắt buộc), dịp đặc biệt, yêu cầu đặc biệt, ghi chú, và món đặt trước (không bắt buộc).
3. Hệ thống kiểm tra:
   - Giờ đến không ở quá khứ, ngày đến không quá `bookingWindowDays` ngày tới, không phải ngày nghỉ.
   - Giờ đến và giờ kết thúc (giờ đến + 120 phút) nằm trong giờ mở cửa.
   - Đoàn ≥ 20 khách phải đặt trước ít nhất 24 giờ.
   - Khu còn đủ chỗ trong khung giờ (cộng thêm khoảng đệm `bufferMinutes` ở hai đầu).
   - Món đặt trước đang bán và danh mục đang hiện.
   - Cùng số điện thoại đã có đơn trùng giờ: hỏi khách "vẫn đặt thêm?". Khách đồng ý thì gửi lại với `confirmDuplicate = true`.
4. Hệ thống tính cọc (xem `03-business-rules.md` mục 2). Có món đặt trước thì món sẽ được bếp làm sẵn để **khi khách đến là có món ngay** (quy tắc đã chốt, `05-preorder-design.md`).
5. **Không cần cọc:** đơn tạo ở trạng thái PENDING, hiện mã đặt bàn `RS-ddMMyy-NNN`. Lễ tân sẽ xác nhận.
6. **Cần cọc:** hệ thống tạo link payOS, hiện QR. Khách có **15 phút** để trả. Nếu payOS đang lỗi thì **không tạo đơn**, báo khách gọi hotline.

**Kết quả:** Reservation `PENDING`. Lễ tân nhận thông báo `NEW_WEB_RESERVATION`.

### 3.2 Trả cọc

1. Khách quét QR, trả tiền qua payOS.
2. payOS gọi webhook về server; server kiểm tra chữ ký và số tiền. Nếu webhook bị mất, bộ đối soát (mỗi 5 giây) hỏi lại payOS.
3. Trang kết quả gọi `payment-status` để hiển thị. **Trang này không tự đánh dấu đã trả** dựa trên tham số trên URL.
4. Đủ tiền: hệ thống tự xếp bàn rồi chuyển đơn sang `CONFIRMED`, gửi email "Đã tiếp nhận yêu cầu đặt bàn".

**Ngoại lệ:**
- Số tiền payOS báo khác số tiền cọc: đơn vẫn PENDING, quản lý nhận `PAYOS_AMOUNT_MISMATCH`.
- Quá 15 phút chưa trả: hệ thống hỏi payOS lần cuối rồi hủy đơn, hủy link. Lễ tân nhận `DEPOSIT_EXPIRED`.
- Tiền về sau khi đơn đã hủy: **không khôi phục đơn**, quản lý nhận `LATE_DEPOSIT` để xử lý tay.
- Đã trả cọc nhưng không còn bàn: đơn vẫn PENDING, lễ tân nhận `DEPOSIT_PAID_NO_TABLE`.

### 3.3 Tra cứu đặt bàn

Khách nhập mã đặt bàn và số điện thoại. Hệ thống chỉ trả về đơn khớp **cả hai**. Không tiết lộ đơn khác dù cùng số điện thoại.

### 3.4 Khách tự hủy

**Điều kiện:** đơn đang `PENDING` hoặc `CONFIRMED`; tìm được bằng mã + số điện thoại; bắt buộc nhập lý do.

**Kết quả:** đơn `CANCELLED`, email gửi khách, lễ tân nhận `RESERVATION_CANCELLED`. Cọc đã trả **không hoàn** (xem `03-business-rules.md` mục 4).

**⚠ CHƯA ĐÁP ỨNG:** không có mốc thời gian chặn hủy. Khách vẫn hủy được sau giờ hẹn nếu đơn chưa bị đánh dấu không đến. **[CHỜ CHỐT]** chặn tự hủy sau giờ hẹn.

### 3.5 Đăng ký thành viên

Khách nhập họ tên, số điện thoại, email, ngày sinh, đồng ý nhận khuyến mãi. Số điện thoại là duy nhất. Thành viên dùng số điện thoại để áp mã giảm giá dành cho thành viên tại quầy thu ngân.

## 4. Quy tắc và ràng buộc

- Mã đặt bàn không đổi kể cả khi đơn được dời giờ.
- Số điện thoại được chuẩn hóa (ví dụ `+84` và `0` đầu được coi là một) khi tìm kiếm.
- Khách không chọn được bàn cụ thể, chỉ chọn khu.
- Kiểm tra sức chứa cộng tổng khách theo khu, không xét từng bàn: đơn được nhận chưa chắc đã xếp được bàn ngay. Hệ thống tự xếp bàn 30 phút trước giờ hẹn.
- Chặn khu đã kín ngay ở bước chọn khu: mỗi lần đổi ngày, giờ hoặc số khách, form gọi `POST /reservations/availability` với `{date, time, guests, durationMinutes}` (đang tự đổi lịch thì kèm `code` + `phone` để không tính chính lịch đó). Trả `{restaurantFull, areas: [{id, full}]}`, không lộ số ghế. Khu kín hiện nhãn "Đã kín" và không chọn được; nhà hàng kín thì khóa cả "Không yêu cầu khu". Nút gửi bị khóa khi khu đang chọn hoặc nhà hàng đã kín. API chỉ đọc, không giữ chỗ, nên `POST /reservations` vẫn kiểm lại và có thể trả 409 nếu có người đặt chen giữa. Gọi API lỗi thì form không chặn gì. API không đếm vào giới hạn 20 lần/phút chung (form gọi liên tục), trừ khi có `code`.

## 5. Thông báo

| Gửi đến khách | Khi nào |
| --- | --- |
| Email "Đã tiếp nhận yêu cầu đặt bàn" | Đơn CONFIRMED |
| Email "Đặt bàn không thành công" (kèm lý do) | Lễ tân từ chối |
| Email "Đặt bàn đã bị hủy" (kèm lý do, câu "cọc không hoàn" nếu có cọc) | Khách, lễ tân hoặc hệ thống hủy |

Email chỉ gửi khi khách có nhập email và nhà hàng bật `MAIL_ENABLED`.

## 6. Tương tác với vai trò khác

- **Lễ tân** nhận đơn web, xác nhận hoặc từ chối, gán bàn, đón khách.
- **Thu ngân** thu phần còn lại khi khách ăn xong; cọc đã được trừ vào hóa đơn.
- **Quản lý** xử lý tiền cọc về trễ hoặc lệch số tiền.

## 7. Chỗ code chưa đáp ứng

| # | Mô tả |
| --- | --- |
| G1 | Không có chính sách hoàn cọc khi nhà hàng hủy (**[CHỜ CHỐT]**, `03-business-rules.md` mục 4) |
| G2 | Khách hủy được cả sau giờ hẹn (**[CHỜ CHỐT]**) |
