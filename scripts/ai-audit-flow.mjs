import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { setTimeout as delay } from 'node:timers/promises'

const apiBase = process.env.API_BASE || 'http://127.0.0.1:18081/api'
const modelBase = 'http://127.0.0.1:19091'
const fake = {
  pass: '校园照明损坏，走廊灯管连续闪烁后熄灭',
  reject: '帮我买一张明天下午去广州的高铁票',
  review: '楼梯间经常听见声音，暂时无法确认原因',
  invalid: '卫生间门把手松动，需要检查螺丝',
  race: '教学楼通道照明故障，延迟回写验证',
}

if (process.argv[2] === 'mock') {
  startMockModel()
} else {
  await verifyFlow(process.argv[2] === 'fallback')
}

function startMockModel() {
  const calls = { race: 'waiting' }
  const server = createServer(async (req, res) => {
    res.setHeader('Content-Type', 'application/json')
    if (req.method === 'GET' && req.url === '/fixture') {
      return res.end(JSON.stringify(calls))
    }
    if (req.method !== 'POST' || req.url !== '/v1/chat/completions') {
      res.statusCode = 404
      return res.end('{}')
    }

    const chunks = []
    for await (const chunk of req) chunks.push(chunk)
    const body = JSON.parse(Buffer.concat(chunks).toString())
    const text = body.messages.find(message => message.role === 'user')?.content || ''
    let content = text.includes(fake.pass) || text.includes(fake.race)
      ? '{"category":"REPAIR","confidence":0.99}'
      : '{"category":"INSUFFICIENT","confidence":0.1}'
    if (text.includes(fake.reject)) content = '{"category":"OUT_OF_SCOPE","confidence":0.99}'
    if (text.includes(fake.review)) content = '{"category":"REPAIR","confidence":0.61}'
    if (text.includes(fake.invalid)) content = '无法输出结构化结果'
    if (text.includes(fake.race)) {
      calls.race = 'started'
      await delay(2500)
      calls.race = 'replied'
    }
    res.end(JSON.stringify({
      id: 'chatcmpl-audit-fixture', object: 'chat.completion', created: 0, model: body.model,
      choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
      usage: { prompt_tokens: 1, completion_tokens: 1, total_tokens: 2 },
    }))
  })
  server.listen(19091, '127.0.0.1', () => console.log('本地模拟模型已就绪'))
}

async function api(method, path, token, body) {
  const response = await fetch(apiBase + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token && { Authorization: 'Bearer ' + token }) },
    body: body == null ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(10000),
  })
  const json = await response.json()
  assert.equal(json.code, 0, `${method} ${path}: ${json.message}`)
  return json.data
}

async function eventually(read, predicate) {
  const deadline = Date.now() + 20000
  while (Date.now() < deadline) {
    const value = await read()
    if (predicate(value)) return value
    await delay(150)
  }
  assert.fail('等待审核结果超时')
}

async function verifyFlow(fallback) {
  const login = async jobNo => (await api('POST', '/auth/login', null, { jobNo, password: '123456' })).token
  const [reporter, admin] = await Promise.all([login('student01'), login('admin1')])
  const prefix = 'AI 审核联调 ' + Date.now()
  const form = (description, suffix, urgency = 'NORMAL') => ({
    campus: 'UNIVERSITY_TOWN', locationDetail: prefix + ' ' + suffix, faultType: '水电', urgency, description,
  })
  const submit = async (...args) => (await api('POST', '/orders', reporter, form(...args))).orderId
  const detail = id => api('GET', '/orders/' + id, admin)
  const logs = id => api('GET', '/orders/' + id + '/logs', admin)
  const decision = id => eventually(() => detail(id), row => row.aiAuditDecision && row.aiAuditDecision !== 'QUEUED')
  const fixture = () => fetch(modelBase + '/fixture').then(res => res.json())

  if (fallback) {
    const id = await submit(fake.pass, '模型未配置')
    const row = await decision(id)
    assert.equal(row.aiAuditDecision, 'REVIEW')
    assert.equal(row.status, 'PENDING_AUDIT')
    assert.match(row.aiAuditReason, /模型未配置或暂时不可用/)
    console.log('通过 模型不可用时转人工')
    return
  }

  const passed = await submit(fake.pass, '自动通过')
  const pass = await decision(passed)
  assert.deepEqual([pass.aiAuditDecision, pass.status, pass.dispatchState], ['APPROVED', 'PENDING', 'POOL'])
  assert.equal((await logs(passed)).filter(row => row.action === '审核通过' && row.operatorRole === 'SYSTEM').length, 1)
  const reporterView = await api('GET', '/orders/' + passed, reporter)
  assert.equal(reporterView.aiAuditDecision == null, true)
  console.log('通过 自动通过进入待派单池并留下系统审核时间线')

  const rejected = await submit(fake.reject, '自动驳回')
  const reject = await decision(rejected)
  assert.deepEqual([reject.aiAuditDecision, reject.status], ['REJECTED', 'REJECTED'])
  assert.match((await logs(rejected)).at(-1).remark, /维修.*重报/)
  const { list: notifications } = await api('GET', '/notifications', reporter)
  assert.ok(notifications.some(row => row.bizId === passed && row.type === 'AUDIT_PASS'))
  assert.ok(notifications.some(row => row.bizId === rejected && row.type === 'AUDIT_REJECT' && /补充故障/.test(row.content)))
  await api('POST', `/orders/${rejected}/resubmit`, reporter, form(fake.pass, '补充重报'))
  const resubmitted = await detail(rejected)
  assert.deepEqual([resubmitted.aiAuditDecision, resubmitted.status], ['REVIEW', 'PENDING_AUDIT'])
  await api('POST', `/orders/${rejected}/audit`, admin, { pass: true })
  assert.equal((await detail(rejected)).status, 'PENDING')
  console.log('通过 自动驳回、补充重报、人工通过')

  const manual = await submit(fake.review, '低分存疑')
  const invalid = await submit(fake.invalid, '模型输出异常')
  for (const id of [manual, invalid]) {
    const row = await decision(id)
    assert.deepEqual([row.aiAuditDecision, row.status], ['REVIEW', 'PENDING_AUDIT'])
  }
  const reviewList = await api('GET', '/orders?status=PENDING_AUDIT&aiAuditDecision=REVIEW&pageSize=50', admin)
  assert.ok(reviewList.list.some(row => row.id === manual))
  console.log('通过 低分和模型格式异常进入可筛选的人工队列')

  const urgent = await submit('走廊配电箱冒烟，已疏散附近人员', '安全风险')
  assert.match((await decision(urgent)).aiAuditReason, /安全风险/)
  const duplicate = await submit(fake.pass, '自动通过')
  assert.match((await decision(duplicate)).aiAuditReason, /重复报修/)
  console.log('通过 安全风险和同位置同类报修交给人工')

  const race = await submit(fake.race, '并发人工审核')
  await eventually(fixture, state => state.race === 'started')
  await api('POST', `/orders/${race}/audit`, admin, { pass: false, reason: '人工复核时确认已另行处理' })
  await eventually(fixture, state => state.race === 'replied')
  await delay(450)
  const final = await detail(race)
  assert.equal(final.status, 'REJECTED')
  assert.equal(final.aiAuditDecision == null, true)
  const timeline = await logs(race)
  assert.deepEqual(timeline.map(row => row.action), ['提交', '驳回'])
  assert.equal(timeline.at(-1).operatorRole, 'ADMIN')
  console.log('通过 人工先审核后，迟到的 AI 结果无法覆盖')
}
