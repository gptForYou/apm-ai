<template>
  <div>
    <div class="page-head">
      <h2 class="page-title">数据库监控</h2>
      <span class="page-sub">SQL 语句执行统计 · 参考 SkyWalking statement TopN</span>
    </div>

    <a-card :bordered="false" class="query-card">
      <div class="filter-bar">
        <span class="filter-label">服务：</span>
        <a-select
          v-model:value="serviceName"
          style="width: 220px"
          placeholder="选择服务"
          allow-clear
          :loading="servicesLoading"
          @change="loadAll"
        >
          <a-select-option v-for="s in services" :key="s" :value="s">{{ s }}</a-select-option>
        </a-select>

        <span class="filter-label" style="margin-left: 20px">时间范围：</span>
        <a-select v-model:value="timeRange" style="width: 160px" @change="loadAll">
          <a-select-option :value="300000">最近 5 分钟</a-select-option>
          <a-select-option :value="900000">最近 15 分钟</a-select-option>
          <a-select-option :value="3600000">最近 1 小时</a-select-option>
          <a-select-option :value="86400000">最近 24 小时</a-select-option>
        </a-select>

        <a-button type="primary" ghost style="margin-left: 20px" @click="loadAll">
          <i class="fas fa-sync-alt" style="margin-right: 6px"></i>刷新
        </a-button>
        <span style="color: #8b949e; font-size: 12px; margin-left: 12px" v-if="lastUpdated">
          更新于 {{ lastUpdated }}
        </span>
      </div>
    </a-card>

    <!-- 数据库实例概览 -->
    <a-row :gutter="16" style="margin-top: 16px">
      <a-col :xs="12" :sm="8" :md="6" :lg="6" v-for="ins in instances" :key="ins.dbType + ins.dbInstance">
        <a-card :bordered="false" class="stat-card">
          <div class="stat-top">
            <i class="fas fa-database" style="color: #00d2ff"></i>
            <span class="db-type-tag">{{ ins.dbType || 'DB' }}</span>
          </div>
          <div class="stat-title">{{ ins.dbInstance || ins.peer || '未知实例' }}</div>
          <div class="stat-value" :style="{ color: ins.errorRate > 0 ? '#ff5252' : '#00e676' }">
            {{ ins.count }}
          </div>
          <div class="stat-sub">调用次数 · 平均 {{ ins.avgDuration }}ms</div>
          <div class="stat-extra" :style="{ color: ins.errorRate > 0 ? '#ff5252' : '#8b949e' }">
            错误率 {{ ins.errorRate }}%
          </div>
        </a-card>
      </a-col>
    </a-row>

    <!-- SQL 语句 TopN -->
    <a-card :bordered="false" class="table-card">
      <div class="card-head">
        <span class="card-title">SQL 语句 TopN</span>
        <a-radio-group v-model:value="sortBy" size="small" button-style="solid" @change="loadAll">
          <a-radio-button value="duration">按平均耗时</a-radio-button>
          <a-radio-button value="count">按调用次数</a-radio-button>
        </a-radio-group>
      </div>
      <a-table
        :dataSource="statements"
        :columns="columns"
        rowKey="statement"
        :loading="loading"
        :pagination="false"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'statement'">
            <div class="sql-cell">
              <a-tooltip :title="record.sampleSql">
                <code class="sql-text">{{ record.statement }}</code>
              </a-tooltip>
            </div>
          </template>
          <template v-else-if="column.key === 'dbInstance'">
            <span>{{ record.dbInstance || '-' }}</span>
            <span class="db-type-sub">{{ record.dbType }}</span>
          </template>
          <template v-else-if="column.key === 'avg'">
            <span style="color: #ffb74d">{{ record.avgDuration }} ms</span>
          </template>
          <template v-else-if="column.key === 'max'">
            <span>{{ record.maxDuration }} ms</span>
          </template>
          <template v-else-if="column.key === 'errorRate'">
            <span :style="{ color: record.errorCount > 0 ? '#ff5252' : '#00e676' }">
              {{ errorRate(record) }}%
            </span>
          </template>
          <template v-else-if="column.key === 'lastTime'">
            <span style="color: #8b949e">{{ fmtTime(record.lastTime) }}</span>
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

const services = ref([])
const serviceName = ref('')
const servicesLoading = ref(false)
const timeRange = ref(3600000)
const lastUpdated = ref('')
const instances = ref([])
const statements = ref([])
const sortBy = ref('duration')
const loading = ref(false)

const columns = [
  { title: 'SQL 语句', key: 'statement', width: '40%', ellipsis: true },
  { title: '数据库', key: 'dbInstance', width: '14%' },
  { title: '次数', dataIndex: 'count', key: 'count', width: '8%', align: 'right' },
  { title: '平均耗时', key: 'avg', width: '10%', align: 'right' },
  { title: '最大耗时', key: 'max', width: '10%', align: 'right' },
  { title: '错误', key: 'errorRate', width: '9%', align: 'right' },
  { title: '最近执行', key: 'lastTime', width: '12%' }
]

const fmtTime = (t) => (t ? dayjs(t).format('HH:mm:ss') : '-')
const errorRate = (r) => (r.count > 0 ? ((r.errorCount / r.count) * 100).toFixed(2) : '0.00')

const fetchServices = async () => {
  servicesLoading.value = true
  try {
    const res = await axios.get('/api/metrics/services')
    services.value = res.data || []
    if (services.value.length && !serviceName.value) {
      serviceName.value = services.value[0]
    }
  } catch (e) {
    console.error('Failed to load services:', e)
  } finally {
    servicesLoading.value = false
  }
}

const loadAll = async () => {
  loading.value = true
  try {
    const end = Date.now()
    const start = end - timeRange.value
    const params = { start, end }
    if (serviceName.value) params.service = serviceName.value

    const [sqlRes, insRes] = await Promise.all([
      axios.get('/api/database/sqls', { params: { ...params, top: 50, sort: sortBy.value } }),
      axios.get('/api/database/instances', { params })
    ])
    statements.value = sqlRes.data.statements || []
    instances.value = insRes.data.instances || []
    lastUpdated.value = new Date().toLocaleTimeString()
  } catch (e) {
    console.error('Failed to load database metrics:', e)
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await fetchServices()
  await loadAll()
})
</script>

<style scoped>
.page-head {
  margin-bottom: 16px;
  padding: 16px 20px;
  background: linear-gradient(135deg, rgba(0, 210, 255, 0.08), rgba(124, 77, 255, 0.08));
  border: 1px solid #21262d;
  border-radius: 12px;
}

.page-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  background: linear-gradient(90deg, #00d2ff, #7c4dff);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
}

.page-sub {
  display: block;
  color: #8b949e;
  font-size: 13px;
  margin-top: 2px;
}

.query-card {
  border: 1px solid #21262d;
  border-radius: 12px;
}

.filter-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

.filter-label {
  color: #8b949e;
}

.stat-card {
  border: 1px solid #21262d;
  border-radius: 12px;
  margin-bottom: 16px;
}

.stat-top {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.db-type-tag {
  font-size: 11px;
  padding: 1px 8px;
  border-radius: 10px;
  background: rgba(0, 210, 255, 0.12);
  color: #00d2ff;
}

.stat-title {
  color: #8b949e;
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.stat-value {
  font-size: 26px;
  font-weight: 700;
  margin-top: 4px;
}

.stat-sub {
  color: #8b949e;
  font-size: 12px;
  margin-top: 2px;
}

.stat-extra {
  font-size: 12px;
  margin-top: 4px;
}

.table-card {
  border: 1px solid #21262d;
  border-radius: 12px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.card-title {
  font-size: 16px;
  font-weight: 600;
  color: #e6edf3;
}

.sql-cell {
  max-width: 100%;
}

.sql-text {
  font-family: 'Cascadia Code', Consolas, monospace;
  font-size: 12px;
  color: #00d2ff;
  background: rgba(0, 210, 255, 0.06);
  padding: 2px 8px;
  border-radius: 4px;
  white-space: nowrap;
}

.db-type-sub {
  margin-left: 8px;
  font-size: 11px;
  color: #8b949e;
}
</style>
