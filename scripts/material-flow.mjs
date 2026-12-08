// 在本地演示库执行：新建器材和工单，验证缺货采购、入库、发放及并发保护。
import assert from 'node:assert/strict'

const base = process.env.API_BASE || 'http://localhost:8080/api'
const stamp = Date.now().toString(36)

async function request(method, path, token, body) {
  const response = await fetch(base + path, {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: 'Bearer ' + token } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return response.json()
}

async function ok(method, path, token, body) {
  const result = await request(method, path, token, body)
  assert.equal(result.code, 0, path + ' ' + result.message)
  return result.data
}

const login = async jobNo => (await ok('POST', '/auth/login', null, { jobNo, password: '123456' })).token
const [admin, reporter, worker, other] = await Promise.all(
  ['admin1', 'student01', 'worker02', 'worker03'].map(login),
)
const material = await ok('POST', '/materials', admin, { name: '联调灯泡 ' + stamp, unit: '个' })
assert.equal(material.stock, 0)
assert.equal((await request('GET', '/materials', reporter)).code, 40301)
const stocked = await ok('POST', '/materials', admin, { name: '联调灯座 ' + stamp, unit: '个' })
const stockPath = '/materials/' + stocked.id + '/stock-in'
const stockBody = { quantity: 2, operationKey: 'material-flow-' + stamp }
const stockResults = await Promise.all([ok('POST', stockPath, admin, stockBody), ok('POST', stockPath, admin, stockBody)])
assert.deepEqual(stockResults.map(row => row.stock), [2, 2])
assert.equal((await ok('GET', '/materials/' + stocked.id + '/movements', admin)).total, 1)

const order = await ok('POST', '/orders', reporter, {
  campus: 'UNIVERSITY_TOWN', locationDetail: '器材管理联调 ' + stamp, faultType: '水电',
  urgency: 'NORMAL', description: '走廊灯泡不亮，需要更换灯泡',
})
const path = '/orders/' + order.orderId
await ok('POST', path + '/audit', admin, { pass: true })
const candidates = await ok('GET', path + '/eligible-workers', admin)
const candidate = candidates.find(row => row.name === '李国栋' && row.eligible)
assert.ok(candidate, '演示维修工李国栋须可派单')
await ok('POST', path + '/assign', admin, { workerId: candidate.workerId })
await ok('POST', path + '/accept', worker)

const itemPath = path + '/material-requests'
const application = { materialId: material.id, quantity: 1, note: '更换坏灯泡', operationKey: 'worker-' + stamp }
assert.equal((await request('POST', itemPath, other, application)).code, 40301)
const materialRequest = await ok('POST', itemPath, worker, application)
assert.equal((await ok('POST', itemPath, worker, application)).id, materialRequest.id)
assert.equal((await request('POST', itemPath, worker, { ...application, operationKey: 'other-' + stamp })).code, 40901)
const adminRequests = await ok('GET', '/material-requests?orderId=' + order.orderId, admin)
assert.deepEqual(adminRequests.list.map(row => row.id), [materialRequest.id])
assert.equal(adminRequests.list[0].activeOrder, true)
const actionPath = '/material-requests/' + materialRequest.id + '/actions'
const action = (action, version, token = admin, purchaseQuantity) =>
  request('POST', actionPath, token, { action, version, purchaseQuantity })
assert.equal((await action('ISSUE', 0)).code, 40901)
assert.equal((await action('PURCHASE', 0, worker, 1)).code, 40301)
assert.equal((await action('PURCHASE', 0, admin, 2)).code, 40901)
const purchase = await action('PURCHASE', 0, admin, 1)
assert.equal(purchase.code, 0)
assert.equal(purchase.data.purchaseQuantity, 1)
assert.equal(purchase.data.status, 'PURCHASING')
assert.equal((await action('CANCEL', 1)).code, 40901)

const receive = await Promise.all([action('RECEIVE', 1), action('RECEIVE', 1)])
assert.deepEqual(receive.map(result => result.code).sort(), [0, 40901])
assert.equal(receive.find(result => result.code === 0).data.status, 'REQUESTED')
assert.equal(receive.find(result => result.code === 0).data.purchaseQuantity, null)
const issue = await Promise.all([action('ISSUE', 2), action('ISSUE', 2)])
assert.deepEqual(issue.map(result => result.code).sort(), [0, 40901])
assert.equal(issue.find(result => result.code === 0).data.status, 'ISSUED')
assert.equal((await ok('POST', itemPath, worker, application)).id, materialRequest.id)

const workerRequests = await ok('GET', itemPath, worker)
assert.equal(workerRequests[0].status, 'ISSUED')
const { list } = await ok('GET', '/materials/' + material.id + '/movements', admin)
assert.deepEqual(list.map(row => [row.kind, row.quantity, row.balanceAfter]), [
  ['ISSUE', 1, 0],
  ['PURCHASE_IN', 1, 1],
])
const previous = await ok('POST', itemPath, admin, { materialId: stocked.id, quantity: 1, operationKey: 'prior-' + stamp })
await ok('POST', path + '/transfer', worker, { reason: '验证重新派单后的器材申请' })
await ok('POST', path + '/assign', admin, { workerId: candidate.workerId })
await ok('POST', path + '/accept', worker)
const previousPath = '/material-requests/' + previous.id + '/actions'
assert.equal((await request('POST', previousPath, admin, { action: 'ISSUE', version: 0 })).code, 40901)
assert.equal((await ok('POST', previousPath, admin, { action: 'CANCEL', version: 0 })).status, 'CANCELLED')
const unissued = await ok('POST', itemPath, admin, { materialId: stocked.id, quantity: 1, operationKey: 'current-' + stamp })
await ok('POST', path + '/finish', worker, {
  summary: '更换灯泡并重新通电检查，照明恢复正常',
  finishImageUrls: ['/uploads/material-demo.jpg'],
  parts: [{ partName: material.name, quantity: 1 }],
})
const detail = await ok('GET', path, admin)
assert.equal(detail.parts[0].partName, material.name)
const afterFinish = await ok('GET', '/materials/' + material.id + '/movements', admin)
assert.equal(afterFinish.total, 2, '记录实际使用时不会再次扣减库存')
const stalePath = '/material-requests/' + unissued.id + '/actions'
assert.equal((await request('POST', stalePath, admin, { action: 'ISSUE', version: 0 })).code, 40901)
assert.equal((await ok('POST', stalePath, admin, { action: 'CANCEL', version: 0 })).status, 'CANCELLED')
console.log('器材联调通过：权限、缺货采购、补货重试、并发到货和发放、重新派单及完工后的申请隔离、库存流水。')
