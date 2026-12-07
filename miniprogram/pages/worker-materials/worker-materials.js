const { get, post } = require('../../utils/request')

function statusLabel(row) {
  if (row.status === 'ISSUED') return '已发放'
  if (row.status === 'CANCELLED') return '已取消'
  if (row.status === 'PURCHASING') return '采购中'
  if (!row.activeOrder) return '工单已变更'
  return row.stock < row.quantity ? '缺货待采购' : '待发放'
}

Page({
  data: {
    order: null, requests: [], keyword: '', items: [], selected: null,
    quantity: '1', note: '', saving: false, searching: false,
    refreshing: false, loadError: false,
  },

  onLoad(options) {
    this.orderId = options.id
  },

  onShow() {
    return this.refresh()
  },

  async onPullDownRefresh() {
    try {
      await this.refresh()
    } finally {
      wx.stopPullDownRefresh()
    }
  },

  async refresh() {
    if (this.data.refreshing || this.data.saving) return
    this.setData({ refreshing: true, loadError: false })
    try {
      await this.loadOrder()
      if (this.data.order.status === 'PROCESSING') await this.search()
    } catch (_) {
      this.setData({ loadError: true })
    } finally {
      this.setData({ refreshing: false })
    }
  },

  async loadOrder() {
    const path = '/orders/' + this.orderId
    const [order, rows] = await Promise.all([get(path), get(path + '/material-requests')])
    this.setData({ order, requests: rows.map(row => ({ ...row, statusLabel: statusLabel(row) })) })
  },

  onKeyword(event) {
    this.setData({ keyword: event.detail.value })
  },

  async search() {
    if (this.data.searching) return
    this.setData({ searching: true })
    try {
      const result = await get('/materials?pageSize=30&keyword=' + encodeURIComponent(this.data.keyword.trim()))
      this.setData({
        items: result.list.map(item => ({ ...item, label: item.name + '（库存 ' + item.stock + ' ' + item.unit + '）' })),
      })
    } catch (_) {
      // 请求封装已提示。
    } finally {
      this.setData({ searching: false })
    }
  },

  chooseMaterial(event) {
    this.operationKey = null
    this.setData({ selected: this.data.items[Number(event.detail.value)] })
  },

  onQuantity(event) {
    this.operationKey = null
    this.setData({ quantity: event.detail.value })
  },

  onNote(event) {
    this.operationKey = null
    this.setData({ note: event.detail.value })
  },

  async submit() {
    const { selected, saving, note } = this.data
    const quantity = Number(this.data.quantity)
    if (saving || this.data.refreshing) return
    if (!selected) return wx.showToast({ title: '请先选择器材', icon: 'none' })
    if (!Number.isInteger(quantity) || quantity < 1 || quantity > 10000) {
      return wx.showToast({ title: '请输入 1 到 10000 的整数数量', icon: 'none' })
    }
    this.setData({ saving: true })
    if (!this.operationKey) {
      this.operationKey = Date.now().toString(36) + '-' + Math.random().toString(36).slice(2)
    }
    try {
      await post('/orders/' + this.orderId + '/material-requests', {
        materialId: selected.id, quantity, note: note.trim(), operationKey: this.operationKey,
      })
      this.operationKey = null
      this.setData({ selected: null, quantity: '1', note: '' })
      wx.showToast({ title: '申请已提交', icon: 'success' })
      await this.loadOrder()
    } catch (_) {
      // 请求封装已提示。
    } finally {
      this.setData({ saving: false })
    }
  },
})
