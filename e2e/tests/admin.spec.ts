import { expect, test } from '@playwright/test'

/** Tài khoản dữ liệu mẫu (OISM_SEED_ENABLED=true), xem docs/huong-dan/huong-dan-chay-du-an.md mục 3.2. */
const OWNER = { email: 'owner.a@oism.vn', password: 'Oism@12345' }

async function login(page: import('@playwright/test').Page, email: string, password: string) {
  await page.goto('/login')
  await page.getByLabel('Email hoặc số điện thoại').fill(email)
  await page.getByLabel('Mật khẩu').fill(password)
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
}

test.describe('OISM Admin', () => {
  test('Owner đăng nhập, thấy dashboard và danh sách sản phẩm mẫu', async ({ page }) => {
    await login(page, OWNER.email, OWNER.password)
    await expect(page.getByRole('heading', { name: 'Tổng quan Dashboard' })).toBeVisible()

    await page.goto('/products')
    await expect(page.getByText('Ao Polo Nam').first()).toBeVisible()
  })

  test('Sai mật khẩu hiện lỗi và không vào được trang quản trị', async ({ page }) => {
    await login(page, OWNER.email, 'sai-mat-khau-123')
    await expect(page.getByRole('alert').first()).toBeVisible()
    await expect(page).toHaveURL(/\/login/)
  })

  test('Chưa đăng nhập vào trang quản trị bị chuyển về đăng nhập', async ({ page }) => {
    await page.goto('/orders')
    await expect(page).toHaveURL(/\/login/)
  })

  test('Đăng ký cửa hàng mới tự đăng nhập và cô lập dữ liệu với cửa hàng mẫu', async ({ page }) => {
    const unique = `${Date.now()}${Math.floor(Math.random() * 1000)}`
    await page.goto('/register')
    await page.getByLabel('Tên cửa hàng').fill(`Shop E2E ${unique}`)
    await page.getByLabel('Họ tên chủ cửa hàng').fill('Chu Shop E2E')
    await page.getByLabel('Email', { exact: true }).fill(`e2e.${unique}@oism.vn`)
    await page.getByLabel('Mật khẩu (8–72 ký tự)').fill('E2e@12345678')
    await page.getByRole('button', { name: 'Tạo cửa hàng' }).click()

    await expect(page.getByRole('heading', { name: 'Tổng quan Dashboard' })).toBeVisible()

    // NFR-TENANT-01: cửa hàng mới không thấy sản phẩm của cửa hàng mẫu
    await page.goto('/products')
    await expect(page.getByText('Ao Polo Nam')).toHaveCount(0)
  })
})
