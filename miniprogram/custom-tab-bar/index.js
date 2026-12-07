const tabsByRole = {
  REPORTER: [
    { path: '/pages/home/home', text: '首页', icon: 'home' },
    { path: '/pages/report/report', text: '报修服务', icon: 'tool' },
    { path: '/pages/profile/profile', text: '个人中心', icon: 'user' },
  ],
  REPAIRER: [
    { path: '/pages/home/home', text: '首页', icon: 'home' },
    { path: '/pages/worker-orders/worker-orders', text: '维修工单', icon: 'case' },
    { path: '/pages/worker-map/worker-map', text: '工单地图', icon: 'map' },
    { path: '/pages/profile/profile', text: '个人中心', icon: 'user' },
  ],
}

Component({
  data: {
    visible: false,
    selected: -1,
    tabs: [],
  },
  lifetimes: {
    attached() {
      const pages = getCurrentPages()
      const page = pages[pages.length - 1]
      if (page) this.sync(page.route, page.tabBarVisible !== false)
    },
  },
  methods: {
    sync(route, visible) {
      const role = (wx.getStorageSync('user') || {}).role || 'REPORTER'
      const tabs = tabsByRole[role] || tabsByRole.REPORTER
      const selected = tabs.findIndex(tab => tab.path === '/' + route)
      this.setData({ tabs, selected, visible: visible && selected >= 0 })
    },
    onTab(e) {
      wx.switchTab({ url: e.currentTarget.dataset.path })
    },
  },
})
