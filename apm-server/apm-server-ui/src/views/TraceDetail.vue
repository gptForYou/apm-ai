<template>
  <div>
    <a-page-header title="Trace 详情" :sub-title="traceId" @back="$router.push('/')" />

    <a-card v-if="trace" :bordered="false" style="margin-top: 16px; border: 1px solid #21262d; border-radius: 12px">
      <a-descriptions :column="4" bordered size="small">
        <a-descriptions-item label="Trace ID">{{ trace.traceId }}</a-descriptions-item>
        <a-descriptions-item label="总耗时">{{ trace.duration }}ms</a-descriptions-item>
        <a-descriptions-item label="Span 数">{{ trace.spans ? trace.spans.length : 0 }}</a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="trace.error ? 'red' : 'green'">{{ trace.error ? 'ERROR' : 'OK' }}</a-tag>
        </a-descriptions-item>
      </a-descriptions>

      <!-- 树状 Span 图 -->
      <div style="margin-top: 24px">
        <h3>Span 树</h3>
        <a-tree :tree-data="treeData" default-expand-all :block-node="true">
<template #title="{ span }">
              <div class="node-row clickable" :class="{ 'row-error': span.error }" :style="rowStyle(span)" @click="openDetail(span)">
                <span class="type-bar" :style="{ backgroundColor: spanColor(span) }"></span>
                <a-tag :color="spanColor(span)" class="span-type-tag">{{ span.spanType }}</a-tag>
                <div class="op-name" :class="{ 'error-op': span.error }" :style="{ color: opColor(span) }">{{ span.operationName }}</div>
                <a-tag v-if="span.error" color="red" class="err-tag">异常</a-tag>
                <span class="duration" :style="durStyle(span)">{{ span.endTime - span.startTime }}ms</span>
              </div>
            </template>
        </a-tree>
        <div style="margin-top: 12px; display: flex; gap: 16px; flex-wrap: wrap; color: #8b949e; font-size: 12px;">
          <span><span class="legend-bar" style="background:#1890ff"></span>入口 (ENTRY)</span>
          <span><span class="legend-bar" style="background:#52c41a"></span>本地调用 (LOCAL)</span>
          <span><span class="legend-bar" style="background:#fa8c16"></span>数据库 (DATABASE)</span>
          <span><span class="legend-bar" style="background:#13c2c2"></span>缓存 (CACHE)</span>
          <span><span class="legend-bar" style="background:#722ed1"></span>HTTP 调用</span>
          <span><span class="legend-bar" style="background:#eb2f96"></span>RPC / MQ</span>
          <span><span class="legend-bar" style="background:#ff4d4f"></span>异常</span>
        </div>
      </div>
    </a-card>

    <a-spin v-else-if="loading" style="display: block; margin-top: 100px; text-align: center" />

    <!-- Span 详情 -->
    <a-modal v-model:open="detailVisible" title="Span 详情" :width="'100vw'" :footer="false" wrap-class-name="detail-fullscreen">
      <template v-if="currentSpan">
        <h3 class="section-title">元信息</h3>
        <div class="meta-grid">
          <div class="meta-item">
            <span class="meta-label">Endpoint</span>
            <span class="meta-value endpoint-val">{{ currentSpan.operationName }}</span>
          </div>
          <div class="meta-item">
            <span class="meta-label">类型</span>
            <span class="meta-value">
              <a-tag :color="spanTagColor(currentSpan)" class="type-tag">{{ currentSpan.spanType }}</a-tag>
            </span>
          </div>
          <div class="meta-item">
            <span class="meta-label">开始</span>
            <span class="meta-value time-val">{{ formatTime(currentSpan.startTime) }}</span>
          </div>
          <div class="meta-item">
            <span class="meta-label">耗时</span>
            <span class="meta-value" :style="durColor(currentSpan.endTime - currentSpan.startTime)">{{ durationMs.toFixed(1) }} ms</span>
          </div>
        </div>

        <h3 class="section-title">标签</h3>
        <div v-if="hasTags" class="tags-block">
          <div v-for="(val, key) in currentSpan.tags" :key="key" class="tag-item">
            <span class="tag-key">{{ key }}</span>
            <span
              class="tag-value"
              :class="{ 'sql-val': isSqlTag(key), 'copyable': key === 'db.statement.sql' }"
              :title="key === 'db.statement.sql' ? '点击复制' : ''"
              @click="key === 'db.statement.sql' && copyTag(key, val)"
            >
              {{ val }}
              <i v-if="key === 'db.statement.sql'" class="fas fa-copy copy-icon" :class="{ 'copied': copiedKey === key }"></i>
            </span>
          </div>
        </div>
        <div v-else class="empty-tip">无标签</div>

        <div v-if="currentSpan.error" style="margin-top: 16px">
          <h3 class="section-title error-title">异常</h3>
          <div class="tag-item" v-if="currentSpan.errorClass">
            <span class="tag-key">异常类型</span>
            <span class="tag-value err-val">{{ currentSpan.errorClass }}</span>
          </div>
          <div class="tag-item" v-if="currentSpan.errorMessage">
            <span class="tag-key">异常消息</span>
            <span class="tag-value err-val">{{ currentSpan.errorMessage }}</span>
          </div>
          <pre class="error-stack">{{ currentSpan.errorStack || '无' }}</pre>
        </div>
      </template>
      <div class="detail-footer">
        <a-button type="primary" @click="closeDetail">关闭</a-button>
      </div>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, onMounted, computed } from 'vue'
import { useRoute } from 'vue-router'
import axios from 'axios'
import dayjs from 'dayjs'
import { message } from 'ant-design-vue'

const route = useRoute()
const traceId = route.params.traceId
const trace = ref(null)
const loading = ref(true)
const detailVisible = ref(false)
const currentSpan = ref(null)
const copiedKey = ref(null)

const openDetail = (span) => {
  currentSpan.value = span
  detailVisible.value = true
}

const closeDetail = () => {
  detailVisible.value = false
}

const formatTime = (t) => {
  return dayjs(t).format('YYYY-MM-DD HH:mm:ss')
}

const durationMs = computed(() => {
  const s = currentSpan.value
  return s ? s.endTime - s.startTime : 0
})

const isSqlTag = (key) => key.startsWith('db.') || key.includes('sql')

const copyTag = async (key, val) => {
  try {
    await navigator.clipboard.writeText(String(val))
    copiedKey.value = key
    message.success('复制成功')
    setTimeout(() => {
      if (copiedKey.value === key) copiedKey.value = null
    }, 1500)
  } catch (e) {
    message.error('复制失败')
  }
}

const durColor = (ms) => {
  if (ms < 50) return { color: '#00e676', fontWeight: 600 }
  if (ms < 200) return { color: '#ffb74d', fontWeight: 600 }
  return { color: '#ff5252', fontWeight: 600 }
}

const spanTagColor = (span) => {
  if (span.error) return 'red'
  const layer = (span.spanLayer || '').toUpperCase()
  if (layer === 'DATABASE') return 'orange'
  if (layer === 'CACHE') return 'cyan'
  if (span.spanType === 'ENTRY') return 'blue'
  if (span.spanType === 'EXIT') {
    if (layer === 'HTTP') return 'purple'
    if (layer === 'RPC' || layer === 'MQ') return 'magenta'
    return 'orange'
  }
  return 'green'
}

const hasTags = computed(() => {
  const s = currentSpan.value
  return !!(s && s.tags && Object.keys(s.tags).length)
})

const fetchTrace = async () => {
  try {
    const res = await axios.get(`/api/traces/${traceId}`)
    trace.value = res.data
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

const spanColor = (span) => {
  if (span.error) return '#ff4d4f'
  const layer = (span.spanLayer || '').toUpperCase()
  if (layer === 'DATABASE') return '#fa8c16'
  if (layer === 'CACHE') return '#13c2c2'
  if (span.spanType === 'ENTRY') return '#1890ff'
  if (span.spanType === 'EXIT') {
    if (layer === 'RPC') return '#eb2f96'
    if (layer === 'MQ') return '#eb2f96'
    if (layer === 'HTTP') return '#722ed1'
    return '#fa8c16'
  }
  return '#52c41a'
}

const opColor = (span) => {
  if (span.error) return '#ff5252'
  const layer = (span.spanLayer || '').toUpperCase()
  if (layer === 'DATABASE') return '#ffb74d'
  if (layer === 'CACHE') return '#5cdbd3'
  if (span.spanType === 'ENTRY') return '#79c0ff'
  if (span.spanType === 'EXIT') {
    if (layer === 'HTTP') return '#b39ddb'
    if (layer === 'RPC' || layer === 'MQ') return '#f06595'
    return '#ffb74d'
  }
  return '#7ee787'
}

const durStyle = (span) => {
  if (span.error) return { color: '#ff5252', fontWeight: 600 }
  const dur = span.endTime - span.startTime
  if (dur >= 200) return { color: '#ff5252', fontWeight: 600 }
  if (dur >= 50) return { color: '#ffb74d', fontWeight: 600 }
  return { color: '#8b949e' }
}

const rowStyle = (span) => {
  if (span.error) return { border: '1px solid rgba(255,77,79,0.5)', borderRadius: '4px' }
  return {}
}

const barStyle = (span) => {
  if (!trace.value) return {}
  const totalDuration = trace.value.duration || 1
  const offset = ((span.startTime - trace.value.startTime) / totalDuration) * 100
  const width = Math.max(((span.endTime - span.startTime) / totalDuration) * 100, 1)
  return {
    left: `${offset}%`,
    width: `${width}%`,
    backgroundColor: span.error ? '#ff4d4f' : '#1890ff'
  }
}

const treeData = computed(() => {
  if (!trace.value || !trace.value.spans) return []
  const spans = [...trace.value.spans].sort((a, b) => a.startTime - b.startTime)
  const byId = new Map()
  const nodes = new Map()
  for (const s of spans) {
    const node = { key: s.spanId, span: s, children: [] }
    nodes.set(s.spanId, node)
    byId.set(s.spanId, s)
  }
  const roots = []
  for (const s of spans) {
    const node = nodes.get(s.spanId)
    const pid = s.parentSpanId
    const parent = (pid && byId.has(pid)) ? nodes.get(pid) : null
    if (parent) {
      parent.children.push(node)
    } else {
      roots.push(node)
    }
  }
  return roots
})

onMounted(fetchTrace)
</script>

<style scoped>
.node-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  padding: 2px 0;
}
.clickable {
  cursor: pointer;
  border-radius: 4px;
  transition: background 0.2s;
}
.clickable:hover {
  background: rgba(24, 144, 255, 0.12);
}
.row-error {
  background: rgba(255, 77, 79, 0.08);
}
.clickable.row-error:hover {
  background: rgba(255, 77, 79, 0.16);
}
.type-bar {
  width: 4px;
  height: 18px;
  border-radius: 2px;
  flex-shrink: 0;
}
.span-type-tag {
  border: none;
  font-weight: 600;
  font-size: 11px;
}
.err-tag {
  border: none;
  font-weight: 600;
}
.legend-bar {
  display: inline-block;
  width: 12px;
  height: 12px;
  border-radius: 2px;
  margin-right: 4px;
  vertical-align: middle;
}
.op-name {
  flex: 1;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  min-width: 0;
}
.error-op {
  color: #ff4d4f;
}
.duration {
  color: #8b949e;
  font-size: 12px;
  flex-shrink: 0;
  min-width: 70px;
  text-align: right;
}
.tag-line {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  word-break: break-all;
}
.section-title {
  font-size: 14px;
  font-weight: 600;
  color: #c9d1d9;
  margin: 16px 0 8px;
  padding: 8px 12px;
  border-radius: 6px;
  border-left: 3px solid #00d2ff;
  background: linear-gradient(90deg, rgba(0, 210, 255, 0.12), rgba(0, 210, 255, 0.02));
}
.error-title {
  border-left-color: #ff5252;
  background: linear-gradient(90deg, rgba(255, 82, 82, 0.14), rgba(255, 82, 82, 0.03));
}
.meta-grid {
  display: grid;
  grid-template-columns: 1fr;
  gap: 12px 24px;
  padding: 4px 12px;
}
.meta-item {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}
.meta-label {
  color: #58a6ff;
  font-size: 12px;
  flex-shrink: 0;
  width: 72px;
  font-family: monospace;
  white-space: nowrap;
}
.meta-value {
  color: #c9d1d9;
  word-break: break-all;
}
.endpoint-val {
  color: #58a6ff;
  font-family: 'Consolas', 'Courier New', monospace;
}
.time-val {
  font-family: 'Consolas', 'Courier New', monospace;
  color: #8b949e;
}
.type-tag {
  font-weight: 600;
  border: none;
}
.tags-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 4px 12px;
}
.tag-item {
  display: flex;
  align-items: baseline;
  gap: 12px;
  word-break: break-all;
  padding: 6px 10px;
  border-radius: 6px;
  background: rgba(22, 27, 34, 0.6);
  border: 1px solid rgba(48, 54, 61, 0.4);
  transition: background 0.2s, border-color 0.2s;
}
.tag-item:hover {
  background: rgba(0, 210, 255, 0.05);
  border-color: rgba(0, 210, 255, 0.3);
}
.tag-key {
  color: #58a6ff;
  font-size: 12px;
  flex-shrink: 0;
  min-width: 120px;
  font-family: monospace;
}
.tag-value {
  color: #c9d1d9;
  word-break: break-all;
}
.sql-val {
  color: #ffb74d;
  font-family: 'Consolas', 'Courier New', monospace;
}
.copyable {
  cursor: pointer;
  transition: color 0.2s;
}
.copyable:hover {
  color: #00d2ff;
}
.copy-icon {
  margin-left: 8px;
  font-size: 12px;
  color: #8b949e;
}
.copy-icon.copied {
  color: #00e676;
}
.err-val {
  color: #ff5252;
}
.empty-tip {
  color: #8b949e;
  font-size: 12px;
  padding: 4px 12px;
}
.wide-value {
  word-break: break-all;
  white-space: normal;
}
.detail-footer {
  margin-top: 16px;
  text-align: center;
}
.error-stack {
  background: #1c2333;
  border: 1px solid #21262d;
  border-radius: 4px;
  padding: 12px;
  font-size: 12px;
  max-height: 400px;
  overflow: auto;
  margin: 0;
  white-space: pre-wrap;
  word-break: break-all;
  color: #c9d1d9;
}
</style>

<style>
.detail-fullscreen {
  overflow: hidden;
}
.detail-fullscreen .ant-modal {
  width: 100vw !important;
  max-width: 100vw !important;
  height: 100vh;
  top: 0;
  padding-bottom: 0;
  margin: 0;
}
.detail-fullscreen .ant-modal-content {
  height: 100vh;
  display: flex;
  flex-direction: column;
  border-radius: 0;
  background-color: #161b22;
}
.detail-fullscreen .ant-modal-body {
  flex: 1;
  overflow: auto;
}
</style>