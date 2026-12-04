# API đổi nghiệp vụ: Lễ tân chỉ đón khách, Phục vụ mở bàn

Dành cho agent giao diện (`restophere-fe-web`, `restosphere-fe-mobile`). Mọi thông báo gửi người dùng bằng tiếng Việt có dấu. Lỗi theo `ProblemDetail`: `status`, `detail` (câu tiếng Việt hiển thị được), `field` (trường lỗi nếu có), `code` (mã ổn định để `switch`, chỉ có với các lỗi mới bên dưới).

## 1. Đã bỏ (breaking)

| Bỏ | Thay bằng |
|---|---|
| Lệnh `handover` (`POST /api/v1/workspaces/staff/commands`, `type: "handover"`) | `check-in` đã mở phiên. Lễ tân gọi `handover` nhận 403, Phục vụ gọi nhận 400. |
| Lễ tân tạo khách trực tiếp: `type: "create"` kèm `walkIn: true` | Phục vụ gọi `POST /api/v1/waiter/tables/open` (mục 3). Lễ tân gọi bị **403** "Lễ tân không xếp bàn cho khách vãng lai. Hãy nhờ Phục vụ mở bàn." |
| Đổi bàn của khách đã ngồi qua lễ tân (`assign` với đơn `SEATED`) | Đổi bàn tại chỗ do Phục vụ làm (`POST /api/v1/table-sessions/{id}/move`). `assign` giờ chỉ nhận đơn `PENDING`, `CONFIRMED`, nếu khác thì 409. |
| Trường `handedOverAt` trong `reservations[]` và `tableSessions[]` của snapshot | Dùng `arrivedAt` (đơn) và `startedAt` (phiên). |
| Thông báo `HANDOVER` ("Bàn X chờ tiếp nhận") | Thông báo `RESERVATION_ARRIVED` (mục 2). |
| Nhãn lịch sử "Bàn giao cho phục vụ", bộ đếm "Chờ bàn giao" | Xóa khỏi giao diện Lễ tân. Đơn vừa check-in đã ở trạng thái `SEATED`; bàn chờ nhận nhận biết bằng phiên có `waiterId` rỗng. |
| Cảnh báo "bàn đặt trước đang có khách trực tiếp", đổi bàn vì khách trực tiếp chiếm bàn đặt | Không còn kịch bản này: bàn có đặt trong khung bị chặn mở ngay từ đầu (`TABLE_RESERVED`). |

Giữ nguyên: `assign` trước khi khách đến, `confirm`, `edit`, `cancel`, `no-show`, `deposit-link`, `deposit-cash`, đặt cọc, thanh toán, hủy món, ghép/tách bàn, đổi bàn tại chỗ, nhật ký, phân quyền các vai trò khác.

## 2. Khách đặt online/qua lễ tân

1. Lễ tân xác nhận đơn (`confirm`) và/hoặc gán bàn bằng `assign` (`tableId` hoặc `tableIds`) **trước khi khách đến**. `confirm` vẫn tự xếp bàn nếu chưa có.
2. Khách đến: `POST /api/v1/workspaces/staff/commands` với `{"type":"check-in","id":"<reservationId>","actualGuests":4}`, vai trò `RECEPTIONIST`.

   Check-in chỉ ghi nhận khách đến và:
   - đổi đơn sang `SEATED`, ghi `arrivedAt`, `actualGuests`;
   - tạo **một phiên cho mỗi bàn, dùng chung một hóa đơn** trên các bàn đã gán (khách chia theo sức chứa, mỗi bàn ít nhất 1; cọc gắn vào hóa đơn này);
   - đặt các bàn sang `OCCUPIED`;
   - phiên **chưa có Phục vụ** (`waiterId` rỗng) cho tới khi Phục vụ khu gọi `POST /api/v1/waiter/sessions/{sessionId}/accept` như cũ;
   - gửi thông báo cho từng Phục vụ đang bật của khu chứa bàn đó, cộng Phục vụ chưa phân khu (`assignedArea` rỗng).

   Response: như mọi lệnh staff (`data`, `state`, `summary`, `ref`, `reservationId`). `summary` = "Đã ghi nhận khách đến, chờ phục vụ nhận bàn."

   Lỗi (đều có `detail` tiếng Việt):
   | Tình huống | HTTP | detail |
   |---|---|---|
   | Đơn chưa xác nhận hoặc đã check-in | 409 | "Không thể thực hiện thao tác này với lịch đang ở trạng thái hiện tại." |
   | Đến sớm hơn 60 phút | 409 | "Chỉ nhận khách sớm tối đa 60 phút trước giờ hẹn." |
   | Chưa gán bàn | 409 | "Lịch đặt chưa có bàn. Hãy gán bàn trước khi đón khách." |
   | Bàn không đủ chỗ cho `actualGuests` | 409 | "Bàn đã gán không đủ chỗ cho số khách thực tế. Hãy đổi bàn trước." |
   | Bàn chưa trống hoặc đang dọn | 409 | "Bàn đang có khách hoặc chưa sẵn sàng." |
   | Bàn có phiên khác | 409 | "Bàn đang có khách khác sử dụng." |
   | Bàn trùng đơn đặt khác | 409 | "Bàn đã có lịch khác trùng khung giờ này." |
   | `actualGuests` ngoài 1-200 | 400 | `field: "actualGuests"` |

3. Thông báo cho Phục vụ (`waiterNotifications` trong snapshot, hoặc `notifications`):
   ```json
   { "kind": "RESERVATION_ARRIVED",
     "title": "Khách đặt đã đến, chờ nhận bàn A04",
     "body": "RS-031126-005 · 2 khách",
     "sessionId": "<id phiên chờ nhận>", "targetId": "<id phiên chờ nhận>", "staffId": "<id Phục vụ nhận>" }
   ```
   Mở thông báo thì tới màn bàn của phiên `sessionId` và cho nút "Nhận bàn" (`accept`). Hiển thị "Khách đặt đã đến, chờ nhận bàn" cho phiên có `reservationId` khác rỗng và `waiterId` rỗng.

## 3. Khách vãng lai: Phục vụ mở bàn

Vai trò `WAITER`. Lễ tân và mọi vai trò khác: **403**. Không yêu cầu đặt cọc.

### 3.1 Danh sách bàn: `GET /api/v1/waiter/tables`

Trả mảng, mọi bàn của nhà hàng sắp theo khu rồi mã bàn:

```json
[
  {
    "id": "uuid", "code": "A03", "areaId": "uuid", "area": "Khu A · Trong nhà",
    "capacity": 2, "seats": 2, "status": "AVAILABLE", "sessionId": null,
    "reservation": {
      "id": "uuid", "code": "RS-031126-014", "startsAt": "2026-12-04T03:10:00Z",
      "endsAt": "2026-12-04T05:10:00Z", "guests": 2, "status": "CONFIRMED"
    },
    "openable": false,
    "blockCode": "TABLE_RESERVED",
    "blockReason": "Bàn A03 đã được đặt lúc 10:10 04/12 (mã RS-031126-014), chưa thể mở cho khách vãng lai."
  }
]
```

- `reservation` là đơn **đã xác nhận hoặc đã đến** sớm nhất của bàn trong 24 giờ tới (không có khóa nếu không có đơn). Giao diện hiển thị nhãn "Đã đặt" khi có `reservation`, kèm `code` và giờ `startsAt`.
- `openable` là `true` khi Phục vụ gọi API này **mở được ngay**; `false` thì `blockCode` và `blockReason` có giá trị. `blockReason` là câu tiếng Việt, hiển thị nguyên văn.
- `openable` tính cho **Phục vụ đang đăng nhập** nên bàn khu khác luôn `false` với `blockCode: "OTHER_AREA"`.
- Đây chỉ là gợi ý hiển thị; máy chủ kiểm tra lại khi mở. Giữa hai lần tải, bàn có thể bị người khác mở (xem 409 bên dưới).
- Các trường có giá trị `null` bị bỏ khỏi JSON (như mọi snapshot hiện có): `reservation`, `blockCode`, `blockReason`, `sessionId` vắng mặt thay vì là `null`.

### 3.2 Mở bàn: `POST /api/v1/waiter/tables/open`

Request:
```json
{ "tableIds": ["uuid", "uuid"], "guests": 5, "guestName": "Chị Lan" }
```
| Trường | Quy tắc |
|---|---|
| `tableIds` | 1 đến 20 bàn, không trùng. Nhiều bàn dùng **chung một hóa đơn**. |
| `guests` | 1 đến 200, không vượt tổng sức chứa, không ít hơn số bàn. Khách chia theo sức chứa, mỗi bàn ít nhất 1. |
| `guestName` | Tùy chọn, tối đa 150 ký tự. Rỗng hoặc toàn khoảng trắng coi như không có. Lưu ở phiên (`guestName`). |

Phục vụ gọi API **tự trở thành người phụ trách** mọi phiên vừa mở (`waiterId` = chính họ, `acceptedAt` đã có), không cần gọi `accept`.

Response `201` là snapshot staff như các lệnh Phục vụ khác (`state` của workspace `staff`) cộng khóa `opened`:
```json
{
  "...": "snapshot staff (tables, tableSessions, bills...)",
  "opened": {
    "billId": "uuid", "billCode": "B-5F3A9C21",
    "sessions": [ { "id": "uuid", "tableId": "uuid", "guests": 3 },
                  { "id": "uuid", "tableId": "uuid", "guests": 2 } ]
  }
}
```
Bàn chuyển `OCCUPIED`. Phiên có `reservationId` rỗng.

### 3.3 Điều kiện kiểm tra ở máy chủ

Kiểm tra tuần tự dưới khóa nhà hàng, **cho từng bàn theo thứ tự `tableIds`**; bàn đầu tiên vi phạm quyết định lỗi trả về. Không có phiên nào được tạo nếu có lỗi.

| Mã `code` | HTTP | Khi nào | `field` |
|---|---|---|---|
| `OTHER_AREA` | 403 | Phục vụ có khu phụ trách và bàn thuộc khu khác. Phục vụ chưa phân khu mở được mọi khu (đúng quy tắc nhận bàn hiện có). | `tableIds` |
| `TABLE_OUT_OF_SERVICE` | 409 | Bàn đang tạm ngưng. | `tableIds` |
| `TABLE_IN_USE` | 409 | Bàn đang có khách, đang dọn, hoặc **vừa được người khác mở**. Hai Phục vụ mở cùng bàn cùng lúc: một người 201, người kia 409 mã này. | `tableIds` |
| `TABLE_RESERVED` | 409 | Bàn có đơn đã xác nhận (hoặc đã check-in) bắt đầu trong khung: từ bây giờ đến **120 phút ngồi + đệm giữa hai đơn** (`bufferMinutes` trong `settings`, mặc định 15). Bàn đặt tối vẫn mở được buổi chiều. Đơn `PENDING`, đã hủy, không đến, đã hoàn tất không chặn. | `tableIds` |
| `INSUFFICIENT_CAPACITY` | 400 | `guests` lớn hơn tổng sức chứa các bàn chọn. | `guests` |
| `GUESTS_BELOW_TABLES` | 400 | `guests` ít hơn số bàn. | `guests` |
| `DUPLICATE_TABLE` | 400 | `tableIds` có bàn lặp lại. | `tableIds` |
| (không có) | 400 | Sai định dạng: `tableIds` rỗng, `guests` ngoài 1-200, tên quá dài. Chi tiết theo từng trường nằm trong `errors`. | |
| (không có) | 404 | `tableIds` có id không tồn tại. | |
| (không có) | 403 | Không phải Phục vụ. | |

Mã phân biệt đúng bốn lý do: bàn đã đặt (`TABLE_RESERVED`), bàn đang dùng (`TABLE_IN_USE`), thiếu chỗ (`INSUFFICIENT_CAPACITY`), khác khu (`OTHER_AREA`).

Ví dụ lỗi:
```json
{ "status": 409, "code": "TABLE_RESERVED", "field": "tableIds",
  "detail": "Bàn A03 đã được đặt lúc 10:10 04/12 (mã RS-031126-014), chưa thể mở cho khách vãng lai." }
```

Sau khi mở, mọi thao tác gọi món, thanh toán, hủy món, ghép/tách bàn, đổi bàn tại chỗ giống phiên khách đặt.

## 4. Thay đổi trong snapshot / response

- `tableSessions[].guestName` (mới): tên khách vãng lai Phục vụ nhập khi mở bàn; vắng mặt với khách đặt.
- `reservations[]` và `tableSessions[]`: bỏ `handedOverAt`.
- `GET /api/v1/waiter/tables` (mới), `POST /api/v1/waiter/tables/open` (mới).
- `ProblemDetail` có thêm thuộc tính `code` khi lỗi có mã.
- Thông báo mới `RESERVATION_ARRIVED`; thông báo `HANDOVER` không còn được sinh.
- `PATCH /api/v1/tables/{id}/status` với `OCCUPIED` vẫn bị từ chối, nay ghi "chỉ khi check-in đơn đặt hoặc Phục vụ mở bàn".

## 5. Cơ sở dữ liệu

Migration mới `V10__table_session_guest_name.sql`: thêm cột `table_sessions.guest_name varchar(150)` (nullable). Cột `reservations.handed_over_at` vẫn còn trong DB (dữ liệu cũ) nhưng entity không dùng nữa. Dev cần chạy lại app để Flyway áp V10; DB local dev nạp lại seed bằng `scripts/reset-qa-seed.*` (xem `docs/QA_SEED_DATA.md`).
