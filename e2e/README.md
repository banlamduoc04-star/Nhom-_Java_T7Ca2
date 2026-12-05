# E2E (Newman + Playwright)

Chạy trên bản Docker Compose của OISM. CI chạy tự động ở job `e2e` (`.github/workflows/ci.yml`).

## Chạy tay

```bash
# 1. Dựng hệ thống có dữ liệu mẫu (thư mục gốc repo)
OISM_SEED_ENABLED=true docker compose --profile frontend up -d --build --wait

# 2. Cài và chạy
cd e2e
npm ci
node scripts/wait-for-stack.mjs     # đợi dữ liệu mẫu nạp xong
npm run newman                      # mọi collection trong ../postman/
npx playwright install chromium     # lần đầu
npm test                            # Playwright (Admin 1 cỡ, POS 3 cỡ)
```

Biến môi trường: `E2E_API_URL` (mặc định `http://localhost:8080`), `E2E_ADMIN_URL` (`:3000`), `E2E_POS_URL` (`:3001`).
Báo cáo: `reports/newman-*.xml`, `reports/playwright.xml`, `playwright-report/`.

## Thêm test

- Newman: bỏ file `*.postman_collection.json` (kèm `<tên>.postman_environment.json` nếu cần) vào `../postman/`, CI tự chạy. `OISM_CI` tự tạo cửa hàng mới mỗi lần chạy nên chạy lại nhiều lần được.
- Playwright: thêm `tests/*.spec.ts` và khai báo `testMatch` trong `playwright.config.ts`. POS/Admin dùng tài khoản dữ liệu mẫu (`owner.a@oism.vn`, `cashier.a@oism.vn`, `staff.a@oism.vn`, mật khẩu `Oism@12345`).
