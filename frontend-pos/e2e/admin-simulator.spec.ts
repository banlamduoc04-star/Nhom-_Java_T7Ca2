import { expect, test, type Page } from '@playwright/test';

const webhookOrder = {
  id: 'order-webhook-54',
  code: 'OD-WEBHOOK-54',
  branchId: 'branch-1',
  branchName: 'Chi nhánh E2E',
  channel: 'SHOPEE',
  externalOrderId: 'SPX-WEBHOOK-54',
  status: 'CONFIRMED',
  customerName: 'Khách đặt từ Shopee',
  customerPhone: '0900000054',
  shippingAddress: 'Địa chỉ E2E',
  totalAmount: 125000,
  createdAt: '2026-12-04T08:00:00.000Z',
  items: [],
};

const pageOf = (content: unknown[]) => ({
  content,
  totalElements: content.length,
  totalPages: content.length > 0 ? 1 : 0,
  number: 0,
  size: 20,
});

async function mockAdminApi(page: Page, seedOrder?: typeof webhookOrder) {
  let activeOrder: typeof webhookOrder | null = seedOrder ?? null;
  const calls: { cancellation: { url: string; body: unknown } | null } = {
    cancellation: null,
  };

  await page.addInitScript(() => {
    window.localStorage.setItem(
      'oism.admin.tokens',
      JSON.stringify({ accessToken: 'e2e-access-token', refreshToken: 'e2e-refresh-token' }),
    );
  });

  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const method = request.method();
    const path = url.pathname;

    if (path.endsWith('/me') && method === 'GET') {
      return route.fulfill({
        json: {
          userId: 'e2e-user-54',
          tenantId: 'e2e-tenant-54',
          tenantName: 'E2E Tenant',
          email: 'qa@example.test',
          phone: null,
          fullName: 'QA E2E',
          role: 'OWNER',
          branchId: 'branch-1',
        },
      });
    }

    if (path.endsWith('/branches') && method === 'GET') {
      return route.fulfill({
        json: [{ id: 'branch-1', code: 'BR-E2E', name: 'Chi nhánh E2E', active: true }],
      });
    }

    if (path.endsWith('/skus') && method === 'GET') {
      return route.fulfill({ json: pageOf([]) });
    }

    if (path.endsWith('/webhooks/events') && method === 'GET') {
      return route.fulfill({ json: pageOf([]) });
    }

    if (path.includes('/orders') && method === 'GET') {
      const orders = activeOrder ? [activeOrder] : [];
      return route.fulfill({ json: pageOf(orders) });
    }

    const cancelMatch = path.match(/\/orders\/([^/]+)\/cancel$/);
    if (cancelMatch && method === 'POST') {
      calls.cancellation = {
        url: request.url(),
        body: request.postDataJSON(),
      };
      if (activeOrder) activeOrder = { ...activeOrder, status: 'CANCELLED' };
      return route.fulfill({
        json: activeOrder ?? { id: cancelMatch[1], code: 'OD-WEBHOOK-54', status: 'CANCELLED' },
      });
    }

    return route.fulfill({ json: pageOf([]) });
  });

  return calls;
}

async function selectCancelPreset(page: Page) {
  const cancelPreset = page.locator('.ant-segmented-item').filter({ hasText: 'Giả lập sự kiện hủy đơn' });
  await cancelPreset.scrollIntoViewIfNeeded();
  await page.getByText('Giả lập sự kiện hủy đơn', { exact: true }).click();
  await expect(cancelPreset.locator('input[type="radio"]')).toBeChecked();
  await expect(page.getByLabel('Đơn hàng sàn cần hủy')).toBeVisible();
}


test('mở màn Simulator Admin và hiển thị luồng webhook', async ({ page }) => {
  await mockAdminApi(page);
  await page.goto('/simulator');

  await expect(page.getByText('Giả lập Flash Sale & Webhook', { exact: true })).toBeVisible();
  await expect(page.getByLabel(/Kênh Webhook/)).toBeVisible();
  await expect(page.getByLabel(/API key webhook của sàn/)).toBeVisible();
  await expect(page.getByText(/Lịch sử nhận Webhook/)).toBeVisible();
});

test('hủy đơn Shopee đã nhận từ webhook trên Simulator', async ({ page }) => {
  const calls = await mockAdminApi(page, webhookOrder);
  await page.goto('/simulator');
  await expect(page.getByText('Giả lập Flash Sale & Webhook', { exact: true })).toBeVisible();

  await selectCancelPreset(page);
  await page.getByLabel('Đơn hàng sàn cần hủy').click();

  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  await page.getByLabel('Lý do hủy từ sàn').fill('Khách yêu cầu hủy đơn từ webhook');
  await page.getByRole('button', { name: 'Thực thi giả lập hủy đơn' }).click();

  await expect.poll(() => calls.cancellation?.url).toContain('/orders/order-webhook-54/cancel');
  await expect(page.getByText('Đã giả lập hủy đơn OD-WEBHOOK-54 thành công', { exact: true })).toBeVisible();

});
type MockSimulationResult = {
  total: number;
  successful: number;
  failed: number;
  errorCounts: Record<string, number>;
  successfulOrderCodes: string[];
  durationMs: number;
};

async function mockScenarioApi(
  page: Page,
  simulationResult: MockSimulationResult = {
    total: 50,
    successful: 50,
    failed: 0,
    errorCounts: {},
    successfulOrderCodes: [],
    durationMs: 12,
  },
) {
  await mockAdminApi(page);
  const apiKey = 'e2e-shopee-api-key';
  const skuItems = [
    { id: 'sku-e2e-1', code: 'SKU-E2E-1', productName: 'Sản phẩm E2E 1', available: 20 },
    { id: 'sku-e2e-2', code: 'SKU-E2E-2', productName: 'Sản phẩm E2E 2', available: 20 },
  ];
  let apiKeyIssued = false;
  let activeOrder: Record<string, unknown> | null = null;
  let webhookRequest: Record<string, unknown> | null = null;
  let simulationRequest: Record<string, unknown> | null = null;
  let realtimeReady = false;
  let emitOrderCreated = () => { };

  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const method = request.method();

    if (path.endsWith('/settings') && method === 'GET') {
      return route.fulfill({ json: { storeName: 'E2E Store', reservationMinutes: 15 } });
    }
    if (path.endsWith('/settings/channel-keys') && method === 'GET') {
      return route.fulfill({
        json: [
          { channel: 'SHOPEE', configured: apiKeyIssued, createdAt: apiKeyIssued ? '2026-12-04T00:00:00.000Z' : null, defaultBranchId: 'branch-1' },
          { channel: 'TIKTOK', configured: false, createdAt: null, defaultBranchId: null },
        ],
      });
    }
    if (path.includes('/settings/channel-keys/') && method === 'POST') {
      apiKeyIssued = true;
      return route.fulfill({ json: { channel: 'SHOPEE', apiKey, createdAt: '2026-12-04T00:00:00.000Z' } });
    }
    if (path.endsWith('/skus') && method === 'GET') {
      return route.fulfill({ json: pageOf(skuItems) });
    }
    if (path.endsWith('/orders') && method === 'GET') {
      return route.fulfill({ json: pageOf(activeOrder ? [activeOrder] : []) });
    }
    if (path.endsWith('/simulator/orders') && method === 'POST') {
      simulationRequest = request.postDataJSON() as Record<string, unknown>;
      return route.fulfill({ json: simulationResult });
    }
    if (path.endsWith('/webhooks/shopee') && method === 'POST') {
      webhookRequest = request.postDataJSON() as Record<string, unknown>;
      activeOrder = {
        ...webhookOrder,
        id: 'order-multi-sku-54',
        code: 'OD-MULTI-SKU-54',
        externalOrderId: 'SPX-MULTI-SKU-54',
        items: webhookRequest.items as unknown[],
        totalAmount: 210000,
      };
      return route.fulfill({ json: activeOrder });
    }
    return route.fallback();
  });

  await page.route('**/skus**', async (route) => {
    if (route.request().method() === 'GET') {
      return route.fulfill({ json: pageOf(skuItems) });
    }
    return route.fallback();
  });

  await page.routeWebSocket('**/ws', (socket) => {
    socket.onMessage((message) => {
      const frame = String(message);
      if (frame.startsWith('CONNECT') || frame.startsWith('STOMP')) {
        socket.send('CONNECTED\nversion:1.2\nheart-beat:0,0\n\n\0');
        return;
      }
      if (frame.startsWith('SUBSCRIBE') && frame.includes('/orders')) {
        const subscriptionId = frame.match(/(?:^|\n)id:([^\n]+)/)?.[1] ?? 'sub-orders';
        realtimeReady = true;
        emitOrderCreated = () => {
          const payload = JSON.stringify({ orderCode: 'OD-MULTI-SKU-54', channel: 'SHOPEE', totalAmount: 210000 });
          socket.send('MESSAGE\nsubscription:' + subscriptionId + '\nmessage-id:order-event-54\ndestination:/topic/tenants/e2e-tenant-54/orders\ncontent-type:application/json\n\n' + payload + '\0');
        };
      }
    });
  });

  return {
    apiKey,
    webhookRequest: () => webhookRequest,
    simulationRequest: () => simulationRequest,
    realtimeReady: () => realtimeReady,
    emitOrderCreated: () => emitOrderCreated(),
  };
}

test('tạo API key, gửi webhook nhiều SKU và nhận thông báo đơn mới', async ({ page }) => {
  const api = await mockScenarioApi(page);
  await page.goto('/settings');
  const keyResponse = page.waitForResponse((response) => response.request().method() === 'POST' && response.url().includes('/settings/channel-keys/'));
  await page.getByRole('row').filter({ hasText: 'Shopee' }).getByRole('button', { name: 'Sinh key' }).click();
  expect((await keyResponse).ok()).toBe(true);

  await page.goto('/simulator');
  await page.getByLabel('API key webhook của sàn (header X-API-Key)').fill(api.apiKey);
  const webhookForm = page.locator('form').filter({ hasText: 'Kênh Webhook' });
  const branchSelect = webhookForm.getByRole('combobox').nth(1);
  await branchSelect.click();
  await page.getByText('Chi nhánh E2E', { exact: true }).last().click();
  await page.getByLabel('Mã đơn trên Sàn').fill('SPX-MULTI-SKU-54');
  await page.getByLabel('Tên khách hàng').fill('Khách E2E');
  await page.getByLabel('Số điện thoại').fill('0900000054');
  await page.getByLabel('Địa chỉ giao hàng').fill('Địa chỉ E2E');
  const firstSku = webhookForm.getByRole('combobox').nth(2);
  await firstSku.fill('SKU-E2E-1');
  await page.getByText(/SKU-E2E-1 - Sản phẩm E2E 1/).last().click();
  await page.getByRole('button', { name: 'Thêm dòng sản phẩm' }).click();
  const secondSku = webhookForm.getByRole('combobox').nth(3);
  await secondSku.fill('SKU-E2E-2');
  await page.getByText(/SKU-E2E-2 - Sản phẩm E2E 2/).last().click();

  await page.locator('input[placeholder="SL"]').nth(0).fill('2');
  await page.locator('input[placeholder="SL"]').nth(1).fill('1');
  await page.getByRole('button', { name: /Bắn Webhook mô phỏng/ }).click();

  await expect(page.getByText('Đã nhận webhook và tạo đơn hàng OD-MULTI-SKU-54')).toBeVisible();
  expect(api.webhookRequest()).toMatchObject({
    externalOrderId: 'SPX-MULTI-SKU-54',
    items: [
      { skuId: 'sku-e2e-1', quantity: 2 },
      { skuId: 'sku-e2e-2', quantity: 1 },
    ],
  });
  await expect.poll(api.realtimeReady).toBe(true);
  api.emitOrderCreated();
  await expect(page.getByText('🔔 Có đơn hàng mới!')).toBeVisible();

  await page.goto('/orders');
  await expect(page.getByText('OD-MULTI-SKU-54', { exact: true })).toBeVisible();
});

async function runFlashSale(page: Page) {
  await page.goto('/simulator');
  await page.getByLabel('Chi nhánh kho bán').click();
  await page.getByText('Chi nhánh E2E', { exact: true }).last().click();
  const sku = page.getByLabel('Sản phẩm SKU thử thách');
  await sku.click();
  await page.keyboard.type('SKU-E2E-1');
  await page.getByText(/SKU-E2E-1 - Sản phẩm E2E 1/).click();
  await page.getByLabel('Số đơn đồng thời').fill('50');
  await page.getByLabel('Số lượng mỗi đơn').fill('1');
  await page.getByRole('button', { name: 'Chạy kiểm thử Flash Sale' }).click();
}

test('Flash Sale báo thống kê thành công cho 50 đơn', async ({ page }) => {
  const api = await mockScenarioApi(page);
  await runFlashSale(page);
  await expect(page.getByText('Hoàn tất mô phỏng: 50/50 đơn thành công')).toBeVisible();
  expect(api.simulationRequest()).toMatchObject({ orderCount: 50, quantity: 1, skuId: 'sku-e2e-1' });
});

test('Flash Sale hiển thị mã IV40901 khi tồn kho chặn đơn', async ({ page }) => {
  const api = await mockScenarioApi(page, {
    total: 50,
    successful: 0,
    failed: 50,
    errorCounts: { IV40901: 50 },
    successfulOrderCodes: [],
    durationMs: 12,
  });
  await runFlashSale(page);
  await expect(page.getByText('Hoàn tất mô phỏng: 0/50 đơn thành công')).toBeVisible();
  await expect(page.getByText(/IV40901/)).toBeVisible();
  expect(api.simulationRequest()).toMatchObject({ orderCount: 50, quantity: 1, skuId: 'sku-e2e-1' });
});
