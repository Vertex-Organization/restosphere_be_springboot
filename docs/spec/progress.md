# Tiến độ phiếu việc

Đọc file này đầu phiên, cập nhật cuối mỗi phiếu. Phiếu gốc: `06-agent-tasks.md`. Đã đối chiếu `git log` ba repo.

## 1. Phiếu

| Phiếu | Trạng thái | Backend | Web | Mobile |
| --- | --- | --- | --- | --- |
| T0 | Xong | `bf96540` | | |
| T1 | Xong | `bba3553` | | |
| T2 | Xong | `ecb5275` | | |
| T3 | Xong | `465bbf8` | | |
| T4 | Xong | `5a43fe7` | | |
| T5 | Xong | `2ec21e0` | | |
| T6 | Xong | `f77c0ec` | | |
| T7 | Xong | `a288506` | | |
| T8 | Xong (waiter mobile chưa kiểm) | `f1be881` | `72c9e93` | `c87f3eb` |
| T9 | Xong | `5c49dd4` | | |
| T10 | Xong | `97568dc` | `ff1c8d4` | |
| T11 | Xong (migration V14) | `ba52b77` | `96c39f6` | |
| T12 | Xong | `4a3b583` | `eb2e74d` | |
| T13 | Xong | `9917c68` | `9c99151` | |
| T14 | Xong | `875d1c5` | `211e8a3` | |
| T15 | Xong | `7af7495` | `354cc4c` | |
| T16 | Xong (chuyển khoản thủ công chưa làm) | `752616a` | `66871ed` | `3597d4c` |
| T17 | Xong | `c49849c` | | `8c3803e` |
| T18 | Xong | `c303950` | | |
| T19 | Bỏ qua (đã chốt không làm) | | | |
| T20 | Xong | `6ed1845` | | `1d1c9bd` |
| T21 | Xong | `d043033` | `0e01077` | |
| T22 | Xong (ảnh quảng bá ở trang chủ; trang `/pages/{slug}` xong 10/12) | `e834984` (migration V50) | `b961d24` | |
| Ghép bàn: bàn đại diện | Xong | `fbe2dc7` (migration V15) | `b8b0535` | `b5c60c9` |
| Rà menu quản lý và cấu hình (10/12) | Xong | (chỉ docs) | `b0f1e4d` | `353e343` |
| Rà admin, web khách đọc cấu hình, bong bóng, logo, lỗi giỏ đặt trước (10/12, lần 2) | Xong | `feat(restaurant): public profile...` (migration V16) | `46467be` | |
| Trình chỉnh sửa mặt bằng bàn kéo thả (11/12) | Xong | `feat(floor-plan): ...` (migration V17) | (cùng ngày) | |
| Tối ưu thao tác phục vụ (12/12): chạm món để thêm, lọc icon ngang, nhận/mở bàn vào thẳng gọi món, ghép/tách không duyệt, chỉ hủy món SERVED xin TN/QL duyệt | Chưa commit | (chưa commit) | (chưa commit) | (chưa commit) |

Hash backend T1 đến T7 là repo `restosphere-be-springboot`. Web là `restophere-fe-web`, mobile là `restosphere-fe-mobile`; cả ba commit thẳng `develop`.

## 2. Quyết định đã chốt

- Cọc dư: hoàn cho **mọi** trường hợp cọc lớn hơn tổng bill; **không** hoàn tự động qua payOS; thu ngân **bắt buộc** chọn `REFUND_CASH` hoặc `VOLUNTARY` khi đóng bill (`03` mục 4a). Hoàn tiền mặt trừ vào két ca.
- T13: `RESOLVED → CLOSED` được phép, giữ nguyên người xử lý và cách xử lý, **không mở lại** sau `CLOSED`.
- Đơn `CONFIRMED` không đổi danh sách món đặt trước; đổi giờ chỉ khi mọi món còn `WAITING`.
- Hạn cọc theo nguồn đặt: web 15 phút; điện thoại hoặc tại quầy theo `06` T1.
- Đơn `PENDING` đã trả cọc **không** tự hủy (cọc không hoàn); chỉ đơn `PENDING` không cọc quá `noShowMinutes` bị hủy.
- Mặc định cọc 100% (`depositRatePercent`).
- Thu ngân không tự giảm giá; mọi khoản giảm ngoài mã gửi quản lý duyệt.
- Nhân sự (Nhân viên, Ca làm của quản lý) ngoài phạm vi giai đoạn này: ẩn khỏi menu web, giữ API (10/12).
- Docs sửa thẳng, một người làm, được sửa cả file dùng chung. Chỉ ghi "ĐÃ LÀM" sau khi test xanh.

## 3. Điểm lệch và việc treo

- 8 test đỏ cũ (`ManagerTableApiIntegrationTests`) đã sửa 11/12: `CatalogApiIntegrationTests` để sót khu giữ vùng mặt bằng 1 trong database test dùng chung (giờ dọn sau mỗi test), và một kỳ vọng còn theo sức chứa 4 ô cũ. Toàn bộ 526 test xanh.
- Chưa kiểm giới hạn thời hạn link payOS.
- Thông báo khi hệ thống tự hủy đơn (T3) dùng chung tiêu đề "Khách hủy đặt bàn" của `RESERVATION_CANCELLED`.
- 12/12: ghép/tách không còn duyệt (waiter làm ngay, thu ngân nhận `TABLE_CHANGED`); mobile đã bỏ chữ "chờ duyệt". Hủy món SUBMITTED/PREPARING/READY ngay với lý do; chỉ SERVED tạo `CANCEL_ITEM` chờ TN/QL duyệt (thay T20). Icon lọc danh mục đoán theo tên (chưa có cột icon). `ManagerTableApiIntegrationTests.positionsSwapBusyTablesAndSurviveAreaRename` đỏ sẵn trên code gốc (409 thành 200), chưa sửa. Chưa thử trên thiết bị thật.
- Đơn check-in tạm đứng tên lễ tân (cột `orders.waiter_id` NOT NULL), waiter nhận bàn thì đổi tên.
- T8: màn waiter mobile và kịch bản thiết bị thật chưa kiểm; lễ tân (mobile) đã làm.
- `docs/spec` chỉ cập nhật ở repo backend; bản sao docs ở web/mobile chưa đồng bộ.
- 15/12: form đặt bàn web chặn khu đã kín ngay bước chọn khu qua API mới `POST /reservations/availability` (dùng chung hàm đếm với `fill()`, test trong `ReservationCapacityTests`). `SecurityConfig` mở API này công khai (file chung, cần Thiện duyệt). Chưa thử trên trình duyệt.

- T22: `SecurityConfig` mở `GET /storefront/banners|pages|pages/*|menu-meta` công khai (file chung, cần Thiện duyệt cùng migration V50). Trang chủ khách đã gọi `loadPublicBanners` (khung trượt đặc sản, không có ảnh thì dùng ảnh mặc định); đã gọi `loadPublicPages` (link chân trang) và có route `/pages/{slug}` (10/12, lần 2); chưa gọi `loadMenuMeta`. Web `workspace-api.test.mjs` đã xanh.
- T18: cửa sổ chặn bàn vãng lai giữ 120 + `bufferMinutes` (đã chốt), đơn PENDING đã gán bàn cũng chặn; không dùng `holdMinutes` như phiếu 06 ghi ban đầu. Phần "sức chứa theo khu bỏ sót đơn chưa có bàn" (lỗi #8) chưa đổi.
- T16 chưa làm phần ưu tiên thấp: chặn/xóa 2 API chuyển khoản thủ công (.../payments/manual-transfer, .../deposit/manual-transfer) và test liên quan.
- Mobile còn giá trị `PAYMENT_REQUESTED` trong kiểu `PaymentStatus` và nhãn (`features/billing/types.ts`, `features/orders/labels.ts`) vì backend vẫn có trong enum phiên; web thu ngân đã bỏ.
- Ghép bàn (bàn đại diện): migration V15 (`bills.representative_session_id`, FK `on delete set null`) cần Thiện duyệt. Endpoint mới `POST /table-sessions/{id}/representative`. Món đã gọi trước khi ghép vẫn nằm ở phiên cũ (hiển thị chung theo hóa đơn); món gọi sau ghép vào bàn đại diện. Thông báo và nhãn bếp dùng mã bàn đại diện. Màn waiter mobile chưa kiểm trên thiết bị thật; nhãn "Lượt 1" và màn "0 món" giữ nguyên (đã xác nhận không phải lỗi).
- 11/12 mặt bằng: PT chốt giữ 3 khu, sức chứa đổi thành 6 / 6 / 12 (tổng 24). Hai ô mới của vùng 1, 2 nằm ở cột giữa. Migration V17 (tọa độ bàn, vùng khu, `restaurant_settings.floor_plan_url`) có số nhỏ hơn V50 nên cần `out-of-order` như V15/V16. `ManagerTableApiIntegrationTests` (8 test đỏ cũ do `areas_floor_zone_unique` trong `setUp`) đã đổi kỳ vọng sang 6 bàn/khu nhưng vẫn chưa chạy được. Trình chỉnh sửa chỉ thử trên trang thử với API giả (không có tài khoản quản lý trên DB dev); chưa thử trên màn hình cảm ứng. Mobile phục vụ không đọc tọa độ nên không đổi.
- 10/12 (lần 2): `GET /storefront/restaurant` mở công khai trong `SecurityConfig` (file chung). Migration V16 (`restaurant_settings.bubble_image_urls`) có số nhỏ hơn V50 đã chạy: dev bật `out-of-order`, môi trường khác cần bật tương tự hoặc đổi số trước khi lên `main`. Lỗi giỏ đặt trước: `App.tsx` khóa error boundary theo đường dẫn, nhưng kho URL gốc chỉ nghe `popstate`, còn trang khách chuyển trang bằng `pushState` nên gốc thấy đường dẫn trễ; lần bấm link `#catering-booking` đầu tiên phát `popstate`, khóa đổi và cả trang khách dựng lại, mất giỏ. Sửa: trang khách dùng một khóa cố định (`routes/appBoundaryKey.ts`). Trang admin (bong bóng, kiểm giờ mở cửa) chưa kiểm trên trình duyệt vì không có tài khoản admin thử trên DB dev.
- Rà 10/12: chưa kiểm trên trình duyệt phần quản lý/admin (không có tài khoản thử trên DB dev) và chưa kiểm giao diện phục vụ trên thiết bị thật; trang chủ khách đã xem trên trình duyệt (dữ liệu banner giả lập).
- 11/12 chuẩn bị demo: `scripts/demo-backend.ps1 -Reset` + `scripts/seed-demo.py` tạo database riêng `restosphere_demo` (đủ 6 vai trò); kịch bản ở `docs/DEMO.md`. Đã chạy end-to-end qua API trên backend thật: đặt web có cọc payOS giả, bếp làm món đặt trước, check-in, gọi món, ghép/tách/đổi bàn, hủy/từ chối món, giảm giá chờ duyệt, thu tiền; web khách/thu ngân/bếp/quản lý/quản trị đã xem trên trình duyệt.
- 11/12 mobile: bỏ nút lễ tân "Nhờ quản lý duyệt" (backend đã bỏ lệnh `request-exception` từ `ebd5e7c`, bấm là báo lỗi quyền); thêm nút "Đã dọn xong" ở màn Mở bàn cho bàn cũ sau khi đổi bàn (bàn này không có phiên để `clean`, trước đó kẹt `CLEANING`), dùng `PATCH /tables/{id}/status`. Chưa thử trên thiết bị thật.
- 15/12 giờ mở cửa theo ngày trong tuần: admin cài bảng 7 ngày (ngày nghỉ hằng tuần, đóng qua đêm) trên trang Thông tin nhà hàng; migration V19 (`restaurant_settings.weekly_hours`) cần `out-of-order` như V15 đến V18. `openingHours` thành tóm tắt tự sinh; chưa cài bảng thì chuỗi cũ áp dụng mọi ngày. Đặt bàn web và lễ tân (mobile) đọc `weeklyHours` từ `/reservations/settings`. Trang admin chưa kiểm trên trình duyệt (không có tài khoản admin thử trên DB dev). `closureTodayRejectsStaffBookingWithoutMutatingBookingsOrSessions` đỏ khi chạy trong 10 phút trước nửa đêm (đặt giờ hiện tại + 600 giây rơi sang ngày mai), không liên quan.
- 16/12 cọc bổ sung: lễ tân thêm món vào đơn CONFIRMED thì cọc yêu cầu tăng theo toàn bộ món, đơn vẫn CONFIRMED; trang chi tiết (mobile) hiện cọc yêu cầu / đã nhận / còn thiếu, thu phần thiếu bằng link payOS hoặc thu ngân (danh sách "Cọc chờ thu" có cờ `topUp`). Quá hạn chưa trả: món thêm vẫn làm và tính vào hóa đơn (mặc định, đổi tại `topUpOverdue`). Đụng file dùng chung `entity/Reservation.java`, `mapper/ReservationMapper.java`, `repository/ReservationRepository.java` (sửa query `findAwaitingCashDeposit`): cần Thiện duyệt. Trang khách xem đơn (web) chưa hiện phần còn thiếu, API đã có `depositReceived`/`depositShortfall`.

## 4. Quy trình mỗi phiếu

1. Đọc docs trong phiếu, nêu kế hoạch ngắn.
2. Viết test tái hiện lỗi, xác nhận fail rồi mới sửa.
3. Chạy **một lần** lớp liên quan: `./mvnw.cmd test "-Dtest=A,B,C"`. Rồi **một lần** toàn bộ `./mvnw.cmd test` cuối phiếu, phải xanh hết. Web: `npm run lint`, `npm run build`, `node --test scripts/<file>.test.mjs`. Mobile: `npm run lint`, `npm run typecheck`, `npm test`.
4. Cập nhật docs; chỉ ghi ĐÃ LÀM sau khi test xanh.
5. Commit thẳng `develop`, `git add` từng file (không `git add -A`), không `Co-Authored-By`, không tên công cụ AI, push không force. Mỗi repo một commit.
6. Cập nhật `progress.md` (file này) rồi commit.

Dừng và hỏi khi: test đỏ mới không sửa được sau 2 lần; docs mâu thuẫn hoặc thiếu quy tắc nghiệp vụ; cần migration ngoài V13 đến V19 hoặc đổi enum chung; việc không hoàn tác được.
