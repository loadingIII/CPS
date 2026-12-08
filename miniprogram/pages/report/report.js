const { get, post, upload, BASE } = require('../../utils/request')
const { STATUS_LABEL, STATUS_TAG } = require('../../utils/util')
const { syncTabBar } = require('../../utils/tab-bar')

const ORDER_TABS = [
  { value: '', label: '全部' },
  { value: 'PENDING_AUDIT', label: '待审核' },
  { value: 'PENDING', label: '待处理' },
  { value: 'PROCESSING', label: '处理中' },
  { value: 'COMPLETED', label: '待评价' },
  { value: 'EVALUATED', label: '已评价' },
  { value: 'REJECTED', label: '已驳回' },
]

Page({
  data: {
    BASE,
    serviceView: 'home',
    campusList: [],
    campusIndex: 0,
    campusCode: '',
    campusName: '',
    campusAddress: '',
    locationDetail: '',
    skillNames: [],
    mapPick: null,
    faultType: '',
    urgency: 'NORMAL',
    desc: '',
    images: [],
    submitting: false,
    aiSuggestion: null,
    aiLoading: false,
    aiUsed: false,
    aiConfidence: '',
    sourceKbId: null,
    orderTabs: ORDER_TABS,
    STATUS_LABEL,
    STATUS_TAG,
    orderStatus: '',
    orderList: [],
    orderPage: 1,
    orderTotal: 0,
    ordersLoading: false,
    ordersError: false,
  },

  onShow() {
    const app = getApp()
    // 默认落在「我要报修 / 我的报修」两个入口；从首页快捷报修进来才直接打开表单
    let requestedView = app.globalData.reportView || this.data.serviceView || 'home'
    app.globalData.reportView = ''
    const homeFaultType = app.globalData.homeFaultType || ''
    if (homeFaultType) app.globalData.homeFaultType = ''
    if (homeFaultType) requestedView = 'form'
    // 从知识库「未解决去报修」进入：记录来源文章，提交时带给后端
    let sourceKbId = app.globalData.reportSourceKbId || ''
    if (sourceKbId) app.globalData.reportSourceKbId = ''
    if (sourceKbId) requestedView = 'form'
    this.setServiceView(requestedView, {
      faultType: homeFaultType || this.data.faultType,
      sourceKbId: sourceKbId || this.data.sourceKbId || null,
    })
    this.loadBase()
    if (requestedView === 'orders') this.reloadOrders()
    else if (requestedView === 'home') this.loadOrderSummary()
  },

  setServiceView(serviceView, patch = {}) {
    const changed = this.data.serviceView !== serviceView
    this.setData({ ...patch, serviceView }, () => {
      if (changed) wx.pageScrollTo({ scrollTop: 0, duration: 0 })
    })
    syncTabBar(this, serviceView !== 'form')
  },

  onPullDownRefresh() {
    const view = this.data.serviceView
    let task
    if (view === 'orders') task = this.reloadOrders()
    else if (view === 'home') task = Promise.all([this.loadBase(), this.loadOrderSummary()])
    else task = this.loadBase()
    Promise.resolve(task).finally(() => wx.stopPullDownRefresh())
  },

  onReachBottom() {
    if (this.data.serviceView !== 'orders' || this.data.ordersLoading) return
    if (this.data.orderList.length < this.data.orderTotal) {
      this.loadOrders(this.data.orderPage + 1)
    }
  },

  /** 进入报修表单 */
  enterForm() {
    this.setServiceView('form')
    this.loadBase()
  },

  /** 进入我的报修列表 */
  enterOrders() {
    this.setServiceView('orders')
    this.reloadOrders()
  },

  /** 回到两个入口的首页 */
  goServiceHome() {
    this.setServiceView('home')
    this.loadOrderSummary()
  },

  /** 入口页展示工单总数（失败静默，不阻断页面） */
  async loadOrderSummary() {
    try {
      const d = await get('/orders/my?page=1&pageSize=1')
      this.setData({ orderTotal: d.total || 0 })
    } catch (e) { /* 静默 */ }
  },

  onOrderStatus(e) {
    const orderStatus = e.currentTarget.dataset.value
    this.setData({ orderStatus }, () => this.reloadOrders())
  },

  reloadOrders() {
    const requestId = (this._ordersRequestId || 0) + 1
    this._ordersRequestId = requestId
    this.setData({
      orderPage: 1,
      orderList: [],
      orderTotal: 0,
      ordersLoading: true,
      ordersError: false,
    })
    return this.loadOrders(1, requestId)
  },

  async loadOrders(page, requestId) {
    if (!requestId && this.data.ordersLoading) return
    const currentRequest = requestId || ((this._ordersRequestId || 0) + 1)
    this._ordersRequestId = currentRequest
    const status = this.data.orderStatus
    this.setData({ ordersLoading: true, ordersError: false })
    try {
      const result = await get(`/orders/my?page=${page}&pageSize=10${status ? '&status=' + status : ''}`)
      if (currentRequest !== this._ordersRequestId) return
      const nextList = page === 1 ? (result.list || []) : this.data.orderList.concat(result.list || [])
      this.setData({
        orderList: nextList,
        orderPage: page,
        orderTotal: result.total || 0,
      })
    } catch (e) {
      if (currentRequest === this._ordersRequestId) this.setData({ ordersError: true })
    } finally {
      if (currentRequest === this._ordersRequestId) this.setData({ ordersLoading: false })
    }
  },

  goOrderDetail(e) {
    wx.navigateTo({ url: '/pages/order-detail/order-detail?id=' + e.currentTarget.dataset.id })
  },

  /** 校区为唯一受控选项（后端枚举），其余位置由报修人自由填写；默认带出资料里的所属校区 */
  async loadBase() {
    if (this.data.campusList.length) return
    const [campuses, skills] = await Promise.all([get('/campuses'), get('/skills')])
    const user = wx.getStorageSync('user') || {}
    let idx = campuses.findIndex(c => c.code === user.campus)
    if (idx < 0) idx = 0
    const first = campuses[idx] || null
    this.setData({
      campusList: campuses,
      campusIndex: idx,
      campusCode: first ? first.code : '',
      campusName: first ? first.name : '',
      campusAddress: first ? (first.address || '') : '',
      skillNames: skills.map(s => s.name),
    })
  },

  onCampusChange(e) {
    const i = Number(e.detail.value)
    const c = this.data.campusList[i]
    if (c) this.setData({ campusIndex: i, campusCode: c.code, campusName: c.name, campusAddress: c.address || '' })
  },

  onLocationDetail(e) {
    this.setData({ locationDetail: e.detail.value })
  },

  onFaultType(e) {
    this.setData({ faultType: this.data.skillNames[e.detail.value] })
  },

  /** 地图选点补充定位（选填，wx.chooseLocation 内置选点地图） */
  chooseMapPoint() {
    wx.chooseLocation({
      success: res => {
        if (!res.latitude || !res.longitude) return
        this.setData({
          mapPick: {
            name: res.name || res.address || '地图选点',
            address: res.address || '',
            lng: res.longitude,
            lat: res.latitude,
          },
        })
      },
      fail: () => { /* 用户取消或未授权，静默 */ },
    })
  },

  clearMapPoint() {
    this.setData({ mapPick: null })
  },

  setUrgency(e) {
    this.setData({ urgency: e.currentTarget.dataset.v })
  },

  onDesc(e) {
    const desc = e.detail.value
    // 描述改了，旧建议就不再可信，清掉避免误采纳
    const patch = { desc }
    if (this.data.aiSuggestion) {
      patch.aiSuggestion = null
      patch.aiUsed = false
      patch.aiConfidence = ''
    }
    this.setData(patch)
  },

  /** R3：让 AI 根据描述建议故障类型与紧急度（只建议，不自动填） */
  async askAi() {
    const text = this.data.desc.trim()
    if (text.length < 5) {
      wx.showToast({ title: '先写 5 个字以上的故障描述', icon: 'none' })
      return
    }
    this.setData({ aiLoading: true })
    try {
      const r = await post('/ai/report-suggestion', { description: text })
      this.setData({
        aiSuggestion: r,
        aiConfidence: r.confidence == null ? '' : Math.round(r.confidence * 100) + '%',
        aiUsed: false,
      })
    } catch (e) { /* 拦截器已提示 */ }
    finally { this.setData({ aiLoading: false }) }
  },

  /** 采纳建议：写入表单，用户仍可手动改 */
  adoptAi() {
    const s = this.data.aiSuggestion
    if (!s) return
    const patch = { aiUsed: true }
    if (s.faultType) patch.faultType = s.faultType
    if (s.urgency === 'URGENT' || s.urgency === 'NORMAL') patch.urgency = s.urgency
    this.setData(patch)
    wx.showToast({ title: '已填入表单，可继续修改', icon: 'none' })
  },

  chooseImage() {
    const remain = 3 - this.data.images.length
    wx.chooseMedia({
      count: remain,
      mediaType: ['image'],
      sizeType: ['compressed'],
      success: async res => {
        wx.showLoading({ title: '上传中' })
        try {
          for (const f of res.tempFiles) {
            const url = await upload(f.tempFilePath)
            this.setData({ images: this.data.images.concat(url) })
          }
        } finally {
          wx.hideLoading()
        }
      },
    })
  },

  deleteImage(e) {
    const idx = e.currentTarget.dataset.idx
    const images = this.data.images.slice()
    images.splice(idx, 1)
    this.setData({ images })
  },

  previewImage(e) {
    const idx = e.currentTarget.dataset.idx
    wx.previewImage({
      current: BASE + this.data.images[idx],
      urls: this.data.images.map(u => BASE + u),
    })
  },

  async onSubmit() {
    const { campusCode, locationDetail, faultType, urgency, desc, images } = this.data
    if (!campusCode) { wx.showToast({ title: '请选择校区', icon: 'none' }); return }
    if (!locationDetail.trim()) { wx.showToast({ title: '请填写详细位置', icon: 'none' }); return }
    if (!faultType) { wx.showToast({ title: '请选择故障类型', icon: 'none' }); return }
    if (desc.trim().length < 5) { wx.showToast({ title: '故障描述至少 5 个字', icon: 'none' }); return }

    // R2-F2-5：提交前查重，命中只提示不拦截
    try {
      const dups = await get('/orders/duplicates?campus=' + encodeURIComponent(campusCode)
        + '&faultType=' + encodeURIComponent(faultType)
        + '&locationDetail=' + encodeURIComponent(locationDetail.trim()))
      if (dups && dups.length) {
        const first = dups[0]
        const goOn = await new Promise(resolve => {
          wx.showModal({
            title: '发现相似报修',
            content: `48 小时内已有 ${dups.length} 张同位置、同类型的工单（${first.orderNo} · ${first.statusLabel || first.status}）。可能已在处理中，是否仍要提交？`,
            confirmText: '仍要提交',
            cancelText: first.mine ? '查看我的单' : '取消提交',
            success: r => resolve(r.confirm),
          })
        })
        if (!goOn) {
          // 只有自己的单才允许跳详情；他人的单不暴露入口，避免 404 与隐私问题
          if (first.mine) {
            wx.navigateTo({ url: '/pages/order-detail/order-detail?id=' + first.id })
          }
          return
        }
      }
    } catch (e) { /* 查重失败不阻断提交 */ }

    this.setData({ submitting: true })
    try {
      const data = await post('/orders', {
        campus: campusCode,
        locationDetail: locationDetail.trim(),
        faultType,
        urgency,
        description: desc.trim(),
        imageUrls: images,
        mapName: this.data.mapPick ? this.data.mapPick.name : null,
        mapLng: this.data.mapPick ? this.data.mapPick.lng : null,
        mapLat: this.data.mapPick ? this.data.mapPick.lat : null,
        clientToken: 'mp-' + Date.now() + '-' + Math.floor(Math.random() * 100000),
        sourceKbId: this.data.sourceKbId || null,
        aiSuggestedType: this.data.aiSuggestion ? this.data.aiSuggestion.faultType : null,
        aiSuggestedUrgency: this.data.aiSuggestion ? this.data.aiSuggestion.urgency : null,
        aiSuggestionUsed: this.data.aiUsed,
      })
      wx.showModal({
        title: '报修成功',
        content: '工单号 ' + data.orderNo + '，可在「我的报修」中查看进度',
        showCancel: false,
        confirmColor: '#0E4A54',
        success: () => {
          this.setServiceView('orders', {
            faultType: '', desc: '', images: [], mapPick: null, locationDetail: '',
            aiSuggestion: null, aiUsed: false, aiConfidence: '', sourceKbId: null,
            orderStatus: '',
          })
          this.reloadOrders()
        },
      })
    } catch (e) { /* 拦截器已提示 */ }
    finally { this.setData({ submitting: false }) }
  },
})
