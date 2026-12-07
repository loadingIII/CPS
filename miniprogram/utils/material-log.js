// 器材申请流水：一条申请只占一个节点，右边标「已领 / 未领取」。
// 状态只看有没有发放，不画进度条，也不再单独生成「已领取」节点。

function statusMeta(row) {
  if (row.status === 'ISSUED') return row.returnPending
    ? { label: '待归还', cls: 's-warn' }
    : { label: '已领', cls: 's-ok' }
  if (row.status === 'CANCELLED') return row.returnedAt
    ? { label: '已退库', cls: 's-muted' }
    : { label: '未领取', cls: 's-muted' }
  return { label: '未领取', cls: 's-warn' }
}

// 未领取时补一句原因，采购中的缺口也算在这里，不另起节点
function stateHint(row) {
  if (row.status === 'ISSUED') return row.returnPending ? '转单后待确认归还' : ''
  if (row.status === 'CANCELLED') return row.returnedAt ? '已领后退库，库存已回补' : '申请已取消'
  if (row.status === 'PURCHASING') return '缺 ' + row.purchaseQuantity + ' ' + row.unit + '，采购中'
  if (row.stock < row.quantity) return '库存不足，需先采购'
  return ''
}

function time(value) {
  return value ? String(value).replace('T', ' ').slice(0, 19) : ''
}

function buildLogs(rows) {
  const logs = []
  ;(rows || [])
    .slice()
    .sort((a, b) => (String(a.createdAt) < String(b.createdAt) ? -1 : String(a.createdAt) > String(b.createdAt) ? 1 : a.id - b.id))
    .forEach(row => {
      const meta = statusMeta(row)
      const desc = [row.materialName + ' × ' + row.quantity + ' ' + row.unit]
      if (row.note) desc.push(row.note)
      const hint = stateHint(row)
      if (hint) desc.push(hint)

      logs.push({
        action: '申请器材',
        operatorName: row.workerName,
        createdAt: time(row.createdAt),
        remark: desc.join(' · '),
        tag: meta.label,
        tagClass: meta.cls,
      })
    })
  return logs
}

module.exports = { buildLogs, statusMeta }
