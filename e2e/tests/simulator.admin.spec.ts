import { expect, test, type APIRequestContext, type Page } from '@playwright/test'

const OWNER = { email: 'owner.a@oism.vn', password: 'Oism@12345' }
const CASHIER = { email: 'cashier.a@oism.vn', password: 'Oism@12345' }
const API_URL = process.env.E2E_API_URL ?? 'http://localhost:8080'

async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('Email hoặc số điện thoại').fill(OWNER.email)
  await page.getByLabel('Mật khẩu').fill(OWNER.password)
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page.getByRole('heading', { name: 'Tổng quan Dashboard' })).toBeVisible()
}

async function getApiContext(request: APIRequestContext) {
  const response = await request.post(API_URL + '/api/v1/auth/login', {
    data: { identifier: CASHIER.email, password: CASHIER.password },
  })
  expect(response.ok()).toBeTruthy()
  const { accessToken } = await response.json()
  const headers = { Authorization: 'Bearer ' + accessToken }
  const me = await request.get(API_URL + '/api/v1/me', { headers })
  expect(me.ok()).toBeTruthy()
  const { branchId } = await me.json()
  const branchesResponse = await request.get(API_URL + '/api/v1/branches', { headers })
  expect(branchesResponse.ok()).toBeTruthy()
  const branches = await branchesResponse.json()
  const branchName = branches.find((branch: { id: string }) => branch.id === branchId)?.name
  expect(branchName, 'Không tìm thấy chi nhánh của cashier dữ liệu mẫu').toBeTruthy()
  return { accessToken, branchId, branchName: branchName as string }
}

async function availableStock(request: APIRequestContext, accessToken: string, branchId: string, code: string) {
  const query = new URLSearchParams({ keyword: code, status: 'ACTIVE', branchId, size: '20' })
  const response = await request.get(API_URL + '/api/v1/skus?' + query, {
    headers: { Authorization: 'Bearer ' + accessToken },
  })
  expect(response.ok()).toBeTruthy()
  const { content } = await response.json()
  const sku = content.find((item: { code: string }) => item.code === code)
  expect(sku, 'Không tìm thấy SKU ' + code + ' tại chi nhánh dữ liệu mẫu').toBeTruthy()
  return sku.available as number
}

async function issueShopeeKey(page: Page) {
  await page.goto('/settings')
  const row = page.getByRole('row').filter({ hasText: 'Shopee' })
  if (await row.getByRole('button', { name: 'Sinh key' }).count()) {
    await row.getByRole('button', { name: 'Sinh key' }).click()
  } else {
    await row.getByRole('button', { name: 'Sinh lại key' }).click()
    await page.getByRole('button', { name: 'Sinh key mới' }).click()
  }
  const notice = page.getByRole('alert').filter({ hasText: 'Key mới cho Shopee' })
  await expect(notice).toBeVisible()
  return (await notice.locator('code').innerText()).trim()
}

async function selectBranch(page: Page, label: string, branchName: string) {
  await page.getByLabel(label).click()
  await page.getByRole('option').filter({ hasText: branchName }).last().click()
}

async function selectSku(page: Page, form: ReturnType<Page['locator']>, index: number, code: string) {
  await form.getByRole('combobox').nth(index).fill(code)
  await page.getByRole('option').filter({ hasText: code }).last().click()
}

test.describe('Admin Simulator trên Docker Compose', () => {
  test('tạo key, nhận webhook đa SKU, báo đơn mới và hủy đơn hoàn tồn', async ({ page, request }) => {
    const api = await getApiContext(request)
    const stockBefore = {
      'POLO-S': await availableStock(request, api.accessToken, api.branchId, 'POLO-S'),
      'POLO-M': await availableStock(request, api.accessToken, api.branchId, 'POLO-M'),
    }
    await login(page)
    const apiKey = await issueShopeeKey(page)
    const externalOrderId = 'JC54-' + Date.now()

    await page.goto('/simulator')
    const form = page.locator('form').filter({ hasText: 'Kênh Webhook' })
    await form.getByLabel('Mã đơn trên Sàn').fill(externalOrderId)
    await form.getByLabel(/API key webhook của sàn/).fill(apiKey)
    await selectBranch(page, 'Chi nhánh kho xuất', api.branchName)
    await selectSku(page, form, 2, 'POLO-S')
    await form.getByRole('button', { name: 'Thêm dòng sản phẩm' }).click()
    await selectSku(page, form, 3, 'POLO-M')
    await form.locator('input[placeholder="SL"]').nth(0).fill('1')
    await form.locator('input[placeholder="SL"]').nth(1).fill('1')
    await form.getByRole('button', { name: 'Bắn Webhook mô phỏng' }).click()

    const createdNotice = page.getByText(/Đã nhận webhook và tạo đơn hàng/).last()
    await expect(createdNotice).toBeVisible()
    const orderCode = (await createdNotice.innerText()).replace(/.*tạo đơn hàng\s*/i, '').trim()
    expect(orderCode).not.toBe('')
    await expect(page.getByText(/Có đơn hàng mới/)).toBeVisible()
    await expect.poll(() => availableStock(request, api.accessToken, api.branchId, 'POLO-S')).toBe(stockBefore['POLO-S'] - 1)
    await expect.poll(() => availableStock(request, api.accessToken, api.branchId, 'POLO-M')).toBe(stockBefore['POLO-M'] - 1)

    await page.goto('/orders')
    await expect(page.getByText(orderCode, { exact: true })).toBeVisible()
    await page.goto('/simulator')
    await page.getByText('Giả lập sự kiện hủy đơn', { exact: true }).click()
    await page.getByLabel('Đơn hàng sàn cần hủy').click()
    await page.getByRole('option').filter({ hasText: externalOrderId }).click()
    await page.getByLabel('Lý do hủy từ sàn').fill('JC-54: webhook yêu cầu hủy và hoàn tồn')
    await page.getByRole('button', { name: 'Thực thi giả lập hủy đơn' }).click()
    await expect(page.getByText('Đã giả lập hủy đơn ' + orderCode + ' thành công', { exact: true })).toBeVisible()
    await expect.poll(() => availableStock(request, api.accessToken, api.branchId, 'POLO-S')).toBe(stockBefore['POLO-S'])
    await expect.poll(() => availableStock(request, api.accessToken, api.branchId, 'POLO-M')).toBe(stockBefore['POLO-M'])
  })

  test('Flash Sale chạy thành công trên Simulator', async ({ page, request }) => {
    const api = await getApiContext(request)
    await login(page)
    await page.goto('/simulator')
    const form = page.locator('form').first()
    await selectBranch(page, 'Chi nhánh kho bán', api.branchName)
    await selectSku(page, form, 2, 'POLO-M')
    await page.getByLabel('Số đơn đồng thời').fill('1')
    await page.getByLabel('Số lượng mỗi đơn').fill('1')
    await page.getByRole('button', { name: 'Chạy kiểm thử Flash Sale' }).click()
    await expect(page.getByText('Hoàn tất mô phỏng: 1/1 đơn thành công')).toBeVisible()
  })

  test('Flash Sale bị chặn bởi tồn kho và trả mã IV40901', async ({ page, request }) => {
    const api = await getApiContext(request)
    const available = await availableStock(request, api.accessToken, api.branchId, 'POLO-S')
    expect(available).toBeLessThan(50)

    await login(page)
    await page.goto('/simulator')
    const form = page.locator('form').first()
    await selectBranch(page, 'Chi nhánh kho bán', api.branchName)
    await selectSku(page, form, 2, 'POLO-S')
    await page.getByLabel('Số đơn đồng thời').fill('1')
    await page.getByLabel('Số lượng mỗi đơn').fill(String(available + 1))
    await page.getByRole('button', { name: 'Chạy kiểm thử Flash Sale' }).click()
    await expect(page.getByText(/IV40901/)).toBeVisible()
  })
})
