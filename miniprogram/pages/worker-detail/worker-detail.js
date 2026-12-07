const { get, post, BASE } = require('../../utils/request')
const { STATUS_LABEL, STATUS_TAG } = require('../../utils/util')
const { buildLogs } = require('../../utils/material-log')

Page({
  data: { BASE, detail: null, logs: [], materialLogs: [], pendingReturns: [], isMine: false, STATUS_LABEL, STATUS_TAG },

  onLoad(options) {
    this.orderId = options.id
  },

  onShow() {
    this.load()
  },

  async load() {
    const detail = await get('/orders/' + this.orderId)
    if (detail.evaluation) {
      const n = detail.evaluation.rating
      detail.starsText = '★'.repeat(n) + '☆'.repeat(5 - n)
    }
    const logs = await get(`/orders/${this.orderId}/logs`)
    // 已转出的单只是只读查阅，不展示接单/完工/转单按钮与器材入口
    let me = null
    try {
      me = await get('/workers/me')
    } catch (_) { /* 忽略 */ }
    const isMine = !!(me && detail.workerId && detail.workerId === me.id)
    // 转出的单也要能看到自己申请过的器材记录，接口无权限时静默返回空
    const materials = await this.loadMaterials()
    this.setData({
      detail, logs, isMine,
      materialLogs: materials.logs,
      pendingReturns: materials.pending,
    })
  },

  /** 本单的器材流水 + 转单后待确认归还的申请；接口异常（非本人相关）不影响工单详情展示 */
  async loadMaterials() {
    try {
      const rows = (await get(`/orders/${this.orderId}/material-requests`, { silent: true })) || []
      return {
        logs: buildLogs(rows),
        pending: rows.filter(r => r.returnPending && r.status === 'ISSUED'),
      }
    } catch (_) {
      return { logs: [], pending: [] }
    }
  },

  /** 转单后确认已领器材去向：归还入库存 / 已用于本单 */
  onConfirmReturn(e) {
    const id = e.currentTarget.dataset.id
    const returned = String(e.currentTarget.dataset.returned) === '1'
    wx.showModal({
      title: returned ? '确认归还' : '确认已用于本单',
      content: returned
        ? '器材退回仓库并回补库存，申请将标记为已退库'
        : '器材算正常出库使用，库存不再回补',
      success: async r => {
        if (!r.confirm) return
        try {
          await post(`/material-requests/${id}/return-confirm`, { returned })
          wx.showToast({ title: '已记录', icon: 'success' })
          this.load()
        } catch (err) { /* 已提示 */ }
      },
    })
  },

  preview(e) {
    const { urls, idx } = e.currentTarget.dataset
    wx.previewImage({ current: BASE + urls[idx], urls: urls.map(u => BASE + u) })
  },

  callReporter() {
    if (this.data.detail.reporterPhone) {
      wx.makePhoneCall({ phoneNumber: this.data.detail.reporterPhone })
    }
  },

  /** 唤起微信内置地图，可直接跳转导航 */
  openMap() {
    const d = this.data.detail
    wx.openLocation({
      latitude: d.locationLat,
      longitude: d.locationLng,
      name: d.locationText,
      address: d.locationText,
      scale: 17,
    })
  },

  onAccept() {
    wx.showModal({
      title: '确认接单',
      content: '接单后请尽快联系报修人上门处理',
      success: async r => {
        if (!r.confirm) return
        try {
          await post(`/orders/${this.orderId}/accept`)
          wx.showToast({ title: '接单成功', icon: 'success' })
          this.load()
        } catch (e) { /* 已提示（含已被接单冲突） */ }
      },
    })
  },

  onReject() {
    wx.showModal({
      title: '拒单（必填理由）',
      editable: true,
      placeholderText: '如：时间冲突 / 技能不符',
      success: async r => {
        if (!r.confirm) return
        if (!r.content || !r.content.trim()) {
          wx.showToast({ title: '拒单必须填写理由', icon: 'none' })
          return
        }
        try {
          await post(`/orders/${this.orderId}/reject-assign`, { reason: r.content.trim() })
          wx.showToast({ title: '已拒单，工单回池', icon: 'none' })
          setTimeout(() => wx.navigateBack(), 600)
        } catch (e) { /* 已提示 */ }
      },
    })
  },

  onTransfer() {
    wx.showModal({
      title: '转单（必填理由）',
      editable: true,
      placeholderText: '如：需专业设备处理',
      success: async r => {
        if (!r.confirm) return
        if (!r.content || !r.content.trim()) {
          wx.showToast({ title: '转单必须填写理由', icon: 'none' })
          return
        }
        try {
          await post(`/orders/${this.orderId}/transfer`, { reason: r.content.trim() })
          wx.showToast({ title: '已转单', icon: 'none' })
          setTimeout(() => wx.navigateBack(), 600)
        } catch (e) { /* 已提示 */ }
      },
    })
  },

  goFinish() {
    wx.navigateTo({ url: '/pages/worker-finish/worker-finish?id=' + this.orderId })
  },

  goMaterials() {
    wx.navigateTo({ url: '/pages/worker-materials/worker-materials?id=' + this.orderId })
  },
})
