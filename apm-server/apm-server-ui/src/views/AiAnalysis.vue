<template>
  <div class="ai-page">
    <h2 style="margin-top: 0; margin-bottom: 16px">AI 智能分析</h2>

    <a-tabs v-model:activeKey="activeTab" type="card">
      <!-- ==================== Tab 1: 日志异常分析 ==================== -->
      <a-tab-pane key="analyze" tab="日志异常分析">
        <!-- 筛选栏 -->
        <a-card style="margin-bottom: 16px">
          <a-form layout="inline">
            <a-form-item label="服务">
              <a-select v-model:value="analyzeForm.service" placeholder="全部" allowClear style="width: 160px" @change="refreshLogs">
                <a-select-option v-for="s in services" :key="s" :value="s">{{ s }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="级别">
              <a-select v-model:value="analyzeForm.level" style="width: 100px" @change="refreshLogs">
                <a-select-option value="ERROR">ERROR</a-select-option>
                <a-select-option value="WARN">WARN</a-select-option>
                <a-select-option value="INFO">INFO</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="关键词">
              <a-input v-model:value="analyzeForm.keyword" placeholder="搜索关键词" style="width: 200px" @pressEnter="refreshLogs" />
            </a-form-item>
            <a-form-item>
              <a-space>
                <a-button @click="refreshLogs" :loading="logsLoading">
                  <i class="fas fa-sync-alt" style="margin-right: 6px"></i>刷新
                </a-button>
                <a-button @click="refreshLogs" :loading="logsLoading">
                  <i class="fas fa-search" style="margin-right: 6px"></i>查询
                </a-button>
              </a-space>
            </a-form-item>
            <a-form-item>
              <a-button type="primary" @click="runBatchAnalysis" :loading="analyzing" :disabled="!errorLogs.length">
                <i class="fas fa-brain" style="margin-right: 6px"></i>批量分析 ({{ errorLogs.length }})
              </a-button>
            </a-form-item>
          </a-form>
        </a-card>

        <!-- ERROR 日志列表 -->
        <a-card :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-exclamation-triangle" style="margin-right: 8px; color: #ff5252"></i>异常日志列表</span>
            <a-tag color="red" style="margin-left: 8px">{{ logsTotal }} 条</a-tag>
          </template>
          <a-table
            :dataSource="errorLogs"
            :columns="logColumns"
            :pagination="logPagination"
            :loading="logsLoading"
            size="small"
            rowKey="id"
            :scroll="{ y: 400 }"
            @change="handleLogPageChange"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'level'">
                <a-tag :color="levelColor(record.level)">{{ record.level }}</a-tag>
              </template>
              <template v-if="column.key === 'message'">
                <a-tooltip :title="record.message">
                  <span class="log-msg">{{ truncate(record.message, 120) }}</span>
                </a-tooltip>
              </template>
              <template v-if="column.key === 'traceId'">
                <a-button v-if="record.traceId" type="link" size="small" @click="showTrace(record.traceId)" class="trace-btn">
                  <i class="fas fa-project-diagram" style="margin-right: 4px"></i>Trace
                </a-button>
                <span v-else style="color: #484f58">-</span>
              </template>
              <template v-if="column.key === 'stackTrace'">
                <a-tooltip v-if="record.stackTrace" :title="record.stackTrace">
                  <i class="fas fa-code" style="color: #ffb74d; cursor: pointer"></i>
                </a-tooltip>
                <span v-else style="color: #484f58">-</span>
              </template>
              <template v-if="column.key === 'action'">
                <a-space :size="4">
                  <a-tooltip title="AI 分析此条日志">
                    <a-button type="link" size="small" @click="analyzeSingle(record)" :loading="record._analyzing">
                      <i class="fas fa-brain" style="color: #00d2ff"></i>
                    </a-button>
                  </a-tooltip>
                  <a-tooltip title="AI 修复代码">
                    <a-button type="link" size="small" @click="openFixModal(record)" :loading="record._fixing">
                      <i class="fas fa-wrench" style="color: #00e676"></i>
                    </a-button>
                  </a-tooltip>
                </a-space>
              </template>
            </template>
          </a-table>
        </a-card>

        <!-- 单条分析结果 -->
        <a-card v-if="singleResult" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-search" style="margin-right: 8px; color: #00d2ff"></i>AI 分析结果</span>
            <a-tag v-if="singleResult.model" color="blue" style="margin-left: 4px">{{ singleResult.model }}</a-tag>
            <a-tag v-if="singleResult.agentUsed" color="purple" style="margin-left: 4px">
              Agent · {{ singleResult.toolCallCount || 0 }} 次工具调用
            </a-tag>
            <a-tag v-if="singleResult.cached" color="orange" style="margin-left: 4px">缓存命中</a-tag>
            <a-tag v-if="singleResult.tokenUsage" color="gold" style="margin-left: 4px">
              Tokens {{ formatNumber(singleResult.tokenUsage.totalTokens) }}
            </a-tag>
            <a-button type="text" size="small" @click="singleResult = null" style="float: right">
              <i class="fas fa-times"></i>
            </a-button>
          </template>
          <div v-if="singleResult.tokenUsage" class="token-usage-row">
            <a-tag color="default">Prompt {{ formatNumber(singleResult.tokenUsage.promptTokens) }}</a-tag>
            <a-tag color="default">Completion {{ formatNumber(singleResult.tokenUsage.completionTokens) }}</a-tag>
            <a-tag color="gold">Total {{ formatNumber(singleResult.tokenUsage.totalTokens) }}</a-tag>
            <a-tag color="cyan">缓存 Tokens {{ formatNumber(singleResult.tokenUsage.cachedTokens) }}</a-tag>
            <a-tag color="purple">LLM 调用 {{ singleResult.tokenUsage.calls || 0 }} 次</a-tag>
          </div>
          <a-alert v-if="singleResult.rootCause" type="info" show-icon style="margin-bottom: 16px">
            <template #message><strong>根因分析</strong></template>
            <template #description>{{ singleResult.rootCause }}</template>
          </a-alert>
          <div v-if="singleResult.errorClusters && singleResult.errorClusters.length" style="margin-bottom: 16px">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-layer-group" style="margin-right: 6px; color: #ffb74d"></i>
              错误聚类（共 {{ singleResult.totalErrors }} 条）
            </h4>
            <a-table :dataSource="singleResult.errorClusters" :columns="clusterColumns" :pagination="false" size="small" rowKey="message">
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
          <div v-if="singleResult.suggestions && singleResult.suggestions.length">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-lightbulb" style="margin-right: 6px; color: #00e676"></i>修复建议
            </h4>
            <a-list :bordered="false" :split="false">
              <a-list-item v-for="(s, i) in singleResult.suggestions" :key="i">
                <a-tag color="green" style="margin-right: 8px">{{ i + 1 }}</a-tag>
                {{ s }}
              </a-list-item>
            </a-list>
          </div>
          <div v-if="singleResult.evidence && singleResult.evidence.length" style="margin-top: 16px">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-link" style="margin-right: 6px; color: #00d2ff"></i>证据
            </h4>
            <a-list :bordered="false" :split="false">
              <a-list-item v-for="(e, i) in singleResult.evidence" :key="i">
                <i class="fas fa-circle" style="margin-right: 8px; font-size: 6px; color: #00d2ff"></i>
                {{ e }}
              </a-list-item>
            </a-list>
          </div>
          <div v-if="singleResult.steps && singleResult.steps.length" style="margin-top: 16px">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-route" style="margin-right: 6px; color: #7c4dff"></i>分析过程
            </h4>
            <a-collapse>
              <a-collapse-panel v-for="step in singleResult.steps" :key="step.step">
                <template #header>
                  <a-tag :color="step.success ? 'green' : 'red'" size="small" style="margin-right: 8px">
                    {{ step.success ? 'OK' : 'FAIL' }}
                  </a-tag>
                  <span class="log-msg">#{{ step.step }} {{ step.tool }}</span>
                  <span style="margin-left: 8px; color: #8b949e; font-size: 12px">{{ step.summary }}</span>
                </template>
                <div style="margin-bottom: 6px; color: #8b949e; font-size: 12px">
                  参数：<span class="log-msg">{{ formatArgs(step.arguments) }}</span>
                </div>
                <div v-if="step.observation" class="log-msg" style="white-space: pre-wrap">{{ step.observation }}</div>
              </a-collapse-panel>
            </a-collapse>
          </div>
        </a-card>

        <!-- 批量分析结果 -->
        <a-card v-if="batchResult" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-layer-group" style="margin-right: 8px; color: #7c4dff"></i>批量分析结果</span>
            <a-tag v-if="batchResult.model" color="blue" style="margin-left: 4px">{{ batchResult.model }}</a-tag>
            <a-tag v-if="batchResult.agentUsed" color="purple" style="margin-left: 4px">
              Agent · {{ batchResult.toolCallCount || 0 }} 次工具调用
            </a-tag>
            <a-tag v-if="batchResult.cached" color="orange" style="margin-left: 4px">缓存命中</a-tag>
            <a-tag v-if="batchResult.tokenUsage" color="gold" style="margin-left: 4px">
              Tokens {{ formatNumber(batchResult.tokenUsage.totalTokens) }}
            </a-tag>
            <a-button type="text" size="small" @click="batchResult = null" style="float: right">
              <i class="fas fa-times"></i>
            </a-button>
          </template>
          <div v-if="batchResult.tokenUsage" class="token-usage-row">
            <a-tag color="default">Prompt {{ formatNumber(batchResult.tokenUsage.promptTokens) }}</a-tag>
            <a-tag color="default">Completion {{ formatNumber(batchResult.tokenUsage.completionTokens) }}</a-tag>
            <a-tag color="gold">Total {{ formatNumber(batchResult.tokenUsage.totalTokens) }}</a-tag>
            <a-tag color="cyan">缓存 Tokens {{ formatNumber(batchResult.tokenUsage.cachedTokens) }}</a-tag>
            <a-tag color="purple">LLM 调用 {{ batchResult.tokenUsage.calls || 0 }} 次</a-tag>
          </div>
          <a-alert v-if="batchResult.rootCause" type="info" show-icon style="margin-bottom: 16px">
            <template #message><strong>根因分析</strong></template>
            <template #description>{{ batchResult.rootCause }}</template>
          </a-alert>
          <div v-if="batchResult.errorClusters && batchResult.errorClusters.length" style="margin-bottom: 16px">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-layer-group" style="margin-right: 6px; color: #ffb74d"></i>
              错误聚类（共 {{ batchResult.totalErrors }} 条）
            </h4>
            <a-table :dataSource="batchResult.errorClusters" :columns="clusterColumns" :pagination="false" size="small" rowKey="message">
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
          <div v-if="batchResult.suggestions && batchResult.suggestions.length">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-lightbulb" style="margin-right: 6px; color: #00e676"></i>修复建议
            </h4>
            <a-list :bordered="false" :split="false">
              <a-list-item v-for="(s, i) in batchResult.suggestions" :key="i">
                <a-tag color="green" style="margin-right: 8px">{{ i + 1 }}</a-tag>
                {{ s }}
              </a-list-item>
            </a-list>
          </div>
          <div v-if="batchResult.evidence && batchResult.evidence.length" style="margin-top: 16px">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-link" style="margin-right: 6px; color: #00d2ff"></i>证据
            </h4>
            <a-list :bordered="false" :split="false">
              <a-list-item v-for="(e, i) in batchResult.evidence" :key="i">
                <i class="fas fa-circle" style="margin-right: 8px; font-size: 6px; color: #00d2ff"></i>
                {{ e }}
              </a-list-item>
            </a-list>
          </div>
          <div v-if="batchResult.steps && batchResult.steps.length" style="margin-top: 16px">
            <h4 style="margin-bottom: 8px; color: #e6edf3">
              <i class="fas fa-route" style="margin-right: 6px; color: #7c4dff"></i>分析过程
            </h4>
            <a-collapse>
              <a-collapse-panel v-for="step in batchResult.steps" :key="step.step">
                <template #header>
                  <a-tag :color="step.success ? 'green' : 'red'" size="small" style="margin-right: 8px">
                    {{ step.success ? 'OK' : 'FAIL' }}
                  </a-tag>
                  <span class="log-msg">#{{ step.step }} {{ step.tool }}</span>
                  <span style="margin-left: 8px; color: #8b949e; font-size: 12px">{{ step.summary }}</span>
                </template>
                <div style="margin-bottom: 6px; color: #8b949e; font-size: 12px">
                  参数：<span class="log-msg">{{ formatArgs(step.arguments) }}</span>
                </div>
                <div v-if="step.observation" class="log-msg" style="white-space: pre-wrap">{{ step.observation }}</div>
              </a-collapse-panel>
            </a-collapse>
          </div>
        </a-card>
      </a-tab-pane>

      <!-- ==================== Tab 2: AI 对话查询 ==================== -->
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
            <a-tag v-if="queryResult.tokenUsage" color="gold" style="margin-left: 4px">
              Tokens {{ formatNumber(queryResult.tokenUsage.totalTokens) }}
            </a-tag>
          </template>

          <div v-if="queryResult.tokenUsage" class="token-usage-row">
            <a-tag color="default">Prompt {{ formatNumber(queryResult.tokenUsage.promptTokens) }}</a-tag>
            <a-tag color="default">Completion {{ formatNumber(queryResult.tokenUsage.completionTokens) }}</a-tag>
            <a-tag color="gold">Total {{ formatNumber(queryResult.tokenUsage.totalTokens) }}</a-tag>
            <a-tag color="cyan">缓存 Tokens {{ formatNumber(queryResult.tokenUsage.cachedTokens) }}</a-tag>
            <a-tag color="purple">LLM 调用 {{ queryResult.tokenUsage.calls || 0 }} 次</a-tag>
          </div>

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

      <!-- ==================== Tab 3: Token 统计 ==================== -->
      <a-tab-pane key="token" tab="Token 统计">
        <a-card :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-coins" style="margin-right: 8px; color: #f2c94c"></i>AI Token 使用统计</span>
            <a-button type="link" size="small" @click="loadTokenStats" :loading="tokenLoading" style="float: right">
              <i class="fas fa-sync-alt" style="margin-right: 4px"></i>刷新
            </a-button>
          </template>
          <a-row :gutter="16" v-if="tokenStats">
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="请求总数" :value="tokenStats.summary.totalRequests || 0" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="分析 / 修复 / 查询" :value="`${tokenStats.summary.analysisRequests || 0} / ${tokenStats.summary.fixRequests || 0} / ${tokenStats.summary.queryRequests || 0}`" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="LLM 调用次数" :value="tokenStats.summary.llmCalls || 0" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="Total Tokens" :value="formatNumber(tokenStats.summary.totalTokens)" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="Prompt Tokens" :value="formatNumber(tokenStats.summary.promptTokens)" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="Completion Tokens" :value="formatNumber(tokenStats.summary.completionTokens)" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="缓存命中 Tokens" :value="formatNumber(tokenStats.summary.cachedTokens)" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="结果缓存命中" :value="tokenStats.summary.cacheHitRequests || 0" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="缓存条目" :value="tokenStats.summary.resultCache?.entries || 0" />
            </a-col>
            <a-col :xs="12" :sm="8" :md="6" :lg="4" style="margin-bottom: 12px">
              <a-statistic title="缓存命中率" :value="`${Math.round((tokenStats.summary.resultCache?.hitRate || 0) * 100)}%`" />
            </a-col>
          </a-row>
          <a-empty v-else description="暂无统计数据" />
        </a-card>

        <a-card :bordered="true" title="每次调用明细">
          <a-table
            :dataSource="tokenStats ? tokenStats.records : []"
            :columns="tokenColumns"
            :pagination="{ pageSize: 20, showTotal: t => '共 ' + t + ' 条' }"
            :loading="tokenLoading"
            size="small"
            rowKey="id"
            :scroll="{ x: 1200 }"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'timestamp'">
                {{ dayjs(record.timestamp).format('MM-DD HH:mm:ss') }}
              </template>
              <template v-if="column.key === 'type'">
                <a-tag :color="record.type === 'analysis' ? 'blue' : record.type === 'fix' ? 'green' : 'purple'">
                  {{ typeLabel(record.type) }}
                </a-tag>
              </template>
              <template v-if="column.key === 'target'">
                <a-tooltip :title="record.target">
                  <span class="log-msg">{{ truncate(record.target, 40) }}</span>
                </a-tooltip>
              </template>
              <template v-if="column.key === 'cacheHit'">
                <a-tag :color="record.cacheHit ? 'orange' : 'default'">{{ record.cacheHit ? '命中' : '未命中' }}</a-tag>
              </template>
            </template>
          </a-table>
        </a-card>
      </a-tab-pane>
    </a-tabs>

    <!-- Trace 详情弹框 -->
    <a-modal v-model:open="traceModalVisible" title="链路详情" :width="900" :footer="false" :bodyStyle="{ padding: '16px', maxHeight: '70vh', overflow: 'auto' }">
      <a-spin v-if="traceLoading" style="display: block; margin: 40px auto" />
      <template v-else-if="traceData">
        <a-descriptions :column="2" bordered size="small" style="margin-bottom: 16px">
          <a-descriptions-item label="Trace ID">
            <span class="log-msg">{{ traceData.traceId }}</span>
          </a-descriptions-item>
          <a-descriptions-item label="服务">{{ traceData.serviceName || '-' }}</a-descriptions-item>
          <a-descriptions-item label="总耗时">{{ traceData.duration }}ms</a-descriptions-item>
          <a-descriptions-item label="状态">
            <a-tag :color="traceData.error ? 'red' : 'green'">{{ traceData.error ? 'ERROR' : 'OK' }}</a-tag>
          </a-descriptions-item>
        </a-descriptions>

        <h4 style="margin-bottom: 8px; color: #e6edf3">
          <i class="fas fa-stream" style="margin-right: 6px; color: #00d2ff"></i>Span 树（{{ traceData.spans ? traceData.spans.length : 0 }}）
        </h4>
        <a-tree :tree-data="traceTreeData" default-expand-all :block-node="true">
          <template #title="{ span }">
            <div class="span-node-row" :class="{ 'span-node-error': span.error }">
              <span class="span-type-bar" :style="{ backgroundColor: spanBarColor(span) }"></span>
              <a-tag :color="spanTagColor(span)" size="small" class="span-type-tag">{{ span.spanType }}</a-tag>
              <span class="span-op-name" :class="{ 'span-op-error': span.error }">{{ span.operationName }}</span>
              <a-tag v-if="span.error" color="red" size="small">异常</a-tag>
              <span class="span-duration" :style="spanDurStyle(span)">{{ span.endTime - span.startTime }}ms</span>
            </div>
          </template>
        </a-tree>
        <div style="margin-top: 12px; display: flex; gap: 16px; flex-wrap: wrap; color: #8b949e; font-size: 12px;">
          <span><span class="legend-bar" style="background:#1890ff"></span>入口 (ENTRY)</span>
          <span><span class="legend-bar" style="background:#52c41a"></span>本地 (LOCAL)</span>
          <span><span class="legend-bar" style="background:#fa8c16"></span>数据库 (DATABASE)</span>
          <span><span class="legend-bar" style="background:#13c2c2"></span>缓存 (CACHE)</span>
          <span><span class="legend-bar" style="background:#722ed1"></span>HTTP</span>
          <span><span class="legend-bar" style="background:#ff4d4f"></span>异常</span>
        </div>
      </template>
    </a-modal>

    <!-- AI 修复弹框 -->
    <AiFixModal v-model:open="fixModalVisible" :logRecord="fixLogRecord" @fixed="onFixDone" />
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch } from 'vue'
import { message } from 'ant-design-vue'
import axios from 'axios'
import dayjs from 'dayjs'
import AiFixModal from './AiFixModal.vue'

const activeTab = ref('analyze')
const services = ref([])
// --- 日志列表 ---
const errorLogs = ref([])
const logsTotal = ref(0)
const logsLoading = ref(false)
const analyzeForm = ref({ service: null, level: 'ERROR', keyword: '' })
const logPagination = reactive({
  current: 1,
  pageSize: 20,
  total: 0,
  showTotal: (t) => `共 ${t} 条`,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100']
})

const logColumns = [
  { title: '级别', key: 'level', dataIndex: 'level', width: 80, align: 'center' },
  { title: '服务', dataIndex: 'serviceName', width: 120, ellipsis: true },
  { title: '时间', dataIndex: 'timestamp', width: 170, customRender: ({ text }) => text ? dayjs(text).format('MM-DD HH:mm:ss.SSS') : '-' },
  { title: '内容', key: 'message', dataIndex: 'message', ellipsis: true },
  { title: 'Trace', key: 'traceId', dataIndex: 'traceId', width: 140 },
  { title: '异常', key: 'stackTrace', dataIndex: 'stackTrace', width: 50, align: 'center' },
  { title: '操作', key: 'action', width: 100, align: 'center', fixed: 'right' }
]

// --- 单条/批量分析结果 ---
const singleResult = ref(null)
const batchResult = ref(null)
const analyzing = ref(false)

const clusterColumns = [
  { title: '错误信息', key: 'message', dataIndex: 'message', ellipsis: true },
  { title: '次数', key: 'count', dataIndex: 'count', width: 80, align: 'center' }
]

// --- AI 对话 ---
const queryForm = ref({ question: '' })
const querying = ref(false)
const queryResult = ref(null)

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
const formatNumber = (n) => Number(n || 0).toLocaleString()
const typeLabel = (t) => ({ analysis: 'AI 分析', query: '对话查询', fix: 'AI 修复' })[t] || t
const tokenColumns = [
  { title: '时间', key: 'timestamp', width: 140 },
  { title: '类型', key: 'type', width: 90, align: 'center' },
  { title: '模型', dataIndex: 'model', width: 160, ellipsis: true },
  { title: '对象', key: 'target', width: 200, ellipsis: true },
  { title: 'Prompt Tokens', dataIndex: 'promptTokens', width: 120, align: 'right', customRender: ({ text }) => formatNumber(text) },
  { title: 'Completion Tokens', dataIndex: 'completionTokens', width: 140, align: 'right', customRender: ({ text }) => formatNumber(text) },
  { title: 'Total Tokens', dataIndex: 'totalTokens', width: 120, align: 'right', customRender: ({ text }) => formatNumber(text) },
  { title: '缓存 Tokens', dataIndex: 'cachedTokens', width: 120, align: 'right', customRender: ({ text }) => formatNumber(text) },
  { title: 'LLM 调用', dataIndex: 'llmCalls', width: 90, align: 'center' },
  { title: '结果缓存', key: 'cacheHit', width: 90, align: 'center' },
  { title: '耗时', dataIndex: 'durationMs', width: 90, align: 'right', customRender: ({ text }) => `${text || 0}ms` }
]

// --- Token 统计 ---
const tokenStats = ref(null)
const tokenLoading = ref(false)

async function loadTokenStats() {
  tokenLoading.value = true
  try {
    const res = await axios.get('/api/ai/token-stats', { params: { limit: 200 } })
    tokenStats.value = res.data
  } catch (e) {
    if (e.response?.status !== 404) {
      message.error('加载 Token 统计失败: ' + (e.response?.data?.error || e.message))
    }
  } finally {
    tokenLoading.value = false
  }
}

watch(activeTab, (tab) => {
  if (tab === 'token') loadTokenStats()
})
const formatArgs = (args) => {
  if (!args || Object.keys(args).length === 0) return '{}'
  try {
    return truncate(JSON.stringify(args), 200)
  } catch (e) {
    return String(args)
  }
}

// --- Trace 弹框 ---
const traceModalVisible = ref(false)
const traceLoading = ref(false)
const traceData = ref(null)

const traceTreeData = computed(() => {
  if (!traceData.value || !traceData.value.spans) return []
  const spans = [...traceData.value.spans].sort((a, b) => a.startTime - b.startTime)
  const byId = new Map()
  const nodes = new Map()
  for (const s of spans) {
    nodes.set(s.spanId, { key: s.spanId, span: s, children: [] })
    byId.set(s.spanId, s)
  }
  const roots = []
  for (const s of spans) {
    const node = nodes.get(s.spanId)
    const pid = s.parentSpanId
    const parent = pid && byId.has(pid) ? nodes.get(pid) : null
    if (parent) parent.children.push(node)
    else roots.push(node)
  }
  return roots
})

const spanTagColor = (span) => {
  if (span.error) return 'red'
  const layer = (span.spanLayer || '').toUpperCase()
  if (layer === 'DATABASE') return 'orange'
  if (layer === 'CACHE') return 'cyan'
  if (span.spanType === 'ENTRY') return 'blue'
  if (span.spanType === 'EXIT') return 'purple'
  return 'green'
}

const spanBarColor = (span) => {
  if (span.error) return '#ff4d4f'
  const layer = (span.spanLayer || '').toUpperCase()
  if (layer === 'DATABASE') return '#fa8c16'
  if (layer === 'CACHE') return '#13c2c2'
  if (span.spanType === 'ENTRY') return '#1890ff'
  if (span.spanType === 'EXIT') return '#722ed1'
  return '#52c41a'
}

const spanDurStyle = (span) => {
  if (span.error) return { color: '#ff5252', fontWeight: 600 }
  const dur = span.endTime - span.startTime
  if (dur >= 200) return { color: '#ff5252', fontWeight: 600 }
  if (dur >= 50) return { color: '#ffb74d', fontWeight: 600 }
  return { color: '#8b949e' }
}

async function showTrace(traceId) {
  if (!traceId) return
  traceModalVisible.value = true
  traceLoading.value = true
  traceData.value = null
  try {
    const res = await axios.get(`/api/traces/${traceId}`)
    traceData.value = res.data
  } catch (e) {
    message.error('加载链路失败: ' + e.message)
  } finally {
    traceLoading.value = false
  }
}

// ==================== 日志加载 ====================

async function refreshLogs() {
  logsLoading.value = true
  try {
    const now = Date.now()
    const start = now - 24 * 3600 * 1000
    const params = {
      start,
      end: now,
      level: analyzeForm.value.level || 'ERROR',
      limit: logPagination.pageSize,
      offset: (logPagination.current - 1) * logPagination.pageSize
    }
    if (analyzeForm.value.service) params.service = analyzeForm.value.service
    if (analyzeForm.value.keyword) params.content = analyzeForm.value.keyword

    const res = await axios.get('/api/logs', { params })
    errorLogs.value = (res.data.logs || []).map(l => ({ ...l, _analyzing: false, _fixing: false }))
    logsTotal.value = res.data.total || 0
    logPagination.total = res.data.total || 0
  } catch (e) {
    message.error('加载日志失败: ' + e.message)
  } finally {
    logsLoading.value = false
  }
}

function handleLogPageChange(pagination) {
  logPagination.current = pagination.current
  logPagination.pageSize = pagination.pageSize
  refreshLogs()
}

// ==================== 单条分析 ====================

async function analyzeSingle(record) {
  record._analyzing = true
  singleResult.value = null
  try {
    const res = await axios.post('/api/ai/analyze', {
      service: record.serviceName,
      keyword: record.message
    })
    if (res.data.error) {
      message.error(res.data.error)
    } else {
      singleResult.value = res.data
      message.success('分析完成')
    }
  } catch (e) {
    message.error('分析失败: ' + (e.response?.data?.error || e.message))
  } finally {
    record._analyzing = false
  }
}

// ==================== 单条修复建议 ====================

const fixModalVisible = ref(false)
const fixLogRecord = ref(null)

function openFixModal(record) {
  fixLogRecord.value = record
  fixModalVisible.value = true
}

function onFixDone(result) {
  fixModalVisible.value = false
  message.success('修复已推送到仓库: ' + (result.branch || ''))
}

async function fixSingle(record) {
  record._fixing = true
  singleResult.value = null
  try {
    const res = await axios.post('/api/ai/query', {
      question: `分析以下错误并给出修复建议：${record.message}`
    })
    if (res.data.error) {
      message.error(res.data.error)
    } else {
      singleResult.value = {
        rootCause: res.data.answer,
        suggestions: [],
        errorClusters: [],
        totalErrors: 0,
        model: res.data.model,
        cached: res.data.cached
      }
      message.success('修复建议已生成')
    }
  } catch (e) {
    message.error('获取修复建议失败: ' + (e.response?.data?.error || e.message))
  } finally {
    record._fixing = false
  }
}

// ==================== 批量分析 ====================

async function runBatchAnalysis() {
  analyzing.value = true
  batchResult.value = null
  try {
    const res = await axios.post('/api/ai/analyze', {
      service: analyzeForm.value.service,
      keyword: analyzeForm.value.keyword
    })
    if (res.data.error) {
      message.error(res.data.error)
    } else {
      batchResult.value = res.data
      message.success('批量分析完成')
    }
  } catch (e) {
    message.error('批量分析失败: ' + (e.response?.data?.error || e.message))
  } finally {
    analyzing.value = false
  }
}

// ==================== AI 对话 ====================

async function runQuery() {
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

// ==================== 初始化 ====================

onMounted(async () => {
  try {
    const res = await axios.get('/api/metrics/services')
    services.value = res.data || []
  } catch (e) { /* ignore */ }
  refreshLogs()
})
</script>

<style scoped>
.ai-page { padding: 0; }
.token-usage-row {
  margin-bottom: 12px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.log-msg {
  font-family: 'SF Mono', 'Consolas', monospace;
  font-size: 12px;
  color: #8b949e;
}
.trace-btn {
  padding: 0 4px;
  font-size: 12px;
}
.span-node-row {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  padding: 2px 0;
}
.span-node-error { background: rgba(255,77,79,0.08); border-radius: 4px; }
.span-type-bar { width: 3px; height: 16px; border-radius: 2px; flex-shrink: 0; }
.span-op-name {
  font-size: 12px;
  color: #7ee787;
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.span-op-error { color: #ff5252; }
.span-duration { font-size: 12px; font-weight: 600; flex-shrink: 0; }
.legend-bar {
  display: inline-block;
  width: 10px; height: 10px;
  border-radius: 2px;
  margin-right: 4px;
  vertical-align: middle;
}
</style>
