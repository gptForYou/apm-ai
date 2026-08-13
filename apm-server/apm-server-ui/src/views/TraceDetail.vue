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
              <a-tag :color="spanColor(span)">{{ span.spanType }}</a-tag>
              <div class="op-name" :class="{ 'error-op': span.error }">{{ span.operationName }}</div>
              <a-tag v-if="span.error" color="red">异常</a-tag>
              <span class="duration" :style="{ color: span.error ? '#ff4d4f' : '#8b949e' }">{{ span.endTime - span.startTime }}ms</span>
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
        <a-descriptions :column="1" bordered size="small" :label-style="{ width: '110px', whiteSpace: 'nowrap' }">
          <a-descriptions-item label="操作名">
            <div class="wide-value">{{ currentSpan.operationName }}</div>
          </a-descriptions-item>
          <a-descriptions-item label="Span Type">{{ currentSpan.spanType }}</a-descriptions-item>
          <a-descriptions-item label="耗时">{{ currentSpan.endTime - currentSpan.startTime }}ms</a-descriptions-item>
          <a-descriptions-item v-if="currentSpan.error" label="异常类型">
            <div class="wide-value">{{ currentSpan.errorClass }}</div>
          </a-descriptions-item>
          <a-descriptions-item v-if="currentSpan.error" label="异常消息">
            <span>{{ currentSpan.errorMessage || 'null' }}</span>
          </a-descriptions-item>
          <a-descriptions-item v-if="hasTags" label="标签">
            <div v-for="(val, key) in currentSpan.tags" :key="key" class="tag-line">
              <a-tag color="blue">{{ key }}</a-tag> {{ val }}
            </div>
          </a-descriptions-item>
        </a-descriptions>
        <div v-if="currentSpan.error" style="margin-top: 12px">
          <h4>异常堆栈</h4>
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

const route = useRoute()
const traceId = route.params.traceId
const trace = ref(null)
const loading = ref(true)
const detailVisible = ref(false)
const currentSpan = ref(null)

const openDetail = (span) => {
  currentSpan.value = span
  detailVisible.value = true
}

const closeDetail = () => {
  detailVisible.value = false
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