// Chạy mọi Postman collection trong thư mục postman/ bằng Newman (dùng cho CI và chạy tay).
//   node scripts/run-newman.mjs            -> chạy tất cả *.postman_collection.json
//   node scripts/run-newman.mjs OISM_CI    -> chỉ chạy collection có tên bắt đầu bằng OISM_CI
// Environment đi kèm: <tên>.postman_environment.json cùng thư mục (nếu có).
// Biến baseUrl lấy từ E2E_API_URL (mặc định http://localhost:8080). Báo cáo JUnit: reports/newman-<tên>.xml.
import { existsSync, mkdirSync, readdirSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import newman from 'newman'

const here = path.dirname(fileURLToPath(import.meta.url))
const postmanDir = path.resolve(here, '..', '..', 'postman')
const reportsDir = path.resolve(here, '..', 'reports')
const baseUrl = process.env.E2E_API_URL ?? 'http://localhost:8080'
const filter = process.argv[2]

const suffix = '.postman_collection.json'
const collections = readdirSync(postmanDir)
  .filter((f) => f.endsWith(suffix) && (!filter || f.startsWith(filter)))
  .sort()

if (collections.length === 0) {
  console.error(`Không tìm thấy collection nào trong ${postmanDir}`)
  process.exit(1)
}
mkdirSync(reportsDir, { recursive: true })

function run(file) {
  const name = file.slice(0, -suffix.length)
  const envFile = path.join(postmanDir, `${name}.postman_environment.json`)
  return new Promise((resolve, reject) => {
    newman.run(
      {
        collection: path.join(postmanDir, file),
        environment: existsSync(envFile) ? envFile : undefined,
        envVar: [{ key: 'baseUrl', value: baseUrl }],
        reporters: ['cli', 'junit'],
        reporter: { junit: { export: path.join(reportsDir, `newman-${name}.xml`) } },
        timeoutRequest: 30000,
      },
      (err, summary) => {
        if (err) return reject(err)
        const failures = summary.run.failures.length
        console.log(`\n[${name}] requests=${summary.run.stats.requests.total} assertions=${summary.run.stats.assertions.total} failed=${failures}`)
        resolve(failures)
      },
    )
  })
}

let failed = 0
for (const file of collections) {
  failed += await run(file)
}
process.exit(failed === 0 ? 0 : 1)
