<template>
  <div class="ai-page">
    <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px">
      <h2 style="margin-top: 0">AI 智能分析</h2>
      <a-button @click="testConnection" :loading="testing" size="small">
        <i class="fas fa-plug" style="margin-right: 6px"></i>测试连接
      </a-button>
    </div>

    <a-tabs v-model:activeKey="activeTab" type="card">
      <!-- Tab 1: Log Analysis -->
      <a-tab-pane key="analyze" tab="日志异常分析">
        <a-card style="margin-bottom: 16px">
          <a-form layout="inline">
            <a-form-item label="服务">
              <a-select v-model:value="analyzeForm.service" placeholder="全部" allowClear style="width: 160px">
                <a-select-option v-for="s in services" :key="s" :value="s">{{ s }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="关键词">
              <a-input v-model:value="analyzeForm.keyword" placeholder="搜索关键词" style="width: 200px" />
            </a-form-item>
            <a-form-item>
              <a-button type="primary" @click="runAnalysis" :loading="analyzing">
                <i class="fas fa-brain" style="margin-right: 6px"></i>开始分析
              </a-button>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card v-if="analysisResult" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-search" style="margin-right: 8px; color: #00d2ff"></i>分析结果</span>
            <a-tag v-if="analysisResult.cached" color="orange" style="margin-left: 8px">缓存</a-tag>
            <a-tag v-if="analysisResult.model" color="blue" style="margin-left: 4px">{{ analysisResult.model }}</a-tag>
          </template>

          <a-alert v-if="analysisResult.rootCause" type="info" show-icon style="margin-bottom: 16px">
            <template #message><strong>根因分析</strong></template>
            <template #description>{{ analysisResult.rootCause }}</template>
          </a-alert>

          <div v-if="analysisResult.errorClusters && analysisResult.errorClusters.length" style="margin-bottom: 16px">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-layer-group" style="margin-right: 6px; color: #ffb74d"></i>
              错误聚类（共 {{ analysisResult.totalErrors }} 条）
            </h4>
            <a-table
              :dataSource="analysisResult.errorClusters"
              :columns="clusterColumns"
              :pagination="false"
              size="small"
              rowKey="message"
            >
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'message'">
                  <span class="log-msg">{{ record.message }}</span>
                </template>
                <template v-if="column.key === 'count'">
                  <a-tag :color="record.count > 10 ? 'red' : record.count > 3 ? 'orange' : 'green'">{{ record.count }}</a-tag>
                </template>
              </template>
            </a-table>
          </div>

          <div v-if="analysisResult.suggestions && analysisResult.suggestions.length">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-lightbulb" style="margin-right: 6px; color: #00e676"></i>修复建议
            </h4>
            <a-list :bordered="false" :split="false">
              <a-list-item v-for="(s, i) in analysisResult.suggestions" :key="i">
                <a-tag color="green" style="margin-right: 8px">{{ i + 1 }}</a-tag>
                {{ s }}
              </a-list-item>
            </a-list>
          </div>
        </a-card>
      </a-tab-pane>

      <!-- Tab 2: AI Query -->
      <a-tab-pane key="query" tab="AI 对话查询">
        <a-card style="margin-bottom: 16px">
          <div style="display: flex; gap: 8px">
            <a-input
              v-model:value="queryForm.question"
              placeholder="例如：最近 1 小时有哪些错误？demo-app 的慢请求有哪些？"
              size="large"
              @pressEnter="runQuery"
              style="flex: 1"
            />
            <a-button type="primary" size="large" @click="runQuery" :loading="querying">
              <i class="fas fa-paper-plane" style="margin-right: 6px"></i>发送
            </a-button>
          </div>
          <div style="margin-top: 8px; color: #8b949e; font-size: 12px">
            支持自然语言查询：错误日志、慢链路、JVM 指标、服务拓扑等
          </div>
        </a-card>

        <a-card v-if="queryResult" :bordered="true">
          <template #title>
            <span><i class="fas fa-robot" style="margin-right: 8px; color: #7c4dff"></i>AI 回答</span>
            <a-tag v-if="queryResult.cached" color="orange" style="margin-left: 8px">缓存</a-tag>
            <a-tag v-if="queryResult.queryType" color="cyan" style="margin-left: 4px">{{ queryResult.queryType }}</a-tag>
          </template>

          <a-alert v-if="queryResult.answer" type="info" show-icon style="margin-bottom: 16px">
            <template #description>{{ queryResult.answer }}</template>
          </a-alert>

          <div v-if="queryResult.queryParams" style="margin-bottom: 16px">
            <h4 style="margin-bottom: 8px; color: #8b949e">查询参数</h4>
            <a-descriptions :column="3" size="small" bordered>
              <a-descriptions-item v-for="(v, k) in queryResult.queryParams" :key="k" :label="k">
                {{ v }}
              </a-descriptions-item>
            </a-descriptions>
          </div>

          <div v-if="queryResult.data && queryResult.data.length">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              查询结果（{{ queryResult.total }} 条）
            </h4>
            <a-table
              :dataSource="queryResult.data"
              :columns="queryColumns"
              :pagination="{ pageSize: 10, showTotal: t => '共 ' + t + ' 条' }"
              size="small"
              :scroll="{ x: 800 }"
            >
              <template #bodyCell="{ column, record }">
                <template v-if="column.key === 'status'">
                  <a-tag :color="record.status === 'ERROR' ? 'red' : 'green'">{{ record.status }}</a-tag>
                </template>
                <template v-if="column.key === 'level'">
                  <a-tag :color="levelColor(record.level)">{{ record.level }}</a-tag>
                </template>
                <template v-if="column.key === 'message'">
                  <span class="log-msg">{{ truncate(record.message, 100) }}</span>
                </template>
                <template v-if="column.key === 'sql'">
                  <span class="log-msg">{{ truncate(record.sql, 120) }}</span>
                </template>
              </template>
            </a-table>
          </div>
        </a-card>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { message } from 'ant-design-vue'
import axios from 'axios'

const activeTab = ref('analyze')
const services = ref([])
const testing = ref(false)

const analyzeForm = ref({ service: null, keyword: '' })
const analyzing = ref(false)
const analysisResult = ref(null)

const queryForm = ref({ question: '' })
const querying = ref(false)
const queryResult = ref(null)

const clusterColumns = [
  { title: '错误信息', key: 'message', dataIndex: 'message', ellipsis: true },
  { title: '次数', key: 'count', dataIndex: 'count', width: 80, align: 'center' },
  { title: '级别', dataIndex: 'level', width: 80, align: 'center' }
]

const queryColumns = computed(() => {
  const qt = queryResult.value?.queryType
  if (qt === 'database') {
    return [
      { title: '数据库类型', dataIndex: 'dbType', width: 100, align: 'center' },
      { title: '最大耗时', dataIndex: 'maxDuration', width: 100, align: 'center', customRender: ({ text }) => text + 'ms' },
      { title: '平均耗时', dataIndex: 'avgDuration', width: 100, align: 'center', customRender: ({ text }) => text + 'ms' },
      { title: '执行次数', dataIndex: 'count', width: 80, align: 'center' },
      { title: '错误数', dataIndex: 'errorCount', width: 80, align: 'center' },
      { title: 'SQL 语句', key: 'sql', dataIndex: 'sql', ellipsis: true }
    ]
  }
  if (qt === 'traces') {
    return [
      { title: '端点', dataIndex: 'endpoint', width: 200, ellipsis: true },
      { title: '状态', key: 'status', dataIndex: 'status', width: 80, align: 'center' },
      { title: '耗时', dataIndex: 'duration', width: 80, align: 'center', customRender: ({ text }) => text + 'ms' },
      { title: 'Trace ID', dataIndex: 'traceId', width: 220, ellipsis: true }
    ]
  }
  // default: logs
  return [
    { title: '级别', key: 'level', dataIndex: 'level', width: 80, align: 'center' },
    { title: '服务', dataIndex: 'service', width: 120, ellipsis: true },
    { title: '时间', dataIndex: 'timestamp', width: 170 },
    { title: 'Trace ID', dataIndex: 'traceId', width: 220, ellipsis: true },
    { title: '内容', key: 'message', dataIndex: 'message', ellipsis: true }
  ]
})

const levelColor = (l) => ({ DEBUG: 'default', INFO: 'green', WARN: 'orange', ERROR: 'red' })[l] || 'default'

const truncate = (s, n) => s && s.length > n ? s.substring(0, n) + '...' : s

onMounted(async () => {
  try {
    const res = await axios.get('/api/metrics/services')
    services.value = res.data || []
  } catch (e) { /* ignore */ }
})

const testConnection = async () => {
  testing.value = true
  try {
    const res = await axios.get('/api/ai/test')
    if (res.data.connected) {
      message.success('LLM 连接成功！模型: ' + res.data.model)
    } else {
      message.warning('LLM 连接失败，请检查配置')
    }
  } catch (e) {
    message.error('测试失败: ' + (e.response?.data?.error || e.message))
  } finally {
    testing.value = false
  }
}

const runAnalysis = async () => {
  analyzing.value = true
  analysisResult.value = null
  try {
    const res = await axios.post('/api/ai/analyze', analyzeForm.value)
    if (res.data.error) {
      message.error(res.data.error)
    } else {
      analysisResult.value = res.data
      message.success('分析完成')
    }
  } catch (e) {
    message.error('分析失败: ' + (e.response?.data?.error || e.message))
  } finally {
    analyzing.value = false
  }
}

const runQuery = async () => {
  if (!queryForm.value.question.trim()) return
  querying.value = true
  queryResult.value = null
  try {
    const res = await axios.post('/api/ai/query', queryForm.value)
    if (res.data.error) {
      message.error(res.data.error)
    } else {
      queryResult.value = res.data
      message.success('查询完成')
    }
  } catch (e) {
    message.error('查询失败: ' + (e.response?.data?.error || e.message))
  } finally {
    querying.value = false
  }
}
</script>

<style scoped>
.ai-page { padding: 0; }
.log-msg {
  font-family: 'SF Mono', 'Consolas', monospace;
  font-size: 12px;
  color: #8b949e;
}
</style>
