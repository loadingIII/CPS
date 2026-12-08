const { post } = require('../../utils/request')

const EMPTY_FORM = {
  jobNo: '',
  name: '',
  phone: '',
  password: '',
  confirm: '',
}

Page({
  data: {
    mode: 'login',        // login | register
    role: 'REPORTER',     // REPORTER | REPAIRER
    jobNo: '',
    name: '',
    phone: '',
    password: '',
    confirm: '',
    loading: false,
  },

  onLoad() {
    // 输入过程中只写这个普通对象，不 setData 回写 value：
    // 受控 input 在中文输入法组词时被回写 value，会打断组词，表现为键盘收起、输不进字。
    this._form = { ...EMPTY_FORM }
    // 已登录直接进入对应角色首页
    if (wx.getStorageSync('token')) {
      this.goHome()
    }
  },

  ensureForm() {
    if (!this._form) this._form = { ...EMPTY_FORM }
    return this._form
  },

  /** 切换登录入口：报修人 / 维修工 */
  onRole(e) {
    const role = e.currentTarget.dataset.role
    if (role && role !== this.data.role) {
      this.setData({ role })
    }
  },

  /** 登录 / 注册模式切换，注册只对报修人开放 */
  switchMode(e) {
    const mode = e.currentTarget.dataset.mode
    if (!mode || mode === this.data.mode) return
    const form = this.ensureForm()
    form.password = ''
    form.confirm = ''
    // 只在切模式这种非输入时机同步一次 data，避免输入框被反复重渲染
    this.setData({
      mode,
      jobNo: form.jobNo,
      name: form.name,
      phone: form.phone,
      password: '',
      confirm: '',
    })
  },

  /** 输入时仅记录到 _form，不触发页面重渲染（避免中文输入法失焦 / 丢字） */
  onFieldInput(e) {
    const field = e.currentTarget.dataset.field
    if (!field) return
    this.ensureForm()[field] = e.detail.value
  },

  /** 密码框键盘「完成」：仅登录模式下直接提交，注册模式交给确认密码框 */
  onPasswordConfirm() {
    if (this.data.mode === 'login') this.onLogin()
  },

  async onLogin() {
    if (this.data.loading) return
    const form = this.ensureForm()
    const jobNo = (form.jobNo || '').trim()
    const password = form.password || ''
    if (!jobNo || !password) {
      wx.showToast({ title: '请输入学工号和密码', icon: 'none' })
      return
    }
    this.setData({ loading: true })
    try {
      const data = await post('/auth/login', { jobNo, password, role: this.data.role })
      this.afterAuth(data)
    } catch (e) { /* 拦截器已提示 */ }
    finally { this.setData({ loading: false }) }
  },

  /** 师生自助注册：角色固定报修人，注册成功直接登录 */
  async onRegister() {
    if (this.data.loading) return
    const form = this.ensureForm()
    const jobNoTrim = (form.jobNo || '').trim()
    const nameTrim = (form.name || '').trim()
    const phone = form.phone || ''
    const password = form.password || ''
    const confirm = form.confirm || ''

    if (!/^[A-Za-z0-9_-]{4,20}$/.test(jobNoTrim)) {
      wx.showToast({ title: '学工号需 4-20 位字母/数字', icon: 'none' })
      return
    }
    if (nameTrim.length < 2) {
      wx.showToast({ title: '请填写真实姓名', icon: 'none' })
      return
    }
    if (!/^1[3-9]\d{9}$/.test(phone)) {
      wx.showToast({ title: '请输入正确的手机号', icon: 'none' })
      return
    }
    if (password.length < 6) {
      wx.showToast({ title: '密码至少 6 位', icon: 'none' })
      return
    }
    if (password !== confirm) {
      wx.showToast({ title: '两次输入的密码不一致', icon: 'none' })
      return
    }

    this.setData({ loading: true })
    try {
      const data = await post('/auth/register', {
        jobNo: jobNoTrim,
        name: nameTrim,
        phone,
        password,
      })
      this.afterAuth(data)
    } catch (e) { /* 拦截器已提示 */ }
    finally { this.setData({ loading: false }) }
  },

  afterAuth(data) {
    wx.setStorageSync('token', data.token)
    wx.setStorageSync('user', data.user)
    wx.showToast({ title: '欢迎，' + data.user.name, icon: 'none' })
    setTimeout(() => this.goHome(), 400)
  },

  goHome() {
    wx.switchTab({ url: '/pages/home/home' })
  },
})
