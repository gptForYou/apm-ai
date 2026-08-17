<template>
  <div>
    <div class="page-head">
      <h2 class="page-title">Arthas 诊断</h2>
      <a-space class="head-actions">
        <a-input
          v-model:value="traceIdQuery"
          placeholder="按 Trace ID 查询"
          allow-clear
          style="width: 260px"
          @pressEnter="handleSearch"
          @change="handleSearch"
        >
          <template #prefix><i class="fas fa-search" style="font-size: 12px; color: #8b949e"></i></template>
        </a-input>
        <a-select v-model:value="autoRefresh" style="width: 110px" size="small">
          <a-select-option :value="0">自动刷新关</a-select-option>
          <a-select-option :value="10">自动刷新10s</a-select-option>
          <a-select-option :value="30">自动刷新30s</a-select-option>
        </a-select>
        <a-button type="primary" size="small" @click="fetchList">
          <i class="fas fa-sync" style="margin-right: 6px"></i>刷新
        </a-button>
        <a-button type="primary" size="small" @click="openTrigger">
          <i class="fas fa-bolt" style="margin-right: 6px"></i>触发诊断
        </a-button>
      </a-space>
    </div>

    <a-card :bordered="false" class="query-card instance-card" title="已注册实例">
      <template #extra>
        <a-button type="link" size="small" @click="fetchInstances">
          <i class="fas fa-sync" style="margin-right: 4px"></i>刷新实例
        </a-button>
      </template>
      <a-table
        :dataSource="instances"
        :columns="instanceColumns"
        rowKey="instanceId"
        size="small"
        :pagination="false"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'arthasUrl'">
            <span v-if="record.arthasUrl" class="mono-cell good-url" title="Agent 自attach，命令将路由到此地址">{{ record.arthasUrl }}</span>
            <span v-else class="muted">未启动</span>
          </template>
          <template v-if="column.key === 'actions'">
            <a-button type="link" size="small" @click="diagnoseInstance(record)">
              <i class="fas fa-bolt" style="margin-right: 4px"></i>对该实例诊断
            </a-button>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-card :bordered="false" class="query-card">
      <a-table
        :dataSource="diagnoses"
        :columns="columns"
        rowKey="id"
        :loading="loading"
        :pagination="false"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'state'">
            <a-tag :color="stateColor(record.state)" class="status-tag">
              <i class="fas fa-circle status-dot"></i>{{ record.state }}
            </a-tag>
          </template>
          <template v-if="column.key === 'reason'">
            <a-tag :color="reasonColor(record.reason)">{{ reasonText(record.reason) }}</a-tag>
          </template>
          <template v-if="column.key === 'command'">
            <span class="mono-cell" :title="record.command">{{ record.command }}</span>
          </template>
          <template v-if="column.key === 'instanceId'">
            <span class="mono-cell" :title="record.instanceId">{{ record.instanceId || '-' }}</span>
          </template>
          <template v-if="column.key === 'targetBaseUrl'">
            <span class="mono-cell" :title="record.targetBaseUrl">{{ record.targetBaseUrl || '-' }}</span>
          </template>
          <template v-if="column.key === 'durationMs'">
            <span class="mono-cell">{{ record.durationMs }}ms</span>
          </template>
          <template v-if="column.key === 'traceId'">
            <router-link v-if="record.traceId" :to="`/trace/${record.traceId}`" class="trace-link">{{ record.traceId }}</router-link>
            <span v-else class="muted">-</span>
          </template>
          <template v-if="column.key === 'createdAt'">
            <span class="time-cell">{{ formatTime(record.createdAt) }}</span>
          </template>
          <template v-if="column.key === 'actions'">
            <a-space>
              <a-button type="link" size="small" @click="openDetail(record)">详情</a-button>
              <a-button type="link" size="small" @click="rerun(record)">重跑</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-drawer
      :open="detailVisible"
      :title="detailTitle"
      width="640px"
      @close="detailVisible = false"
    >
      <template v-if="current">
        <a-descriptions :column="2" size="small" bordered class="desc">
          <a-descriptions-item label="状态">
            <a-tag :color="stateColor(current.state)">{{ current.state }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="耗时">
            <span class="mono-cell">{{ current.durationMs }}ms</span>
          </a-descriptions-item>
          <a-descriptions-item label="原因">
            {{ reasonText(current.reason) }}
          </a-descriptions-item>
          <a-descriptions-item label="服务">
            {{ current.serviceName || '-' }}
          </a-descriptions-item>
          <a-descriptions-item label="实例">
            <span class="mono-cell">{{ current.instanceId || '-' }}</span>
          </a-descriptions-item>
          <a-descriptions-item label="Trace ID" :span="2">
            <router-link v-if="current.traceId" :to="`/trace/${current.traceId}`" class="trace-link">{{ current.traceId }}</router-link>
            <span v-else class="muted">-</span>
          </a-descriptions-item>
          <a-descriptions-item label="目标地址" :span="2">
            <span class="mono-cell">{{ current.targetBaseUrl || '-' }}</span>
          </a-descriptions-item>
          <a-descriptions-item label="命令" :span="2">
            <span class="mono-cell">{{ current.command || '-' }}</span>
          </a-descriptions-item>
        </a-descriptions>

        <a-tabs size="small" class="detail-tabs" :activeKey="activeTab" @change="(k) => (activeTab = k)">
          <a-tab-pane key="summary" tab="摘要">
            <pre class="code-block">{{ current.summary }}</pre>
          </a-tab-pane>
          <a-tab-pane key="raw" tab="原始输出">
            <a-space style="margin-bottom: 8px">
              <a-button size="small" type="primary" ghost @click="copyRaw">
                <i class="fas fa-copy" style="margin-right: 4px"></i>复制
              </a-button>
            </a-space>
            <pre class="code-block raw">{{ current.rawJson }}</pre>
          </a-tab-pane>
        </a-tabs>
      </template>
    </a-drawer>

    <a-modal
      :open="triggerVisible"
      title="触发诊断"
      width="620px"
      @ok="doTrigger"
      @cancel="triggerVisible = false"
      :confirmLoading="triggering"
    >
      <a-form layout="vertical">
        <a-form-item label="触发方式">
          <a-radio-group v-model:value="triggerMode" button-style="solid">
            <a-radio-button value="command">直接命令</a-radio-button>
            <a-radio-button value="trace">按 Trace 自动定位</a-radio-button>
          </a-radio-group>
        </a-form-item>

        <template v-if="triggerMode === 'command'">
          <a-form-item label="Arthas 命令">
            <a-textarea
              v-model:value="triggerCommand"
              :rows="2"
              placeholder="例如: trace com.apm.demo.controller.ChainController slow -n 5"
            />
          </a-form-item>
          <a-row :gutter="12">
            <a-col :span="6">
              <a-form-item label="原因">
                <a-select v-model:value="triggerReason">
                  <a-select-option value="MANUAL">MANUAL</a-select-option>
                  <a-select-option value="SLOW">SLOW</a-select-option>
                  <a-select-option value="ERROR">ERROR</a-select-option>
                </a-select>
              </a-form-item>
            </a-col>
            <a-col :span="6">
              <a-form-item label="服务名">
                <a-input v-model:value="triggerServiceName" placeholder="服务名(可选)" />
              </a-form-item>
            </a-col>
            <a-col :span="6">
              <a-form-item label="实例 ID">
                <a-input v-model:value="triggerInstanceId" placeholder="实例ID(可选)" />
              </a-form-item>
            </a-col>
            <a-col :span="6">
              <a-form-item label="Trace ID">
                <a-input v-model:value="triggerTraceId" placeholder="Trace ID(可选)" />
              </a-form-item>
            </a-col>
          </a-row>
        </template>

        <template v-else>
          <a-form-item label="Trace ID">
            <a-input v-model:value="triggerTraceId" placeholder="输入需要诊断的 Trace ID" />
          </a-form-item>
          <a-form-item label="原因">
            <a-radio-group v-model:value="triggerReason" button-style="solid">
              <a-radio-button value="SLOW">SLOW</a-radio-button>
              <a-radio-button value="ERROR">ERROR</a-radio-button>
            </a-radio-group>
          </a-form-item>
        </template>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import axios from 'axios'
import dayjs from 'dayjs'
import { message } from 'ant-design-vue'

const diagnoses = ref([])
const instances = ref([])
const loading = ref(false)
const autoRefresh = ref(10)
const traceIdQuery = ref('')
const detailVisible = ref(false)
const current = ref(null)
const activeTab = ref('summary')
const triggerVisible = ref(false)
const triggerMode = ref('command')
const triggerCommand = ref('')
const triggerReason = ref('MANUAL')
const triggerServiceName = ref('')
const triggerInstanceId = ref('')
const triggerTraceId = ref('')
const triggering = ref(false)
let timer = null

const columns = [
  { title: '状态', key: 'state', width: 110 },
  { title: '原因', key: 'reason', width: 90 },
  { title: '命令', key: 'command' },
  { title: '实例', key: 'instanceId', width: 160 },
  { title: '目标地址', key: 'targetBaseUrl', width: 200 },
  { title: '耗时', key: 'durationMs', width: 100 },
  { title: 'Trace ID', key: 'traceId', width: 150 },
  { title: '时间', key: 'createdAt', width: 170 },
  { title: '操作', key: 'actions', width: 120, align: 'center' }
]

const instanceColumns = [
  { title: '服务', key: 'serviceName', dataIndex: 'serviceName', width: 140 },
  { title: '实例 ID', key: 'instanceId', dataIndex: 'instanceId' },
  { title: '主机', key: 'host', dataIndex: 'host', width: 140 },
  { title: 'Arthas 地址', key: 'arthasUrl', dataIndex: 'arthasUrl', width: 240 },
  { title: '操作', key: 'actions', width: 130, align: 'center' }
]

const fetchList = async () => {
  loading.value = true
  try {
    const params = { limit: 50 }
    if (traceIdQuery.value.trim()) params.traceId = traceIdQuery.value.trim()
    const res = await axios.get('/api/diagnose', { params })
    diagnoses.value = res.data.diagnoses || []
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

const handleSearch = () => {
  fetchList()
}

const fetchInstances = async () => {
  try {
    const res = await axios.get('/api/diagnose/instances')
    instances.value = res.data.instances || []
  } catch (e) {
    console.error(e)
  }
}

const diagnoseInstance = (record) => {
  triggerServiceName.value = record.serviceName || ''
  triggerInstanceId.value = record.instanceId || ''
  triggerMode.value = 'command'
  triggerCommand.value = ''
  triggerReason.value = 'MANUAL'
  triggerVisible.value = true
}

const openDetail = async (record) => {
  current.value = record
  activeTab.value = 'summary'
  detailVisible.value = true
  try {
    const res = await axios.get(`/api/diagnose/${record.id}`)
    current.value = res.data
  } catch (e) {
    console.error(e)
  }
}

const openTrigger = () => {
  triggerMode.value = 'command'
  triggerCommand.value = ''
  triggerReason.value = 'MANUAL'
  triggerServiceName.value = ''
  triggerInstanceId.value = ''
  triggerTraceId.value = ''
  triggerVisible.value = true
}

const doTrigger = async () => {
  triggering.value = true
  try {
    const body = {}
    if (triggerMode.value === 'command') {
      body.command = triggerCommand.value
      if (triggerReason.value) body.reason = triggerReason.value
      if (triggerServiceName.value) body.serviceName = triggerServiceName.value
      if (triggerInstanceId.value) body.instanceId = triggerInstanceId.value
      if (triggerTraceId.value) body.traceId = triggerTraceId.value
    } else {
      body.traceId = triggerTraceId.value
      body.reason = triggerReason.value
    }
    if (!body.command && !body.traceId) {
      message.warning('请填写命令或 Trace ID')
      return
    }
    const res = await axios.post('/api/diagnose', body)
    triggerVisible.value = false
    message.success(`已触发，状态: ${res.data.state}`)
    fetchList()
  } catch (e) {
    message.error(e.response && e.response.data && e.response.data.error ? e.response.data.error : '触发失败')
  } finally {
    triggering.value = false
  }
}

const rerun = async (record) => {
  try {
    const body = {}
    if (record.command) body.command = record.command
    if (record.traceId) body.traceId = record.traceId
    if (record.reason) body.reason = record.reason
    if (record.serviceName) body.serviceName = record.serviceName
    if (record.instanceId) body.instanceId = record.instanceId
    const res = await axios.post('/api/diagnose', body)
    message.success(`已触发，状态: ${res.data.state}`)
    fetchList()
  } catch (e) {
    message.error('重跑失败')
  }
}

const copyRaw = async () => {
  try {
    await navigator.clipboard.writeText(current.value && current.value.rawJson || '')
    message.success('已复制')
  } catch (e) {
    message.error('复制失败')
  }
}

const formatTime = (ts) => dayjs(ts).format('YYYY-MM-DD HH:mm:ss')

const stateColor = (s) => {
  const map = { SUCCEEDED: 'green', TIMEOUT: 'orange', FAILED: 'red', ERROR: 'red', RUNNING: 'processing' }
  return map[s] || 'default'
}

const reasonText = (r) => {
  const map = { SLOW: '慢链路', ERROR: '异常', MANUAL: '手动' }
  return map[r] || r || '-'
}

const reasonColor = (r) => {
  const map = { SLOW: 'orange', ERROR: 'red', MANUAL: 'blue' }
  return map[r] || 'default'
}

const detailTitle = computed(() => current.value ? `诊断详情 - ${current.value.id}` : '诊断详情')

onMounted(() => {
  fetchList()
  fetchInstances()
  timer = setInterval(() => {
    if (autoRefresh.value > 0) {
      fetchList()
      fetchInstances()
    }
  }, autoRefresh.value * 1000)
})

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.page-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.page-title {
  margin: 0;
  padding-left: 12px;
  line-height: 1.4;
  font-weight: 700;
  letter-spacing: 1px;
  color: #e6edf3;
  background: linear-gradient(90deg, #58a6ff 0%, #e6edf3 100%);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}

.head-actions {
  align-items: center;
}

.query-card {
  border: 1px solid #21262d;
  border-radius: 12px;
}

.instance-card {
  margin-bottom: 16px;
}

.good-url {
  color: #7ee787;
}

.status-tag {
  border: none;
  font-weight: 600;
  font-family: 'Consolas', 'Courier New', monospace;
}

.status-dot {
  font-size: 6px;
  margin-right: 5px;
  vertical-align: middle;
}

.mono-cell {
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  color: #e6edf3;
}

.trace-link {
  color: #58a6ff;
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
}
.trace-link:hover {
  color: #79c0ff;
  text-decoration: underline;
}

.time-cell {
  color: #8b949e;
  font-size: 12px;
  font-family: 'Consolas', 'Courier New', monospace;
}

.muted {
  color: #8b949e;
}

.desc {
  margin-bottom: 16px;
}

.detail-tabs {
  margin-top: 4px;
}

.code-block {
  margin: 0;
  padding: 12px;
  border: 1px solid #21262d;
  border-radius: 8px;
  background: #0d1117;
  color: #c9d1d9;
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 420px;
  overflow: auto;
}

.code-block.raw {
  max-height: 460px;
}
</style>