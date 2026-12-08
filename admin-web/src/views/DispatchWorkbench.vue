<template>
  <div class="wb">
    <el-row :gutter="16" class="wb-row">
      <!-- 左：待派单 / 已派待接 两个队列 -->
      <el-col :xs="24" :md="12" class="wb-col">
        <el-card class="pane" shadow="never">
          <template #header>
            <div class="pane-head">
              <b>{{ queue === 'POOL' ? '待派单工单' : '已派待接' }}</b>
              <el-radio-group v-model="queue" size="small" @change="onQueueChange">
                <el-radio-button value="POOL">待派单</el-radio-button>
                <el-radio-button value="OFFERED">已派待接</el-radio-button>
              </el-radio-group>
              <el-tag size="small" type="info" effect="plain">共 {{ total }} 条</el-tag>
              <el-button size="small" link type="primary" @click="refresh">刷新</el-button>
            </div>
          </template>
          <div class="pane-body">
            <div ref="tableWrap" class="table-wrap">
              <el-table :data="list" row-key="id" border highlight-current-row :height="tableHeight"
                        :empty-text="queue === 'POOL' ? '暂无待派单工单' : '暂无已派待接工单'"
                        @current-change="selectOrder">
                <el-table-column label="工单 / 位置 / 报修人" min-width="196">
                  <template #default="{ row }">
                    <div class="order-cell">
                      <span :class="['order-no', { urgent: row.urgency === 'URGENT' }]">{{ row.orderNo }}</span>
                      <span class="order-loc" :title="row.locationText">{{ row.locationText }}</span>
                      <span class="order-meta">{{ row.reporterName || '—' }} · {{ shortTime(row.submittedAt) }}</span>
                    </div>
                    <el-tag v-if="row.isOverdue" type="danger" size="small" effect="dark" style="margin-top: 2px">超时</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="故障描述" min-width="200" show-overflow-tooltip>
                  <template #default="{ row }">
                    <span class="desc-cell">{{ row.description || '—' }}</span>
                  </template>
                </el-table-column>
                <el-table-column prop="faultType" label="类型" width="78" show-overflow-tooltip />
                <el-table-column label="紧急" width="66">
                  <template #default="{ row }">
                    <el-tag v-if="row.urgency === 'URGENT'" type="danger" size="small">紧急</el-tag>
                    <span v-else class="muted">普通</span>
                  </template>
                </el-table-column>
                <el-table-column v-if="!compact" label="AI 审核" width="92">
                  <template #default="{ row }">
                    <el-tag v-if="AI_LABEL[row.aiAuditDecision]" :type="AI_TAG[row.aiAuditDecision]" size="small" effect="plain">
                      {{ AI_LABEL[row.aiAuditDecision] }}
                    </el-tag>
                    <span v-else class="muted">—</span>
                  </template>
                </el-table-column>
                <el-table-column v-if="!compact" label="派单" width="70">
                  <template #default="{ row }">
                    <el-tag v-if="row.dispatchCount >= 3" type="danger" size="small" effect="plain">
                      难派 {{ row.dispatchCount }}
                    </el-tag>
                    <span v-else class="muted">{{ row.dispatchCount || 0 }} 次</span>
                  </template>
                </el-table-column>
                <el-table-column v-if="queue === 'OFFERED'" label="当前师傅" min-width="72" show-overflow-tooltip>
                  <template #default="{ row }">{{ row.workerName || '—' }}</template>
                </el-table-column>
                <el-table-column v-if="queue === 'OFFERED'" label="剩余" width="76">
                  <template #default="{ row }">
                    <span :class="['remain', { danger: remainSeconds(row) <= 300 }]">
                      {{ remainText(row) }}
                    </span>
                  </template>
                </el-table-column>
              </el-table>
            </div>
            <el-pagination class="pager" layout="prev, pager, next"
                           :total="total" :page-size="pageSize" v-model:current-page="page"
                           @current-change="onPageChange" />
          </div>
        </el-card>
      </el-col>

      <!-- 右：维修工看板 -->
      <el-col :xs="24" :md="12" class="wb-col">
        <el-card class="pane" shadow="never">
          <template #header>
            <div class="pane-head">
              <b>维修工看板</b>
              <el-tag v-if="!selected" size="small" type="info" effect="plain">未选工单</el-tag>
              <span v-else class="muted">按所选工单判定资格并计算匹配分</span>
            </div>
          </template>

          <div class="pane-body">
            <!-- 已选工单：展示工单上下文 -->
            <div v-if="selected" class="ctx">
              <div class="ctx-line">
                <b :class="{ urgent: selected.urgency === 'URGENT' }">{{ selected.orderNo }}</b>
                <span class="ctx-text">{{ selected.locationText }}</span>
                <el-tag size="small" effect="plain">{{ selected.faultType }}</el-tag>
                <el-tag v-if="selected.urgency === 'URGENT'" size="small" type="danger" effect="dark">紧急</el-tag>
                <el-tag v-if="selected.workerName" size="small" type="warning" effect="plain">
                  已派：{{ selected.workerName }}（可改派）
                </el-tag>
                <el-tag v-if="selected.dispatchCount >= 3" size="small" type="danger" effect="plain">
                  难派单 · 已派 {{ selected.dispatchCount }} 次
                </el-tag>
              </div>
              <div class="ctx-meta">
                <span>报修人：<b>{{ selectedDetail?.reporterName || selected.reporterName || '—' }}</b></span>
                <span>提交：{{ shortTime(selected.submittedAt) }}</span>
                <span v-if="selectedDetail?.reporterPhone">电话：{{ selectedDetail.reporterPhone }}</span>
                <el-tag v-if="AI_LABEL[selected.aiAuditDecision]" :type="AI_TAG[selected.aiAuditDecision]" size="small" effect="plain">
                  AI {{ AI_LABEL[selected.aiAuditDecision] }}
                </el-tag>
              </div>
              <div v-if="selectedDetail?.aiAuditReason" class="ctx-reason">
                AI 审核依据：{{ selectedDetail.aiAuditReason }}
              </div>
              <div v-if="selectedDetail" class="ctx-desc">
                {{ selectedDetail.description }}
                <a v-if="selectedDetail.locationLng" class="map-link" target="_blank"
                   :href="`https://uri.amap.com/marker?position=${selectedDetail.locationLng},${selectedDetail.locationLat}&name=${encodeURIComponent(selectedDetail.locationText)}`">
                  在地图中查看
                </a>
              </div>
              <div v-if="selectedDetail?.reportImages?.length" class="ctx-imgs">
                <el-image v-for="(img, i) in selectedDetail.reportImages" :key="i" :src="img"
                          :preview-src-list="selectedDetail.reportImages" fit="cover" class="ctx-img" />
              </div>
            </div>
            <div v-if="selected" class="hint">
              <el-icon><InfoFilled /></el-icon>
              <span>
                系统先核对资格，再按匹配分排序。同分时负载比例较低者优先，由管理员确认派单。
                <strong v-if="workers && !bestId">当前没有可{{ selected.workerId ? '改派' : '派单' }}的人选。</strong>
              </span>
            </div>

            <!-- 未选工单：说明当前为总体概况 -->
            <div v-else class="hint">
              <el-icon><InfoFilled /></el-icon>
              <span>未选择工单，下方为全部 {{ allWorkers.length }} 位维修工概况（在岗 {{ onDutyCount }} 位）；
                选择左侧工单后自动判定派单资格并计算匹配分。</span>
            </div>

            <div class="cards-scroll">
              <el-empty v-if="!board.length" :description="workerEmptyText" :image-size="80" />
              <div v-else class="cards">
                <el-card v-for="w in board" :key="w.workerId" shadow="hover"
                         :class="['worker-card', { disabled: selected && !w.eligible }]">
                  <div class="head">
                    <b>{{ w.name }}</b>
                    <el-tag v-if="selected && w.workerId === bestId" type="success" effect="dark" size="small">推荐</el-tag>
                    <el-tag v-if="selected" :type="w.eligible ? 'success' : 'info'" size="small">
                      {{ selected.workerId === w.workerId ? '当前承接人' : (w.eligible ? '可派单' : '不可派') }}
                    </el-tag>
                    <el-tag v-else :type="w.onDuty ? 'success' : 'info'" size="small" effect="plain">
                      {{ w.onDuty ? '在岗' : '离岗' }}
                    </el-tag>
                  </div>
                  <div class="row">技能：
                    <el-tag v-for="s in w.skills" :key="s" size="small" style="margin-right: 4px">{{ s }}</el-tag>
                    <span v-if="!w.skills.length" class="muted">无</span>
                  </div>
                  <div class="row">校区：<span class="muted">{{ (w.campuses || []).join('、') || '未配置' }}</span></div>
                  <div class="row">
                    负载：
                    <el-progress style="flex: 1"
                                 :percentage="Math.min(100, Math.round((w.currentLoad / (w.loadLimit || 5)) * 100))"
                                 :color="w.currentLoad >= w.loadLimit ? 'var(--el-color-danger)' : 'var(--el-color-success)'"
                                 :format="() => `${w.currentLoad}/${w.loadLimit}`" />
                  </div>
                  <div class="row">评分：<b>{{ w.score }}</b>
                    <template v-if="selected && w.eligible">
                      <span class="muted" style="margin-left: 10px">匹配分</span>
                      <b class="match">{{ (w.matchScore * 100).toFixed(2) }}</b>
                    </template>
                  </div>
                  <div v-if="selected && w.eligible && w.matchReasons?.length" class="reasons">
                    <dl v-if="w.scoreFactors" class="score-factors" aria-label="匹配分明细（得分 / 权重上限）"
                        title="总分使用未舍入的各项得分计算">
                      <div v-for="(factor, key) in w.scoreFactors" :key="key">
                        <dt>{{ factorLabels[key] }}</dt>
                        <dd>{{ (factor.contribution * 100).toFixed(2) }} / {{ Number((factor.weight * 100).toFixed(2)) }}</dd>
                      </div>
                    </dl>
                    <div class="match-reason">{{ w.matchReasons.join(' · ') }}</div>
                  </div>
                  <div v-if="selected && !w.eligible" class="reasons">
                    <div v-for="r in w.failReasons" :key="r" class="reason">注意：{{ r }}</div>
                  </div>
                  <el-button :type="w.workerId === bestId ? 'success' : 'primary'" style="width: 100%"
                             :disabled="!selected || !w.eligible || selected.workerId === w.workerId"
                             @click="assign(w)">
                    {{ !selected ? '请先选择工单'
                      : (selected.workerId === w.workerId ? '已派给该师傅'
                        : (selected.workerId ? '改派给 ' + w.name
                          : (w.workerId === bestId ? '一键采纳推荐 · 派给 ' + w.name : '派单给 ' + w.name))) }}
                  </el-button>
                </el-card>
              </div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { InfoFilled } from '@element-plus/icons-vue'
import api from '../api'

const route = useRoute()
const list = ref([])
const total = ref(0)
const page = ref(1)
const pageSize = 10
const queue = ref('POOL')
const selected = ref(null)
const selectedDetail = ref(null)
const workers = ref(null)     // 为 null 时尚未取得当前工单的候选人
const workersFailed = ref(false)
const allWorkers = ref([])    // 未选工单：全部维修工概况
const now = ref(Date.now())
let timer = null
let selectionVersion = 0
let listVersion = 0
const factorLabels = { skill: '技能', capacity: '负载余量', timeliness: '按时表现', rating: '历史评价' }
const AI_LABEL = {
  APPROVED: '自动通过', REJECTED: '自动驳回', REVIEW: '转人工', QUEUED: '排队中',
}
const AI_TAG = {
  APPROVED: 'success', REJECTED: 'danger', REVIEW: 'warning', QUEUED: 'info',
}

function shortTime(value) {
  return value ? String(value).slice(5, 16) : '—'
}

// 看板数据源：选工单看资格判定结果，未选工单看总体概况
const board = computed(() => (selected.value ? (workers.value ?? []) : allWorkers.value))
const workerEmptyText = computed(() => {
  if (workersFailed.value) return '候选人加载失败，请切换工单后重试'
  return selected.value && workers.value === null ? '正在计算派单推荐' : '暂无维修工数据'
})
const onDutyCount = computed(() => allWorkers.value.filter(w => w.onDuty).length)
const bestId = computed(() => workers.value?.find(
  worker => worker.eligible && worker.workerId !== selected.value?.workerId,
)?.workerId ?? null)

// 表格高度跟随容器，保证左右两栏等高、内部滚动
const tableWrap = ref(null)
const tableHeight = ref(420)
let ro = null

// 窄屏（两栏各半时表格很挤）隐藏“当前师傅”列，避免表头换行
const compact = ref(window.innerWidth < 1100)
const onResize = () => { compact.value = window.innerWidth < 1100 }

function remainSeconds(row) {
  if (!row?.assignExpiresAt) return 0
  return Math.max(0, Math.floor((new Date(row.assignExpiresAt).getTime() - now.value) / 1000))
}

function remainText(row) {
  const s = remainSeconds(row)
  if (!row?.assignExpiresAt) return '—'
  if (s <= 0) return '已超时'
  const m = Math.floor(s / 60)
  return m >= 60 ? `${Math.floor(m / 60)}h${m % 60}m` : `${m}m`
}

async function load() {
  const version = ++listVersion
  const d = await api.get('/orders', {
    params: { status: 'PENDING', dispatchState: queue.value, page: page.value, pageSize },
  })
  if (version !== listVersion) return
  list.value = d.list
  total.value = d.total
}

/** 全部维修工概况（负责校区来自 /workers 与 /eligible-workers，字段一致） */
async function loadAllWorkers() {
  const d = await api.get('/workers', { params: { page: 1, pageSize: 200 } })
  allWorkers.value = (d.list || [])
    .map(w => ({
      workerId: w.id,
      name: w.name,
      skills: w.skills || [],
      campuses: w.campuses || [],
      currentLoad: w.currentLoad ?? 0,
      loadLimit: w.loadLimit ?? 5,
      onDuty: !!w.onDuty,
      score: w.score ?? 0,
      eligible: null,
      failReasons: [],
    }))
    .sort((a, b) => (Number(b.onDuty) - Number(a.onDuty))
      || (b.score - a.score)
      || (a.currentLoad - b.currentLoad))
}

function clearSelection() {
  selectionVersion++
  selected.value = null
  selectedDetail.value = null
  workers.value = null
  workersFailed.value = false
}

function onQueueChange() {
  page.value = 1
  total.value = 0
  onPageChange()
}

function onPageChange() {
  clearSelection()
  list.value = []
  load()
}

async function selectOrder(row) {
  if (!row) {
    clearSelection()
    return
  }
  const version = ++selectionVersion
  selected.value = row
  workers.value = null
  workersFailed.value = false
  selectedDetail.value = null
  try {
    const [detail, candidates] = await Promise.all([
      api.get(`/orders/${row.id}`),
      api.get(`/orders/${row.id}/eligible-workers`),
    ])
    if (version !== selectionVersion) return
    selected.value = { ...row, workerId: detail.workerId, workerName: detail.workerName }
    selectedDetail.value = detail
    workers.value = candidates
  } catch {
    if (version === selectionVersion) workersFailed.value = true
  }
}

async function reloadSelection(targetId) {
  await Promise.all([load(), loadAllWorkers()])
  if (selected.value?.id !== targetId) return
  const row = list.value.find(o => o.id === targetId)
  await selectOrder(row)
}

async function assign(w) {
  const target = selected.value
  if (!target) {
    ElMessage.warning('请先在左侧选择工单')
    return
  }
  let reason = null
  try {
    if (target.workerId) {
      const { value } = await ElMessageBox.prompt(
        `工单 ${target.orderNo} 已派给「${target.workerName}」，改派需要填写理由。`,
        '改派确认',
        {
          type: 'warning',
          inputPlaceholder: '如：师傅临时请假 / 技能更匹配',
          inputValidator: v => (v && v.trim() ? true : '改派理由不能为空'),
        },
      )
      reason = value.trim()
    } else {
      await ElMessageBox.confirm(`确认将工单 ${target.orderNo} 派给「${w.name}」？`, '派单确认', { type: 'primary' })
    }
  } catch (e) {
    return
  }
  await api.post(`/orders/${target.id}/assign`, { workerId: w.workerId, reason })
  ElMessage.success(target.workerId ? `已改派给 ${w.name}` : `已派单给 ${w.name}，等待师傅接单`)
  await reloadSelection(target.id)
}

/** 手动刷新：转单/回收后队列会有新单，页面不会自己更新 */
function refresh() {
  load()
  loadAllWorkers()
}

/** 切回浏览器标签时如果没选中工单，顺手拉一次最新队列 */
function onWindowFocus() {
  if (document.visibilityState === 'visible' && !selected.value) load()
}

onMounted(async () => {
  ro = new ResizeObserver(entries => {
    const h = entries[0]?.contentRect?.height
    if (h) tableHeight.value = Math.max(200, Math.round(h))
  })
  if (tableWrap.value) ro.observe(tableWrap.value)
  window.addEventListener('resize', onResize)
  window.addEventListener('focus', onWindowFocus)
  document.addEventListener('visibilitychange', onWindowFocus)
  timer = setInterval(() => { now.value = Date.now() }, 30000)
  await Promise.all([load(), loadAllWorkers()])

  // 从超时预警页「去派单」跳进来时，直接选中目标工单
  const targetId = Number(route.query.orderId)
  if (targetId) {
    const row = list.value.find(o => o.id === targetId)
    if (row) {
      await selectOrder(row)
    } else {
      ElMessage.info('该工单不在当前队列，切换队列或刷新后重试')
    }
  }
})

onUnmounted(() => {
  ro?.disconnect()
  window.removeEventListener('resize', onResize)
  window.removeEventListener('focus', onWindowFocus)
  document.removeEventListener('visibilitychange', onWindowFocus)
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.wb { display: flex; flex-direction: column; }
.wb-row { align-items: stretch; }
.wb-col { display: flex; }
.pane { width: 100%; height: 100%; display: flex; flex-direction: column; }
.pane > :deep(.el-card__header) { padding: 12px 16px; }
.pane > :deep(.el-card__body) {
  flex: 1; min-height: 0; padding: 12px 16px; display: flex; flex-direction: column;
}
.pane-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.pane-body { flex: 1; min-height: 0; display: flex; flex-direction: column; }

/* 左栏：表格撑满，分页固定在底部 */
.table-wrap { flex: 1; min-height: 0; overflow: hidden; }
.pager { margin-top: 10px; justify-content: flex-end; flex-shrink: 0; }
.order-cell { display: flex; flex-direction: column; line-height: 1.35; min-width: 0; }
.order-no { font-size: 13px; }
.order-loc {
  font-size: 12px; color: var(--muted);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.order-meta { font-size: 11px; color: #96a2a4; white-space: nowrap; }
.desc-cell {
  display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2;
  overflow: hidden; line-height: 1.45; font-size: 12px; color: #425255;
}
.remain { font-size: 12px; color: var(--teal-deep); }
.remain.danger { color: var(--el-color-danger); font-weight: 500; }

/* 右栏：工单上下文 / 提示条固定，卡片区独立滚动 */
.ctx { background: var(--paper); border: 1px dashed var(--line); border-radius: 10px; padding: 10px 12px; margin-bottom: 10px; flex-shrink: 0; }
.ctx-line { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 13px; }
.ctx-text { color: #536568; }
.ctx-meta {
  display: flex; align-items: center; gap: 12px; flex-wrap: wrap;
  margin-top: 6px; font-size: 12px; color: var(--muted);
}
.ctx-meta b { color: var(--ink); font-weight: 600; }
.ctx-reason {
  margin-top: 6px; padding: 5px 8px; border-left: 3px solid var(--teal);
  background: var(--paper-deep); border-radius: 4px; font-size: 12px; color: #5b6e70;
}
.ctx-desc { font-size: 13px; color: var(--ink); line-height: 1.6; margin-top: 6px; }
.map-link { color: var(--teal-deep); margin-left: 8px; font-size: 12px; text-decoration-color: rgba(10, 95, 98, .35); text-underline-offset: 3px; }
.ctx-imgs { margin-top: 8px; }
.ctx-img { width: 56px; height: 56px; border-radius: 8px; margin-right: 8px; display: inline-block; }
.hint {
  display: flex; align-items: flex-start; gap: 6px; flex-shrink: 0; margin-bottom: 10px;
  background: var(--paper-deep); color: #5b6e70; font-size: 12px; line-height: 1.6;
  border: 1px dashed var(--line); border-radius: 9px; padding: 8px 12px;
}
.hint .el-icon { margin-top: 2px; color: var(--teal); }
.cards-scroll {
  flex: 1; min-height: 0; overflow: auto; padding-right: 2px;
  scrollbar-width: thin; scrollbar-color: #c6cad0 transparent;
}
.cards-scroll::-webkit-scrollbar { width: 8px; }
.cards-scroll::-webkit-scrollbar-thumb { background: #c6cad0; border-radius: 999px; }
.cards-scroll::-webkit-scrollbar-track { background: transparent; }

.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: 12px; }
/* 卡片等高：按钮统一贴底，行内按钮对齐 */
.worker-card { height: 100%; display: flex; flex-direction: column; }
.worker-card > :deep(.el-card__body) {
  flex: 1; padding: 10px 12px; display: flex; flex-direction: column;
}
.worker-card :deep(.el-button) { margin-top: auto; }
.worker-card.disabled { opacity: 0.62; }
.head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }
.row { display: flex; align-items: center; gap: 4px; font-size: 13px; margin: 3px 0; }
.reasons { margin: 6px 0; }
.reason { color: var(--el-color-warning); font-size: 12px; }
.match { color: var(--teal-deep); font-size: 15px; }
.match-reason { color: var(--muted); font-size: 12px; line-height: 1.5; }
.score-factors {
  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 4px 8px;
  margin: 0 0 6px; color: var(--muted); font-size: 12px;
}
.score-factors > div { display: flex; flex-wrap: wrap; gap: 2px 6px; }
.score-factors dd { margin: 0; color: var(--ink); font-variant-numeric: tabular-nums; }

.urgent { color: var(--el-color-danger); font-weight: 700; }
.muted { color: var(--muted); font-size: 12px; }

/* 宽屏：工作台铺满视口高度，左右两栏等宽等高、各自内部滚动 */
@media (min-width: 992px) {
  .wb { height: calc(100dvh - 102px); min-height: 520px; }
  .wb-row { height: 100%; }
  .wb-col { height: 100%; min-height: 0; }
}
@media (max-width: 991px) {
  .wb-col + .wb-col { margin-top: 16px; }
}
</style>
