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
      <a-tab-pane key="ai" tab="AI 智能分析与修复">
        <a-card title="模型服务配置" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-robot" style="margin-right: 8px; color: #00d2ff"></i>模型服务配置</span>
          </template>
          <template #extra>
            <a-space>
              <a-tag v-if="connectionStatus === 'ok'" color="green">
                <i class="fas fa-check" style="margin-right: 4px"></i>连接正常
              </a-tag>
              <a-tag v-else-if="connectionStatus === 'fail'" color="red">
                <i class="fas fa-times" style="margin-right: 4px"></i>连接失败
              </a-tag>
              <a-button size="small" :loading="testing" @click="testConnection">
                <i class="fas fa-plug" style="margin-right: 4px"></i>测试连接
              </a-button>
            </a-space>
          </template>
          <a-form layout="vertical" :model="config.ai">
            <a-row :gutter="24">
              <a-col :span="12">
                <a-form-item label="模型服务商">
                  <a-select v-model:value="provider" style="width: 100%" @change="onProviderChange">
                    <a-select-option v-for="p in providerPresets" :key="p.key" :value="p.key">
                      {{ p.label }}
                    </a-select-option>
                  </a-select>
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="24">
                <a-form-item label="模型 ID">
                  <a-auto-complete
                    v-model:value="config.ai.model"
                    :options="modelOptions"
                    :title="config.ai.model"
                    placeholder="选择或输入模型 ID，如 qwen-plus"
                    style="width: 100%"
                    :filter-option="filterModelOption"
                  />
                  <div class="field-hint">
                    共 {{ modelOptions.length }} 个模型，支持搜索或手动输入；实际可用性以厂商控制台为准
                  </div>
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="16">
                <a-form-item label="Base URL">
                  <a-input
                    v-model:value="config.ai.baseUrl"
                    placeholder="https://api.example.com/v1"
                    @blur="normalizeBaseUrl"
                  />
                  <div class="field-hint">
                    实际请求端点：<span class="mono">{{ resolvedEndpoint || '未配置' }}</span>
                  </div>
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="API Key">
                  <a-input-password
                    v-model:value="config.ai.apiKey"
                    placeholder="输入 API Key（保存后加密，界面仅显示脱敏值）"
                    autocomplete="off"
                  />
                  <div class="field-hint">
                    AES-GCM 加密保存；环境变量 <span class="mono">DASHSCOPE_API_KEY</span> 优先级更高
                  </div>
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="12">
                <a-form-item label="超时时间 (ms)">
                  <a-input-number v-model:value="config.ai.timeoutMs" :min="5000" :max="120000" :step="5000" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="12">
                <a-form-item label="最大 Token 数">
                  <a-input-number v-model:value="config.ai.maxTokens" :min="256" :max="8192" :step="256" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="24">
                <a-form-item label="Temperature">
                  <a-slider v-model:value="config.ai.temperature" :min="0" :max="1" :step="0.1" :marks="{0:'精确',0.5:'均衡',1:'创意'}" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="24">
                <a-form-item label="Top P（核采样）">
                  <a-slider v-model:value="config.ai.topP" :min="0" :max="1" :step="0.05" :marks="{0:'0',0.5:'0.5',1:'1.0（默认）'}" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="Top K">
                  <a-input-number v-model:value="config.ai.topK" :min="0" :max="1000" :step="1" style="width: 100%" placeholder="0 表示不发送" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="频率惩罚 (frequency_penalty)">
                  <a-input-number v-model:value="config.ai.frequencyPenalty" :min="-2" :max="2" :step="0.1" style="width: 100%" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="存在惩罚 (presence_penalty)">
                  <a-input-number v-model:value="config.ai.presencePenalty" :min="-2" :max="2" :step="0.1" style="width: 100%" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="12">
                <a-form-item label="Stop 停止词">
                  <a-input v-model:value="config.ai.stop" placeholder="多个停止词用逗号或换行分隔，留空不发送" />
                </a-form-item>
              </a-col>
              <a-col :span="12">
                <a-form-item label="Seed 随机种子">
                  <a-input-number v-model:value="config.ai.seed" :min="0" :max="2147483647" :step="1" style="width: 100%" placeholder="留空不发送" />
                </a-form-item>
              </a-col>
            </a-row>
            <a-row :gutter="24">
              <a-col :span="24">
                <a-form-item label="自定义请求参数 (JSON)">
                  <a-textarea
                    v-model:value="config.ai.extraBody"
                    :rows="3"
                    placeholder='可选，JSON 对象，例如 {"thinking":{"type":"disabled"}} 或 {"enable_thinking":false}'
                    class="mono"
                  />
                  <div class="field-hint">会合并到 /chat/completions 请求体，用于厂商扩展参数；不会覆盖 model / messages / temperature 等核心字段。</div>
                </a-form-item>
              </a-col>
            </a-row>
            <a-alert
              v-if="provider === 'ollama'"
              type="info"
              show-icon
              style="margin-top: 4px"
            >
              <template #message>本地 Ollama 无需 API Key</template>
              <template #description>
                请确认本机已启动 Ollama，并提前执行 <span class="mono">ollama pull 模型名</span>。Base URL 通常为
                <span class="mono">http://localhost:11434/v1</span>。
              </template>
            </a-alert>
            <a-alert
              v-if="isFreeModel"
              type="warning"
              show-icon
              style="margin-top: 12px"
              message="当前为免费/限时免费模型"
            >
              <template #description>
                免费模型可能因全局额度被限流（HTTP 429），建议切换付费模型或稍后重试。
              </template>
            </a-alert>
            <a-alert
              v-if="connectionStatus === 'fail' && connectionError"
              type="error"
              show-icon
              style="margin-top: 12px"
              :message="'连接失败：' + connectionError"
            />
          </a-form>
        </a-card>

        <a-card title="分析引擎与 Harness" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-microchip" style="margin-right: 8px; color: #4dd0e1"></i>分析引擎与 Harness</span>
          </template>
          <a-form layout="vertical" :model="config.ai">
            <a-row :gutter="24">
              <a-col :span="8">
                <a-form-item label="分析引擎">
                  <a-select v-model:value="config.ai.engine" style="width: 100%">
                    <a-select-option value="legacy">legacy（现有 LlmClient + AnalysisAgent）</a-select-option>
                    <a-select-option value="agentscope">agentscope（只读 HarnessAgent）</a-select-option>
                  </a-select>
                  <div class="field-hint">
                    保存后重启生效；agentscope 初始化/调用失败时自动回退 legacy，不改变响应结构。
                  </div>
                </a-form-item>
              </a-col>
              <template v-if="config.ai.engine === 'agentscope'">
                <a-col :span="8">
                  <a-form-item label="状态存储">
                    <a-select v-model:value="config.ai.agentscope.stateStore" style="width: 100%">
                      <a-select-option value="memory">memory（默认，无落盘）</a-select-option>
                      <a-select-option value="json-file">json-file（本地文件）</a-select-option>
                      <a-select-option value="redis">redis（服务端共享 Redis）</a-select-option>
                    </a-select>
                    <div class="field-hint">
                      redis 复用服务端共享的 <span class="mono">spring.data.redis</span> 连接；以下连接字段留空/0 即使用共享配置。
                    </div>
                  </a-form-item>
                </a-col>
                <a-col v-if="autonomyStage === 'autonomous'" :span="8">
                  <a-form-item label="沙箱">
                    <a-select v-model:value="config.ai.agentscope.sandbox" style="width: 100%">
                      <a-select-option value="none">none（默认，不调用 Docker）</a-select-option>
                      <a-select-option value="docker">docker（仅 filesystem/workspace 隔离）</a-select-option>
                    </a-select>
                    <div class="field-hint">仅权限 4（完全自主）可启用；Docker 沙箱内可执行 Shell / 任意文件修改等修复扩展操作，不直接写宿主机；Git 写仍由 FixPipeline 控制。</div>
                  </a-form-item>
                </a-col>
              </template>
            </a-row>
            <a-row v-if="config.ai.engine === 'agentscope'" :gutter="24">
              <a-col v-if="config.ai.agentscope.stateStore === 'json-file'" :span="12">
                <a-form-item label="状态存储目录 (stateStorePath)">
                  <a-input v-model:value="config.ai.agentscope.stateStorePath" placeholder="./data/agentscope/state" />
                  <div class="field-hint">仅 json-file 使用；不得指向源码目录或系统敏感目录，默认目录已加入 .gitignore。</div>
                </a-form-item>
              </a-col>
              <a-col v-if="config.ai.agentscope.sandbox === 'docker' && autonomyStage === 'autonomous'" :span="12">
                <a-form-item label="Docker 镜像 (sandboxImage)">
                  <a-input v-model:value="config.ai.agentscope.sandboxImage" placeholder="ubuntu:22.04" />
                  <div class="field-hint">要求宿主机 docker CLI 可用；不可用时受控失败并回退 legacy。</div>
                </a-form-item>
              </a-col>
            </a-row>
            <a-alert v-if="config.ai.engine === 'agentscope' && autonomyStage !== 'autonomous'" type="info" show-icon style="margin-top: 4px">
              <template #message>沙箱仅与权限 4（完全自主）配套</template>
              <template #description>
                当前阶段会强制 sandbox=none；如需启用 docker 沙箱，请先在“自动化阶段与权限”选择“完全自主”。
              </template>
            </a-alert>
            <a-row v-if="config.ai.engine === 'agentscope' && config.ai.agentscope.stateStore === 'redis'" :gutter="24">
              <a-col :span="6">
                <a-form-item label="Redis Host（可选）">
                  <a-input v-model:value="config.ai.agentscope.redisHost" placeholder="留空使用 spring.data.redis" />
                </a-form-item>
              </a-col>
              <a-col :span="6">
                <a-form-item label="Redis Port（可选）">
                  <a-input-number v-model:value="config.ai.agentscope.redisPort" :min="0" :max="65535" style="width: 100%" placeholder="0 = 共享配置" />
                </a-form-item>
              </a-col>
              <a-col :span="6">
                <a-form-item label="Redis Database（可选）">
                  <a-input-number v-model:value="config.ai.agentscope.redisDatabase" :min="0" style="width: 100%" placeholder="0 = 共享配置" />
                </a-form-item>
              </a-col>
              <a-col :span="6">
                <a-form-item label="Redis Password（可选）">
                  <a-input-password v-model:value="config.ai.agentscope.redisPassword" placeholder="留空使用 spring.data.redis.password" autocomplete="off" />
                  <div class="field-hint">AES-GCM 加密保存；环境变量 APM_AGENTSCOPE_REDIS_PASSWORD / APM_REDIS_PASSWORD 优先。</div>
                </a-form-item>
              </a-col>
            </a-row>
            <a-alert v-if="config.ai.engine === 'agentscope'" type="info" show-icon style="margin-top: 4px">
              <template #message>AgentScope 只读分析</template>
              <template #description>
                仅允许 6 个只读查询工具（日志/Trace/指标/拓扑/服务列表）；Docker 沙箱用于权限 4 的修复扩展操作，
                不改变只读分析工具白名单；Git 写仍由 FixPipeline 控制。保存后重启生效。
              </template>
            </a-alert>
          </a-form>
        </a-card>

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
          <a-alert :type="fixStageAlert.type" show-icon style="margin-bottom: 16px">
            <template #message>
              <span>{{ fixStageAlert.title }}</span>
              <a-button type="link" size="small" style="padding: 0 0 0 8px" @click="scrollToStage">调整阶段</a-button>
            </template>
            <template #description>{{ fixStageAlert.description }}</template>
          </a-alert>
          <a-form layout="vertical" :model="config.fix">
            <a-row :gutter="24">
              <a-col :span="24">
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

        <a-card id="autonomy-stage-card" title="自动化阶段与权限" :bordered="true" style="margin-bottom: 16px">
          <template #title>
            <span><i class="fas fa-layer-group" style="margin-right: 8px; color: #7c4dff"></i>自动化阶段与权限</span>
          </template>
          <a-radio-group v-model:value="autonomyStage" style="width: 100%">
            <div class="stage-head">
              <a-tag color="purple">{{ currentStageLabel }}</a-tag>
              <a-radio value="off" class="stage-off-radio">关闭 AI（接口不可用）</a-radio>
              <span class="field-hint">一次只能选择一个阶段，阶段决定授予的权限</span>
            </div>
            <a-alert type="info" show-icon style="margin-bottom: 16px">
              <template #message>单选阶段，只授予对应权限</template>
              <template #description>
                选择“关闭 AI”后 AI 接口与修复均不可用；选择“只读分析”不会获得写文件或 Shell 权限；选择“人工确认修复”仍需人工确认后才会应用补丁；
                “自动修复”与“完全自主”会在生成方案后自动应用补丁并推送修复分支；完全自主 + Docker 可在沙箱内执行 Shell / 任意文件修改等扩展操作，不直接写宿主机。
              </template>
            </a-alert>
            <a-alert v-if="isAutoApplyStage" type="warning" show-icon style="margin-bottom: 16px">
              <template #message>当前为自动执行阶段</template>
              <template #description>
                生成修复方案后将自动应用补丁、编译、失败回滚并推送修复分支，不再等待人工确认。请确保仓库 Token 与目标分支受控。
              </template>
            </a-alert>
            <div class="stage-grid">
              <a-radio
                v-for="stage in autonomyStages"
                :key="stage.key"
                :value="stage.key"
                class="stage-radio"
              >
                <div class="stage-card" :class="{ selected: autonomyStage === stage.key }">
                  <div class="stage-title">
                    <strong>{{ stage.title }}</strong>
                    <a-tag v-if="autonomyStage === stage.key" color="purple">当前</a-tag>
                  </div>
                  <div class="field-hint">{{ stage.description }}</div>
                </div>
              </a-radio>
            </div>
          </a-radio-group>
          <a-descriptions :column="2" bordered size="small" style="margin-top: 16px">
            <a-descriptions-item label="只读分析权限">
              <a-tag color="green">允许</a-tag> 读取日志、Trace、指标、拓扑、服务列表
            </a-descriptions-item>
            <a-descriptions-item label="写操作权限">
              <a-tag color="red">禁止</a-tag> 写文件、执行 Shell、Git 操作、Push
            </a-descriptions-item>
            <a-descriptions-item label="人工确认修复权限">
              <a-tag color="blue">受控</a-tag> 生成补丁、人工确认后应用、编译、失败回滚、推送修复分支
            </a-descriptions-item>
            <a-descriptions-item label="自动修复权限">
              <a-tag color="orange">自动</a-tag> 生成方案后无需人工确认，自动应用补丁、编译、失败回滚、推送修复分支
            </a-descriptions-item>
            <a-descriptions-item label="完全自主权限">
              <a-tag color="volcano">自动</a-tag> 沿用自动修复流水线；Shell / 任意文件修改等扩展操作在 Docker 沙箱内执行，不直接写宿主机
            </a-descriptions-item>
          </a-descriptions>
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
import { ref, reactive, computed, onMounted } from 'vue'
import axios from 'axios'
import { message } from 'ant-design-vue'

const activeTab = ref('ai')
const saving = ref(false)
const saved = ref(false)
const storageType = ref('opensearch')
const provider = ref('dashscope')
const testing = ref(false)
const connectionStatus = ref('')
const connectionError = ref('')

const modelIds = (...ids) => ids.map(id => ({ value: id, label: id }))
const chatModel = (id, note) => ({ value: id, label: note ? `${id}（${note}）` : id })

const providerPresets = [
  {
    key: 'dashscope',
    label: '阿里云百炼（DashScope）',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    models: modelIds(
      'qwen4-max', 'qwen4-35b-a3b',
      'qwen3.8-max', 'qwen3.8-flash', 'qwen3.8-27b', 'qwen3.8-2.4t-a95b',
      'qwen3.7-max', 'qwen3.7-plus', 'qwen3.7-flash',
      'qwen3.6-plus', 'qwen3.6-flash', 'qwen3.6-27b', 'qwen3.6-35b-a3b',
      'qwen3.5-plus', 'qwen3.5-flash', 'qwen3.5-397b-a17b', 'qwen3.5-122b-a10b',
      'qwen3.5-27b', 'qwen3.5-35b-a3b',
      'qwen-max', 'qwen-plus', 'qwen-flash', 'qwen-long',
      'qwen-plus-character', 'qwen-plus-character-ja', 'qwen-flash-character',
      'qwen3-coder-flash', 'qwen-mt-uni', 'qwen-mt-plus', 'qwen-mt-flash', 'qwen-mt-lite',
      'qwen-doc-turbo', 'qwen-deep-research',
      'tongyi-intent-detect-v3', 'tongyi-xiaomi-analysis-flash', 'tongyi-xiaomi-analysis-pro',
      'deepseek-v4-pro', 'deepseek-v4.1-flash', 'deepseek-r1-distill-qwen-1.5b',
      'kimi-k3.1-pro', 'kimi-k3', 'kimi-k2.7-code', 'kimi-k2.6', 'kimi-k2.5',
      'glm-5.4', 'glm-5.3', 'glm-5.2', 'glm-5.2-fast-preview', 'glm-5.1', 'glm-5',
      'MiniMax/MiniMax-M4', 'MiniMax/MiniMax-M3.1-Flash', 'MiniMax/MiniMax-M3',
      'MiniMax/MiniMax-M2.7', 'MiniMax/MiniMax-M2.5', 'MiniMax/MiniMax-M2.1',
      'xiaomi/mimo-v2.6-pro-ultraspeed', 'xiaomi/mimo-v2.5-pro',
      'stepfun/step-5', 'stepfun/step-5-preview', 'stepfun/step-3.7-flash',
      'siliconflow/deepseek-r1-0528', 'siliconflow/deepseek-v3.2',
      'siliconflow/deepseek-v3-0324', 'siliconflow/deepseek-v3.1-terminus',
      'vanchin/deepseek-r1', 'vanchin/deepseek-v3', 'vanchin/deepseek-v3.1-terminus',
      'vanchin/deepseek-v3.2-think', 'vanchin/deepseek-v4-pro', 'vanchin/deepseek-v4.1-flash',
      'ZHIPU/GLM-5.4', 'ZHIPU/GLM-5.3', 'ZHIPU/GLM-5.3-Flash', 'ZHIPU/GLM-5.3-FlashX',
      'ZHIPU/GLM-5.2', 'ZHIPU/GLM-5.1', 'ZHIPU/GLM-5',
      'kimi/kimi-k3.1-pro', 'kimi/kimi-k3.1-pro-highspeed', 'kimi/kimi-k3',
      'kimi/kimi-k2.7-code', 'kimi/kimi-k2.7-code-highspeed', 'kimi/kimi-k2.6',
      'unisound/unisound-u2', 'antdigital/Ling-3.1-flash', 'antdigital/ling-3.2-air',
      'Xing/Xing4.1-Preview'
    )
  },
  {
    key: 'openai',
    label: 'OpenAI',
    baseUrl: 'https://api.openai.com/v1',
    models: modelIds(
      'gpt-6.2-astra', 'gpt-6.2-sol',
      'gpt-6.1-terra', 'gpt-6.1-sol',
      'gpt-6-astra', 'gpt-6-sol', 'gpt-6-luna',
      'gpt-5.6-sol', 'gpt-5.6-terra', 'gpt-5.6-luna',
      'gpt-5.5',
      'gpt-4.1', 'gpt-4.1-mini', 'gpt-4.1-nano',
      'gpt-4o', 'gpt-4o-mini',
      'o4-mini'
    )
  },
  {
    key: 'anthropic',
    label: 'Anthropic（Claude）',
    baseUrl: 'https://api.anthropic.com/v1',
    models: modelIds(
      'claude-fable-5-2', 'claude-opus-5-5', 'claude-sonnet-5-5', 'claude-haiku-5-5',
      'claude-mythos-5-2', 'claude-fable-5-1', 'claude-mythos-5-1',
      'claude-fable-5', 'claude-mythos-5', 'claude-opus-5',
      'claude-opus-4-8', 'claude-opus-4-7', 'claude-opus-4-6', 'claude-opus-4-5',
      'claude-opus-4-1', 'claude-opus-4',
      'claude-sonnet-5', 'claude-sonnet-4-6', 'claude-sonnet-4-5', 'claude-sonnet-4',
      'claude-haiku-4-5'
    )
  },
  {
    key: 'gemini',
    label: 'Google Gemini',
    baseUrl: 'https://generativelanguage.googleapis.com/v1beta/openai',
    models: modelIds(
      'gemini-4-neon', 'gemini-4-hydrogen', 'gemini-4-argon', 'gemini-4-carbon',
      'gemini-3.8-flash', 'gemini-3.6-flash', 'gemini-3.5-flash', 'gemini-3.5-flash-lite',
      'gemini-3.1-pro-preview', 'gemini-3.1-flash-lite',
      'gemini-omni-1.2-flash', 'gemini-omni-1.1-flash',
      'gemini-2.5-pro', 'gemini-2.5-flash', 'gemini-2.5-flash-lite',
      'gemini-flash-latest'
    )
  },
  {
    key: 'deepseek',
    label: 'DeepSeek',
    baseUrl: 'https://api.deepseek.com/v1',
    models: [
      chatModel('deepseek-flash', '推荐'),
      chatModel('deepseek-v4-pro'),
      chatModel('deepseek-v4-flash', '兼容别名'),
      chatModel('deepseek-v4-flash-vision-exp', '兼容别名')
    ]
  },
  {
    key: 'xai',
    label: 'xAI（Grok）',
    baseUrl: 'https://api.x.ai/v1',
    models: modelIds(
      'grok-4.7', 'grok-4.6', 'grok-4.5', 'grok-4.3',
      'grok-4.20', 'grok-4.20-multi-agent', 'grok-build-0.1'
    )
  },
  {
    key: 'moonshot',
    label: 'Moonshot（Kimi）',
    baseUrl: 'https://api.moonshot.cn/v1',
    models: [
      chatModel('kimi-k3.1-pro', '旗舰'),
      chatModel('kimi-k3.1-pro-highspeed', '高速'),
      chatModel('kimi-k3'),
      chatModel('kimi-k2.7-code', '旧版，部分账号'),
      chatModel('kimi-k2.7-code-highspeed', '旧版，部分账号'),
      chatModel('kimi-k2.6', '旧版，部分账号')
    ]
  },
  {
    key: 'mistral',
    label: 'Mistral AI',
    baseUrl: 'https://api.mistral.ai/v1',
    models: [
      chatModel('mistral-large-4', '旗舰'),
      chatModel('mistral-large-latest', '别名'),
      chatModel('mistral-large-3'),
      chatModel('mistral-medium-3.5'),
      chatModel('mistral-medium-latest', '别名'),
      chatModel('mistral-small-4'),
      chatModel('mistral-small-latest', '别名'),
      chatModel('mistral-small-3.2'),
      chatModel('ministral-3b'),
      chatModel('ministral-8b'),
      chatModel('ministral-14b'),
      chatModel('magistral-medium-latest'),
      chatModel('magistral-small-latest'),
      chatModel('codestral-2508'),
      chatModel('codestral-latest', '别名'),
      chatModel('devstral-2512', 'Devstral 2'),
      chatModel('devstral-small-2'),
      chatModel('devstral-latest', '别名'),
      chatModel('pixtral-large-latest'),
      chatModel('open-mistral-nemo')
    ]
  },
  {
    key: 'zhipu',
    label: '智谱 AI',
    baseUrl: 'https://open.bigmodel.cn/api/paas/v4',
    models: modelIds(
      'glm-5.4', 'glm-5.3', 'glm-5.3-flash', 'glm-5.3-flashx', 'glm-5.3-flashx-legal',
      'glm-5.2', 'glm-5.1', 'glm-5v-turbo', 'glm-5-turbo', 'glm-5',
      'glm-4.7-flashx', 'glm-4.7', 'autoglm-phone', 'glm-4.6v', 'glm-4.6',
      'glm-4.5-air', 'glm-4.5-airx', 'glm-4.5', 'glm-4.1v-thinking-flashx', 'glm-4-long',
      'glm-4-flashx-250414', 'glm-4.7-flash', 'glm-4.6v-flash', 'glm-4.5-flash',
      'glm-4.1v-thinking-flash', 'glm-4-flash-250414'
    )
  },
  {
    key: 'cohere',
    label: 'Cohere',
    baseUrl: 'https://api.cohere.ai/compatibility/v1',
    models: modelIds(
      'command-a-plus-05-2026', 'command-a-03-2025',
      'command-a-reasoning-08-2025', 'command-a-vision-07-2025',
      'command-a-translate-08-2025',
      'command-r-08-2024', 'command-r-plus-08-2024', 'command-r7b-12-2024',
      'north-small-translate-1.0', 'north-mini-code-1.0',
      'tiny-aya-global', 'tiny-aya-earth', 'tiny-aya-fire', 'tiny-aya-water',
      'c4ai-aya-expanse-32b', 'c4ai-aya-vision-32b'
    )
  },
  {
    key: 'perplexity',
    label: 'Perplexity',
    baseUrl: 'https://api.perplexity.ai',
    models: modelIds(
      'sonar', 'sonar-pro', 'sonar-reasoning', 'sonar-reasoning-pro',
      'sonar-deep-research', 'pplx-decider-v1.3', 'pplx-decider-flash-v1.3'
    )
  },
  {
    key: 'groq',
    label: 'Groq',
    baseUrl: 'https://api.groq.com/openai/v1',
    models: [
      chatModel('openai/gpt-oss-120b', '推荐'),
      chatModel('openai/gpt-oss-20b'),
      chatModel('openai/gpt-oss-safeguard-20b'),
      chatModel('qwen/qwen3.6-27b'),
      chatModel('llama-3.3-70b-versatile', 'Enterprise'),
      chatModel('gemma2-9b-it')
    ]
  },
  {
    key: 'qiniu',
    label: '七牛云 AI（聚合）',
    baseUrl: 'https://api.qnaigc.com/v1',
    models: modelIds(
      'bytedance/doubao-seed-2-1-lite', 'bytedance/doubao-seed-2-1-pro', 'bytedance/doubao-seed-2-1-turbo',
      'deepseek/deepseek-v4.1-flash', 'deepseek/deepseek-v4.1-flash-1017', 'deepseek/deepseek-v4.1-flash-1214',
      'deepseek/deepseek-v4-flash', 'deepseek/deepseek-v4-flash-202605', 'deepseek/deepseek-v4-flash-20260731',
      'deepseek/deepseek-v4-flash-vision-exp', 'deepseek/deepseek-v4-pro', 'deepseek/deepseek-v4-pro-0813',
      'deepseek/deepseek-v4-pro-202606',
      'doubao-1.5-pro-32k', 'doubao-1.5-vision-pro', 'doubao-seed-1.6', 'doubao-seed-1.6-flash',
      'doubao-seed-1.6-thinking', 'doubao-seed-2.0-code', 'doubao-seed-2.0-lite', 'doubao-seed-2.0-mini',
      'doubao-seed-2.0-pro', 'glm-4.5', 'kimi-k2', 'meituan/longcat-flash-lite',
      'minimax/minimax-m2', 'minimax/minimax-m2.1', 'minimax/minimax-m2.5',
      'minimax/minimax-m2.5-highspeed', 'minimax/minimax-m2.7', 'minimax/minimax-m3',
      'minimax/minimax-m3.1-flash', 'minimax/minimax-m4', 'MiniMax-M1',
      'moonshotai/kimi-k2.5', 'moonshotai/kimi-k2.6', 'moonshotai/kimi-k2.7-code',
      'moonshotai/kimi-k2-thinking', 'moonshotai/kimi-k3', 'moonshotai/kimi-k3.1-pro',
      'moonshotai/kimi-k3.1-pro-highspeed', chatModel('moonshotai/kimi-k3-free', '免费，可能限流'),
      chatModel('nvidia/nemotron-3-ultra-550b-a55b0-free', '免费，可能限流'),
      chatModel('qiniu/conatus-free', '限时免费，可能限流'),
      'qwen/qwen3.5-plus', 'qwen/qwen3.6-27b', 'qwen/qwen3.6-plus',
      'qwen/qwen3.7-flash', 'qwen/qwen3.7-max', 'qwen/qwen3.7-plus',
      'qwen/qwen3.8-flash-next', 'qwen/qwen3.8-max', 'qwen/qwen3.8-omni-flash', 'qwen/qwen4-max',
      'qwen2.5-vl-72b-instruct', 'qwen3.5-397b-a17b',
      'qwen3-235b-a22b', 'qwen3-235b-a22b-instruct-2507', 'qwen3-235b-a22b-thinking-2507',
      'qwen3-30b-a3b', 'qwen3-30b-a3b-instruct-2507', 'qwen3-30b-a3b-thinking-2507',
      'qwen3-32b', 'qwen3-coder-480b-a35b-instruct', 'qwen3-max', 'qwen3-max-preview',
      'qwen3-next-80b-a3b-instruct', 'qwen3-next-80b-a3b-thinking', 'qwen3-vl-30b-a3b-thinking',
      'qwen-max-2025-01-25', 'qwen-turbo', 'qwen-vl-max-2025-01-25',
      'sensenova/sensenova-6.8-flash', 'sensenova/sensenova-6.8-flash-lite',
      'sensenova/sensenova-6.9-flash',
      'stepfun/step-3.7-flash', 'stepfun/step-5',
      'tencent/hy3-preview', 'tencent/hy4', 'tencent/hy4-flash', 'tencent/hy4-preview',
      'xiaomi/mimo-v2.6-flash', 'xiaomi/mimo-v2.6-pro',
      chatModel('z-ai/glm-4.5-air-free', '免费，可能限流'),
      'z-ai/glm-4.6', 'z-ai/glm-4.7',
      'z-ai/glm-5', 'z-ai/glm-5.1', 'z-ai/glm-5.2', 'z-ai/glm-5.3',
      'z-ai/glm-5.3-flash', 'z-ai/glm-5.3-flashx', 'z-ai/glm-5.4'
    )
  },
  {
    key: 'sensenova',
    label: 'SenseNova（商汤日日新）',
    baseUrl: 'https://token.sensenova.cn/v1',
    models: modelIds(
      'sensenova-6.9-flash', 'sensenova-6.8-flash', 'sensenova-6.8-flash-lite',
      'deepseek-flash', 'deepseek-v4-flash', 'deepseek-v4-pro',
      'glm-5.2', 'kimi-k3'
    )
  },
  {
    key: 'volcengine',
    label: '火山方舟（豆包）',
    baseUrl: 'https://ark.cn-beijing.volces.com/api/v3',
    models: [
      chatModel('doubao-seed-evolving', '推荐'),
      chatModel('doubao-seed-2-2-turbo-261215'),
      chatModel('coze-2-2-turbo-261215'),
      chatModel('doubao-seed-2-1-pro-260915'),
      chatModel('doubao-seed-2-1-lite-260915'),
      chatModel('doubao-seed-2-1-turbo-260628'),
      chatModel('deepseek-v4-1-flash-261214'),
      chatModel('deepseek-v4-1-flash-economy-261214'),
      chatModel('deepseek-v4-pro-ga-260813'),
      chatModel('glm-5-4-261123'),
      chatModel('kimi-k3-1-pro-261024'),
      chatModel('doubao-seed-2-1-pro-260628'),
      chatModel('doubao-seed-2-0-lite-260428'),
      chatModel('doubao-seed-2-0-mini-260428'),
      chatModel('doubao-seed-2-0-pro-260215', '即将下线'),
      chatModel('doubao-seed-character-260628'),
      chatModel('doubao-seed-character-251128'),
      chatModel('doubao-seed-translation-250915'),
      chatModel('deepseek-v4-1-flash-261017'),
      chatModel('deepseek-v4-1-flash-260910'),
      chatModel('deepseek-v4-1-flash-economy-261017'),
      chatModel('deepseek-v4-flash-ga-260731'),
      chatModel('glm-5-3-flash-260828'),
      chatModel('glm-5-2-260617')
    ]
  },
  {
    key: 'ollama',
    label: 'Ollama 本地',
    baseUrl: 'http://localhost:11434/v1',
    models: modelIds(
      'qwen4:latest', 'qwen3.8:27b', 'qwen3.6:27b', 'qwen3.6:35b',
      'qwen3.5:27b', 'qwen3.5:35b', 'qwen3.5:122b',
      'qwen3:235b', 'qwen3:32b', 'qwen3:30b', 'qwen3:14b', 'qwen3:8b',
      'qwen2.5:72b', 'qwen2.5:32b', 'qwen2.5:14b', 'qwen2.5:7b',
      'qwen2.5-coder:32b', 'qwen2.5-coder:14b', 'qwen2.5-coder:7b',
      'qwen3-coder:480b', 'qwen3-coder:30b', 'qwen3-coder-next:latest',
      'qwen3-vl:235b', 'qwen3-vl:32b', 'qwen3-vl:8b',
      'llama3.1:405b', 'llama3.1:70b', 'llama3.1:8b',
      'llama3.2:3b', 'llama3.2:1b', 'llama3.3:70b',
      'llama4:128x17b', 'llama4:16x17b',
      'deepseek-r1:671b', 'deepseek-r1:70b', 'deepseek-r1:32b',
      'deepseek-r1:14b', 'deepseek-r1:8b', 'deepseek-r1:7b', 'deepseek-r1:1.5b',
      'deepseek-v3:671b', 'deepseek-v3.1:671b',
      'deepseek-coder-v2:236b', 'deepseek-coder-v2:16b',
      'gemma4:31b', 'gemma4:26b', 'gemma4:12b', 'gemma4:e4b', 'gemma4:e2b',
      'gemma3:27b', 'gemma3:12b', 'gemma3:4b', 'gemma3:1b',
      'gemma3n:e4b', 'gemma3n:e2b',
      'mistral:7b', 'mistral-small:24b', 'mistral-small3.2:24b',
      'mixtral:8x22b', 'mixtral:8x7b', 'magistral:24b',
      'phi4:14b', 'phi4-mini:3.8b', 'phi4-reasoning:14b', 'phi3.5:3.8b',
      'gpt-oss:120b', 'gpt-oss:20b',
      'glm-4.7-flash:latest', 'glm4:9b',
      'command-r:35b', 'command-r-plus:104b',
      'nemotron-3-super:120b', 'nemotron-3-nano:30b', 'nemotron-3.5-lightning:30b',
      'devstral-small-2:24b', 'devstral:24b',
      'granite4.1:30b', 'granite4.1:8b', 'granite4.1:3b', 'granite4:latest',
      'dolphin3:8b', 'lfm2.5-thinking:1.2b', 'exaone-deep:32b',
      'olmo2:13b', 'olmo2:7b',
      'smollm2:1.7b', 'smollm2:360m', 'smollm2:135m',
      'internlm2:20b', 'internlm2:7b',
      'yi:34b', 'yi:9b', 'yi:6b', 'yi-coder:9b', 'yi-coder:1.5b',
      'codegemma:7b', 'codegemma:2b',
      'starcoder2:15b', 'starcoder2:7b', 'starcoder2:3b',
      'codellama:70b', 'codellama:34b', 'codellama:13b', 'codellama:7b'
    )
  },
  {
    key: 'custom',
    label: '自定义（OpenAI 兼容）',
    baseUrl: '',
    models: []
  }
]

const modelOptions = computed(() => {
  const preset = providerPresets.find(p => p.key === provider.value)
  const options = [...(preset?.models || [])]
  const current = config.ai.model
  if (current && !options.some(o => o.value === current)) {
    options.unshift({ value: current, label: `${current}（当前）` })
  }
  return options
})

const resolvedEndpoint = computed(() => toEndpoint(config.ai.baseUrl))

const isFreeModel = computed(() => {
  const model = String(config.ai.model || '').toLowerCase()
  return model.includes('free') || model.includes('conatus')
})

const autonomyStages = [
  { key: 'readonly', title: '1. 只读分析 Agent', description: '日志 / Trace / 指标 / 拓扑只读查询；禁止写文件、Shell、Git。' },
  { key: 'confirm-fix', title: '2. 人工确认修复', description: '生成补丁方案，人工确认后应用、编译、失败回滚、推送修复分支。' },
  { key: 'auto-fix', title: '3. 自动修复', description: '生成方案后无需人工确认，自动应用补丁、编译、失败回滚并推送修复分支。' },
  { key: 'autonomous', title: '4. 完全自主', description: '沿用自动修复流水线自动执行；Docker 环境可在沙箱内执行 Shell / 任意文件修改等扩展操作。' }
]

const autonomyStage = computed({
  get() {
    const stage = config.ai.autonomy && config.ai.autonomy.stage
    if (stage) return stage
    if (config.fix.enabled) return 'confirm-fix'
    if (config.ai.analysis.agent.enabled) return 'readonly'
    return 'off'
  },
  set(value) {
    if (!config.ai.autonomy) config.ai.autonomy = { stage: 'readonly' }
    config.ai.autonomy.stage = value
    const readOnlyOrAbove = value === 'readonly' || value === 'confirm-fix' || value === 'auto-fix' || value === 'autonomous'
    config.ai.enabled = readOnlyOrAbove
    config.ai.analysis.agent.enabled = readOnlyOrAbove
    config.fix.enabled = value === 'confirm-fix' || value === 'auto-fix' || value === 'autonomous'
    if (value !== 'autonomous') {
      config.ai.agentscope.sandbox = 'none'
    }
  }
})

const isAutoApplyStage = computed(() => autonomyStage.value === 'auto-fix' || autonomyStage.value === 'autonomous')

const currentStageLabel = computed(() => {
  const labels = {
    off: '当前：AI 已关闭',
    readonly: '当前：只读分析',
    'confirm-fix': '当前：人工确认修复',
    'auto-fix': '当前：自动修复',
    autonomous: '当前：完全自主'
  }
  return labels[autonomyStage.value] || '当前：AI 已关闭'
})

const fixStageAlert = computed(() => {
  switch (autonomyStage.value) {
    case 'readonly':
      return {
        type: 'warning',
        title: '当前阶段为“只读分析”，修复配置暂不生效',
        description: '代码仓库、编译与修复参数会保存；需在“自动化阶段与权限”中选择阶段 2/3/4 后，AI 修复才会启用。'
      }
    case 'confirm-fix':
      return {
        type: 'info',
        title: '已关联阶段 2：人工确认修复',
        description: '生成修复方案后需人工确认，确认后才应用补丁、编译、失败回滚并推送修复分支。'
      }
    case 'auto-fix':
      return {
        type: 'warning',
        title: '已关联阶段 3：自动修复',
        description: '生成修复方案后自动应用补丁、编译、失败回滚并推送修复分支，无需人工确认。'
      }
    case 'autonomous':
      return {
        type: 'warning',
        title: '已关联阶段 4：完全自主',
        description: '沿用自动修复流水线自动应用并推送；Shell / 任意文件修改等扩展操作在 Docker 沙箱内执行，不直接写宿主机。'
      }
    default:
      return {
        type: 'warning',
        title: '当前阶段为“关闭 AI”，AI 接口与修复均不可用',
        description: '需在“自动化阶段与权限”中选择阶段 1/2/3/4 后，AI 分析与修复才会启用。'
      }
  }
})

function scrollToStage() {
  document.getElementById('autonomy-stage-card')?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

function filterModelOption(input, option) {
  const text = String(input || '').toLowerCase()
  return String(option.value || '').toLowerCase().includes(text)
    || String(option.label || '').toLowerCase().includes(text)
}

function toBaseUrl(endpoint) {
  if (!endpoint) return ''
  return String(endpoint).trim().replace(/\/+$/, '').replace(/\/chat\/completions$/i, '')
}

function toEndpoint(baseUrl) {
  if (!baseUrl) return ''
  const value = String(baseUrl).trim().replace(/\/+$/, '')
  if (!value) return ''
  return /\/chat\/completions$/i.test(value) ? value : value + '/chat/completions'
}

function detectProvider(baseUrl) {
  const normalized = String(baseUrl || '').replace(/\/+$/, '')
  const preset = providerPresets.find(p => p.key !== 'custom'
    && p.baseUrl && normalized.startsWith(p.baseUrl))
  return preset ? preset.key : 'custom'
}

function onProviderChange(key) {
  connectionStatus.value = ''
  connectionError.value = ''
  const preset = providerPresets.find(p => p.key === key)
  if (!preset || key === 'custom') return
  config.ai.baseUrl = preset.baseUrl
  if (preset.models.length && !preset.models.some(m => m.value === config.ai.model)) {
    config.ai.model = preset.models[0].value
  } else if (!preset.models.length) {
    config.ai.model = ''
  }
}

function normalizeBaseUrl() {
  config.ai.baseUrl = toBaseUrl(config.ai.baseUrl)
}

async function testConnection() {
  const endpoint = resolvedEndpoint.value
  if (!endpoint) {
    message.warning('请先填写 Base URL')
    return
  }
  if (!config.ai.model) {
    message.warning('请先填写模型 ID')
    return
  }
  testing.value = true
  connectionStatus.value = ''
  connectionError.value = ''
  try {
    const resp = await axios.post('/api/config/ai/test', {
      endpoint,
      apiKey: config.ai.apiKey,
      model: config.ai.model,
      timeoutMs: config.ai.timeoutMs
    })
    if (resp.data.connected) {
      connectionStatus.value = 'ok'
      message.success(`连接成功${resp.data.latencyMs != null ? `（${resp.data.latencyMs}ms）` : ''}`)
    } else {
      connectionStatus.value = 'fail'
      connectionError.value = resp.data.error || '请检查 Base URL、模型 ID 和 API Key'
      message.error('连接失败')
    }
  } catch (e) {
    connectionStatus.value = 'fail'
    connectionError.value = e.response?.data?.error || e.message
    message.error('连接测试失败: ' + connectionError.value)
  } finally {
    testing.value = false
  }
}

const config = reactive({
  ai: {
    enabled: true,
    engine: 'legacy',
    endpoint: '',
    baseUrl: '',
    apiKey: '',
    model: 'qwen-plus',
    timeoutMs: 60000,
    maxTokens: 2048,
    temperature: 0.3,
    topP: 1.0,
    topK: 0,
    frequencyPenalty: 0.0,
    presencePenalty: 0.0,
    stop: '',
    seed: null,
    extraBody: '',
    agentscope: {
      stateStore: 'memory',
      stateStorePath: './data/agentscope/state',
      redisHost: '',
      redisPort: 0,
      redisDatabase: 0,
      redisPassword: '',
      sandbox: 'none',
      sandboxImage: 'ubuntu:22.04'
    },
    cache: { enabled: true, maxEntries: 200, ttlMinutes: 30 },
    analysis: {
      maxLogsPerRequest: 50,
      windowMs: 3600000,
      minErrorCount: 3,
      agent: { enabled: true, maxSteps: 4, maxToolCallsPerStep: 3, maxToolResultChars: 4000, maxDurationMs: 120000 }
    },
    autonomy: { stage: 'readonly' }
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
    if (data.ai) {
      const defaultCache = config.ai.cache
      const defaultAnalysis = config.ai.analysis
      const defaultAgent = config.ai.analysis.agent
      const defaultAutonomy = config.ai.autonomy
      const defaultAgentscope = config.ai.agentscope
      Object.assign(config.ai, data.ai)
      config.ai.engine = data.ai.engine || 'legacy'
      config.ai.agentscope = { ...defaultAgentscope, ...(data.ai.agentscope || {}) }
      config.ai.cache = { ...defaultCache, ...(data.ai.cache || {}) }
      config.ai.analysis = { ...defaultAnalysis, ...(data.ai.analysis || {}) }
      config.ai.analysis.agent = { ...defaultAgent, ...((data.ai.analysis || {}).agent || {}) }
      config.ai.autonomy = { ...defaultAutonomy, ...(data.ai.autonomy || {}) }
      if (config.ai.autonomy.stage !== 'autonomous') {
        config.ai.agentscope.sandbox = 'none'
      }
      config.ai.baseUrl = toBaseUrl(data.ai.endpoint || config.ai.endpoint)
      provider.value = detectProvider(config.ai.baseUrl)
    }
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
  const extra = (config.ai.extraBody || '').trim()
  if (extra) {
    try {
      const parsed = JSON.parse(extra)
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        message.warning('自定义请求参数必须是 JSON 对象')
        return
      }
    } catch (e) {
      message.warning('自定义请求参数不是合法 JSON: ' + e.message)
      return
    }
  }
  saving.value = true
  saved.value = false
  try {
    if (autonomyStage.value !== 'autonomous') {
      config.ai.agentscope.sandbox = 'none'
    }
    const aiPayload = { ...config.ai, endpoint: resolvedEndpoint.value, enabled: autonomyStage.value !== 'off' }
    delete aiPayload.baseUrl
    await axios.put('/api/config', {
      ai: aiPayload,
      ttl: { ...config.ttl },
      arthas: { ...config.arthas },
      fix: { ...config.fix }
    })
    config.ai.endpoint = resolvedEndpoint.value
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

.field-hint {
  margin-top: 4px;
  color: #8b949e;
  font-size: 12px;
  line-height: 1.5;
}

.mono {
  font-family: 'SF Mono', 'Consolas', monospace;
  font-size: 12px;
}

.stage-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.stage-off-radio {
  margin: 0;
}

.stage-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.stage-radio {
  margin: 0;
}

.stage-card {
  flex: 1;
  min-width: 0;
  border: 1px solid #30363d;
  border-radius: 8px;
  padding: 10px 12px;
  background: #0d1117;
  min-height: 84px;
  transition: border-color 0.2s, box-shadow 0.2s;
}

.stage-card.selected {
  border-color: #7c4dff;
  box-shadow: 0 0 0 1px rgba(124, 77, 255, 0.35);
}

.stage-card.disabled {
  opacity: 0.55;
}

.stage-title {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
  margin-bottom: 4px;
}

:deep(.stage-radio) {
  display: flex;
  align-items: flex-start;
  width: 100%;
  margin: 0;
  padding: 0;
  height: auto;
  white-space: normal;
}

:deep(.stage-radio > .ant-radio) {
  margin-top: 4px;
  flex-shrink: 0;
}

:deep(.stage-radio > span:last-child) {
  flex: 1;
  min-width: 0;
  padding: 0 0 0 8px;
}

:deep(.stage-radio:not(.ant-radio-wrapper-disabled) .stage-card) {
  cursor: pointer;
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
