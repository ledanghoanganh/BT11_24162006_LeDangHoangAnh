# Bài tập 11 – Chat hỗ trợ khách hàng bằng WebSocket + Spring Boot

Ứng dụng web bán hàng đơn giản (ảnh tĩnh) có nút **"Chat với nhân viên"**. Khách hàng bấm chat → hệ thống kiểm tra nhân viên đang online → gửi thông báo đến nhân viên → hai bên trao đổi tin nhắn **real-time** → kết thúc thì **ngắt kết nối WebSocket**. Nếu không có nhân viên nào nhận trong thời gian chờ, khách được báo quay lại sau **30 phút – 1 giờ**.

Công nghệ: Spring Boot 4.2.1, Java 21, Spring WebSocket (STOMP + SockJS), Spring Data JPA, H2, Thymeleaf, Lombok.

## 1. Cơ chế hoạt động của WebSocket

- HTTP truyền thống là mô hình *request/response*: server không thể chủ động gửi dữ liệu cho client.
- **WebSocket** (RFC 6455) cho phép kênh **song công (full-duplex)** trên một kết nối TCP duy nhất, giữ mở lâu dài.
- Quá trình bắt tay (handshake): client gửi HTTP request kèm `Upgrade: websocket`, `Connection: Upgrade`, `Sec-WebSocket-Key`; server trả `101 Switching Protocols` kèm `Sec-WebSocket-Accept`. Từ đó hai bên gửi/nhận *frame* bất kỳ lúc nào, độ trễ thấp, overhead nhỏ.
- WebSocket chỉ là "đường ống" thô. Trong Spring dùng thêm:
  - **STOMP**: giao thức nhắn tin dạng text (CONNECT, SUBSCRIBE, SEND, DISCONNECT…) chạy trên WebSocket, có khái niệm *destination* (`/topic/...`, `/app/...`).
  - **SockJS**: thư viện dự phòng (fallback) khi trình duyệt/proxy không hỗ trợ WebSocket.
  - **Simple Broker** (`enableSimpleBroker("/topic")`): broker trong bộ nhớ, phân phối tin nhắn cho các client đã `SUBSCRIBE`.

## 2. Kiến trúc & luồng xử lý

```mermaid
sequenceDiagram
    participant C as Khách hàng
    participant S as Server (Spring)
    participant N as Nhân viên
    N->>S: /app/staff/online (đăng ký online)
    C->>S: /app/customer/request
    S-->>C: /topic/customer/{id} WAITING (đếm ngược)
    S-->>N: /topic/staff/{id} INCOMING_REQUEST
    N->>S: /app/staff/accept
    S-->>C: MATCHED (roomId)
    S-->>N: MATCHED (roomId)
    C->>S: /app/chat.send
    S-->>C: /topic/room/{roomId}
    S-->>N: /topic/room/{roomId}
    N->>S: /app/chat.end
    S-->>C: ENDED → client gọi disconnect()
    S-->>N: ENDED
```

Trường hợp **không có nhân viên** (hoặc không ai nhận) trong `app.chat.wait-timeout-seconds` giây → server gửi `TIMEOUT` kèm lời hẹn *"quay lại sau khoảng 30 phút – 1 giờ"* và client tự ngắt WebSocket.

### Hàng đợi điều phối nhiều nhân viên & nhiều khách hàng

- **Không chen ngang phòng đang chat:** Nhân viên đang trong cuộc trò chuyện (`ACTIVE`) không nhận thêm yêu cầu mới cho đến khi kết thúc.
- **Điều phối FIFO & `declinedStaffIds`:** Khi có nhiều nhân viên (NV1, NV2) và nhiều khách (KH1, KH2, KH3), nếu NV1 từ chối KH1 thì:
  - KH1 không bị hủy oan mà giữ nguyên vị trí đầu hàng đợi chờ NV2 rảnh (khi NV2 chưa từ chối KH1).
  - NV1 ngay lập tức được đôn **KH3** lên thay thế (bỏ qua các khách mà NV1 đã từ chối).
  - Chỉ khi **tất cả** nhân viên đang online đều từ chối cùng một khách, khách đó mới bị đẩy xuống cuối hàng đợi và chờ đến khi hết `timeout` (hoặc có nhân viên mới online kịp lúc).

### STOMP destinations

| Hướng | Destination | Ý nghĩa |
|---|---|---|
| Client → Server | `/app/staff/online`, `/app/staff/offline` | Nhân viên bắt đầu / ngừng trực |
| Client → Server | `/app/staff/accept`, `/app/staff/decline` | Nhận / từ chối yêu cầu |
| Client → Server | `/app/customer/request`, `/app/customer/cancel` | Khách yêu cầu / hủy |
| Client → Server | `/app/chat.send`, `/app/chat.end` | Gửi tin / kết thúc chat |
| Server → Client | `/topic/staff/{staffId}` | Sự kiện riêng cho nhân viên |
| Server → Client | `/topic/customer/{customerId}` | Sự kiện riêng cho khách |
| Server → Client | `/topic/room/{roomId}` | Tin nhắn trong phòng chat 1-1 |
| Server → Client | `/topic/system/status` | Số liệu online/chờ/đang chat |

### REST

| Method | URL | Mô tả |
|---|---|---|
| GET | `/` | Trang khách hàng |
| GET | `/staff` | Cổng nhân viên |
| GET | `/api/chat/status` | Trạng thái hệ thống |
| GET | `/api/chat/sessions` | 20 phiên chat gần nhất |
| GET | `/api/chat/sessions/{roomId}/messages` | Tin nhắn của phiên |

Khi tab bị đóng đột ngột, `WebSocketEventListener` (`SessionDisconnectEvent`) dọn dẹp trạng thái: nhân viên bị gỡ khỏi danh sách online, phòng chat bị đóng, khách đang chờ bị hủy.

## 3. Lưu trữ H2 + Spring Data JPA

- `chat_sessions`: `room_id`, `customer_name`, `staff_name`, `status` (WAITING/ACTIVE/ENDED/TIMEOUT), `created_at`, `connected_at`, `ended_at`, `end_reason`.
- `chat_messages`: `room_id`, `sender_name`, `sender_role`, `content`, `sent_at`.
- H2 chạy in-memory, xem tại <http://localhost:8080/h2-console> (JDBC URL `jdbc:h2:mem:chatdb`, user `sa`, mật khẩu trống).
- Trang nhân viên có mục *Lịch sử chat* đọc dữ liệu từ H2 qua REST.

## 4. Chạy project

```bash
./mvnw spring-boot:run
```

Yêu cầu JDK 21. Mở:

- Khách hàng: <http://localhost:8080/>
- Nhân viên: <http://localhost:8080/staff>

> Trang web dùng `sockjs-client` và `stompjs` qua CDN (jsDelivr) nên cần Internet khi demo.

### Kịch bản demo

1. **Chat bình thường**: mở `/staff`, nhập tên, bấm *Bắt đầu trực*. Mở `/` ở tab khác, bấm *Chat với nhân viên*, nhập tên → nhân viên thấy thông báo → *Chấp nhận* → nhắn qua lại → bấm *Kết thúc* → badge chuyển "Đã ngắt kết nối".
2. **Không có nhân viên**: chỉ mở trang khách, bấm chat → đếm ngược 20 giây → hiện thông báo quay lại sau 30 phút – 1 giờ.
3. **Nhân viên online kịp lúc**: khách bấm chat trước, trong lúc đang đếm ngược mới mở `/staff` và online → nhân viên nhận ngay yêu cầu đang chờ.
4. **Nhiều nhân viên & nhiều khách hàng**: mở 2 tab `/staff` (NV1, NV2) và 3 tab `/` (KH1, KH2, KH3) → NV1 từ chối KH1 sẽ tự động đôn KH3 lên cho NV1, còn KH1 giữ vị trí chờ NV2 rảnh.

Thời gian chờ chỉnh trong `application.properties` (`app.chat.wait-timeout-seconds`).

### Chạy test

```bash
./mvnw test
```
