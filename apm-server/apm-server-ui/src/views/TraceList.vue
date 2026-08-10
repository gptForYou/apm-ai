<template>
  <div>
    <h2 style="margin-top: 0">链路追踪</h2>
    <a-card title="Trace 列表">
      <template #extra>
        <a-form layout="inline" :model="query" class="search-form">
          <a-form-item label="服务名">
            <a-input
              v-model:value="serviceName"
              placeholder="留空查全部"
              style="width: 130px"
              allow-clear
            />
          </a-form-item>
          <a-form-item label="Trace ID">
            <a-input
              v-model:value="traceIdQuery"
              placeholder="Trace ID"
              style="width: 160px"
              allow-clear
            />
          </a-form-item>
          <a-form-item label="Endpoint">
            <a-input
              v-model:value="endpointQuery"
              placeholder="操作名模糊搜索"
              style="width: 170px"
              allow-clear
            />
          </a-form-item>
          <a-form-item label="状态">
            <a-select v-model:value="status" placeholder="全部" style="width: 100px" allow-clear>
              <a-select-option value="error">错误</a-select-option>
              <a-select-option value="ok">正常</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="耗时(ms)">
            <a-space>
              <a-input-number
                v-model:value="minDuration"
                :min="0"
                placeholder="最小"
                style="width: 90px"
              />
              <span style="color: #999">~</span>
              <a-input-number
                v-model:value="maxDuration"
                :min="0"
                placeholder="最大"
                style="width: 90px"
              />
            </a-space>
          </a-form-item>
          <a-form-item label="排序">
            <a-space>
              <a-select v-model:value="sort" style="width: 110px">
                <a-select-option value="startTime">按时间</a-select-option>
                <a-select-option value="duration">按耗时</a-select-option>
              </a-select>
              <a-select v-model:value="order" style="width: 90px">
                <a-select-option value="desc">降序</a-select-option>
                <a-select-option value="asc">升序</a-select-option>
              </a-select>
            </a-space>
          </a-form-item>
          <a-form-item label="条数">
            <a-select v-model:value="limit" style="width: 90px">
              <a-select-option :value="20">20 条</a-select-option>
              <a-select-option :value="50">50 条</a-select-option>
              <a-select-option :value="100">100 条</a-select-option>
              <a-select-option :value="200">200 条</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item>
            <a-space>
              <a-button type="primary" @click="fetchTraces">查询</a-button>
              <a-button @click="reset">重置</a-button>
            </a-space>
          </a-form-item>
        </a-form>
      </template>

      <a-table :dataSource="traces" :columns="columns" rowKey="traceId" :loading="loading">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'traceId'">
            <router-link :to="`/trace/${record.traceId}`">{{ record.traceId }}</router-link>
          </template>
          <template v-if="column.key === 'duration'">
            {{ record.duration }}ms
          </template>
          <template v-if="column.key === 'error'">
            <a-tag :color="record.error ? 'red' : 'green'">
              {{ record.error ? 'ERROR' : 'OK' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'startTime'">
            {{ formatTime(record.startTime) }}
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
    const params = { start, end, limit: limit.value, offset: 0, sort: sort.value, order: order.value }
    if (serviceName.value) params.service = serviceName.value
    if (traceIdQuery.value) params.traceId = traceIdQuery.value
    if (endpointQuery.value) params.endpoint = endpointQuery.value
    if (status.value) params.status = status.value
    if (minDuration.value) params.minDuration = minDuration.value
    if (maxDuration.value) params.maxDuration = maxDuration.value
    const res = await axios.get('/api/traces', { params })
    traces.value = res.data.traces || []
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

const formatTime = (ts) => dayjs(ts).format('YYYY-MM-DD HH:mm:ss')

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
  fetchTraces()
}

onMounted(fetchTraces)
</script>

<style scoped>
.search-form {
  gap: 4px;
  row-gap: 8px;
  flex-wrap: wrap;
}
</style>