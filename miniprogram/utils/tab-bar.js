function syncTabBar(page, visible = page.tabBarVisible !== false) {
  // onShow 可能早于自定义组件挂载，先记下页面需要的状态。
  page.tabBarVisible = visible
  const tabBar = page.getTabBar && page.getTabBar()
  if (tabBar) tabBar.sync(page.route, visible)
}

module.exports = { syncTabBar }
