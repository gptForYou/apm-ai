<template>
  <a-modal v-model:open="visible" title="AI 修复方案" :width="900" @cancel="handleCancel">
    <!-- 加载状态 -->
    <a-spin v-if="loading" tip="正在分析代码并生成修复方案..." style="display: block; margin: 60px auto" />

    <!-- 错误提示 -->
    <a-alert v-else-if="error" type="error" show-icon :message="error" style="margin-bottom: 16px" />

      <!-- 修复方案 -->
    <template v-else-if="proposal">
      <a-alert v-if="autoApplied" type="warning" show-icon style="margin-bottom: 16px">
        <template #message>当前自动化阶段为自动修复/完全自主</template>
        <template #description>修复方案已自动提交执行，无需人工确认，执行结果见下方。</template>
      </a-alert>
      <!-- 修复摘要 -->
      <a-alert type="info" show-icon style="margin-bottom: 16px">
        <template #message>
          <span>{{ proposal.summary }}</span>
          <a-tag v-if="proposal.confidence" :color="proposal.confidence >= 0.8 ? 'green' : proposal.confidence >= 0.5 ? 'orange' : 'red'" style="margin-left: 8px">
            置信度 {{ (proposal.confidence * 100).toFixed(0) }}%
          </a-tag>
        </template>
      </a-alert>
      <!-- Token 统计 -->
      <div v-if="proposal.tokenUsage" class="token-usage-row">
        <a-tag color="default">Prompt {{ formatNumber(proposal.tokenUsage.promptTokens) }}</a-tag>
        <a-tag color="default">Completion {{ formatNumber(proposal.tokenUsage.completionTokens) }}</a-tag>
        <a-tag color="gold">Total Tokens {{ formatNumber(proposal.tokenUsage.totalTokens) }}</a-tag>
        <a-tag color="cyan">缓存 Tokens {{ formatNumber(proposal.tokenUsage.cachedTokens) }}</a-tag>
        <a-tag color="purple">LLM 调用 {{ proposal.tokenUsage.calls || 0 }} 次</a-tag>
      </div>

      <!-- 变更文件列表 -->
      <div v-if="proposal.changes && proposal.changes.length" style="margin-bottom: 16px">
        <h4 style="margin-bottom: 8px; color: #e6edf3">
          <i class="fas fa-file-code" style="margin-right: 6px; color: #00d2ff"></i>
          变更文件（{{ proposal.changes.length }} 个）
        </h4>
        <a-collapse v-model:activeKey="activeChanges">
          <a-collapse-panel v-for="(change, idx) in proposal.changes" :key="String(idx)">
            <template #header>
              <div style="display: flex; align-items: center; gap: 8px">
                <i class="fas fa-file-code" style="color: #00d2ff"></i>
                <span style="font-family: monospace; font-size: 13px">{{ change.file }}</span>
                <a-tag color="blue" size="small">行 {{ change.lineStart }}-{{ change.lineEnd }}</a-tag>
              </div>
            </template>

            <!-- 变更描述 -->
            <p style="color: #8b949e; margin-bottom: 12px">{{ change.description }}</p>

            <!-- Diff 预览 -->
            <div class="diff-container">
              <div class="diff-header">
                <span class="diff-label diff-del">- 原始代码</span>
                <span class="diff-label diff-add">+ 修复代码</span>
              </div>
              <pre class="diff-code"><template v-for="(line, li) in renderDiffLines(change)" :key="li"><span :class="line.type">{{ line.text }}</span>
</template></pre>
            </div>

            <!-- 可编辑的修复代码 -->
            <div style="margin-top: 12px">
              <a-button size="small" type="link" @click="toggleEdit(idx)">
                <i class="fas fa-edit" style="margin-right: 4px"></i>{{ editingIdx === idx ? '收起编辑' : '编辑修复代码' }}
              </a-button>
              <a-textarea
                v-if="editingIdx === idx"
                v-model:value="change.fixedCode"
                :auto-size="{ minRows: 5, maxRows: 20 }"
                style="margin-top: 8px; font-family: monospace; font-size: 12px"
              />
            </div>
          </a-collapse-panel>
        </a-collapse>
      </div>

      <!-- 无变更 -->
      <a-empty v-else description="未生成代码变更" />
    </template>

    <!-- 执行结果 -->
    <template v-if="result">
      <a-divider />
      <a-alert
        :type="result.status === 'SUCCESS' ? 'success' : result.status === 'FAILED' ? 'error' : 'info'"
        show-icon
        style="margin-bottom: 16px"
      >
        <template #message>
          <span>修复{{ result.status === 'SUCCESS' ? '成功' : result.status === 'FAILED' ? '失败' : '执行中...' }}</span>
        </template>
        <template #description>
          <div v-if="result.status === 'SUCCESS'">
            <p style="margin: 0"><strong>分支：</strong>{{ result.branch }}</p>
            <p style="margin: 0"><strong>Commit：</strong><code>{{ result.commitId }}</code></p>
            <p style="margin: 0"><strong>提交信息：</strong>{{ result.commitMessage }}</p>
          </div>
          <p v-else-if="result.status === 'FAILED'" style="margin: 0">{{ result.errorMessage }}</p>
          <p v-else style="margin: 0">{{ result.status }}...</p>
        </template>
      </a-alert>
    </template>

    <template #footer>
      <a-space>
        <a-button @click="handleCancel">{{ result ? '关闭' : '取消' }}</a-button>
        <a-button
          v-if="!result && !autoApplied"
          type="primary"
          @click="handleConfirm"
          :loading="executing"
          :disabled="!proposal || !proposal.changes || !proposal.changes.length"
        >
          <i class="fas fa-check" style="margin-right: 6px"></i>确认修复并推送
        </a-button>
      </a-space>
    </template>
  </a-modal>
</template>

<script setup>
import { ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import axios from 'axios'

const props = defineProps({
  open: Boolean,
  logRecord: Object
})

const emit = defineEmits(['update:open', 'fixed'])

const visible = ref(props.open)
const loading = ref(false)
const error = ref(null)
const proposal = ref(null)
const result = ref(null)
const executing = ref(false)
const autoApplied = ref(false)
const activeChanges = ref([])
const editingIdx = ref(-1)

watch(() => props.open, (val) => {
  visible.value = val
  if (val && props.logRecord) {
    loadProposal()
  }
})

watch(visible, (val) => {
  emit('update:open', val)
  if (!val) {
    reset()
  }
})

function reset() {
  loading.value = false
  error.value = null
  proposal.value = null
  result.value = null
  executing.value = false
  autoApplied.value = false
  activeChanges.value = []
  editingIdx.value = -1
}

async function loadProposal() {
  if (!props.logRecord) return
  loading.value = true
  error.value = null
  proposal.value = null
  result.value = null
  autoApplied.value = false

  try {
    // 仓库地址与分支由服务端配置决定，前端不再传入
    const res = await axios.post('/api/ai/fix/propose', {
      traceId: props.logRecord.traceId || '',
      operationName: props.logRecord.operationName || '',
      errorMessage: props.logRecord.message || '',
      errorStack: props.logRecord.stackTrace || '',
      aiAnalysis: props.logRecord.aiAnalysis || ''
    })

    if (res.data.success) {
      proposal.value = res.data.proposal
      // 默认展开第一个变更
      if (proposal.value.changes && proposal.value.changes.length) {
        activeChanges.value = ['0']
      }
      if (res.data.autoApplied) {
        autoApplied.value = true
        executing.value = true
        message.info('当前阶段为自动修复，方案已自动提交执行')
        pollStatus(proposal.value.proposalId)
      }
    } else {
      error.value = res.data.message || '生成修复方案失败'
    }
  } catch (e) {
    error.value = '请求失败: ' + (e.response?.data?.message || e.message)
  } finally {
    loading.value = false
  }
}

async function handleConfirm() {
  if (!proposal.value) return
  executing.value = true

  try {
    // 携带用户编辑后的完整 changes，后端仅白名单字段校验并使用服务端仓库配置
    const changes = (proposal.value.changes || []).map(c => ({
      file: c.file,
      lineStart: c.lineStart,
      lineEnd: c.lineEnd,
      description: c.description,
      originalCode: c.originalCode,
      fixedCode: c.fixedCode,
      diff: c.diff
    }))

    const res = await axios.post(`/api/ai/fix/${proposal.value.proposalId}/confirm`, {
      changes
    })

    if (res.data.success) {
      message.success('修复已提交执行')
      // 轮询执行状态
      pollStatus(proposal.value.proposalId)
    } else {
      message.error(res.data.message || '提交修复失败')
      executing.value = false
    }
  } catch (e) {
    message.error('提交失败: ' + (e.response?.data?.message || e.message))
    executing.value = false
  }
}

async function pollStatus(proposalId) {
  const maxAttempts = 60
  let attempts = 0
  const poll = async () => {
    if (attempts >= maxAttempts) {
      executing.value = false
      return
    }
    attempts++
    try {
      const res = await axios.get(`/api/ai/fix/${proposalId}/status`)
      if (res.data.success) {
        result.value = res.data.result
        if (result.value.status === 'SUCCESS' || result.value.status === 'FAILED') {
          executing.value = false
          if (result.value.status === 'SUCCESS') {
            message.success('修复已推送至仓库')
            emit('fixed', result.value)
          }
          return
        }
      }
    } catch (e) { /* ignore */ }
    setTimeout(poll, 2000)
  }
  poll()
}

function handleCancel() {
  visible.value = false
}

function toggleEdit(idx) {
  editingIdx.value = editingIdx.value === idx ? -1 : idx
}

const formatNumber = (n) => Number(n || 0).toLocaleString()

function renderDiffLines(change) {
  if (!change.diff) {
    // 没有 diff 时，按行对比 original 和 fixed
    const origLines = (change.originalCode || '').split('\n')
    const fixedLines = (change.fixedCode || '').split('\n')
    const lines = []
    const max = Math.max(origLines.length, fixedLines.length)
    for (let i = 0; i < max; i++) {
      if (i < origLines.length && (i >= fixedLines.length || origLines[i] !== fixedLines[i])) {
        lines.push({ type: 'diff-del', text: '- ' + origLines[i] })
      }
      if (i < fixedLines.length && (i >= origLines.length || origLines[i] !== fixedLines[i])) {
        lines.push({ type: 'diff-add', text: '+ ' + fixedLines[i] })
      }
      if (i < origLines.length && i < fixedLines.length && origLines[i] === fixedLines[i]) {
        lines.push({ type: 'diff-ctx', text: '  ' + origLines[i] })
      }
    }
    return lines
  }

  // 解析 unified diff
  return change.diff.split('\n').map(line => {
    if (line.startsWith('+++') || line.startsWith('---') || line.startsWith('@@')) {
      return { type: 'diff-info', text: line }
    }
    if (line.startsWith('+')) return { type: 'diff-add', text: line }
    if (line.startsWith('-')) return { type: 'diff-del', text: line }
    return { type: 'diff-ctx', text: line }
  })
}
</script>

<style scoped>
.token-usage-row {
  margin-bottom: 12px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.diff-container {
  background: #0d1117;
  border: 1px solid #30363d;
  border-radius: 6px;
  overflow: hidden;
}
.diff-header {
  display: flex;
  gap: 16px;
  padding: 6px 12px;
  background: #161b22;
  border-bottom: 1px solid #30363d;
  font-size: 12px;
}
.diff-label {
  font-family: monospace;
}
.diff-code {
  margin: 0;
  padding: 8px 12px;
  font-size: 12px;
  font-family: 'SF Mono', 'Consolas', monospace;
  line-height: 1.5;
  overflow-x: auto;
  color: #e6edf3;
  background: transparent;
  border: none;
}
.diff-add {
  color: #3fb950;
  background: rgba(63, 185, 80, 0.1);
  display: block;
}
.diff-del {
  color: #f85149;
  background: rgba(248, 81, 73, 0.1);
  display: block;
}
.diff-ctx {
  color: #8b949e;
  display: block;
}
.diff-info {
  color: #58a6ff;
  display: block;
}
</style>
