import { expect, test, type Page } from '@playwright/test'

/** Tài khoản dữ liệu mẫu (OISM_SEED_ENABLED=true). Cashier gán chi nhánh chính, Staff không dùng POS. */
const CASHIER = { email: 'cashier.a@oism.vn', password: 'Oism@12345' }
const STAFF = { email: 'staff.a@oism.vn', password: 'Oism@12345' }

async function login(page: Page, email: string, password: string) {
  await page.addInitScript(() => {
    // Hộp thoại in không có ý nghĩa khi chạy tự động; đếm số lần gọi thay vì mở
    ;(window as unknown as { __printCount: number }).__printCount = 0
    window.print = () => {
      ;(window as unknown as { __printCount: number }).__printCount += 1
    }
  })
  await page.goto('/')
  await page.getByLabel('Email hoặc số điện thoại').fill(email)
  await page.getByLabel('Mật khẩu').fill(password)
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
}

/** Tìm SKU rồi đưa vào giỏ: 1 kết quả thì tự thêm, nhiều kết quả thì chọn dòng khớp. */
async function addSku(page: Page, code: string) {
  const search = page.getByLabel('Tìm sản phẩm')
  await search.fill(code)
  await page.getByRole('button', { name: 'Tìm', exact: true }).click()
  const line = page.locator('.cart-line')
  const choice = page.locator('button.product', { hasText: code }).first()
  await expect(line.or(choice).first()).toBeVisible()
  if ((await line.count()) === 0) {
    await choice.click()
  }
  await expect(line).toHaveCount(1)
  await expect(page.locator('.cart-info')).toContainText(code)
}

test.describe('OISM POS', () => {
  test('Cashier bán hàng tiền mặt: tìm SKU, thanh toán, hiện hóa đơn và tự gọi in', async ({ page }) => {
    await login(page, CASHIER.email, CASHIER.password)
    await expect(page.getByLabel('Tìm sản phẩm')).toBeVisible()

    await addSku(page, 'POLO-S')
    await page.getByRole('button', { name: 'Tăng' }).click()
    await expect(page.getByRole('spinbutton', { name: 'Số lượng POLO-S' })).toHaveValue('2')

    await page.getByRole('button', { name: /Thanh toán \(F9\)/ }).click()
    const pay = page.getByRole('dialog', { name: 'Thanh toán đơn hàng' })
    await expect(pay).toBeVisible()
    await pay.getByRole('button', { name: 'Đúng tiền' }).click()
    await pay.getByRole('button', { name: /Xác nhận & In bill/ }).click()

    const receipt = page.getByRole('dialog', { name: 'Hóa đơn thanh toán' })
    await expect(receipt).toBeVisible()
    await expect(receipt).toContainText('Mã đơn:')
    await expect(receipt).toContainText('Tiền mặt')
    // FR-POS-03: tự mở hộp thoại in sau khi hóa đơn hiện
    await expect.poll(() => page.evaluate(() => (window as unknown as { __printCount: number }).__printCount)).toBeGreaterThan(0)

    await receipt.getByRole('button', { name: /Đơn mới/ }).click()
    await expect(page.locator('.cart-line')).toHaveCount(0)
  })

  test('Phím tắt: F2 vào ô tìm, F9 mở thanh toán, Esc đóng hộp thoại', async ({ page, isMobile }) => {
    test.skip(isMobile === true, 'Phím tắt dành cho máy tính có bàn phím')
    await login(page, CASHIER.email, CASHIER.password)
    await addSku(page, 'POLO-M')

    await page.keyboard.press('F9')
    await expect(page.getByRole('dialog', { name: 'Thanh toán đơn hàng' })).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(page.getByRole('dialog', { name: 'Thanh toán đơn hàng' })).toHaveCount(0)

    await page.keyboard.press('F2')
    await expect(page.getByLabel('Tìm sản phẩm')).toBeFocused()
  })

  test('Không cho nhập số lượng vượt tồn khả dụng (FR-POS-02)', async ({ page }) => {
    await login(page, CASHIER.email, CASHIER.password)
    await addSku(page, 'POLO-L')

    const quantity = page.getByRole('spinbutton', { name: 'Số lượng POLO-L' })
    await quantity.fill('99999')
    await quantity.blur()
    await expect(page.getByRole('alert').first()).toBeVisible()
    await expect(quantity).not.toHaveValue('99999')
  })

  test('Nhân viên (Staff) không dùng được POS', async ({ page }) => {
    await login(page, STAFF.email, STAFF.password)
    await expect(page.getByRole('alert')).toContainText('không dùng POS')
    await expect(page.getByLabel('Tìm sản phẩm')).toHaveCount(0)
  })

  test('Sai mật khẩu hiện thông báo lỗi', async ({ page }) => {
    await login(page, CASHIER.email, 'sai-mat-khau-123')
    await expect(page.getByRole('alert')).toBeVisible()
    await expect(page.getByLabel('Tìm sản phẩm')).toHaveCount(0)
  })
})
