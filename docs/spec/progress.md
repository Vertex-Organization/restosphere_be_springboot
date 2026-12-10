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
| T13 | **Đang làm**, chưa commit | | | |
| T14 đến T18 | Chưa làm | | | |
| T19 | Bỏ qua (đã chốt không làm) | | | |
| T20, T21, T22 | Chưa làm | | | |

Hash backend T1 đến T7 là repo `restosphere-be-springboot`. Web là `restophere-fe-web`, mobile là `restosphere-fe-mobile`; cả ba commit thẳng `develop`.

### T13 đang dở (chưa commit, kiểm `git status` từng repo)
- Backend: `ManagerIncidentServiceImpl` đã cho `RESOLVED → CLOSED`, chặn mở lại; `ManagerIncidentResponse.repliedAt` dùng `resolvedAt` để đóng sự cố không đổi giờ xử lý (sửa cả `KitchenIncidentServiceImpl`, `IncidentMapper`); test `KitchenIncidentApiIntegrationTests.managerResolvesThenClosesWithoutLosingResolutionOrReopening`. **Chưa chạy lại test sau lần sửa `repliedAt`.**
- Web: `api/manager/incidents.ts`, `pages/manager/IncidentsPage.tsx`, `scripts/manager-incidents.test.mjs`, nav trong `ManagerLayout.tsx`, route trong `ManagerApp.tsx`, `managerRouter.ts`. Chưa chạy lint, build, test web; `IncidentsPage.tsx` chưa qua prettier.
- Docs còn phải sửa: `02-state-machines.md`, `roles/manager.md` (mục 3.6, M2), `SRS-reverse.md` lỗi #3, `06-agent-tasks.md` T13.

## 2. Quyết định đã chốt

- Cọc dư: hoàn cho **mọi** trường hợp cọc lớn hơn tổng bill; **không** hoàn tự động qua payOS; thu ngân **bắt buộc** chọn `REFUND_CASH` hoặc `VOLUNTARY` khi đóng bill (`03` mục 4a). Hoàn tiền mặt trừ vào két ca.
- T13: `RESOLVED → CLOSED` được phép, giữ nguyên người xử lý và cách xử lý, **không mở lại** sau `CLOSED`.
- Đơn `CONFIRMED` không đổi danh sách món đặt trước; đổi giờ chỉ khi mọi món còn `WAITING`.
- Hạn cọc theo nguồn đặt: web 15 phút; điện thoại hoặc tại quầy theo `06` T1.
- Đơn `PENDING` đã trả cọc **không** tự hủy (cọc không hoàn); chỉ đơn `PENDING` không cọc quá `noShowMinutes` bị hủy.
- Mặc định cọc 100% (`depositRatePercent`).
- Thu ngân không tự giảm giá; mọi khoản giảm ngoài mã gửi quản lý duyệt.
- Docs sửa thẳng, một người làm, được sửa cả file dùng chung. Chỉ ghi "ĐÃ LÀM" sau khi test xanh.

## 3. Điểm lệch và việc treo

- 9 test đỏ cũ, chưa ai sửa: 1 `CashierCashPaymentApiIntegrationTests.billMustAwaitPaymentAndHaveNoUnservedDishes`, 8 `ManagerTableApiIntegrationTests` (`areas_floor_zone_unique` trong `setUp`). Đạt khi toàn bộ chỉ còn đúng 9 này.
- Chưa kiểm giới hạn thời hạn link payOS.
- Thông báo khi hệ thống tự hủy đơn (T3) dùng chung tiêu đề "Khách hủy đặt bàn" của `RESERVATION_CANCELLED`.
- Mobile ghép/tách bàn còn ghi cứng "chờ duyệt" dù backend đã trả `executed`: `session-operations.tsx`, `store/workspace-api.ts`.
- Đơn check-in tạm đứng tên lễ tân (cột `orders.waiter_id` NOT NULL), waiter nhận bàn thì đổi tên.
- T8: màn waiter mobile và kịch bản thiết bị thật chưa kiểm; lễ tân (mobile) đã làm.
- `docs/spec` chỉ cập nhật ở repo backend; bản sao docs ở web/mobile chưa đồng bộ.

## 4. Quy trình mỗi phiếu

1. Đọc docs trong phiếu, nêu kế hoạch ngắn.
2. Viết test tái hiện lỗi, xác nhận fail rồi mới sửa.
3. Chạy **một lần** lớp liên quan: `./mvnw.cmd test "-Dtest=A,B,C"`. Rồi **một lần** toàn bộ `./mvnw.cmd test` cuối phiếu, chỉ còn đúng 9 test đỏ cũ. Web: `npm run lint`, `npm run build`, `node --test scripts/<file>.test.mjs`. Mobile: `npm run lint`, `npm run typecheck`, `npm test`.
4. Cập nhật docs; chỉ ghi ĐÃ LÀM sau khi test xanh.
5. Commit thẳng `develop`, `git add` từng file (không `git add -A`), không `Co-Authored-By`, không tên công cụ AI, push không force. Mỗi repo một commit.
6. Cập nhật `progress.md` (file này) rồi commit.

Dừng và hỏi khi: test đỏ mới không sửa được sau 2 lần; docs mâu thuẫn hoặc thiếu quy tắc nghiệp vụ; cần migration ngoài V13 đến V19 hoặc đổi enum chung; việc không hoàn tác được.
