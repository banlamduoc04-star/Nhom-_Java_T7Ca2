// Đợi hệ thống Docker Compose sẵn sàng cho E2E: API khỏe, dữ liệu mẫu đã nạp xong, hai giao diện trả về trang.
// DemoDataSeeder là ApplicationRunner nên /actuator/health có thể UP trước khi nạp xong -> kiểm tra thêm dữ liệu thật.
const api = process.env.E2E_API_URL ?? 'http://localhost:8080'
const admin = process.env.E2E_ADMIN_URL ?? 'http://localhost:3000'
const pos = process.env.E2E_POS_URL ?? 'http://localhost:3001'
const deadline = Date.now() + Number(process.env.E2E_WAIT_SECONDS ?? 300) * 1000
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function until(label, probe) {
  let last = ''
  while (Date.now() < deadline) {
    try {
      const result = await probe()
      if (result === true) {
        console.log(`OK   ${label}`)
        return
      }
      last = result
    } catch (e) {
      last = e.message
    }
    await sleep(2000)
  }
  console.error(`FAIL ${label}: ${last}`)
  process.exit(1)
}

await until('API /actuator/health', async () => {
  const r = await fetch(`${api}/actuator/health`)
  return r.ok || `HTTP ${r.status}`
})

let token = null
let branchId = null
await until('Đăng nhập cashier.a@oism.vn (dữ liệu mẫu)', async () => {
  const r = await fetch(`${api}/api/v1/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ identifier: 'cashier.a@oism.vn', password: 'Oism@12345' }),
  })
  if (!r.ok) return `HTTP ${r.status} (OISM_SEED_ENABLED=true chưa nạp xong?)`
  token = (await r.json()).accessToken
  const me = await fetch(`${api}/api/v1/me`, { headers: { Authorization: `Bearer ${token}` } })
  branchId = (await me.json()).branchId
  return true
})

await until('Dữ liệu mẫu: POLO-S còn hàng ở chi nhánh của cashier.a', async () => {
  const r = await fetch(`${api}/api/v1/skus?keyword=POLO-S&status=ACTIVE&branchId=${branchId}&size=12`, {
    headers: { Authorization: `Bearer ${token}` },
  })
  if (!r.ok) return `HTTP ${r.status}`
  const items = (await r.json()).content ?? []
  const polo = items.find((s) => s.code === 'POLO-S')
  return (polo && polo.available >= 20) || `chưa thấy POLO-S đủ tồn (${items.length} kết quả)`
})

for (const [label, url] of [['Admin', admin], ['POS', pos]]) {
  await until(`${label} ${url}`, async () => {
    const r = await fetch(url)
    return r.ok || `HTTP ${r.status}`
  })
}
