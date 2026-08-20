<template>
  <div>
    <div class="page-head">
      <h2 style="margin-top: 0">日志查询</h2>
    </div>
    <a-card :bordered="false" title="日志检索" class="query-card">
      <template #extra>
        <a-form layout="inline" class="search-form">
          <a-form-item label="服务名">
            <a-select
              v-model:value="serviceName"
              placeholder="全部服务"
              style="width: 170px"
              allow-clear
              :loading="servicesLoading"
              @change="handleSearch"
            >
              <a-select-option v-for="s in services" :key="s" :value="s">{{ s }}</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="日志级别">
            <a-select
              v-model:value="level"
              placeholder="全部"
              style="width: 130px"
              allow-clear
            >
              <a-select-option value="DEBUG">DEBUG</a-select-option>
              <a-select-option value="INFO">INFO</a-select-option>
              <a-select-option value="WARN">WARN</a-select-option>
              <a-select-option value="ERROR">ERROR</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="Trace ID">
            <a-input
              v-model:value="traceIdQuery"
              placeholder="Trace ID"
              style="width: 200px"
              allow-clear
            />
          </a-form-item>
          <a-form-item label="内容">
            <a-input
              v-model:value="contentQuery"
              placeholder="日志内容模糊搜索"
              style="width: 200px"
              allow-clear
            />
          </a-form-item>
          <a-form-item>
            <a-space>
              <a-button type="primary" @click="handleSearch">
                <i class="fas fa-search" style="margin-right: 6px"></i>查询
              </a-button>
              <a-button @click="reset">重置</a-button>
            </a-space>
          </a-form-item>
        </a-form>
      </template>

      <a-table
        :dataSource="logs"
        :columns="columns"
        rowKey="id"
        :loading="loading"
        size="small"
        :scroll="{ x: 'max-content' }"
        :pagination="pagination"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'level'">
            <a-tag :color="levelColor(record.level)" class="level-tag">
              <i class="fas fa-circle level-dot" :style="{ color: levelHex(record.level) }"></i>
              {{ record.level }}
            </a-tag>
          </template>
          <template v-if="column.key === 'serviceName'">
            <a-tag color="processing">{{ record.serviceName }}</a-tag>
          </template>
          <template v-if="column.key === 'time'">
            <span class="log-time">{{ formatTime(record.timestamp) }}</span>
          </template>
          <template v-if="column.key === 'thread'">
            <span class="log-thread">{{ record.thread }}</span>
          </template>
          <template v-if="column.key === 'message'">
            <a-tooltip placement="topLeft" :title="record.highlightedMessage || record.message">
              <span
                class="log-message"
                :class="{ 'log-error': record.level === 'ERROR', 'log-warn': record.level === 'WARN' }"
                v-html="record.highlightedMessage || escapeHtml(record.message)"
              ></span>
            </a-tooltip>
          </template>
          <template v-if="column.key === 'stackTrace'">
            <a-button
              v-if="record.stackTrace"
              size="small"
              type="link"
              @click="showStack(record)"
            >查看堆栈</a-button>
            <span v-else>-</span>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal
      v-model:open="stackVisible"
      title="堆栈信息"
      :footer="null"
      width="100%"
      :style="{ maxWidth: '100%', top: 0, paddingBottom: '0', margin: '0' }"
      :bodyStyle="{ height: 'calc(100vh - 110px)', padding: '16px' }"
      wrapClassName="stack-modal"
    >
      <pre class="stack-content">{{ currentStack }}</pre>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import axios from 'axios'
import dayjs from 'dayjs'

const level = ref(undefined)
const traceIdQuery = ref('')
const contentQuery = ref('')
const serviceName = ref('')
const services = ref([])
const servicesLoading = ref(false)
const logs = ref([])
const loading = ref(false)

const pagination = ref({
  pageSize: 50,
  current: 1,
  showSizeChanger: true,
  pageSizeOptions: ['20', '50', '100', '200'],
  showTotal: (total) => `共 ${total} 条`
})

const onTableChange = (pag) => {
  pagination.value.pageSize = pag.pageSize
  pagination.value.current = pag.current || 1
  fetchLogs()
}

const stackVisible = ref(false)
const currentStack = ref('')

const columns = [
  {
    title: '服务',
    key: 'serviceName',
    dataIndex: 'serviceName',
    width: 140,
    ellipsis: true
  },
  {
    title: '级别',
    key: 'level',
    width: 80,
    align: 'center'
  },
  {
    title: '时间',
    key: 'time',
    width: 170
  },
  {
    title: '线程',
    key: 'thread',
    dataIndex: 'thread',
    width: 160,
    ellipsis: true
  },
  {
    title: 'Trace ID',
    key: 'traceId',
    dataIndex: 'traceId',
    width: 220,
    ellipsis: true
  },
  {
    title: '日志内容',
    key: 'message',
    width: 400,
    ellipsis: true
  },
  {
    title: '堆栈',
    key: 'stackTrace',
    width: 90,
    align: 'center'
  }
]

const levelColor = (lvl) => {
  const map = { DEBUG: 'default', INFO: 'green', WARN: 'orange', ERROR: 'red' }
  return map[lvl] || 'default'
}

const levelHex = (lvl) => {
  const map = { DEBUG: '#8b949e', INFO: '#00e676', WARN: '#ffb74d', ERROR: '#ff5252' }
  return map[lvl] || '#8b949e'
}

const fetchLogs = async () => {
  loading.value = true
  try {
    const end = Date.now()
    const start = end - 3600000 // 最近1小时
    const offset = (pagination.value.current - 1) * pagination.value.pageSize
    const params = { start, end, limit: pagination.value.pageSize, offset }
    if (serviceName.value) params.service = serviceName.value
    if (level.value) params.level = level.value
    if (traceIdQuery.value) params.traceId = traceIdQuery.value
    if (contentQuery.value) params.content = contentQuery.value
    const res = await axios.get('/api/logs', { params })
    logs.value = res.data.logs || []
    pagination.value.total = res.data.total
  } catch (e) {
    console.error(e)
    logs.value = []
  } finally {
    loading.value = false
  }
}

const formatTime = (ts) => dayjs(ts).format('YYYY-MM-DD HH:mm:ss')

const escapeHtml = (s) => (s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')

const handleSearch = () => {
  pagination.value.current = 1
  fetchLogs()
}

const showStack = (record) => {
  currentStack.value = record.stackTrace || ''
  stackVisible.value = true
}

const reset = () => {
  level.value = undefined
  traceIdQuery.value = ''
  contentQuery.value = ''
  serviceName.value = ''
  handleSearch()
}

const fetchServices = async () => {
  servicesLoading.value = true
  try {
    const res = await axios.get('/api/metrics/services')
    services.value = res.data || []
  } catch (e) {
    console.error(e)
  } finally {
    servicesLoading.value = false
  }
}

onMounted(() => {
  fetchServices()
  fetchLogs()
})
</script>

<style scoped>
.log-message {
  display: block;
  word-break: break-all;
  white-space: normal;
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  color: #c9d1d9;
}
.log-message :deep(.log-hl) {
  background: #ffb74d;
  color: #1c2333;
  border-radius: 2px;
  padding: 0 1px;
  font-weight: 600;
}
.log-error {
  color: #ff5252;
}
.log-warn {
  color: #ffb74d;
}
.level-tag {
  border: none;
  font-weight: 600;
  font-family: 'Consolas', 'Courier New', monospace;
}
.level-dot {
  font-size: 6px;
  margin-right: 5px;
  vertical-align: middle;
}
.log-time {
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  color: #8b949e;
}
.log-thread {
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  color: #a5d6ff;
}
.search-form {
  gap: 4px;
  row-gap: 8px;
  flex-wrap: wrap;
}

.page-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.page-head h2 {
  display: inline;
  background: linear-gradient(90deg, #ffb74d, #ff7ab6);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
}

.query-card {
  border: 1px solid #21262d;
  border-radius: 12px;
}
</style>

<style>
.stack-modal {
  max-width: 100%;
}
.stack-modal .ant-modal-content {
  background-color: #1c2333;
}
.stack-content {
  margin: 0;
  height: 100%;
  overflow: auto;
  white-space: pre;
  word-break: break-all;
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  line-height: 1.5;
  color: #e6edf3;
}
</style>