<template>
  <el-card>
    <el-tabs v-model="tab">
      <el-tab-pane label="器材库存" name="stock">
        <div class="toolbar">
          <el-input v-model.trim="keyword" clearable placeholder="搜索器材名称或规格"
                    @keyup.enter="searchStock" @clear="searchStock" />
          <el-button @click="searchStock">查询</el-button>
          <el-button type="primary" class="push-right" @click="openCreate">新增器材</el-button>
        </div>
        <el-table v-loading="stockLoading" :data="stockRows" empty-text="暂无器材" row-key="id">
          <el-table-column prop="name" label="器材名称 / 规格" min-width="180" />
          <el-table-column label="可用库存" min-width="110">
            <template #default="{ row }">
              <el-tag v-if="row.stock === 0" type="warning" effect="plain">缺货</el-tag>
              <span v-else>{{ row.stock }} {{ row.unit }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" min-width="170">
            <template #default="{ row }">
              <el-button link type="primary" @click="openStockIn(row)">补货入库</el-button>
              <el-button link type="primary" @click="openHistory(row)">出入库流水</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination v-model:current-page="stockPage" :page-size="pageSize" :total="stockTotal"
                       layout="total, prev, pager, next" @current-change="loadStock" />
      </el-tab-pane>

      <el-tab-pane label="领用与采购" name="requests">
        <div class="toolbar">
          <el-select v-model="status" placeholder="全部状态" clearable @change="searchRequests">
            <el-option v-for="option in statuses" :key="option.value" v-bind="option" />
          </el-select>
          <template v-if="orderId">
            <el-tag>工单 {{ order?.orderNo || orderId }}</el-tag>
            <el-button link @click="router.push('/materials')">查看全部申请</el-button>
          </template>
          <el-button v-if="order?.status === 'PROCESSING'" type="primary" class="push-right"
                     @click="openRequest">登记领用</el-button>
        </div>
        <el-table v-loading="requestsLoading" :data="requestRows" empty-text="暂无器材申请" row-key="id">
          <el-table-column label="工单 / 维修工" min-width="155">
            <template #default="{ row }">
              <router-link :to="{ path: '/orders', query: { orderId: row.orderId } }">{{ row.orderNo }}</router-link>
              <div class="muted">{{ row.workerName }}</div>
            </template>
          </el-table-column>
          <el-table-column label="器材 / 申请数量" min-width="135">
            <template #default="{ row }">
              {{ row.materialName }} × {{ row.quantity }} {{ row.unit }}
              <div v-if="row.note" class="muted">{{ row.note }}</div>
            </template>
          </el-table-column>
          <el-table-column label="状态" min-width="125">
            <template #default="{ row }">
              <el-tag :type="requestStatus(row).type" effect="plain">{{ requestStatus(row).label }}</el-tag>
              <div v-if="row.status === 'PURCHASING'" class="muted">{{ row.purchaseQuantity }} {{ row.unit }}待到货</div>
              <div v-else-if="row.status === 'REQUESTED'" class="muted">库存 {{ row.stock }} {{ row.unit }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="申请时间" min-width="155" />
          <el-table-column label="操作" min-width="160">
            <template #default="{ row }">
              <el-button v-if="row.status === 'REQUESTED' && row.activeOrder && row.stock < row.quantity"
                         link type="primary" :disabled="!!acting" @click="act(row, 'PURCHASE')">登记采购</el-button>
              <el-button v-if="row.status === 'PURCHASING'" link type="primary" :disabled="!!acting"
                         @click="act(row, 'RECEIVE')">到货入库</el-button>
              <el-button v-if="row.status === 'PURCHASING'" link :disabled="!!acting"
                         @click="act(row, 'CANCEL_PURCHASE')">撤销采购</el-button>
              <el-button v-if="row.status === 'REQUESTED' && row.activeOrder && row.stock >= row.quantity"
                         link type="primary" :disabled="!!acting" @click="act(row, 'ISSUE')">确认发放</el-button>
              <el-button v-if="row.status === 'REQUESTED'"
                         link :disabled="!!acting" @click="act(row, 'CANCEL')">取消申请</el-button>
              <el-button v-if="row.status === 'ISSUED'" link type="warning" :disabled="!!acting"
                         @click="act(row, 'RETURN')">{{ row.returnPending ? '确认归还' : '退库' }}</el-button>
              <el-button v-if="row.status === 'ISSUED' && row.returnPending" link :disabled="!!acting"
                         @click="act(row, 'CONSUME')">确认已用</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination v-model:current-page="requestPage" :page-size="pageSize" :total="requestTotal"
                       layout="total, prev, pager, next" @current-change="loadRequests" />
      </el-tab-pane>
    </el-tabs>
  </el-card>

  <el-dialog v-model="dialog" :title="dialogTitle" width="min(480px, 92vw)">
    <el-form label-position="top" @submit.prevent="save">
      <template v-if="mode === 'create'">
        <el-form-item label="器材名称 / 规格" required>
          <el-input v-model.trim="form.name" maxlength="64" placeholder="如 LED 灯泡 E27 9W" />
        </el-form-item>
        <el-form-item label="计量单位" required>
          <el-input v-model.trim="form.unit" maxlength="12" placeholder="如 个、卷、盒" />
        </el-form-item>
      </template>
      <template v-if="mode === 'stockIn'">
        <p class="item-caption">{{ target?.name }} · 当前库存 {{ target?.stock }} {{ target?.unit }}</p>
      </template>
      <el-form-item v-if="mode === 'request'" label="器材" required>
        <el-select v-model="form.materialId" filterable remote :remote-method="findMaterials"
                   placeholder="搜索并选择器材" style="width: 100%">
          <el-option v-for="item in materialOptions" :key="item.id" :value="item.id"
                     :label="item.name + '（库存 ' + item.stock + ' ' + item.unit + '）'" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="mode !== 'create'" :label="mode === 'stockIn' ? '入库数量' : '领用数量'" required>
        <el-input-number v-model="form.quantity" :min="1" :max="10000" :precision="0" />
      </el-form-item>
      <el-form-item v-if="mode === 'request'" label="领用用途">
        <el-input v-model.trim="form.note" type="textarea" maxlength="200" show-word-limit
                  placeholder="如更换走廊故障灯泡" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="dialog = false">返回</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{ dialogTitle }}</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="history" :title="(historyItem?.name || '') + ' · 出入库流水'" width="min(760px, 94vw)">
    <el-table v-loading="historyLoading" :data="historyRows" empty-text="暂无出入库记录">
      <el-table-column prop="createdAt" label="时间" min-width="150" />
      <el-table-column label="业务" min-width="106">
        <template #default="{ row }">{{ movementLabels[row.kind] }}</template>
      </el-table-column>
      <el-table-column label="变动数量" width="100">
        <template #default="{ row }">{{ row.kind === 'ISSUE' ? '−' : '+' }}{{ row.quantity }}</template>
      </el-table-column>
      <el-table-column prop="balanceAfter" label="变动后库存" width="110" />
      <el-table-column label="申请编号" width="94">
        <template #default="{ row }">{{ row.requestId || '—' }}</template>
      </el-table-column>
    </el-table>
    <el-pagination v-model:current-page="historyPage" :page-size="pageSize" :total="historyTotal"
                   layout="total, prev, pager, next" @current-change="loadHistory" />
  </el-dialog>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import api from '../api'

const route = useRoute()
const router = useRouter()
const orderId = computed(() => /^\d+$/.test(String(route.query.orderId)) ? String(route.query.orderId) : null)
const tab = ref(orderId.value ? 'requests' : 'stock')
const order = ref(null)
const pageSize = 10
const keyword = ref('')
const stockRows = ref([])
const stockPage = ref(1)
const stockTotal = ref(0)
const stockLoading = ref(false)
const status = ref('')
const requestRows = ref([])
const requestPage = ref(1)
const requestTotal = ref(0)
const requestsLoading = ref(false)
let requestVersion = 0
const acting = ref(null)
const dialog = ref(false)
const mode = ref('create')
const target = ref(null)
const form = ref({})
const saving = ref(false)
const materialOptions = ref([])
let materialSearchVersion = 0
const history = ref(false)
const historyItem = ref(null)
const historyRows = ref([])
const historyPage = ref(1)
const historyTotal = ref(0)
const historyLoading = ref(false)

const titles = { create: '新增器材', stockIn: '补货入库', request: '登记领用' }
const dialogTitle = computed(() => titles[mode.value])
const statuses = [
  { value: 'REQUESTED', label: '待发放或待采购' },
  { value: 'PURCHASING', label: '采购中' },
  { value: 'ISSUED', label: '已发放' },
  { value: 'CANCELLED', label: '已取消' },
]
const movementLabels = { STOCK_IN: '补货入库', PURCHASE_IN: '采购到货', ISSUE: '领用出库', RETURN_IN: '退库回补' }

function requestStatus(row) {
  if (row.status === 'ISSUED') return row.returnPending
    ? { label: '待归还确认', type: 'warning' }
    : { label: '已发放', type: 'success' }
  if (row.status === 'CANCELLED') return row.returnedAt
    ? { label: '已退库', type: 'info' }
    : { label: '已取消', type: 'info' }
  if (row.status === 'PURCHASING') return { label: '采购中', type: 'warning' }
  if (!row.activeOrder) return { label: '工单已变更', type: 'info' }
  return row.stock < row.quantity ? { label: '缺货待采购', type: 'danger' } : { label: '待发放', type: 'primary' }
}

async function loadStock() {
  stockLoading.value = true
  try {
    const data = await api.get('/materials', { params: { keyword: keyword.value, page: stockPage.value, pageSize } })
    stockRows.value = data.list
    stockTotal.value = data.total
  } finally { stockLoading.value = false }
}

async function loadRequests() {
  const version = ++requestVersion
  requestsLoading.value = true
  try {
    const data = await api.get('/material-requests', {
      params: { orderId: orderId.value, status: status.value || undefined, page: requestPage.value, pageSize },
    })
    if (version === requestVersion) {
      requestRows.value = data.list
      requestTotal.value = data.total
    }
  } finally {
    if (version === requestVersion) requestsLoading.value = false
  }
}

function searchStock() {
  stockPage.value = 1
  return loadStock()
}

function searchRequests() {
  requestPage.value = 1
  return loadRequests()
}

async function findMaterials(text) {
  const version = ++materialSearchVersion
  const data = await api.get('/materials', { params: { keyword: text, pageSize: 30 } })
  if (version === materialSearchVersion) materialOptions.value = data.list
}

function openCreate() {
  mode.value = 'create'
  form.value = { name: '', unit: '个' }
  dialog.value = true
}

function newOperationKey() {
  return Array.from(crypto.getRandomValues(new Uint32Array(4)),
    value => value.toString(16).padStart(8, '0')).join('')
}

function openStockIn(item) {
  mode.value = 'stockIn'
  target.value = item
  form.value = { quantity: 1, operationKey: newOperationKey() }
  dialog.value = true
}

function openRequest() {
  mode.value = 'request'
  form.value = { materialId: null, quantity: 1, note: '', operationKey: newOperationKey() }
  dialog.value = true
  return findMaterials('')
}

async function save() {
  if (saving.value) return
  const input = form.value
  if (mode.value === 'create' && (!input.name || !input.unit)) return ElMessage.warning('请填写器材名称和单位')
  if (mode.value !== 'create' && !Number.isInteger(input.quantity)) return ElMessage.warning('请输入数量')
  if (mode.value === 'request' && !input.materialId) return ElMessage.warning('请选择器材')
  saving.value = true
  try {
    if (mode.value === 'create') await api.post('/materials', input)
    else if (mode.value === 'stockIn') await api.post(`/materials/${target.value.id}/stock-in`, input)
    else await api.post(`/orders/${orderId.value}/material-requests`, input)
    ElMessage.success(dialogTitle.value + '成功')
    dialog.value = false
    await Promise.all([loadStock(), loadRequests()])
  } finally { saving.value = false }
}

async function act(row, action) {
  if (acting.value) return
  const item = row.materialName
  const amount = action === 'PURCHASE' ? row.quantity - row.stock
    : action === 'RECEIVE' ? row.purchaseQuantity : row.quantity
  const descriptions = {
    PURCHASE: '登记采购 ' + item + ' × ' + amount + row.unit + '，到货后再入库。',
    RECEIVE: '确认 ' + item + ' × ' + amount + row.unit + ' 已到货并计入库存。',
    CANCEL_PURCHASE: '确认该批器材已撤销采购。申请将回到待发放或待采购。',
    ISSUE: '发放 ' + item + ' × ' + amount + row.unit + '，并从库存扣减。',
    RETURN: '确认 ' + item + ' × ' + amount + row.unit + ' 已退回仓库，库存回补。',
    CONSUME: '确认 ' + item + ' × ' + amount + row.unit + ' 已用在本次维修上，按正常出库处理，库存不回补。',
    CANCEL: '关闭此工单的器材申请。',
  }
  acting.value = row.id
  try {
    try { await ElMessageBox.confirm(descriptions[action], '确认器材操作', { type: 'info' }) }
    catch { return }
    try {
      await api.post(`/material-requests/${row.id}/actions`, {
        action, version: row.version, purchaseQuantity: action === 'PURCHASE' ? amount : undefined,
      })
      ElMessage.success('器材状态已更新')
    } finally {
      await Promise.all([loadStock(), loadRequests()])
    }
  } finally { acting.value = null }
}

async function loadHistory() {
  const itemId = historyItem.value.id
  historyLoading.value = true
  try {
    const data = await api.get(`/materials/${itemId}/movements`, { params: { page: historyPage.value, pageSize } })
    if (historyItem.value.id === itemId) {
      historyRows.value = data.list
      historyTotal.value = data.total
    }
  } finally { historyLoading.value = false }
}

function openHistory(item) {
  historyItem.value = item
  historyRows.value = []
  historyTotal.value = 0
  historyPage.value = 1
  history.value = true
  return loadHistory()
}

watch(orderId, async id => {
  order.value = null
  if (id) tab.value = 'requests'
  const [loaded] = await Promise.all([id ? api.get('/orders/' + id) : null, searchRequests()])
  if (orderId.value === id) order.value = loaded
}, { immediate: true })
onMounted(loadStock)
</script>

<style scoped>
.toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 12px; }
.toolbar .el-input, .toolbar .el-select { width: min(240px, 100%); }
.push-right { margin-inline-start: auto; }
.muted { color: var(--muted); font-size: 12px; overflow-wrap: anywhere; }
.item-caption { margin: 0 0 14px; color: var(--muted); }
.el-pagination { justify-content: flex-end; margin-top: 12px; }
</style>
