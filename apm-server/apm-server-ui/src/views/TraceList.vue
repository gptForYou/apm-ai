<template>
  <div>
    <div class="page-head">
      <h2 class="page-title">链路追踪</h2>
    </div>
    <a-card :bordered="false" class="query-card">
      <a-form layout="vertical" :model="query" class="search-form">
        <a-row :gutter="24">
          <a-col :xs="24" :sm="12" :md="8" :lg="6">
            <a-form-item label="服务名">
              <a-select
                v-model:value="serviceName"
                placeholder="全部服务"
                style="width: 100%"
                allow-clear
                :loading="servicesLoading"
              >
                <a-select-option v-for="s in services" :key="s" :value="s">{{ s }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12" :md="8" :lg="6">
            <a-form-item label="Trace ID">
              <a-input
                v-model:value="traceIdQuery"
                placeholder="Trace ID"
                allow-clear
              />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12" :md="8" :lg="6">
            <a-form-item label="Endpoint">
              <a-input
                v-model:value="endpointQuery"
                placeholder="操作名模糊搜索"
                allow-clear
              />
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12" :md="8" :lg="6">
            <a-form-item label="状态">
              <a-select v-model:value="status" placeholder="全部" allow-clear>
                <a-select-option value="error">错误</a-select-option>
                <a-select-option value="ok">正常</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12" :md="8" :lg="6">
            <a-form-item label="耗时(ms)">
              <a-space style="width: 100%">
                <a-input-number
                  v-model:value="minDuration"
                  :min="0"
                  placeholder="最小"
                  style="width: 100%"
                />
                <span style="color: #8b949e">~</span>
                <a-input-number
                  v-model:value="maxDuration"
                  :min="0"
                  placeholder="最大"
                  style="width: 100%"
                />
              </a-space>
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12" :md="8" :lg="6">
            <a-form-item label="排序">
              <a-space style="width: 100%">
                <a-select v-model:value="sort" style="width: 100%">
                  <a-select-option value="startTime">按时间</a-select-option>
                  <a-select-option value="duration">按耗时</a-select-option>
                </a-select>
                <a-select v-model:value="order" style="width: 100%">
                  <a-select-option value="desc">降序</a-select-option>
                  <a-select-option value="asc">升序</a-select-option>
                </a-select>
              </a-space>
            </a-form-item>
          </a-col>
          <a-col :xs="24" :sm="12" :md="8" :lg="6">
            <a-form-item label="操作">
              <a-space style="width: 100%">
                <a-button type="primary" block @click="handleSearch">
                  <i class="fas fa-search" style="margin-right: 6px"></i>查询
                </a-button>
                <a-button block @click="reset">重置</a-button>
              </a-space>
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>

      <a-table
        :dataSource="traces"
        :columns="columns"
        rowKey="traceId"
        :loading="loading"
        :pagination="pagination"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'traceId'">
            <router-link :to="`/trace/${record.traceId}`" class="trace-link">{{ record.traceId }}</router-link>
          </template>
          <template v-if="column.key === 'endpoint'">
            <span class="endpoint-cell">{{ record.endpoint }}</span>
          </template>
          <template v-if="column.key === 'serviceName'">
            <a-tag color="processing">{{ record.serviceName }}</a-tag>
          </template>
          <template v-if="column.key === 'duration'">
            <span class="dur-cell" :style="durColor(record.duration)">{{ record.duration }}ms</span>
          </template>
          <template v-if="column.key === 'error'">
            <a-tag :color="record.error ? 'red' : 'green'" class="status-tag">
              <i class="fas fa-circle status-dot" :class="{ 'dot-error': record.error, 'dot-ok': !record.error }"></i>
              {{ record.error ? 'ERROR' : 'OK' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'startTime'">
            <span class="time-cell">{{ formatTime(record.startTime) }}</span>
          </template>
        </template>
      </a-table>
    </a-card>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import axios from 'axios'
import dayjs from 'dayjs'

const serviceName = ref('')
const traceIdQuery = ref('')
const endpointQuery = ref('')
const status = ref(undefined)
const minDuration = ref(null)
const maxDuration = ref(null)
const sort = ref('startTime')
const order = ref('desc')
const limit = ref(50)
const traces = ref([])
const loading = ref(false)
const services = ref([])
const servicesLoading = ref(false)

const pagination = ref({
  pageSize: limit.value,
  current: 1,
  showSizeChanger: true,
  pageSizeOptions: ['20', '50', '100', '200'],
  showTotal: (total) => `共 ${total} 条`
})

const onTableChange = (pag) => {
  limit.value = pag.pageSize
  pagination.value.pageSize = pag.pageSize
  pagination.value.current = pag.current || 1
  fetchTraces()
}

const resetPage = () => {
  pagination.value.current = 1
}

const handleSearch = () => {
  resetPage()
  fetchTraces()
}

const columns = [
  { title: 'Endpoint', key: 'endpoint', dataIndex: 'endpoint' },
  { title: '服务', key: 'serviceName', dataIndex: 'serviceName' },
  { title: '耗时', key: 'duration' },
  { title: '状态', key: 'error' },
  { title: '时间', key: 'startTime' },
  { title: 'Trace ID', key: 'traceId', dataIndex: 'traceId' }
]

const fetchTraces = async () => {
  loading.value = true
  try {
    const end = Date.now()
    const start = end - 3600000 // 最近1小时
    const offset = (pagination.value.current - 1) * pagination.value.pageSize
    const params = { start, end, limit: pagination.value.pageSize, offset, sort: sort.value, order: order.value }
    if (serviceName.value) params.service = serviceName.value
    if (traceIdQuery.value) params.traceId = traceIdQuery.value
    if (endpointQuery.value) params.endpoint = endpointQuery.value
    if (status.value) params.status = status.value
    if (minDuration.value) params.minDuration = minDuration.value
    if (maxDuration.value) params.maxDuration = maxDuration.value
    const res = await axios.get('/api/traces', { params })
    traces.value = res.data.traces || []
    pagination.value.total = res.data.total
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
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

const formatTime = (ts) => dayjs(ts).format('YYYY-MM-DD HH:mm:ss')

const durColor = (ms) => {
  if (ms < 50) return { color: '#00e676', fontWeight: 600 }
  if (ms < 200) return { color: '#ffb74d', fontWeight: 600 }
  return { color: '#ff5252', fontWeight: 600 }
}

const reset = () => {
  serviceName.value = ''
  traceIdQuery.value = ''
  endpointQuery.value = ''
  status.value = undefined
  minDuration.value = null
  maxDuration.value = null
  sort.value = 'startTime'
  order.value = 'desc'
  limit.value = 50
  pagination.value.pageSize = 50
  resetPage()
  fetchTraces()
}

onMounted(() => {
  fetchServices()
  fetchTraces()
})
</script>

<style scoped>
.page-head {
  display: flex;
  align-items: center;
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

.search-form {
  row-gap: 0;
  margin-bottom: 4px;
}

.search-form .ant-form-item {
  margin-bottom: 16px;
}

.search-form .ant-space {
  display: flex;
  align-items: center;
}

.query-card {
  border: 1px solid #21262d;
  border-radius: 12px;
}

.trace-link {
  color: #58a6ff;
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  transition: color 0.2s;
}
.trace-link:hover {
  color: #79c0ff;
  text-decoration: underline;
}

.endpoint-cell {
  color: #e6edf3;
  font-family: 'Consolas', 'Courier New', monospace;
  font-size: 12px;
}

.dur-cell {
  font-family: 'Consolas', 'Courier New', monospace;
}

.status-tag {
  border: none;
  font-weight: 600;
}

.status-dot {
  font-size: 6px;
  margin-right: 5px;
  vertical-align: middle;
}
.dot-error {
  color: #ff5252;
}
.dot-ok {
  color: #00e676;
}

.time-cell {
  color: #8b949e;
  font-size: 12px;
  font-family: 'Consolas', 'Courier New', monospace;
}

</style>