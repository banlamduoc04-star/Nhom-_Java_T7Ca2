import { defineConfig, devices } from '@playwright/test'

/**
 * E2E trên bản Docker Compose (docker compose --profile frontend up, OISM_SEED_ENABLED=true).
 * Địa chỉ lấy từ biến môi trường; mặc định trùng cổng trong docker-compose.yml.
 * Admin chạy 1 cỡ màn hình; POS chạy 3 cỡ (desktop, tablet, điện thoại) theo NFR-USA-02.
 */
const ADMIN_URL = process.env.E2E_ADMIN_URL ?? 'http://localhost:3000'
const POS_URL = process.env.E2E_POS_URL ?? 'http://localhost:3001'

export default defineConfig({
  testDir: './tests',
  // Các test dùng chung dữ liệu mẫu (tồn kho) nên chạy tuần tự
  fullyParallel: false,
  workers: 1,
  retries: process.env.CI ? 1 : 0,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: process.env.CI
    ? [['list'], ['html', { open: 'never', outputFolder: 'playwright-report' }], ['junit', { outputFile: 'reports/playwright.xml' }]]
    : [['list']],
  use: {
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure',
  },
  projects: [
    {
      name: 'admin-desktop',
      testMatch: /admin\.spec\.ts/,
      use: { ...devices['Desktop Chrome'], baseURL: ADMIN_URL },
    },
    {
      name: 'pos-desktop',
      testMatch: /pos\.spec\.ts/,
      use: { ...devices['Desktop Chrome'], baseURL: POS_URL },
    },
    {
      name: 'pos-tablet',
      testMatch: /pos\.spec\.ts/,
      use: { browserName: 'chromium', viewport: { width: 820, height: 1180 }, baseURL: POS_URL },
    },
    {
      name: 'pos-mobile',
      testMatch: /pos\.spec\.ts/,
      use: { browserName: 'chromium', viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, baseURL: POS_URL },
    },
  ],
})
