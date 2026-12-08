import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const root = new URL('../miniprogram/', import.meta.url)

function runtime() {
  let activePage
  let role = 'REPORTER'
  const app = { globalData: {} }
  const wx = {
    getStorageSync: key => key === 'token' ? 'test-token' : { role },
    getWindowInfo: () => ({ windowHeight: 700 }),
    hideKeyboard() {},
    hideTabBar() {},
    showTabBar() {},
    pageScrollTo() {},
    stopPullDownRefresh() {},
    switchTab() {},
  }

  function load(file, hook, mocks = {}) {
    let definition
    const source = new URL(file, root)
    const localRequire = createRequire(source)
    runInNewContext(readFileSync(source, 'utf8'), {
      wx,
      getApp: () => app,
      getCurrentPages: () => [activePage],
      setTimeout: callback => { callback(); return 0 },
      clearTimeout() {},
      setInterval() {},
      clearInterval() {},
      require: key => mocks[key] || localRequire(key),
      [hook]: value => { definition = value },
    })
    return {
      ...definition,
      ...definition.methods,
      data: { ...definition.data },
      setData(patch, callback) {
        Object.assign(this.data, patch)
        if (callback) callback()
      },
    }
  }

  function openTab(route, tabReady = true) {
    const page = load(route + '.js', 'Page', {
      '../../utils/request': {
        get: async path => path.startsWith('/orders/my') ? { list: [], total: 0 } : [],
      },
      '../../utils/util': { role: () => role, user: () => ({}) },
    })
    const tab = load('custom-tab-bar/index.js', 'Component')
    activePage = page
    page.route = route
    page.getTabBar = () => tabReady ? tab : undefined
    if (tabReady) tab.lifetimes.attached.call(tab)
    page.onShow()
    if (!tabReady) {
      tabReady = true
      tab.lifetimes.attached.call(tab)
    }
    return { page, tab }
  }

  return { app, load, openTab, setRole: value => { role = value } }
}

test('助手全屏隐藏首页底栏，切回半屏、收起和快速切换可恢复', () => {
  const { load, openTab } = runtime()
  const { page, tab } = openTab('pages/home/home')
  const panel = load('pages/kb/agent-panel.js', 'Component')
  panel.triggerEvent = (name, detail) => {
    assert.equal(name, 'modechange')
    page.onAgentModeChange({ detail })
  }
  panel.lifetimes.attached.call(panel)

  panel.onInputFocus()
  assert.equal(tab.data.visible, false)
  page.onShow()
  assert.equal(tab.data.visible, false)

  panel.toHalf()
  assert.equal(tab.data.visible, true)
  panel.setFull(true)
  panel.minimize()
  assert.equal(tab.data.visible, true)
  panel.restore()
  assert.equal(tab.data.visible, false)
  panel.toHalf()
  assert.equal(tab.data.visible, true)

  const markup = readFileSync(new URL('custom-tab-bar/index.wxml', root), 'utf8')
  assert.match(markup, /<view[^>]+wx:if="{{visible}}"[^>]+class="bar/)
})

test('直接进入报修表单时即使底栏稍后挂载也会隐藏，返回或查看工单时恢复', () => {
  const { app, openTab } = runtime()
  app.globalData.reportView = 'form'
  const { page, tab } = openTab('pages/report/report', false)

  assert.equal(tab.data.visible, false)
  page.goServiceHome()
  assert.equal(tab.data.visible, true)
  page.enterForm()
  assert.equal(tab.data.visible, false)
  page.enterOrders()
  assert.equal(tab.data.visible, true)
  assert.equal(tab.data.tabs[tab.data.selected].text, '报修服务')
})

test('维修工切到工单地图仍显示自己的四个导航入口', () => {
  const { openTab, setRole } = runtime()
  setRole('REPAIRER')
  const { tab } = openTab('pages/worker-map/worker-map')

  assert.equal(tab.data.visible, true)
  assert.equal(tab.data.tabs.length, 4)
  assert.equal(tab.data.tabs[tab.data.selected].text, '工单地图')
})

test('器材记录可留在页面刷新，并保留未提交的填写内容', async () => {
  const { load } = runtime()
  const order = { status: 'PROCESSING' }
  let request = { status: 'PURCHASING', activeOrder: true }
  const page = load('pages/worker-materials/worker-materials.js', 'Page', {
    '../../utils/request': {
      get: async path => {
        if (path.endsWith('/material-requests')) return [request]
        if (path.startsWith('/materials')) return { list: [] }
        return order
      },
    },
  })
  page.onLoad({ id: 36 })
  await page.onShow()
  assert.equal(page.data.requests[0].statusLabel, '采购中')

  page.setData({ quantity: '3', note: '维修草稿' })
  request = { status: 'ISSUED', activeOrder: true }
  await page.onPullDownRefresh()
  assert.equal(page.data.requests[0].statusLabel, '已发放')
  assert.equal(page.data.quantity, '3')
  assert.equal(page.data.note, '维修草稿')
  assert.equal(page.data.refreshing, false)
})
