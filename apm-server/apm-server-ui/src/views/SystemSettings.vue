<template>
  <div class="settings-page">
    <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px">
      <h2 style="margin-top: 0"><i class="fas fa-cog" style="margin-right: 8px; color: #00d2ff"></i>系统设置</h2>
      <a-space>
        <a-tag v-if="saved" color="green"><i class="fas fa-check" style="margin-right: 4px"></i>已保存</a-tag>
        <a-button type="primary" @click="saveAll" :loading="saving">
          <i class="fas fa-save" style="margin-right: 6px"></i>保存全部配置
        </a-button>
      </a-space>
    </div>

    <a-tabs v-model:activeKey="activeTab" type="card">
      <!-- ==================== AI 配置 ==================== -->
      <a-tab-pane key="ai" tab="AI 智能分析">
        <a-card title="LLM 连接配置" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-robot" style="margin-right: 8px; color: #00d2ff"></i>LLM 连接配置</span>
          </template>
          <a-form layout="vertical" :model="config.ai">
            <a-row :gutter="24">
              <a-col :span="12">
                <a-form-item label="启用 AI 分析">
                  <a-switch v-model:checked="config.ai.enabled" />
                </a-form-item>
              </a-col>
              <a-col :span="12">
                <a-form-item label="模型">
                  <a-select v-model:value="config.ai.model" style="width: 100%">
                    <a-select-option value="qwen-plus">通义千问 qwen-plus</a-select-option>
                    <a-select-option value="qwen-turbo">通义千问 qwen-turbo</a-select-option>
                    <a-select-option value="gpt-4o">GPT-4o</a-select-option>
                    <a-select-option value="gpt-4o-mini">GPT-4o Mini</a-select-option>
                    <a-select-option value="deepseek-chat">DeepSeek Chat</a-select-option>
                    <a-select-option value="claude-3-5-sonnet">Claude 3.5 Sonnet</a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="16">
                <a-form-item label="API 端点">
                  <a-input v-model:value="config.ai.endpoint" placeholder="https://api.example.com/v1/chat/completions" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="API Key">
                  <a-input-password
                    v-model:value="config.ai.apiKey"
                    placeholder="输入 API Key（保存后加密，界面仅显示脱敏值）"
                    autocomplete="off"
                  />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="超时时间 (ms)">
                  <a-input-number v-model:value="config.ai.timeoutMs" :min="5000" :max="120000" :step="5000" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="最大 Token 数">
                  <a-input-number v-model:value="config.ai.maxTokens" :min="256" :max="8192" :step="256" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="Temperature">
                  <a-slider v-model:value="config.ai.temperature" :min="0" :max="1" :step="0.1" :marks="{0:'精确',0.5:'均衡',1:'创意'}" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>

        <a-card title="缓存配置" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-database" style="margin-right: 8px; color: #ffb74d"></i>缓存配置</span>
          </template>
          <a-form layout="vertical" :model="config.ai.cache">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="启用缓存">
                  <a-switch v-model:checked="config.ai.cache.enabled" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="最大缓存条目">
                  <a-input-number v-model:value="config.ai.cache.maxEntries" :min="10" :max="1000" :step="10" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="缓存过期时间 (分钟)">
                  <a-input-number v-model:value="config.ai.cache.ttlMinutes" :min="1" :max="1440" :step="5" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>

        <a-card title="分析参数" :bordered="true">
          <template #title>
            <span><i class="fas fa-sliders-h" style="margin-right: 8px; color: #81c784"></i>分析参数</span>
          </template>
          <a-form layout="vertical" :model="config.ai.analysis">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="单次最大日志条数">
                  <a-input-number v-model:value="config.ai.analysis.maxLogsPerRequest" :min="10" :max="200" :step="10" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="分析时间窗口 (ms)">
                  <a-select v-model:value="config.ai.analysis.windowMs" style="width: 100%">
                    <a-select-option :value="1800000">30 分钟</a-select-option>
                    <a-select-option :value="3600000">1 小时</a-select-option>
                    <a-select-option :value="7200000">2 小时</a-select-option>
                    <a-select-option :value="21600000">6 小时</a-select-option>
                    <a-select-option :value="43200000">12 小时</a-select-option>
                    <a-select-option :value="86400000">24 小时</a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="最小错误条数阈值">
                  <a-input-number v-model:value="config.ai.analysis.minErrorCount" :min="1" :max="50" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>
      </a-tab-pane>

      <!-- ==================== 定时任务配置 ==================== -->
      <a-tab-pane key="ttl" tab="定时任务">
        <a-card title="数据保留策略 (TTL)" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-clock" style="margin-right: 8px; color: #ce93d8"></i>数据保留策略 (TTL)</span>
          </template>
          <a-alert type="info" show-icon style="margin-bottom: 16px">
            <template #message>数据保留说明</template>
            <template #description>
              超过保留天数的 Trace、日志、JVM 指标数据将被自动清理。建议生产环境保留 7~30 天。
            </template>
          </a-alert>
          <a-form layout="vertical" :model="config.ttl">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="启用定时清理">
                  <a-switch v-model:checked="config.ttl.enabled" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="数据保留天数">
                  <a-input-number v-model:value="config.ttl.retentionDays" :min="1" :max="365" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="清理间隔 (小时)">
                  <a-input-number v-model:value="config.ttl.cleanupIntervalHours" :min="1" :max="72" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>

        <a-card title="存储概览" :bordered="true">
          <template #title>
            <span><i class="fas fa-hdd" style="margin-right: 8px; color: #4fc3f7"></i>存储概览</span>
          </template>
          <a-descriptions :column="3" bordered size="small">
            <a-descriptions-item label="存储类型">
              <a-tag color="blue">{{ storageType }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="保留策略">
              {{ config.ttl.retentionDays }} 天
            </a-descriptions-item>
            <a-descriptions-item label="清理周期">
              每 {{ config.ttl.cleanupIntervalHours }} 小时
            </a-descriptions-item>
          </a-descriptions>
        </a-card>
      </a-tab-pane>

      <!-- ==================== AI 修复配置 ==================== -->
      <a-tab-pane key="fix" tab="AI 修复">
        <a-card title="代码仓库配置" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fab fa-git-alt" style="margin-right: 8px; color: #f05032"></i>代码仓库配置</span>
          </template>
          <a-alert type="info" show-icon style="margin-bottom: 16px">
            <template #message>代码仓库说明</template>
            <template #description>
              配置代码仓库地址后，AI 可自动拉取代码、定位问题、生成修复方案并推送修复分支。
              支持 HTTPS 协议的 Git 仓库（GitHub / Gitee / GitLab 等）。
            </template>
          </a-alert>
          <a-form layout="vertical" :model="config.fix">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="启用 AI 修复">
                  <a-switch v-model:checked="config.fix.enabled" />
                </a-form-item>
              </a-col>
              <a-col :span="16">
                <a-form-item label="仓库地址 (HTTPS)">
                  <a-input v-model:value="config.fix.repoUrl" placeholder="https://gitee.com/user/repo.git" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="认证令牌 (Token)">
                  <a-input-password
                    v-model:value="config.fix.token"
                    placeholder="输入认证令牌（保存后加密，界面仅显示脱敏值）"
                    autocomplete="off"
                  />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="默认分支">
                  <a-input v-model:value="config.fix.defaultBranch" placeholder="main" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="修复分支前缀">
                  <a-input v-model:value="config.fix.branchPrefix" placeholder="fix/apm-ai" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="创建修复分支">
                  <a-switch v-model:checked="config.fix.createBranch" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>

        <a-card title="编译配置" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-hammer" style="margin-right: 8px; color: #ffb74d"></i>编译配置</span>
          </template>
          <a-form layout="vertical" :model="config.fix">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="修复后编译验证">
                  <a-switch v-model:checked="config.fix.buildEnabled" />
                </a-form-item>
              </a-col>
              <a-col :span="16">
                <a-form-item label="编译命令">
                  <a-input v-model:value="config.fix.buildCommand" placeholder="mvn compile -q -DskipTests" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="编译超时 (ms)">
                  <a-input-number v-model:value="config.fix.buildTimeoutMs" :min="30000" :max="300000" :step="30000" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>

        <a-card title="AI 参数" :bordered="true">
          <template #title>
            <span><i class="fas fa-brain" style="margin-right: 8px; color: #00d2ff"></i>AI 修复参数</span>
          </template>
          <a-form layout="vertical" :model="config.fix">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="最大 Token 数">
                  <a-input-number v-model:value="config.fix.maxTokens" :min="1024" :max="8192" :step="256" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="Temperature">
                  <a-slider v-model:value="config.fix.temperature" :min="0" :max="1" :step="0.05" :marks="{0:'精确',0.1:'推荐',0.5:'均衡'}" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>
      </a-tab-pane>

      <!-- ==================== Arthas 诊断配置 ==================== -->
      <a-tab-pane key="arthas" tab="Arthas 诊断">
        <a-card title="Arthas 连接配置" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-bolt" style="margin-right: 8px; color: #ffd54f"></i>Arthas 连接配置</span>
          </template>
          <a-form layout="vertical" :model="config.arthas">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="启用 Arthas 诊断">
                  <a-switch v-model:checked="config.arthas.enabled" />
                </a-form-item>
              </a-col>
              <a-col :span="16">
                <a-form-item label="Arthas HTTP 地址">
                  <a-input v-model:value="config.arthas.baseUrl" placeholder="http://127.0.0.1:8563" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="命令执行超时 (ms)">
                  <a-input-number v-model:value="config.arthas.execTimeoutMs" :min="5000" :max="60000" :step="1000" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="最大返回结果数">
                  <a-input-number v-model:value="config.arthas.maxResults" :min="50" :max="500" :step="50" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>

        <a-card title="自动诊断策略" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-magic" style="margin-right: 8px; color: #81c784"></i>自动诊断策略</span>
          </template>
          <a-form layout="vertical" :model="config.arthas">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="启用自动诊断">
                  <a-switch v-model:checked="config.arthas.autoEnabled" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="慢请求自动诊断">
                  <a-switch v-model:checked="config.arthas.errorAutoDiagnose" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="慢请求阈值 (ms)">
                  <a-input-number v-model:value="config.arthas.slowThresholdMs" :min="500" :max="10000" :step="500" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="自动触发限流 (次/分)">
                  <a-input-number v-model:value="config.arthas.autoRateLimitPerMinute" :min="1" :max="30" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="手动触发限流 (次/分)">
                  <a-input-number v-model:value="config.arthas.manualRateLimitPerMinute" :min="1" :max="60" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </a-card>

        <a-card title="多实例路由" :bordered="true">
          <template #title>
            <span><i class="fas fa-network-wired" style="margin-right: 8px; color: #4fc3f7"></i>多实例路由</span>
          </template>
          <a-alert type="info" show-icon style="margin-bottom: 12px">
            <template #description>
              多服务/多机部署时，可按服务名路由到各自 Arthas Http API。未命中的服务回退到默认地址。
            </template>
          </a-alert>
          <a-table :dataSource="targetList" :columns="targetColumns" :pagination="false" size="small" rowKey="service">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'url'">
                <a-input v-model:value="record.url" size="small" placeholder="http://ip:8563" />
              </template>
              <template v-if="column.key === 'action'">
                <a-button type="link" danger size="small" @click="removeTarget(record)">
                  <i class="fas fa-trash"></i>
                </a-button>
              </template>
            </template>
          </a-table>
          <a-button type="dashed" block @click="addTarget" style="margin-top: 8px">
            <i class="fas fa-plus" style="margin-right: 6px"></i>添加服务路由
          </a-button>
        </a-card>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import axios from 'axios'
import { message } from 'ant-design-vue'

const activeTab = ref('ai')
const saving = ref(false)
const saved = ref(false)
const storageType = ref('opensearch')

const config = reactive({
  ai: {
    enabled: true,
    endpoint: '',
    apiKey: '',
    model: 'qwen-plus',
    timeoutMs: 60000,
    maxTokens: 2048,
    temperature: 0.3,
    cache: { enabled: true, maxEntries: 200, ttlMinutes: 30 },
    analysis: { maxLogsPerRequest: 50, windowMs: 3600000, minErrorCount: 3 }
  },
  ttl: {
    enabled: true,
    retentionDays: 7,
    cleanupIntervalHours: 6
  },
  arthas: {
    enabled: true,
    baseUrl: 'http://127.0.0.1:8563',
    execTimeoutMs: 20000,
    autoEnabled: true,
    slowThresholdMs: 2000,
    errorAutoDiagnose: true,
    autoRateLimitPerMinute: 6,
    manualRateLimitPerMinute: 30,
    maxResults: 200
  },
  fix: {
    enabled: false,
    repoUrl: '',
    token: '',
    defaultBranch: 'main',
    branchPrefix: 'fix/apm-ai',
    createBranch: true,
    buildEnabled: true,
    buildCommand: 'mvn compile -q -DskipTests',
    buildTimeoutMs: 120000,
    maxTokens: 4096,
    temperature: 0.1
  }
})

const targetList = ref([])
const targetColumns = [
  { title: '服务名', key: 'service', dataIndex: 'service', width: 200 },
  { title: 'Arthas 地址', key: 'url', dataIndex: 'url' },
  { title: '操作', key: 'action', width: 60 }
]

function addTarget() {
  targetList.value.push({ service: '', url: '' })
}

function removeTarget(record) {
  const idx = targetList.value.indexOf(record)
  if (idx >= 0) targetList.value.splice(idx, 1)
}

async function loadConfig() {
  try {
    const resp = await axios.get('/api/config')
    const data = resp.data
    if (data.ai) Object.assign(config.ai, data.ai)
    if (data.ttl) Object.assign(config.ttl, data.ttl)
    if (data.arthas) Object.assign(config.arthas, data.arthas)
    if (data.fix) Object.assign(config.fix, data.fix)
  } catch (e) {
    // config endpoint may not exist yet, use defaults
  }
}

async function loadStorageType() {
  try {
    const resp = await axios.get('/api/jvm/metrics', { params: { start: Date.now() - 60000, end: Date.now(), limit: 1 } })
    if (resp.data) storageType.value = 'opensearch'
  } catch (e) {
    // fallback
  }
}

async function saveAll() {
  saving.value = true
  saved.value = false
  try {
    await axios.put('/api/config', {
      ai: { ...config.ai },
      ttl: { ...config.ttl },
      arthas: { ...config.arthas },
      fix: { ...config.fix }
    })
    saved.value = true
    message.success('配置已保存，重启服务后生效（密钥已加密保存，界面仅显示脱敏值）')
    setTimeout(() => { saved.value = false }, 3000)
  } catch (e) {
    message.error('保存失败: ' + (e.response?.data?.message || e.message))
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  loadConfig()
})
</script>

<style scoped>
.settings-page {
  padding: 0;
}

:deep(.ant-card) {
  background: #161b22;
  border-color: #30363d;
}

:deep(.ant-card-head) {
  border-bottom-color: #30363d;
}

:deep(.ant-form-item-label > label) {
  color: #8b949e;
}

:deep(.ant-descriptions-bordered .ant-descriptions-item-label) {
  background: #0d1117;
  color: #8b949e;
}

:deep(.ant-descriptions-bordered .ant-descriptions-item-content) {
  background: #161b22;
  color: #e6edf3;
}

:deep(.ant-tabs-card > .ant-tabs-nav .ant-tabs-tab) {
  background: #161b22;
  border-color: #30363d;
  color: #8b949e;
}

:deep(.ant-tabs-card > .ant-tabs-nav .ant-tabs-tab-active) {
  background: #0d1117;
  border-bottom-color: #0d1117;
  color: #00d2ff;
}

:deep(.ant-input-number) {
  background: #0d1117;
  border-color: #30363d;
}

:deep(.ant-select-selector) {
  background: #0d1117 !important;
  border-color: #30363d !important;
}

:deep(.ant-input) {
  background: #0d1117;
  border-color: #30363d;
}

:deep(.ant-input-password) {
  background: #0d1117;
  border-color: #30363d;
}

:deep(.ant-table) {
  background: #161b22;
}

:deep(.ant-table-thead > tr > th) {
  background: #0d1117;
  color: #8b949e;
  border-bottom-color: #30363d;
}

:deep(.ant-table-tbody > tr > td) {
  border-bottom-color: #30363d;
  color: #e6edf3;
}

:deep(.ant-table-tbody > tr:hover > td) {
  background: #1c2128;
}

:deep(.ant-alert) {
  background: #161b22;
  border-color: #30363d;
}
</style>
