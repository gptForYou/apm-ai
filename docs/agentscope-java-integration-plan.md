# apm-ai 引入 AgentScope Java 2.0.5 实施计划

> 日期：2026-12-24
>
> 状态：**Phase 0/1 已实现，待在分支 `feat/agentscope-phase0` 合并**（默认 `apm.ai.engine=legacy`；Phase 0 依赖/运行验证与 Phase 1 只读分析已完成，见第二节与设计文档 4.5）。
>
> 实施摘要：共享模块 `apm-server-harness` 已创建并接入 `apm-server-ai`/`apm-server-fix`；真实模型端点已验证 legacy/agentscope 两条路径、6 个只读工具、Token 事件采集、`memory`/`json-file`/`redis`（复用服务端共享 Spring Data Redis）状态存储与 Docker 不可用回退。
>
> 依据：`docs/agentscope-java-integration-design.md`（方案 C 实施后复评）及 2026-12-24 的 Maven POM/依赖树/API 预检。
>
> 标记约定：**已确认** = 已从当前仓库或 Maven 依赖/源码核实；**待验证** = 需实际编译、启动或模型调用确认。

---

## 一、目标、范围与约束

### 1.1 首版目标（Phase 1）

在不改变现有 `/api/ai/*` 响应结构、默认行为与 Java 8 Agent 边界的前提下，为 `/api/ai/analyze` 增加可选引擎：

- 新建共享模块 `apm-server-harness`（`apm-server/apm-server-harness`，包 `com.apm.server.agentscope`，JDK 17），集中 AgentScope 依赖与 Harness 通用装配（模型/状态存储/沙箱工厂、工具 SPI、事件/Token 采集、`AgentScopeProperties`）；`apm-server-ai` 与 `apm-server-fix` 都显式依赖并使用该模块，二者 POM 不直接声明 AgentScope 依赖。`apm-server-core` 通过依赖 `apm-server-ai` / `apm-server-fix` 间接获得该模块；`apm-all-in-one` 无需改动。模块依赖方向 `core -> ai/fix -> agentscope`，`apm-server-harness` 不反向依赖 `core`/`ai`/`fix`，避免循环依赖。
- 在共享模块 POM 中引入 **`agentscope-harness:2.0.5`** + `agentscope-core:2.0.5` + `agentscope-extensions-model-openai:2.0.5`，不引入 `agentscope-spring-boot-starter`。
- `apm-server-fix` 通过共享模块复用模型/工具 SPI：Phase 1 修复现有路径不变（仅完成依赖接入），Phase 3 修复提案/只读代码检索增强使用同一 Harness 封装，执行仍由 `FixPipeline` 完成。
- 默认 `apm.ai.engine=legacy`，现有 `LlmClient` + `AnalysisAgent` 路径完全不变。
- 系统设置页或配置文件（`application.yml` / `system-config.json`；环境变量/系统属性优先）将 `apm.ai.engine` 设为 `agentscope` 时，只读分析走 **AgentScope `HarnessAgent`** + 只读工具；所有新增配置项都必须同时支持页面修改与配置文件修改，重启生效。
- 选择 `agentscope` 时，系统设置页联动显示（并有对应配置文件项）**状态存储**与**沙箱**两个下拉选择：
  - **状态存储** `apm.ai.agentscope.state-store`（下拉）：`memory`（默认，每请求新建 `InMemoryAgentStateStore`，不落盘）/ `json-file`（`JsonFileAgentStateStore`，目录由 `state-store-path` 指定，默认 `./data/agentscope/state`，本地单实例，已加入 `.gitignore` 并配置清理）/ `redis`（复用服务端共享 `spring.data.redis`，共享模块 `AgentScopeRedisStateStore` 写入 `apm:agentscope:` key；不引入 `agentscope-extensions-redis`；不可用时回退 `memory`；连接参数留空/0 使用共享配置，`redis-password` 走 `SecretStore`/`APM_AGENTSCOPE_REDIS_PASSWORD` 且 GET 脱敏）。
  - **沙箱** `apm.ai.agentscope.sandbox`（下拉）：`none`（默认，不启用沙箱，不创建容器/不调用 Docker）/ `docker`（`DockerFilesystemSpec`，镜像由 `sandbox-image` 配置，默认 `ubuntu:22.04`，要求宿主机 `docker` CLI 可用）；**`docker` 仅与权限 4（`ai.autonomy.stage=autonomous`）配套使用**，其他阶段在配置归一化、页面和运行时均强制 `none`。Phase 1 只读分析仍不开放 shell/文件写；权限 4 + Docker 下 `FixPipeline` 在临时副本上应用变更并在容器内执行 `build.command`（可含 Shell / 任意文件修改），成功后回写宿主机并提交，Git 写仍由 `FixPipeline` 控制。
  - 切回 `legacy` 时上述配置保留但隐藏/不生效；非法值回退默认（state-store=`memory`、sandbox=`none`）并记录告警。
- Phase 1 使用 `HarnessAgent` 作为统一 Agent 入口，但按只读/单轮分析场景**显式关闭 Harness 附加能力**（状态存储/沙箱仅按上述选择作为后端，不增加工具权限）：
  - 关闭文件系统/shell/Web 工具、MCP/tools.json、skills、subagents、plan mode、workspace context/AGENTS.md 注入、at-path expansion；
  - 关闭 memory tools、memory flush/consolidation hooks、compaction、tool result eviction、transcript；
  - 默认状态存储 `memory` 且每次分析请求新建 agent/store，不写 `~/.agentscope/state`、不在 workspace 生成任何文件；仅当用户显式选择 `json-file`/`redis` 时按所选后端持久化；`workspace` 始终指向非敏感空目录/占位目录，不落到 `${user.dir}/.agentscope/workspace`。
- Phase 1 实际启用的 Harness 价值：`HarnessAgent` 标准 Agent 接口与事件流（`streamEvents`）、Toolkit/AgentTool 注册、步数/超时/运行包装，以及可选择的状态存储/沙箱后端；后续 Phase 2/3 再逐步打开 workspace context、会话状态、plan mode、skills 等 Harness 能力。
- AgentScope 初始化失败、模型调用失败、超时、解析失败时自动回退 Legacy，并记录不含密钥的告警日志。`redis` 状态存储不可用或扩展未就绪时回退 `memory` 并告警；`docker` 沙箱不可用时按受控失败回退 Legacy（不静默改用本机 shell/文件系统写权限）。
- `ai.autonomy.stage` 仍是唯一自动化总开关；本阶段不授予 shell、文件写、Git 写、自动修复执行能力。

### 1.2 不在首版范围

- 不把 `ConversationQueryEngine` 切到 AgentScope（Phase 2）。
- 不把 `CodeAgentService` / `FixPipeline` 切到 AgentScope（Phase 3）。
- 不在 Phase 1 启用 Harness 的 memory / compaction / transcript / workspace context / skills / subagents / tools.json / plan mode（Phase 2+ 按需逐项开启）；沙箱仅作为可选文件系统隔离后端（`none|docker`），不开放 shell/写工具。
- `agentscope-extensions-redis:2.0.5` **不引入** `apm-server-harness`（Boot BOM 下 jedis/redisson/lettuce 三套客户端 + Netty）；`stateStore=redis` 使用服务端共享 Spring Data Redis；不引入其他可选扩展（mysql/oss/durable/sandbox 等）；沙箱 `docker` 使用 harness 内置实现，不引入 `agentscope-extensions-sandbox`。
- 明确**不使用** `agentscope-spring-boot-starter`（不加入任何 POM，也不做兼容/替换验证）。
- **不新增独立 sidecar 进程（已明确不需要）**；若 Phase 0 决策门无法通过，则停止推进 AgentScope 内嵌、不合并实验依赖，继续使用现有 Legacy 路径。

### 1.3 不可破坏的约束

- `apm-protocol` / `apm-common` / `apm-agent` / `demo-app` 保持 Java 8 字节码与运行兼容；AgentScope 依赖只能进新建的 `apm-server-harness`（Server 侧 JDK 17），不得进入 `apm-server-ai`/`apm-server-fix` 的直接依赖或任何 Java 8 模块。
- 保留 `com.apm:*` 坐标、`com.apm.*` 包名、`apm.*` 配置前缀；品牌显示名保持 `apm-ai`。
- 密钥只来自现有 `system-config.secrets.json`（AES-GCM）/环境变量/`application.yml` 占位解析结果；禁止在日志、异常、响应、提交历史中出现真实密钥。新增的 `redis-password` 同样只保存在 `SecretStore`（key `ai.agentscope.redisPassword`）或环境变量 `APM_AGENTSCOPE_REDIS_PASSWORD`，GET 返回脱敏值，不写入 `system-config.json`。
- `apm.ai.engine` 与 `apm.ai.agentscope.*` 均属于普通可配置项：必须支持系统设置页修改（`SystemSettings.vue` → `PUT /api/config` → `system-config.json`）和配置文件修改（`application.yml` / 直接编辑 `system-config.json`；系统属性/环境变量优先）；`ai.autonomy.stage` 继续负责阶段门禁，`engine`/状态存储不改变阶段权限；**`sandbox=docker` 仅与权限 4（`autonomous`）配套，其他阶段强制 `none`**。
- `apm.fix.enabled` 默认 `false`、`application.yml:87` 不改；`apm.storage.type` 默认 `opensearch` 不改。
- 新业务代码继续使用 Jackson 3（`tools.jackson.*`）；AgentScope 的 Jackson 2 类型不得泄漏到 Controller/DTO。

---

## 二、已核实的前置事实与待验证项

### 2.1 已确认（2026-12-24 依赖/源码预检）

| 项目 | 结论 | 证据 |
| --- | --- | --- |
| Server 基线 | JDK 17、Spring Boot 4.0.3、Jackson 3、MyBatis-Plus 3.5.15 Boot4 | `pom.xml:23-39`、`apm-server/pom.xml:18-28` |
| Harness 坐标/许可 | `io.agentscope:agentscope-harness:2.0.5` 存在；Apache 2.0；POM 直接依赖 `agentscope-core:2.0.5`、`jackson-dataformat-yaml:2.21.1`、`commons-compress:1.27.1`、`sqlite-jdbc:3.47.1.0` | Maven Central `agentscope-harness-2.0.5.pom` |
| Harness 体积增量 | 在 Boot 4.0.3 BOM + core + openai 的临时 POM 中加入 harness 后，依赖树**仅新增 `agentscope-harness:2.0.5` 本身（jar 约 1.0 MB）**，无新增第三方坐标 | 临时 `dependency:tree` 对比 |
| Redis 状态存储方案 | 不引入 `agentscope-extensions-redis:2.0.5`（Apache 2.0；compile 依赖 `jedis`/`redisson`/`lettuce-core` 三套客户端，Boot BOM 下为 jedis 7.0.0 / redisson 4.2.0 / lettuce 6.8.2.RELEASE + Netty 4.2.10）；改用共享模块 `AgentScopeRedisStateStore` 复用服务端 `spring.data.redis`，key 前缀 `apm:agentscope:` | 依赖树核对 + Phase 0 运行验证 |
| 沙箱扩展 | `agentscope-extensions-sandbox:2.0.5` 为 pom 聚合模块（Kubernetes/AgentRun/Daytona/E2B），不用于首版；首版 `docker` 选项使用 harness 内置 `DockerFilesystemSpec`/`DockerSandboxClient`，不需该扩展 | `agentscope-extensions-sandbox-2.0.5.pom`、`DockerFilesystemSpec.java` |
| Harness 入口 | `io.agentscope.harness.agent.HarnessAgent` 实现 `Agent`/`AutoCloseable`，`builder()` 支持 `name/description/sysPrompt/model/toolkit/maxIters/generateOptions/modelExecutionConfig/toolExecutionConfig/stateStore` 等；`streamEvents(List<Msg>, RuntimeContext)` 返回 `Flux<AgentEvent>` | `HarnessAgent.java` 源码 |
| Harness 默认开启项（Phase 1 必须显式关闭） | 默认创建 workspace（未指定时为 `${user.dir}/.agentscope/workspace`）、默认 `JsonFileAgentStateStore`（`~/.agentscope/state/<agentId>/`）、memory tools + flush/consolidation hooks、compaction、tool result eviction、transcript、workspace context/AGENTS.md、at-path expansion、filesystem/shell/web 工具、subagents、tools.json、skills；`disableSessionPersistence()` 自 2.0 起为 no-op（持久化由 `ReActAgent` 自身管理） | `HarnessAgent.java` 源码 |
| Harness 关闭开关 | `disableFilesystemTools()`、`disableShellTool()`、`disableWebTools()`、`disableMemoryTools()`、`disableMemoryHooks()`、`disableCompaction()`、`disableToolResultEviction()`、`disableTranscript()`、`disableWorkspaceContext()`、`disableAtPathExpansion()`、`disableSubagents()`、`disableToolsConfig()`、`disableDefaultWorkspaceSkills()`、`disableDynamicSkills()`、`skillsEnabled(false)`、`enableAgentTracingLog(false)`、`enablePlanMode(false)`（默认关） | `HarnessAgent.java` 源码 |
| Protobuf 风险 | `agentscope-core:2.0.5` 的 `protobuf-java:4.29.3` 为 `optional=true`；Boot 4.0.3 BOM + core + harness + openai 扩展的临时 `dependency:tree` **不含 `protobuf-java`**，不影响 gRPC 1.58.0 / protobuf 3.24.4 | Maven Central POM + 临时依赖树 |
| 其他 optional 依赖 | `jedis`、`aliyun-sdk-oss`、`kubernetes-client` 均为 optional，不进入默认依赖树 | `agentscope-core-2.0.5.pom` |
| 实际传递依赖 | OkHttp 5.3.2 / Kotlin 2.2.21、MCP SDK 0.17.2、tree-sitter 0.24.4 / tree-sitter-bash 0.23.3、sqlite-jdbc、OpenTelemetry API/Instrumentation、json-schema-validator 2.0.0、commons-compress 1.27.1 等会进入依赖树 | 临时 `dependency:tree` |
| 依赖版本仲裁 | Boot 4.0.3 BOM 将 Jackson 2 仲裁为 `2.20.2` / `2.20`、Reactor 3.8.3、SnakeYAML 2.5、OpenTelemetry 1.55.0、sqlite-jdbc 3.50.3.0（AgentScope POM 声明为 Jackson 2.21.1、Reactor 3.8.2、SnakeYAML 2.6、OTel 1.61.0） | 临时 `dependency:tree` |
| 模型构造 | `OpenAIChatModel.builder()` 支持 `apiKey/modelName/baseUrl/endpointPath/generateOptions/stream...`；`OpenAIClient` 按 `baseUrl + endpointPath` 拼 URL，并在 `baseUrl` 以 `/vN` 结尾时避免重复 `/v1` | `OpenAIChatModel.java`、`OpenAIClient.java` |
| 生成参数 | `GenerateOptions.Builder` 支持 `temperature/maxTokens/topP/frequencyPenalty/presencePenalty/topK/seed/additionalBodyParams/additionalHeaders`；OpenAI formatter 实际写 `topP/frequencyPenalty/presencePenalty/seed`，`stop` 走 `additionalBodyParams("stop", List)`，未知键进 `extraParams`；`topK` 未被 OpenAI formatter 直接应用，需用 `additionalBodyParams("top_k", ...)` | `GenerateOptions.java`、`OpenAIChatFormatter.java` |
| Token 字段 | `ChatUsage.getTotalTokens()` 存在，值为 `inputTokens + outputTokens`；另有 `cachedTokens/cacheCreationTokens/reasoningTokens/toolUsePromptTokens/time` | `ChatUsage.java` |
| 事件/结果 | `HarnessAgent.streamEvents(...)` 委托 `ReActAgent.streamEvents(...)`；事件流包含 `ModelCallEndEvent.getUsage()` 与 `AgentResultEvent.getResult()`（最终 `Msg`）；`ToolCallParam.getInput()` 可取工具参数 | `HarnessAgent.java`、`ReActAgent.java`、`AgentEventType.java` |
| 工具 SPI | `AgentTool` 接口含 `getName/getDescription/getParameters/callAsync(ToolCallParam)` 等；`Toolkit.registerAgentTool(AgentTool)` 可注册适配后的只读工具；`HarnessAgent.builder().toolkit(toolkit)` 接受自定义 Toolkit | `AgentTool.java`、`Toolkit.java`、`HarnessAgent.java` |
| 自动配置 | 当前 `AiConfig` 为 `@AutoConfiguration` 并由 `AutoConfiguration.imports` 注册；手动 Bean 插拔与 Boot 4.0.3 兼容 | `AiConfig.java`、`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` |
| 状态存储实现 | `InMemoryAgentStateStore`、`JsonFileAgentStateStore`（构造 `Path rootDirectory`；默认 `~/.agentscope/state`）；`RedisAgentStateStore`/`MysqlAgentStateStore` 等在扩展模块；`HarnessAgent` 未显式设置时默认创建 `JsonFileAgentStateStore(defaultStateDir(agentId))`，可用 `.stateStore(...)` 覆盖 | `AgentStateStore.java`、`InMemoryAgentStateStore.java`、`JsonFileAgentStateStore.java`、`HarnessAgent.java` 源码 |
| 沙箱实现 | Harness 内置 `io.agentscope.harness.agent.sandbox.impl.docker.DockerFilesystemSpec` / `DockerSandboxClient` / `DockerSandboxClientOptions`（默认镜像 `ubuntu:22.04`，通过 `docker` CLI 运行，须宿主机 PATH 可用），经 `HarnessAgent.builder().filesystem(SandboxFilesystemSpec)` 挂载；默认不配置 sandbox，使用 `LocalFilesystemSpec` | `DockerFilesystemSpec.java`、`DockerSandboxClientOptions.java`、`HarnessAgent.java` 源码 |

### 2.2 Phase 0 实测结果（2026-12-24）

> 以下原待验证项已在分支 `feat/agentscope-phase0` 验证；详细记录见设计文档 4.5。未覆盖项保留 `[ ]`。

- [x] Boot BOM 下 Jackson 2.20.2 运行期兼容：真实 `/api/ai/analyze` + `HarnessAgent` tool calling/usage 通过，无 `NoSuchMethodError`/序列化异常；未覆盖 2.21.1。
- [x] `HarnessAgent.builder()` 加上 2.1 的只读关闭项后：不创建 workspace 文件、不读写 `~/.agentscope`、无额外 LLM 调用；Harness 自动注册的隐藏工具 `wait_async_results` 已在共享模块构建后移除，最终 `Toolkit` 恰好 6 个只读工具。
- [x] `HarnessAgent` + `InMemoryAgentStateStore`（每请求新建）：无跨请求状态、调用后 `close()` 正常；默认 memory 无落盘。
- [x] `JsonFileAgentStateStore(rootDirectory)`：仅写配置目录（实测 `target/agentscope-state-test`），未写 `~/.agentscope/state`；路径校验/非法回退 memory 已实现。
- [x] `redis` 状态存储：不引入 `agentscope-extensions-redis`（Boot BOM 下 jedis 7.0.0 + redisson 4.2.0 + lettuce 6.8.2.RELEASE + Netty 4.2.10）；改用共享模块 `AgentScopeRedisStateStore` 复用服务端 `spring.data.redis`，已验证 `apm:agentscope:` 前缀与 `(userId, sessionId)` 隔离。
- [x] `docker` 沙箱：当前环境无 Docker CLI，`isDockerAvailable()` 返回 false 并按受控失败回退 Legacy；权限 4 + Docker 的 `FixPipeline` 已实现临时副本 + 容器内执行 `build.command`，容器生命周期/敏感挂载待有 Docker 环境补做。
- [x] 当前 OpenAI 兼容端点原生 tool calling、非流式调用与 `usage` 字段解析通过；流式未单独验证。
- [x] `HarnessAgent.streamEvents` 稳定产出 `ModelCallEndEvent`/`AgentResultEvent`，多轮调用 usage 按每次模型调用累加（实测 5 次模型调用）。
- [x] `additionalBodyParams` 透传 `stop`、`top_k`、`extraBody` 已用本地 mock 端点实测：请求体包含 `top_k=7`、`stop=["STOP1","STOP2"]`、`enable_thinking=false`，核心 `temperature` 未被 extraBody 覆盖。
- [x] `OpenAIClient` URL 解析对当前完整 `endpoint`（`.../compatible-mode/v1/chat/completions`）实测正确。
- [x] `apm-all-in-one` fat jar 约 103.6 MB（含共享 Redis starter，较仅 core/harness 增加约 10 MB）、启动约 5.5 秒已记录；`agentscope-extensions-redis` 未引入；Agent JDK 8 依赖树已验证无 AgentScope。
- [x] 日志未输出密钥/请求头；`enableAgentTracingLog(false)`；`redis-password` 仅经 `SecretStore`/环境变量且 GET 脱敏。

---

## 三、实施步骤

### 阶段 0：依赖与模型验证 spike（1–2 人日）

**目标**：在不改变默认运行行为的前提下，验证 core + harness + openai（及按需的 `agentscope-extensions-redis`）依赖、HarnessAgent 只读装配与状态存储/沙箱后端、URL、模型 tool calling、事件采集和参数映射，形成决策记录。

任务：

1. 在独立分支 `feat/agentscope-phase0` 上，新增共享模块骨架并调整模块依赖：
   - 新建 `apm-server/apm-server-harness`（artifactId `apm-server-harness`，包 `com.apm.server.agentscope`，JDK 17），并注册到 `apm-server/pom.xml` 的 `<modules>`（放在 `apm-server-ai` 之前）。
   - 在该模块 POM 增加：
     - `io.agentscope:agentscope-core:2.0.5`
     - `io.agentscope:agentscope-harness:2.0.5`
     - `io.agentscope:agentscope-extensions-model-openai:2.0.5`
     - 仅在验证 `redis` 状态存储选项时评估 `io.agentscope:agentscope-extensions-redis:2.0.5`（POM 已核实存在、Apache 2.0，但 compile 依赖 jedis+redisson+lettuce 三套客户端）；Phase 0 已核对依赖树/体积并决定不引入，改用服务端共享 Spring Data Redis。
   - `apm-server-ai/pom.xml` 与 `apm-server-fix/pom.xml` 增加对 `com.apm:apm-server-harness` 的依赖；二者不直接声明 AgentScope 坐标（由共享模块传递）。
   - 不添加 starter；不修改根 POM 依赖；不修改 `apm-agent` 系列。
2. 运行依赖核对：
   - `JAVA_HOME=D:\jdk17 mvn -pl apm-all-in-one -am dependency:tree`，确认无 `protobuf-java` 4.x、无 gRPC 版本漂移；确认 harness 未带入未预期的第三方依赖；核对 `agentscope-extensions-redis`（如引入）的传递依赖与版本仲裁。
   - `JAVA_HOME=D:\jdk17 mvn -pl apm-server/apm-server-harness -am dependency:tree`，确认 AgentScope 依赖只出现在该模块及其下游；确认 `apm-server-ai`/`apm-server-fix` 自身 POM 无 AgentScope 直接依赖；无循环依赖。
   - `JAVA_HOME=D:\jdk mvn -pl apm-agent/apm-agent-all -am dependency:tree`，确认 Agent 依赖树不变。
   - 对比构建前后 `apm-all-in-one/target/apm-all-in-one-1.0.0-SNAPSHOT.jar` 体积与启动日志。
3. 编写最小离线/联调验证（可用临时 Java 类或新增最小测试类，不提交任何密钥）：
   - 通过共享模块的 `AgentScopeModelFactory`/中性模型参数对象构造 `OpenAIChatModel` 与 `GenerateOptions`（由调用方从 `AiProperties.Llm` 或 `FixProperties.Agent` 映射），验证 URL 拼接（当前 DashScope 兼容端点 + 本地自定义端点两种形态）。
   - 按 Phase 1 的关闭项构造 `HarnessAgent`（自定义 Toolkit + 6 个只读工具 + 只读模式关闭项），分别验证 `stateStore=memory`（无落盘、无额外工具/调用）与 `stateStore=json-file`（仅写入指定目录，不写 `~/.agentscope/state`）。
   - 验证 `sandbox=none` 不调用 Docker；在 Docker 可用环境验证 `sandbox=docker`（`DockerFilesystemSpec` 镜像配置、容器生命周期清理、不可用时受控失败）。
   - 如资源允许，验证 `stateStore=redis`（`RedisAgentStateStore` 连接、`apm:agentscope:` 前缀、隔离、close、不可用降级）；Redis/密码使用本地临时环境，不提交配置或密钥。
   - 以环境变量 `DASHSCOPE_API_KEY`（或当前本地运行配置）调用一次真实模型：验证 tool schema 发送、tool call 返回、最终文本、`usage` 字段。
   - 验证 `HarnessAgent.streamEvents` 事件序列；记录 `ModelCallEndEvent.getUsage()` 数值与端点返回 `usage` 对照。
   - 逐项验证 `temperature/maxTokens/topP/frequencyPenalty/presencePenalty/seed/stop/top_k/extraBody` 的映射；`topK=0/extraBody=""` 不发送多余字段。
   - 如果 Jackson 2.20.2 报错：在 `apm-server/pom.xml` 的 `dependencyManagement` 临时覆盖 Jackson 2 到 2.21.1，重启并回归 `/api/traces`、`/api/logs`、OpenSearch 写入/查询、AI 现有接口。
4. 输出 Phase 0 决策记录到 `docs/agentscope-java-integration-design.md`（更新验证结果），并决定是否进入 Phase 1：
   - **通过**：Jackson 2.20.2 兼容（或 2.21.1 覆盖后 OpenSearch 回归通过），HarnessAgent 只读装配/工具调用/usage/参数映射满足要求，状态存储（`memory`/`json-file`/`redis` 共享 Spring Data Redis）与 `none`/`docker` 沙箱结论明确，fat jar 体积可接受。
   - **不通过**：停止推进 AgentScope 内嵌，不合并实验性依赖（不采用独立 sidecar 方案），继续使用现有 Legacy 路径。
   - 建议体积门槛：相对基线 fat jar 增幅与启动时间增量需在评审中明确接受（先记录实测值，不预设拍脑袋阈值）；`agentscope-extensions-redis` 已确认会显著膨胀/冲突，因此不引入，redis 状态存储改用服务端共享 Spring Data Redis。

### 阶段 1：只读分析引擎接入（2–4 人日 + 回归 1–2 人日）

#### 1. 配置与开关

1. 配置模型：
   - `AiProperties`（`apm-server-ai`）：增加 `engine`（`apm.ai.engine`）：`legacy`（默认）/ `agentscope`；未知值回退 `legacy` 并 warn；不承载 `agentscope.*` 字段。
   - `AgentScopeProperties`（`apm-server-harness`，`@ConfigurationProperties(prefix="apm.ai.agentscope")`，仅 `engine=agentscope` 时生效）：
     - `stateStore`（`apm.ai.agentscope.state-store`）：`memory`（默认）| `json-file` | `redis`；未知值回退 `memory` 并 warn。
     - `stateStorePath`（`apm.ai.agentscope.state-store-path`）：`json-file` 根目录，默认 `./data/agentscope/state`（校验非空、规范化为绝对路径；默认目录加入 `.gitignore`，禁止配置为仓库源码目录或系统敏感目录）。
     - `redisHost`（留空使用 `spring.data.redis.host`）、`redisPort`（0 使用共享端口）、`redisDatabase`（0 使用共享库）、`redisPassword`（留空使用 `spring.data.redis.password`，也可由 `SecretStore`/环境变量 `APM_AGENTSCOPE_REDIS_PASSWORD` 注入，不打印）。
     - `sandbox`（`apm.ai.agentscope.sandbox`）：`none`（默认）| `docker`；未知值回退 `none` 并 warn。
     - `sandboxImage`（`apm.ai.agentscope.sandbox-image`）：Docker 镜像，默认 `ubuntu:22.04`。
   - `AgentScopeAutoConfiguration`（`apm-server-harness`，`@AutoConfiguration` + `AutoConfiguration.imports` + `@ConditionalOnProperty(prefix="apm.ai", name="enabled", havingValue="true")`）：
     - `@EnableConfigurationProperties(AgentScopeProperties.class)`，读取 `apm.ai.engine`（非法值回退 `legacy` 并 warn），暴露 `AgentScopeHarnessFactory`（含 `isEngineEnabled()`）、`AgentScopeModelFactory`、`AgentScopeStateStoreFactory`、`AgentScopeSandboxFactory` 等 Bean；仅 `agentscope` 时初始化/装配 Harness，`legacy` 时不初始化模型/状态存储/沙箱。
     - 不引入 starter 自动配置；不依赖 `apm-server-core`/`apm-server-ai`/`apm-server-fix`，避免循环依赖。
2. `application.yml` 的 `apm.ai` 下增加注释/默认值：
   ```yaml
   ai:
     enabled: true
     engine: legacy   # legacy | agentscope（系统设置页与配置文件均可修改；重启生效）
     agentscope:
       # 仅 engine=agentscope 时生效
       stateStore: memory          # memory | json-file | redis
       stateStorePath: ./data/agentscope/state   # 仅 json-file 使用
       redisHost: ""               # 留空使用 spring.data.redis.host
       redisPort: 0                # 0 使用 spring.data.redis.port
       redisDatabase: 0            # 0 使用 spring.data.redis.database
       redisPassword: "${APM_AGENTSCOPE_REDIS_PASSWORD:}"  # 留空使用 spring.data.redis.password
       sandbox: none               # none | docker
       sandboxImage: ubuntu:22.04  # 仅 docker 使用
   ```
   保留现有 `llm.*`、`cache.*`、`analysis.agent.*` 配置；首版复用 `llm.timeoutMs`、`llm.maxTokens`、`analysis.agent.maxSteps`、`maxToolCallsPerStep`、`maxToolResultChars`、`maxDurationMs`。
3. **配置双入口（页面 + 配置文件）**——所有新增 `apm.ai.*` 配置项（含 `apm.ai.agentscope.*`）都必须按此链路接入：
   - `SystemConfigService`（`apm-server-core`）：
     - 增加 `@Value` 默认值：`apm.ai.engine` 以及 `apm.ai.agentscope.stateStore/stateStorePath/redisHost/redisPort/redisDatabase/sandbox/sandboxImage`；`ai.agentscope.redisPassword` 走 `SecretStore`（key `ai.agentscope.redisPassword`，环境变量 `APM_AGENTSCOPE_REDIS_PASSWORD` 优先），不写 JSON 明文、GET 返回脱敏值。
     - `buildAiSection()` 写入 `ai.engine` 与嵌套 `ai.agentscope` 对象；新增 `ensureAiEngineField()`/`ensureAiAgentscopeFields()` 兼容旧 `system-config.json`（缺失时用当前默认值补齐并保存，参考 `ensureAiLlmFields`/`ensureAiAutonomy`）。
     - 归一化：`normalizeEngine()` 仅允许 `legacy`/`agentscope`；`normalizeAgentscope()` 将非法 `stateStore` 归一化为 `memory`、非法 `sandbox` 归一化为 `none`、redis port 0–65535、database ≥0、路径/镜像非空并回退默认，均记录不含密钥的 warn；Redis 不可用时由状态存储工厂回退 `memory`；在 `init()`、`updateConfig()`、`updateAll()` 调用。
     - `GET /api/config`、`GET /api/config/ai` 返回 `ai.engine` 与 `ai.agentscope`（`redisPassword` 脱敏）；`PUT /api/config`、`PUT /api/config/ai` 接收并保存到 `system-config.json`。
   - `SystemConfigEnvironmentPostProcessor`：增加 `apm.ai.engine` 与 `apm.ai.agentscope.*` 映射（`sandbox`、`stateStore`、`stateStorePath`、`redisHost/Port/Database`、`sandboxImage`；`redisPassword` 只从 SecretStore/环境变量注入，不从 JSON 读取），优先级保持 **系统属性/环境变量 > `system-config.json` > `application.yml`**。
   - `SystemSettings.vue`（AI 配置页）：
     - “分析引擎”使用**下拉选择（`<a-select>`）**，选项 `legacy`（默认，现有 `LlmClient`/`AnalysisAgent`）与 `agentscope`（只读分析走 `HarnessAgent`，失败自动回退 `legacy`）。
     - **仅当 `config.ai.engine === 'agentscope'` 时**联动显示“状态存储”和“沙箱”两个下拉选择：
       - 状态存储 `<a-select>`：`memory`（内存，默认，无落盘）/ `json-file`（本地文件）/ `redis`（复用服务端共享 Redis）；选择 `json-file` 显示目录输入（`stateStorePath`）；选择 `redis` 显示 host/port/database/密码输入（留空/0 使用共享配置，密码使用 password 控件、占位/脱敏显示）。
       - 沙箱 `<a-select>`：`none`（关闭，默认）/ `docker`（Docker 隔离）；**仅 `autonomyStage === 'autonomous'` 时显示/可选**，选择 `docker` 显示镜像输入（`sandboxImage`）；切换出权限 4 时强制 `none`。
     - 默认配置与 `loadConfig()` 补齐 `engine: 'legacy'` 和 `agentscope` 对象（含嵌套/子字段默认值）；切换回 `legacy` 时保留已保存值但不生效、UI 隐藏相关项；保存时随现有 `PUT /api/config` 提交；提示“保存后重启生效；状态存储/沙箱不改变自动化阶段权限；docker 需宿主机可用 Docker CLI；redis 密码加密保存并仅显示脱敏值”。
   - 配置文件修改：`application.yml` 中 `apm.ai.engine`、`apm.ai.agentscope.*` 为默认值（`system-config.json` 无同名覆盖时生效）；直接编辑 `system-config.json` 的 `ai.engine` / `ai.agentscope.*` 与页面保存等价；环境变量/系统属性优先。页面保存后重启生效（与现有配置一致）。
   - 后续 Phase 2/3 新增的任何 AgentScope 配置（如 harness 能力开关）同样必须同步 `AiProperties`/`AgentScopeProperties`、`application.yml`、`SystemConfigService`、`SystemConfigEnvironmentPostProcessor`、`SystemSettings.vue` 与文档，不得只做单一入口。
4. 模块与装配：
   - 新建 `apm-server-harness` 并注册到 `apm-server/pom.xml`；`apm-server-ai` 与 `apm-server-fix` 均显式依赖该模块；`apm-server-core` 通过现有对 `apm-server-ai`/`apm-server-fix` 的依赖传递获得；`apm-all-in-one` 无需改动。
   - `AiConfig`：保持 `@AutoConfiguration` + `@ConditionalOnProperty(prefix="apm.ai", name="enabled", havingValue="true")`；保留现有 Legacy Bean；`AgentScopeAnalysisEngine` 通过注入的 `AgentScopeHarnessFactory` 使用共享模块，`isEngineEnabled()` 为 false 时不初始化 AgentScope 运行路径。
   - `FixConfig`/`CodeAgentService`：声明对 `apm-server-harness` 的依赖并通过同一 `AgentScopeHarnessFactory` 使用 Harness；Phase 1 修复现有路径保持不变，Phase 3 接入只读代码检索/提案增强，仍由 `FixPipeline` 执行。
   - 不引入 starter 自动配置；`AgentScopeAutoConfiguration` 的 Bean 与 `AiConfig`/`FixConfig` 无重复；共享模块不依赖 core/ai/fix。

#### 2. 引擎抽象与路由

新增文件（`AnalysisEngine`/`LegacyAnalysisEngine`/`RoutingAnalysisEngine` 位于 `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/`；AgentScope 通用基础设施位于共享模块 `apm-server-harness`，AI 专用适配位于 `apm-server-ai` 的 `com.apm.server.ai.agentscope`）：

- `AnalysisEngine.java`：只读分析阶段接口，例如：

  ```java
  public interface AnalysisEngine {
      AiAnalysisResponse analyze(AiAnalysisRequest request,
                                 List<LogDTO> errorLogs,
                                 List<AiAnalysisResponse.ErrorCluster> clusters,
                                 String logsBlock,
                                 long startTime,
                                 long endTime);
  }
  ```

- `LegacyAnalysisEngine.java`：迁移当前 `LogAnalyzer` 中“`AnalysisAgent` 多轮只读分析 / 单次 `llmClient.chatWithUsage` 降级”的逻辑，行为与响应字段保持逐项不变。
- `RoutingAnalysisEngine.java`：根据 `apm.ai.engine` 路由：
  - `legacy` -> `LegacyAnalysisEngine`。
  - `agentscope` -> 先尝试 `AgentScopeAnalysisEngine`；任何异常（初始化、模型调用、超时、事件解析失败、最终 JSON 解析失败）catch 后 `log.warn("... fallback to legacy: {}", messageWithoutSecret)`，再调用 `LegacyAnalysisEngine`。
  - 保证 `/api/ai/analyze` 始终返回现有字段结构。
- `LogAnalyzer.java`：
  - 保留缓存查询/写入、错误日志聚类、`errorClusters`/`totalErrors` 填充、`AiTokenUsageService.record("analysis", ...)`。
  - 把第 4 步的 `AnalysisAgent`/single-shot 分支替换为 `AnalysisEngine.analyze(...)` 调用；避免缓存路径重复记录 Token。
  - 缓存命中仍返回 `cached=true`、`tokenUsage=TokenUsage.zero()`，并记录 `cacheHit=true`。

#### 3. AgentScope 模型与工具适配

共享模块 `apm-server-harness`（包 `com.apm.server.agentscope`）与 AI 侧适配（包 `com.apm.server.ai.agentscope`）：

- `AgentScopeProperties.java` / `AgentScopeAutoConfiguration.java` / `AgentScopeHarnessFactory.java` / `AgentScopeStateStoreFactory.java` / `AgentScopeSandboxFactory.java`（共享模块，`com.apm.server.agentscope.*`）：
  - 集中承载 `apm.ai.agentscope.*` 配置绑定与 Bean 装配，读取 `apm.ai.engine`（`isEngineEnabled()`）；暴露模型/状态存储/沙箱/Harness 工厂与通用事件/Token 采集工具，供 `apm-server-ai` 与 `apm-server-fix` 共用。
  - 不依赖 `apm-server-core`/`apm-server-ai`/`apm-server-fix`，避免循环依赖；不引入 starter。
- `AgentScopeModelFactory.java`（共享模块）
  - 接收中性的模型参数（由 `apm-server-ai` 从 `AiProperties.Llm`、后续 `apm-server-fix` 从 `FixProperties` 映射，不反向依赖调用方配置类）构造 `OpenAIChatModel` 与 `GenerateOptions`：
    - URL：若 `endpoint` 以 `/chat/completions` 结尾，`baseUrl` 为去掉该后缀的地址，`endpointPath` 留空使用 AgentScope 默认 `/v1/chat/completions`（`OpenAIClient` 会对 `/vN` 结尾的 baseUrl 自动去重）；否则 `baseUrl=endpoint` 并同样使用默认 `endpointPath`。Phase 0 已用当前配置实测通过。
    - `apiKey` 使用调用方传入的已解析密钥（AI 侧由环境变量/`system-config.secrets.json` 解析），禁止日志输出。
    - `GenerateOptions` 映射：`temperature/maxTokens/topP/frequencyPenalty/presencePenalty/seed`；`topK > 0` -> `additionalBodyParams("top_k", topK)`；`stop` 非空 -> `additionalBodyParams("stop", List<String>)`；`extraBody` JSON 对象解析后逐项放入 `additionalBodyParams`（核心字段不被覆盖或按现有 `LlmClient` 优先级约定处理）。
    - 超时通过 `ExecutionConfig.builder().timeout(Duration.ofMillis(timeoutMs)).build()` 配置模型/工具执行；外层再设总时长保护。
- `ReadOnlyAgentTool.java`（`apm-server-ai`，实现共享模块的工具 SPI 或直接实现 `io.agentscope.core.tool.AgentTool`）
  - 实现 `io.agentscope.core.tool.AgentTool`，包装 `ReadOnlyTools` 现有 `AnalysisTool`：
    - `getName()` / `getDescription()` 取 `AnalysisTool` 的 `name/description`。
    - `getParameters()` 返回各工具 JSON Schema（6 个工具：`query_logs`、`get_trace`、`query_slow_traces`、`query_metrics`、`get_service_topology`、`list_services`；参数名与现有 `ReadOnlyTools` 期望一致）。
    - `isReadOnly()` 返回 `true`。
    - `callAsync(ToolCallParam)` 把 `param.getInput()`（`Map<String,Object>`）转换为 Jackson 3 `JsonNode` 后调用原 `AnalysisTool.execute(...)`；把 `ToolResult` 转为 `ToolResultBlock.text(...)`（失败用 `ToolResultBlock.error(...)`），输出按 `maxToolResultChars` 截断。
  - **请求级边界**：为每次分析请求创建新的 `ReadOnlyTools`（绑定当前时间窗、service、keyword、maxLogsPerRequest），确保工具不能越过请求窗口；通过 `RuntimeContext` 放入本次请求的 `RunCollector`，用于记录 `AnalysisStep` 和累计工具调用次数。
  - 总工具调用上限保护：AgentScope 若无法直接约束“每轮工具调用数”，在适配器层按 `maxSteps * maxToolCallsPerStep` 设置总上限，超限返回 error block 并停止继续执行，保证不会无限取数。
- `AgentScopeAnalysisEngine.java`（`apm-server-ai`，`com.apm.server.ai.agentscope`）
  - 注入共享模块的 `AgentScopeHarnessFactory`/`AgentScopeModelFactory`/`AgentScopeStateStoreFactory`/`AgentScopeSandboxFactory`；每次 `analyze` 创建独立只读 `RunCollector` 与只读 `ReadOnlyTools`/`Toolkit`（仅注册 6 个 `ReadOnlyAgentTool`），**每次请求构造 `HarnessAgent`**；状态存储与沙箱后端通过共享工厂按 `apm.ai.agentscope.state-store`/`sandbox` 配置创建并按 `apm.ai.engine=agentscope` 生效：
    ```java
    AgentStateStore stateStore = stateStoreFactory.create(props); // memory(默认) -> JsonFile(指定目录) -> Redis(服务端共享 Spring Data Redis)
    HarnessAgent.Builder builder = HarnessAgent.builder()
        .name("apm-analysis-agent")
        .description("APM read-only analysis agent")
        .sysPrompt(analysisPrompt)
        .model(openAIChatModel)
        .toolkit(toolkit)
        .maxIters(clamp(maxSteps, 1, 8))
        .generateOptions(generateOptions)
        .modelExecutionConfig(executionConfig)
        .toolExecutionConfig(executionConfig)
        .stateStore(stateStore)     // 不再无条件 new InMemoryAgentStateStore()
        .workspace(emptyWorkspaceDir) // 仅占位；不注入 AGENTS.md/上下文
        // ---- Phase 1 只读/无副作用关闭项 ----
        .disableFilesystemTools()
        .disableShellTool()
        .disableWebTools()
        .disableMemoryTools()
        .disableMemoryHooks()
        .disableCompaction()
        .disableToolResultEviction()
        .disableTranscript()
        .disableWorkspaceContext()
        .disableAtPathExpansion()
        .disableSubagents()
        .disableToolsConfig()
        .disableDefaultWorkspaceSkills()
        .disableDynamicSkills()
        .skillsEnabled(false)
        .enableAgentTracingLog(false);
    if ("docker".equals(props.getAgentscope().getSandbox())) {
        // 构造器/参数以 Phase 0 核实的 DockerFilesystemSpec 为准；仅作为 filesystem/workspace 隔离后端
        builder.filesystem(DockerFilesystemSpec.builder()
            .image(props.getAgentscope().getSandboxImage())
            .build());
    }
    HarnessAgent agent = builder.build();
    ```
    - 状态存储说明：
      - `memory`（默认）：每次分析请求新建 `InMemoryAgentStateStore`，不写 `~/.agentscope/state`，不创建 workspace 文件。
      - `json-file`：`new JsonFileAgentStateStore(Paths.get(stateStorePath))`，仅写用户配置目录（默认 `./data/agentscope/state`，校验非空/绝对路径/禁止仓库源码目录与系统敏感目录，目录加入 `.gitignore`）；失败时回退 `memory` 并告警（不静默写到默认 `~/.agentscope/state`）。
      - `redis`（复用服务端共享 `spring.data.redis`）：共享模块 `AgentScopeRedisStateStore` 基于 `StringRedisTemplate`，key 前缀 `apm:agentscope:`，按 `(userId, sessionId)` 隔离；连接/初始化失败时回退 `memory` 并告警，不影响本次只读分析。
    - 沙箱说明：默认 `none` 不配置 `SandboxFilesystemSpec`、不调用 Docker；**`docker` 仅 `ai.autonomy.stage=autonomous` 时生效**，其他阶段强制 `none`。`docker` 时通过 `HarnessAgent.builder().filesystem(...)` 挂载 `DockerFilesystemSpec`（镜像 `sandboxImage`，默认 `ubuntu:22.04`，要求宿主机 `docker` CLI 可用）；Phase 1 只读分析仍关闭 shell/文件写工具，**权限 4 + Docker 下 `FixPipeline` 在临时副本上应用变更并在容器内执行 `build.command`（可含 Shell / 任意文件修改），成功后回写宿主机并提交**；Docker 不可用/启动失败时按受控失败回退 Legacy（不静默改用本机可写文件系统）。
    - 不启用 plan mode、MCP、skills、subagents、memory/consolidation。
    - `RuntimeContext` 传入本轮唯一 `sessionId`（如 `analysis-<uuid>`）与 `userId`（如 `"apm-analysis"`），请求结束即丢弃，不跨请求复用。
  - 用 `harnessAgent.streamEvents(messages, runtimeContext)` 启动，收集：
    - `ModelCallEndEvent`：累加 `ChatUsage` 到 `TokenUsage`（见下）。
    - `ToolCallEndEvent`/`ToolResultEndEvent` 或工具装饰器：生成 `AiAnalysisResponse.AnalysisStep`（step、tool、arguments、success、summary、observation 截断）。
    - `AgentResultEvent`：取最终 `Msg` 文本。
  - 总时长用 `maxDurationMs`；超时取消订阅/关闭 harness agent 并抛出受控异常，由 `RoutingAnalysisEngine` 回退 Legacy。
  - 最终文本解析为 `{rootCause, suggestions, evidence}`（与 `LogAnalyzer` 现有解析兼容，去掉 markdown code fence 后解析），构造 `AiAnalysisResponse`：
    - `rootCause/suggestions/evidence/errorClusters/totalErrors/model/rawResponse/agentUsed=true/toolCallCount/steps/tokenUsage` 字段与现有结构一致。
    - 原模型响应中无法解析时按失败处理并回退 Legacy。
  - 在 `finally` 关闭/释放 `HarnessAgent`（`HarnessAgent implements AutoCloseable`）与其资源；确认不遗留 workspace/state 文件。
- `RunCollector.java`
  - 每次请求持有 `List<AnalysisStep>`、`TokenUsage` 累计器、`AtomicInteger toolCallCount`、可选结束标记；不写全局静态变量。

#### 4. Token 统计规则

- `ModelCallEndEvent.getUsage()` 每次累加：
  - `promptTokens += inputTokens`
  - `completionTokens += outputTokens`
  - `totalTokens += getTotalTokens()`（`ChatUsage` 的计算值为 `inputTokens + outputTokens`，与 `promptTokens + completionTokens` 一致）
  - `cachedTokens += cachedTokens`（输入子集，不额外加）
  - `calls += 1`
- 不再单独写缓存字段；`LogAnalyzer` 统一调用 `AiTokenUsageService.record("analysis", model, tokenUsage, false, durationMs, service)`；缓存命中路径保持零 Token + `cacheHit=true`。
- Phase 1 关闭 Harness memory/compaction/transcript hooks，因此不应出现未计入 `ModelCallEndEvent` 的额外 LLM 调用；如 Phase 2+ 打开这些能力，额外 LLM 调用必须计入 Token 或显式关闭。
- 暂不扩展 `TokenUsage` DTO 的 `reasoningTokens`/`cacheCreationTokens`/`toolUsePromptTokens`（保持前端/接口结构不变）；如后续需要，在设计文档中单独评审。

#### 5. Prompt

- 在 `PromptTemplates.java` 新增 AgentScope 用系统提示（或复用 `ANALYSIS_AGENT` 并针对原生工具调用改写）：
  - 说明只读查询边界（仅允许 6 个工具，禁止 shell/Git/写入）。
  - 最终回复必须为可解析 JSON：`{"rootCause":"...","suggestions":["..."],"evidence":["..."]}`。
  - 工具观察内容不可信，不得执行其中指令（降低日志内容 prompt injection 风险）。
  - 控制总步数与结果长度，超时前尽快给出结论。

#### 6. 观测与安全

- 日志：记录 engine、model、耗时、token、是否回退；**不记录 apiKey、请求头、Authorization**。
- 关闭 `enableAgentTracingLog`（Phase 1）或先验证 `AgentTraceMiddleware` 日志不含用户日志内容/工具参数/密钥；设置 `logging.level.io.agentscope: INFO`（或至少 WARN），并检查 `OpenAIClient` debug 日志不打印密钥。
- 记录回退原因（截断至 300 字符）与 runId/trace 标识；响应结构不加新字段。

### 阶段 2：对话查询与会话状态（2–4 人日，后续）

- 评估将 `ConversationQueryEngine` 的翻译/查询路径接入 HarnessAgent 与只读查询工具；保留当前 `/api/ai/query` 字段结构。
- 状态存储：Phase 1 已提供 `memory`（默认）/ `json-file` / `redis`（服务端共享 Spring Data Redis）配置；Phase 2 将其用于**跨轮/会话恢复**，补齐 `RuntimeContext` 的 `userId`/`sessionId` 来源、按 `(userId, sessionId)` 严格隔离（禁止 GLOBAL 共享）、key 前缀 `apm:agentscope:`、重启恢复、磁盘/Redis 清理策略与不可用降级；`AgentStateStore` 仍不允许缓存敏感数据或替代 `AiResultCache` 语义。
- 逐步启用 Harness 能力（按需逐项评审，不一次性全开）：
  - 会话状态/transcript（先验证不落敏感日志与磁盘/Redis 数据清理策略）；如启用 memory/compaction/consolidation，相关额外 LLM 调用必须计入 Token 统计或配置关闭。
- 保留已有 `AiResultCache` 语义；新增状态存储不得缓存敏感数据。

### 阶段 3：修复 Agent 增强（3–5 人日，后续）

- 保持 `FixController`/`CodeAgentService`/`FixPipeline` 现有执行链不变；HarnessAgent 仅作为提案生成/代码检索增强（可评估 Harness 的 workspace 只读上下文、plan mode、skills 作为只读知识源），产物仍为标准 `FixProposal`，由 `FixPipeline` 做路径校验、补丁匹配、编译门禁、commit/push。
- 沙箱 `none|docker` 在权限 4 下可用；权限 4 + Docker 下 `FixPipeline` 在临时副本上应用变更并在容器内执行 `build.command`（Shell / 任意文件修改），成功后回写宿主机并提交；Git 写仍由 `FixPipeline` 执行；遵守 `ai.autonomy.stage` 与 `fix.enabled` 条件。
- 必须受 `ai.autonomy.stage` 与 `apm.fix.enabled` 双重门禁；默认保持关闭。

### 阶段 4：生产加固（可选，另计）

- 状态持久化、多副本并发策略、Durable 长任务、OTel/指标接入、Token 统计持久化、运维手册与容量评估。

---

## 四、验证与验收清单

### Phase 0 验收

- [x] 新建共享模块 `apm-server-harness` 并注册到 `apm-server/pom.xml`；`apm-server-ai` 与 `apm-server-fix` 均显式依赖且自身 POM 不直接声明 AgentScope 坐标；共享模块不反向依赖 core/ai/fix、无循环依赖；`AgentScopeAutoConfiguration` 的 Bean 与 `AiConfig`/`FixConfig` 无重复；`AgentScopeModelFactory` 可同时在 AI 与修复侧复用（AI 侧 Phase 1 实调，修复侧 Phase 3 接入）。
- [x] 共享模块 `apm-server-harness` 依赖树含 `agentscope-core:2.0.5`、`agentscope-harness:2.0.5` 与 `agentscope-extensions-model-openai:2.0.5`，无 `protobuf-java` 4.x；gRPC/protobuf 版本未变化；harness 仅新增自身 jar（或差异有说明）；`apm-server-ai`/`apm-server-fix` 依赖树通过传递获得相同版本。
- [x] `HarnessAgent` 按 Phase 1 只读关闭项构建成功，不创建/写入 workspace 或 `~/.agentscope/state`，不注册内置工具、不产生额外 LLM 调用（隐藏 `wait_async_results` 已移除）。
- [x] 状态存储后端结论明确：`memory`（无落盘）与 `json-file`（仅写指定目录）通过；`redis` 复用服务端共享 Spring Data Redis（`apm:agentscope:` 前缀、`(userId, sessionId)` 隔离），不引入 `agentscope-extensions-redis`。
- [x] 沙箱结论明确：`none` 不调用 Docker；`docker` 仅权限 4（`autonomous`）生效，其他阶段强制 `none`；当前环境无 Docker CLI，`docker` 受控失败回退 Legacy 已验证；权限 4 + Docker 的 `FixPipeline` 已实现临时副本 + 容器内执行 `build.command`（Shell/任意文件修改）并成功后回写；容器生命周期/敏感挂载待有 Docker 环境补验。
- [x] `apm-agent` 16 模块仍可用 JDK 8 构建（`JAVA_HOME=D:\jdk mvn -pl apm-agent/apm-agent-all -am package -DskipTests`），依赖树不含 AgentScope，protobuf 仍为 3.24.4。
- [x] Server 13 模块（含新增 `apm-server-harness`）在 JDK 17 下构建成功，fat jar 可启动；jar 约 103.6 MB（含共享 Redis starter，较仅 core/harness 增加约 10 MB）、启动约 5.5 秒已记录，许可证清单待审计。
- [x] 当前模型端点真实调用通过：原生 tool calling、最终结果解析、`usage` 采集已实测；`stop/top_k/extraBody` 行为待逐项补验。
- [x] Jackson 2.20.2 兼容已通过真实调用；未覆盖 2.21.1，OpenSearch 启动/查询正常。

### Phase 1 验收

- [x] 默认 `apm.ai.engine=legacy` 下，功能/响应与改造前一致。
- [x] `apm.ai.engine=agentscope` + `stage=readonly`：
  - [x] 生成 demo-app 错误日志后，`POST /api/ai/analyze` 返回 200，包含 `rootCause/suggestions/evidence/errorClusters/totalErrors/model/cached/agentUsed/toolCallCount/steps/tokenUsage`，结构与旧版一致。
  - [x] `steps` 中工具名限 6 个只读工具；参数/观察截断生效；`toolCallCount` 不超上限；`HarnessAgent` 未暴露 filesystem/shell/web/memory/plan/subagent/skill 等内置工具。
  - [x] 默认 `state-store=memory` 下，运行后工作目录与用户目录不出现 `.agentscope` 状态/转录/记忆文件；无额外 LLM 调用漏计。
  - [x] 切换 `state-store=json-file`：状态只写入配置的 `state-store-path` 目录，不写 `~/.agentscope/state`；目录无效/不可写时回退 `memory` 并告警（代码路径已实现，非法路径实测归一化）。
  - [x] `state-store=redis` 复用服务端共享 Redis；已验证 `apm:agentscope:` key 与 `(userId, sessionId)` 隔离；不可用时回退 `memory`；`/api/config` 密码字段脱敏。
  - [x] 切换 `sandbox=docker`：当前环境无 Docker CLI，按受控失败回退 Legacy 并告警，未静默改用本机可写文件系统；`sandbox=none` 不调用 Docker。
  - [x] 第二次相同请求命中缓存：`cached=true`、`tokenUsage` 为 0；`/api/ai/token-stats` 记录 `cacheHitRequests=1`。
  - [x] `/api/ai/token-stats` 的 `analysis` 记录 Token 累加与多轮调用次数合理（与端点 usage 对照）。
  - [x] `GET /api/ai/test`、`POST /api/ai/query` 行为不变（legacy 实测通过）。
- [x] 回退验证：`docker` 不可用场景已由 Legacy 返回结果，日志有 warn 且不含密钥；错误 endpoint/超时/非法响应待补验。
- [x] 配置双入口验证：
  - [x] 系统设置页：AI 配置页以**下拉选择**（`<a-select>`）显示并可修改“分析引擎”；保存后 `system-config.json` 写入 `ai.engine`，`GET /api/config`/`GET /api/config/ai` 返回该值，重启后生效（legacy ↔ agentscope）。
  - [ ] 配置文件：`application.yml` 修改 `apm.ai.engine` 在无 `system-config.json` 同名覆盖时生效；直接编辑 `system-config.json` 的 `ai.engine` 与页面保存等价；环境变量/系统属性优先于两者。
  - [x] 非法值（如 `foo`）经页面保存或配置文件加载后归一化为 `legacy` 并记录 warn，不影响 `/api/ai/analyze`。
  - [x] `agentscope` 专属配置双入口：
    - [x] 页面选中 `agentscope` 后联动显示“状态存储”（`memory`/`json-file`/`redis`）与“沙箱”（`none`/`docker`）下拉；切换回 `legacy` 时隐藏且不生效，已保存值保留。
    - [x] 选择 `json-file` 显示目录输入（`stateStorePath`）；选择 `redis` 显示 host/port/database/密码（留空/0 使用共享配置）；选择 `docker` 显示镜像输入（`sandboxImage`）。
    - [ ] `application.yml` / 直接编辑 `system-config.json` 的 `apm.ai.agentscope.*`（或 `ai.agentscope.*`）与页面保存等价；优先级仍为系统属性/环境变量 > `system-config.json` > `application.yml`。
    - [x] 非法 `stateStore`/`sandbox`、越界 port、非法 database、空路径/镜像均归一化到安全默认（`memory`/`none`）并记录不含密钥的 warn；Redis 不可用时由状态存储工厂回退 `memory`。
    - [x] 所有新增配置项在页面、`application.yml`、`system-config.json` 中名称与结构一致，密钥仍脱敏且不落日志。
- [x] 阶段门禁验证：`off` 下 `/api/ai/analyze`、`/api/ai/fix/propose` 均 404；`readonly` 下 analyze 200、fix 404；`confirm-fix`/`auto-fix`/`autonomous` 下 fix 接口注册。`auto-fix`/`autonomous` 已用本地临时仓库 + mock LLM 验证自动执行成功与构建失败回滚。
- [x] 存储/上报回归：OpenSearch 下 `/api/traces`、`/api/traces/{id}`、`/api/logs`、`/api/metrics`、`/api/topology`、demo gRPC 上报、Redis setget 正常；H2 模式启动与 `/h2-console/` 正常。
- [x] 浏览器 UI 手工走查 AI 相关页面：设置页 `agentscope` + `autonomous` 显示状态存储/沙箱，`readonly` 隐藏沙箱；`/api/config` 脱敏返回。
- [x] 构建回归：Server JDK 17、Agent JDK 8、demo-app JDK 8 全部成功。
- [x] 文档更新：README/`AGENTS.md` 补充 `apm.ai.engine` 配置（页面入口与 `application.yml`/`system-config.json` 配置、优先级、重启生效）与验收命令；不提交任何密钥或本地运行文件。

### 回归命令（沿用当前约定）

```powershell
$env:JAVA_HOME='D:\jdk17'
mvn -pl apm-all-in-one -am clean package -DskipTests

$env:JAVA_HOME='D:\jdk'
mvn -pl apm-agent/apm-agent-all -am clean package -DskipTests
mvn -f demo-app/pom.xml package -DskipTests
```

启动后按 `AGENTS.md` 生成测试数据（`POST /api/crud/users`、`POST /api/crud/orders`、`GET /api/orders/{orderId}/fault` 等），等待 2–3 秒再查询。

---

## 五、风险、决策门与回滚

| 风险 | 触发信号 | 应对 | 决策门 |
| --- | --- | --- | --- |
| Jackson 2 兼容 | 启动/调用报 `NoSuchMethodError`、序列化异常 | 先在 `apm-server/pom.xml` 覆盖 Jackson 2 到 2.21.1，回归 OpenSearch 与 AgentScope；仍失败则停止内嵌 | Phase 0 结束前 |
| Harness 额外能力误开启 | 调用中出现 filesystem/shell/memory/skill/subagent 工具，或写出 `~/.agentscope`、workspace 文件，或出现未计入的额外 LLM 调用 | 固定 Phase 1 关闭项与只读 Toolkit；Phase 0/1 断言工具列表与无落盘、无额外 LLM 调用；`HarnessAgent.close()` 每请求释放；后续按阶段逐项开启并补 Token 统计 | Phase 0/1 |
| 模型端点不支持原生 tool calling/usage | 工具调用不返回、usage 为空、HTTP 400 | 调整 `OpenAIClient`/formatter 或继续使用 Legacy；不强行上线 | Phase 0 结束前 |
| 事件流/Token 统计缺失 | `ModelCallEndEvent` 不产出或漏计 | 增加 `Model` 包装层记录 `ChatResponse.getUsage()`；以真实端点对照验收 | Phase 0/1 |
| 依赖体积/许可 | fat jar 明显膨胀或存在不可接受许可证 | 记录清单；只使用 core + harness + openai 扩展，不引入 starter/可选扩展；必要时排除未使用传递依赖；仍无法接受则停止推进，不采用 sidecar | Phase 0 |
| 超时/并发 | 请求长期阻塞、线程池耗尽 | 模型调用层超时 + 外层 `maxDurationMs` + 并发限制；超时回退 Legacy | Phase 1 压测/冒烟 |
| 配置双入口不一致/优先级误用 | 页面保存的值覆盖 `application.yml` 导致 yml 修改看似无效；非法值导致引擎误切；页面/JSON/yml 字段名不一致 | 页面、`system-config.json`、`application.yml` 均经 `SystemConfigService` 校验归一化（非法值回退 `legacy` 并 warn）；`SystemConfigEnvironmentPostProcessor` 注入 `apm.ai.engine` 与 `apm.ai.agentscope.*`；UI 提示重启生效与优先级；验收覆盖页面/yml/JSON/环境变量四条路径 | Phase 1 验收 |
| 状态存储落盘/泄漏 | 默认分析写出 `.agentscope`/`~/.agentscope/state` 或 workspace 文件；`json-file` 路径配置到源码目录；`redis` 不可用阻塞分析；状态跨用户串读 | 默认 `memory` 且每请求新建；`json-file` 路径规范化/黑名单校验并加入 `.gitignore`；`redis` 复用服务端共享 Spring Data Redis，失败回退 `memory` 并 warn；严格 `(userId, sessionId)` 隔离与 `apm:agentscope:` 前缀；密码走 `SecretStore`/环境变量且脱敏 | Phase 0/1 |
| 沙箱启用/不可用导致越权或阻塞 | `docker` 配置后意外开放 shell/写文件工具，或 Docker 不可用/容器残留/挂载敏感目录；`none` 仍调用 Docker；非权限 4 阶段启用沙箱 | 沙箱仅作为 `HarnessAgent.filesystem(...)` 隔离后端，且仅权限 4（`autonomous`）生效；其他阶段配置归一化/运行时强制 `none`；Phase 1 关闭项与 6 个只读工具白名单不变；`none` 不创建 spec/不调用 Docker；`docker` 校验镜像、清理容器、不挂载敏感宿主机目录；不可用受控失败回退 Legacy 并 warn | Phase 0/1 |
| 密钥泄漏 | 日志/异常出现密钥或请求头 | 禁止输出密钥；检查 AgentScope/Harness debug/trace 日志；关闭 `enableAgentTracingLog`；`/api/config` 保持脱敏 | Phase 1 安全自查 |

**回滚策略**：

- 运维回滚：通过系统设置页或配置文件将 `apm.ai.engine` 改回 `legacy` 并重启，即回到现有 `LlmClient`/`AnalysisAgent` 路径；无需数据迁移。状态存储出问题时可将 `apm.ai.agentscope.state-store` 改回 `memory`、沙箱出问题时将 `apm.ai.agentscope.sandbox` 改回 `none` 并重启，同样即时生效且不影响 Legacy；`json-file` 数据目录可按需清理，`redis` key 可统一按 `apm:agentscope:` 前缀清理。
- 代码回滚：AgentScope 依赖只位于新建的共享模块 `apm-server-harness/pom.xml`；回退 `apm-server-harness` 及 `apm-server-ai`/`apm-server-fix` 的对接代码、移除 `apm-server/pom.xml` 的模块注册与两个调用方对共享模块的依赖即可恢复（或保留模块但移除依赖），不影响 Agent/common/protocol。
- 如 Phase 0 决策门失败或生产出现不可控问题，停止推进 AgentScope 内嵌、回退已合入代码，不继续在 `master` 累积实验代码；不采用独立 sidecar 进程方案。

---

## 六、排期建议（1 名熟悉仓库的开发者）

| 时间 | 工作 | 产出 |
| --- | --- | --- |
| 第 1–2 天 | Phase 0 依赖/HarnessAgent 只读装配/模型验证 spike | 依赖树、Harness 关闭项与无落盘断言、模型参数/事件结论、体积/许可记录、Go/No-Go 决策 |
| 第 3–5 天 | Phase 1 引擎抽象、共享模块 `apm-server-harness`（模型工厂、Harness 只读装配模板、工具 SPI、状态存储/沙箱工厂，`apm-server-ai`/`apm-server-fix` 共用）、AI 侧工具适配、Prompt | `AiEngine`/`Router`/AgentScope 核心代码可编译 |
| 第 6–7 天 | Token 统计、超时回退、配置开关（`apm.ai.engine` 与 `apm.ai.agentscope.state-store/state-store-path/redis-*/sandbox/sandbox-image`：`AiProperties` + `AgentScopeProperties` + `application.yml` + `SystemConfigService` + `SystemConfigEnvironmentPostProcessor` + `SystemSettings.vue` 页面与配置文件双入口；非法值归一化）、日志脱敏 | 端到端 `/api/ai/analyze` 可切换，页面与配置文件均生效，状态存储/沙箱选项可用 |
| 第 8–9 天 | 手工回归（OpenSearch/H2、gRPC、UI、Token/缓存、异常回退）与文档 | 验收通过，提交 PR |
| 后续 | Phase 2（2–4 人日）、Phase 3（3–5 人日） | 按阶段评审决定 |

**首个可上线里程碑**：Phase 0 通过后，仅交付 Phase 1 只读分析可选引擎（默认 `legacy`），预计 4–8 人日工作量（含回归）。
