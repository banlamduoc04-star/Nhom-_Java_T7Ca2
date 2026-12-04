# TÀI LIỆU THIẾT KẾ CHI TIẾT SPRINT 7 – WEBHOOK BÁN ĐA KÊNH
**Dự án:** OISM (Omnichannel Inventory and Sales Management System)  
**Tác giả:** M1 – Hoàng Liêm (Dung Hoang)  
**Ngày phát hành:** 04/12/2026  
**Phạm vi:** Cải tiến phân hệ Webhook bán đa kênh (`FR-ORD-01`, `FR-SIM-01`) — liên kết Jira Epic `JC-49` (`JC-50` → `JC-56`).

---

## 1. Mục tiêu nâng cấp so với Sprint 5

Ở Sprint 5 (`docs/sprint5/ke-hoach-sua-loi-sprint5.md`), webhook đã có xác thực `X-Api-Key` qua bảng `channel_credential`, nhưng mới dùng chung một dạng body cố định theo `skuId` nội bộ, chưa có sự kiện hủy đơn từ sàn, chưa có API thu hồi key độc lập, chưa lưu lịch sử nhận webhook và chưa có E2E cho màn Simulator. Sprint 7 hoàn thiện toàn bộ các hạng mục này theo đúng Clean Architecture 4 lớp.

---

## 2. Thiết kế Cơ sở dữ liệu (Flyway `V14__...`, phụ trách M4 – `JC-51`)

> Nguyên tắc: Không sửa các migration `V1`–`V13`. Mọi bảng nghiệp vụ kế thừa `TenantScopedEntity`, gắn `@Filter("tenantFilter")` và có `tenant_id`.

### 2.1 Bảng mới `webhook_event`
Lưu vết mọi lượt gọi webhook vào hệ thống (kể cả thành công, trùng đơn hay lỗi nghiệp vụ) để Owner tra cứu khi sàn retry:

| Cột | Kiểu dữ liệu | Ràng buộc / Ghi chú |
|---|---|---|
| `id` | `UUID` | PK |
| `tenant_id` | `UUID` | NOT NULL, FK → `tenant(id)` |
| `channel` | `VARCHAR(20)` | `SHOPEE` / `TIKTOK` |
| `external_order_id` | `VARCHAR(100)` | Nullable (khi payload lỗi trước khi parse) |
| `event_type` | `VARCHAR(40)` | Ví dụ: `ORDER_CREATED`, `ORDER_CANCELLED` |
| `payload` | `JSONB` | Toàn bộ JSON gốc sàn gửi lên |
| `status` | `VARCHAR(20)` | `SUCCESS` / `FAILED` / `DUPLICATE` |
| `error_code` | `VARCHAR(20)` | Nullable (ví dụ `OD40902`, `IV40901`, `OD40001`) |
| `error_message` | `TEXT` | Nullable |
| `order_id` | `UUID` | Nullable, FK → `orders(id)` khi tạo/cập nhật đơn thành công |
| `created_at` | `TIMESTAMPTZ` | NOT NULL, default `now()` |

- **Index bắt buộc (`NFR-TENANT-02`):** `ix_webhook_event_tenant_created (tenant_id, created_at DESC)` và index lọc nhanh theo `(tenant_id, channel, status)`.

### 2.2 Mở rộng bảng `channel_credential`
- `default_branch_id` (`UUID`, nullable, FK → `branch(id)`): chi nhánh mặc định dùng khi payload từ sàn không truyền `branchId`.
- `webhook_secret_hash` (`VARCHAR(128)`, nullable): lưu băm/secret phục vụ xác thực chữ ký HMAC khi bật chế độ kiểm tra chữ ký.

---

## 3. Thiết kế Adapter Payload & Luồng xử lý (M5 – `JC-50`, M2 – `JC-52`)

### 3.1 Bảo mật xác thực (`WebhookApiKeyFilter`)
1. Đọc header `X-Api-Key`, băm SHA-256 và tra `channel_credential` với `active = true` và khớp `{channel}` trên path.
2. Nếu thiếu key, key sai, key đã bị thu hồi (`DELETE /api/v1/settings/channel-keys/{channel}`) hoặc sai kênh → trả ngay **`401 OD40101`** trước bước validation body.
3. Nếu credential có cấu hình HMAC secret: kiểm tra header `X-Webhook-Signature` (HMAC-SHA256 của timestamp + raw body) và cửa sổ thời gian timestamp chống replay; không hợp lệ → **`401 OD40101`**.
4. Gắn `TenantContext` từ `channel_credential.tenant_id` (tuyệt đối không đọc `tenantId` từ body/header ngoài).

### 3.2 Hợp đồng API mới & mở rộng

| Phương thức & Endpoint | Vai trò | Mô tả | Trạng thái phản hồi |
|---|---|---|---|
| `POST /api/v1/webhooks/{channel}` | Hệ thống ngoài (`X-Api-Key`) | Nhận sự kiện tạo đơn hoặc hủy đơn từ `shopee` / `tiktok` | `201` (tạo đơn), `200` (hủy đơn), `400 OD40001`, `401 OD40101`, `409 OD40902`, `409 IV40901` |
| `DELETE /api/v1/settings/channel-keys/{channel}` | `OWNER` | Thu hồi / vô hiệu hóa API key hiện tại mà không sinh key mới | `204 No Content`, `403 AU40301` |
| `GET /api/v1/webhooks/events?channel=&status=&page=&size=` | `OWNER` | Tra cứu lịch sử nhận webhook (`Page<WebhookEventLog>`) | `200 OK`, `403 AU40301` |

### 3.3 Ánh xạ Payload riêng theo sàn (`WebhookPayloadAdapter`)

- **Shopee (`POST /api/v1/webhooks/shopee`):**
  ```json
  {
    "event_type": "ORDER_CREATED",
    "ordersn": "SHP-20261204-0001",
    "branch_id": "<optional-uuid-fallback-defaultBranchId>",
    "buyer_username": "Nguyen Van A",
    "recipient_address": {
      "phone": "0909123456",
      "full_address": "123 Le Loi, Q1, TP.HCM"
    },
    "item_list": [
      { "model_sku": "AO-THUN-DEN-M", "model_quantity_purchased": 2 }
    ]
  }
  ```
  - Hỗ trợ cả `model_sku` (tra `SkuRepository.findByTenantIdAndCode`) lẫn `skuId` nội bộ (tương thích ngược).
- **TikTok Shop (`POST /api/v1/webhooks/tiktok`):**
  ```json
  {
    "event_type": "ORDER_CREATED",
    "order_id": "TT-20261204-0001",
    "branch_id": "<optional-uuid-fallback-defaultBranchId>",
    "recipient": {
      "name": "Tran Thi B",
      "phone_number": "0912345678",
      "full_address": "45 Nguyen Hue, Q1, TP.HCM"
    },
    "line_items": [
      { "seller_sku": "QUAN-JEAN-32", "quantity": 1 }
    ]
  }
  ```
- **Sự kiện hủy đơn từ sàn (`event_type = "ORDER_CANCELLED"` hoặc `status = "CANCELLED"`):**
  - Tìm đơn theo `(tenant_id, channel, external_order_id)`.
  - Nếu đơn đang `RESERVED` → gọi `OrderService.cancel(...)` để chuyển `CANCELLED` và **nhả `reserved`**.
  - Nếu đơn đang `CONFIRMED` → gọi `OrderService.cancel(...)` để chuyển `CANCELLED`, **hoàn `on_hand`** và ghi sổ cái `IN / RETURN` với `cost_price` đã chụp.
  - Nếu đơn đã `COMPLETED` hoặc không tồn tại → trả mã lỗi tương ứng (`409 OD40901` / `404 OD40401`) và ghi nhận `webhook_event.status = FAILED`.

### 3.4 Luồng ghi `webhook_event`
- Thành công tạo/hủy đơn → lưu `status = SUCCESS`, gắn `order_id`.
- Trùng `(tenant_id, channel, external_order_id)` khi tạo đơn → trả `409 OD40902`, lưu `status = DUPLICATE`, `error_code = OD40902`.
- Thiếu tồn (`IV40901`), SKU/branch không hợp lệ (`OD40001`/`PR40401`) → lưu `status = FAILED`, `error_code` và `error_message` trong giao dịch riêng (`REQUIRES_NEW`) để log không bị mất khi giao dịch tạo đơn rollback.

---

## 4. Giao diện Admin & Kiểm thử (M6 – `JC-53`, M3 – `JC-55`, M7 – `JC-54`)

- **Admin UI (`JC-53` — đã merge `origin/develop`, commit `a78920b`):**
  - `SimulatorPage.tsx`: hỗ trợ thêm/xóa nhiều dòng sản phẩm (`items[]`), chọn mẫu payload theo sàn Shopee/TikTok, giả lập sự kiện hủy đơn và tab xem lịch sử `GET /api/v1/webhooks/events`.
  - `SettingsPage.tsx`: bổ sung nút **Thu hồi key** (kèm `Popconfirm` gọi `DELETE /api/v1/settings/channel-keys/{channel}`) và hiển thị `defaultBranchId`.
- **Postman (`JC-55`, đang thực hiện):** Cập nhật thư mục Sim/Webhook trong `OISM_Core_Auth_Inv_Ord_Pos_Sim.postman_collection.json` với đủ case đúng/lỗi cho payload Shopee/TikTok, `skuCode`, hủy đơn, thu hồi key và xem log.
- **E2E Playwright (`JC-54`, chờ thực hiện sau khi merge backend):** Kiểm thử trọn luồng trên UI Admin: sinh key → bắn webhook đa SKU trên Simulator → popup WebSocket realtime → hủy đơn nhả tồn → chạy Flash Sale trên UI.
