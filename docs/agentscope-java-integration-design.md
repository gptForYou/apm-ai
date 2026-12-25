# AgentScope Java 集成到 apm-ai 的设计与评估（方案 C 实施后复评）

> 项目品牌名：`apm-ai`（技术坐标保持 `apm-*`、包名 `com.apm.*`、配置前缀 `apm.*` 不变）。
>
> 日期：2026-12-24（方案 C 第一版技术栈升级完成后的复评）
>
> 状态：前次评估基于升级前的 Spring Boot 2.7.18 + Java 11 基线曾倾向 sidecar；当前 Server 已完成 JDK 17 + Spring Boot 4.0.3 + Jackson 3 + MyBatis-Plus Boot4 升级并验证。**最终路线已确定：新建共享模块 `apm-server-harness`，在其中直接内嵌 `agentscope-harness:2.0.5` + `agentscope-core:2.0.5` + `agentscope-extensions-model-openai:2.0.5`，供 `apm-server-ai` 与 `apm-server-fix` 共同使用；不使用 `agentscope-spring-boot-starter`，不采用独立 sidecar 方案**。当前已在分支 `feat/agentscope-phase0` 完成 Phase 0 依赖/运行验证与 Phase 1 只读分析实现（默认 `apm.ai.engine=legacy`），尚未合并到 `master`；旧评估内容见文末附录。
>
> 标记约定：
> - **已确认**：来自当前仓库代码、Maven Central POM/元数据或 AgentScope 官方文档/源码的直接事实。
> - **未验证**：尚未在本项目实际编译/运行验证。

---

## 零、复评结论摘要（先看这里）

### 0.1 当前已经解决了原评估中的升级前置阻塞

原评估认为 AgentScope 2.0.5 的硬前提是 **JDK 17 + Spring Boot 4.0.x**，而旧 Server 是 Boot 2.7.18 / Java 11，因此不能内嵌。当前改造已完成：

| 项目 | 当前状态（已确认） | 证据 |
| --- | --- | --- |
| Server JDK | JDK 17 编译/运行 | `apm-server/pom.xml:18-19`、`apm-all-in-one/pom.xml:18-19` |
| Spring Boot | 4.0.3 BOM 下沉到 Server 与 All-in-One | `apm-server/pom.xml:24-28`、`apm-all-in-one/pom.xml:24-28` |
| 根 POM 与 Java 8 边界 | 根 POM 保持 Java 8；Agent / `apm-common` / `apm-protocol` / demo-app 保持 Java 8 | `pom.xml:23-25`、`demo-app/pom.xml:21` |
| JSON | Server 业务代码已迁移 Jackson 3（`tools.jackson.*`），仅保留 `com.fasterxml.jackson.annotation` 注解 | Server 源码扫描 |
| MyBatis-Plus | `mybatis-plus-spring-boot4-starter:3.5.15` + `mybatis-plus-jsqlparser` | `pom.xml:39,125-134`、`storage-spi/pom.xml:24-30` |
| 存储默认值 | 默认 `apm.storage.type=opensearch`；H2/MySQL 可切换，H2 Console 独立模块已引入 | `application.yml:23`、`storage-h2/pom.xml:29-35` |
| Boot 4 注册机制 | `SystemConfigEnvironmentPostProcessor` 已改为 `org.springframework.boot.EnvironmentPostProcessor`；`AiConfig` 已注册到 `AutoConfiguration.imports` | `apm-server-core/src/main/resources/META-INF/spring.factories`、`apm-server-ai/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` |
| 构建/启动验证 | 新增共享模块前的已验证基线：Server JDK 17（12 模块）、Agent JDK 8（16 模块）、demo-app JDK 8 构建成功；OpenSearch/H2 启动、gRPC 上报、AI 分析/查询/缓存/Token 统计、H2 Console 已验证 | 见第五章“已完成（当前改造已验证）” |

**结论变化**：现在已具备直接内嵌 AgentScope 的运行时前提；**最终方案为直接内嵌 `agentscope-harness`（不使用 starter、不采用独立 sidecar）**。若 Phase 0 决策门证明 Jackson 2 兼容/依赖体积/许可无法接受，则停止推进、不合并实验依赖，继续使用现有 Legacy 路径。

### 0.2 剩余关键风险排序（改造后）

1. **Jackson 2 版本兼容（已通过 Phase 0 真实调用验证）**
   - 当前 Server 业务代码使用 Jackson 3；OpenSearch 客户端使用 Jackson 2；AgentScope 2.0.5 的 POM 声明 Jackson 2.21.1（`jackson-databind`/`jsr310`/`yaml`）与 `jackson-annotations:2.21`，但 Boot 4.0.3 BOM 会把它们统一压到 2.20.2 / 2.20（临时 POM 的 `dependency:tree` 已确认）。
   - Phase 0 已用 Boot BOM 的 2.20.2 完成真实模型调用（`/api/ai/analyze` + `HarnessAgent` tool calling/usage 解析），未出现 `NoSuchMethodError`/序列化异常；当前**不需要**覆盖到 2.21.1。若后续新增 Harness 能力触发兼容问题，再在 `apm-server/pom.xml` 的 `dependencyManagement` 覆盖并回归 OpenSearch。
2. **依赖体积与审计（中高风险）**
   - `agentscope-core:2.0.5` 的**非可选**传递依赖包括 OkHttp 5.3.2 / Kotlin 2.2.x、MCP SDK 0.17.2、tree-sitter / tree-sitter-bash、SQLite JDBC、OpenTelemetry API/Instrumentation、json-schema-validator、commons-compress 等；`apm-all-in-one` fat jar 会增大，需要测量体积与启动时间并做许可证审计。
   - POM 中 `jedis`、`aliyun-sdk-oss`、`kubernetes-client`、`protobuf-java` 均标记 `optional=true`，**不会进入默认传递依赖**，无需为它们做排除。
   - `agentscope-harness:2.0.5` POM 直接依赖仅 `agentscope-core:2.0.5`、`jackson-dataformat-yaml:2.21.1`、`commons-compress:1.27.1`、`sqlite-jdbc:3.47.1.0`（后三者已在 core 传递依赖中）；临时依赖树实测加入 harness 后**仅新增 harness 自身 jar（约 1.0 MB）**，Apache 2.0 许可，无新增第三方坐标。
3. **模型能力与扩展参数兼容性（中风险，未验证）**
   - `OpenAIChatModel` + `GenerateOptions` 支持 `apiKey/baseUrl/endpointPath/modelName`、`temperature/maxTokens/topP/frequencyPenalty/presencePenalty/seed` 与 `additionalBodyParams`（`GenerateOptions.Builder`）；`OpenAIChatFormatter` 对 `stop` 有专门处理、未知参数落入 `extraParams`，可用于等价映射 `extraBody`。
   - 注意：`GenerateOptions` 虽有 `topK` 字段，但 OpenAI formatter 源码未把 `topK` 写入请求；`topK` 需通过 `additionalBodyParams("top_k", ...)` 传递，实际是否被当前模型端点接受需实测。当前自研 `LlmClient` 已支持这些参数（`LlmClient.java:79-101`）。
4. **Protobuf/gRPC（已降级为低风险）**
   - `pom.xml:32` 固定 `protobuf-java:3.24.4`、`pom.xml:31` 为 `grpc 1.58.0`、`apm-protocol` 由 protoc 3.24.4 生成；但 AgentScope 2.0.5 的 `protobuf-java:4.29.3` 在 `agentscope-core` 中标记为 `optional=true`。
   - 临时 POM（Boot 4.0.3 BOM + `agentscope-core` + `agentscope-extensions-model-openai` + `spring-boot-starter-web`）的 `dependency:tree` 中**没有 `protobuf-java`，也没有 gRPC 版本变化**。仅当后续启用依赖 Protobuf 的可选功能（如某些 A2A/扩展）时才需要重新评估；引入时仍需确认 Agent 模块依赖树不变。
5. **手工回归成本（中风险）**
   - 仓库仍无 `*Test.java` 自动化测试；引入 AgentScope 后需要手工回归 AI 分析/查询、Token 统计、UI 字段、降级开关和 gRPC/存储。
6. **不使用 starter、共享 harness 模块（已决策）**
   - 明确不引入 `agentscope-spring-boot-starter:2.0.5`，避免其 Boot 4.0.1 基线及与现有 `AiConfig` 的自动配置/Bean 所有权冲突。
   - 新建共享模块 `apm-server-harness`（`apm-server/apm-server-harness`，包 `com.apm.server.agentscope`，JDK 17），作为 AgentScope 依赖的唯一落点，统一内嵌 `agentscope-core:2.0.5` + `agentscope-harness:2.0.5` + `agentscope-extensions-model-openai:2.0.5`；由模块内 `AgentScopeAutoConfiguration` 手动装配模型/状态存储/沙箱/Harness 工厂与 `AgentScopeProperties`，`apm-server-ai` 与 `apm-server-fix` 显式依赖并复用，二者 POM 不直接声明 AgentScope 坐标。
   - 模块依赖方向 `core -> ai/fix -> agentscope`，共享模块不反向依赖 `core`/`ai`/`fix`，避免循环依赖；`apm-server-core` 通过现有对 `apm-server-ai`/`apm-server-fix` 的依赖传递获得该模块，`apm-all-in-one` 无需改动。
7. **状态存储与沙箱可选配置（Phase 0 已给出结论）**
   - 状态存储默认 `memory`（每请求新建 `InMemoryAgentStateStore`，无落盘）；`json-file` 使用 `JsonFileAgentStateStore(rootDirectory)`，目录可配置（默认 `./data/agentscope/state`，本地单实例，已加入 `.gitignore` 并做路径校验）；**`redis` 复用服务端共享的 Spring Data Redis（`spring.data.redis.*`）**，由共享模块内的 `AgentScopeRedisStateStore` 实现 `AgentStateStore`，key 前缀 `apm:agentscope:`、按 `(userId, sessionId)` 隔离，不引入 `agentscope-extensions-redis` 的 Jedis/Redisson/Lettuce 三套客户端；Redis 未配置/连接失败时回退 `memory` 并告警。
   - 沙箱默认 `none`（不配置 `SandboxFilesystemSpec`、不调用 Docker）；**`docker` 仅与权限 4（`ai.autonomy.stage=autonomous`）配套使用**，其他阶段在配置归一化、页面和运行时均强制 `none`。`docker` 使用 harness 内置 `DockerFilesystemSpec`/`DockerSandboxClient`（默认镜像 `ubuntu:22.04`，要求宿主机 `docker` CLI 可用），通过 `HarnessAgent.builder().filesystem(...)` 挂载。**Phase 1 只读分析仍显式关闭 filesystem/shell/web 工具；权限 4 + Docker 下 `FixPipeline` 已改为在临时副本上应用变更、在 Docker 容器内执行 `build.command`（可包含 Shell / 任意文件修改），成功后回写宿主机并提交，失败不回写；Git 写仍由 `FixPipeline` 控制。** 当前开发机无 Docker CLI，Phase 0 已验证不可用时受控失败并回退 Legacy（不静默改用本机可写文件系统）。`agentscope-extensions-sandbox:2.0.5` 是 Kubernetes/AgentRun/Daytona/E2B 聚合模块，不用于首版。

### 0.3 最终路线：在已完成升级的基础上直接内嵌

| 路线 | 评估 | 结论 |
| --- | --- | --- |
| **新建共享模块 `apm-server-harness`，内嵌 `agentscope-core` + `agentscope-harness` + `agentscope-extensions-model-openai`，`apm-server-ai` 与 `apm-server-fix` 共用，不使用 starter，不采用 sidecar** | 运行时前提已满足；保留现有 `AiProperties`、密钥优先级、阶段开关；依赖风险集中在 Jackson 2 版本与 fat jar 体积；HarnessAgent 默认开启 workspace/memory/compaction/transcript/skills/subagents/内置工具，需在 Phase 1 显式关闭 | **采纳**。先做 Phase 0 共享模块依赖与 Harness 只读装配验证，再接入只读分析（AI 侧 Phase 1、修复侧 Phase 3，均通过共享模块）；Phase 0 不通过则停止推进，不使用 sidecar 兜底 |

**核心策略不变**：
- `ai.autonomy.stage` 仍是唯一自动化总开关（`SystemConfigEnvironmentPostProcessor.java:54-115`）；新增引擎开关 `apm.ai.engine=legacy|agentscope`（默认 `legacy`）与其他 AI 配置一样，**同时支持系统设置页面修改和配置文件修改**：
  - 页面：`SystemSettings.vue` AI 配置页通过**下拉选择（`<a-select>`）**修改 `config.ai.engine`，经 `PUT /api/config` 保存到 `system-config.json`，重启生效；`/api/config` 返回该字段（非密钥）。
  - 配置文件：`application.yml` 设置 `apm.ai.engine`（默认值），也可直接编辑 `system-config.json`；系统属性/环境变量优先级最高。
  - 优先级沿用现有约定：系统属性/环境变量 > `system-config.json` > `application.yml`。`engine` 只选择只读分析实现，不能绕过阶段门禁。
- 选中 `apm.ai.engine=agentscope` 时，系统设置页联动显示（且 `application.yml` / `system-config.json` 可配置，重启生效）**状态存储**（`apm.ai.agentscope.state-store`：`memory` 默认 / `json-file` / `redis`（复用服务端共享 `spring.data.redis`））与**沙箱**（`apm.ai.agentscope.sandbox`：`none` 默认 / `docker`）两个下拉选择；切回 `legacy` 时隐藏且不生效（保留已保存值），非法值归一化为安全默认并 warn。
- 状态存储/沙箱仅作为 Harness 的后端选项，不改变只读工具白名单、阶段门禁与 Java 8 Agent 边界；默认 `memory` + `none` 保证无落盘、无 Docker 依赖。
- 保留现有 `LlmClient` + `AnalysisAgent` 作为降级实现；AgentScope 接入通过 `AiEngine` 抽象逐步替换，失败可回退。
- 密钥继续以 `system-config.secrets.json`（AES-GCM）+ 环境变量（`DASHSCOPE_API_KEY`、`APM_FIX_GIT_TOKEN`）为唯一来源，不引入 `ModelRegistry` 环境变量自动发现，避免破坏“环境变量/系统属性 > system-config.json > application.yml”的优先级（`SystemConfigService.java:35-36,498-503,637`）。
- `apm.fix` 执行链仍是 `FixPipeline`；AgentScope 只负责生成提案/代码检索，不允许直接执行 shell 或推送。

### 0.4 改造后剩余工作量估算（1 名熟悉本仓库的开发者）

| 阶段 | 内容 | 估算 | 说明 |
| --- | --- | --- | --- |
| Phase 0 | 依赖验证 spike：新建共享模块 `apm-server-harness` 并接入 `ai`/`fix` 依赖、`dependency:tree`、Jackson 2.20.2/2.21.1 兼容、Agent 模块不受影响、fat jar 体积、模型 tool calling/usage/参数实测；状态存储/沙箱后端（`memory`/`json-file`，以及 `redis` 三套客户端依赖核对；`none`/`docker`）结论 | **1–2 人日** | 可在独立分支做，不改变默认行为（`apm.ai.engine=legacy`）；`redis`/`docker` 结论决定首版可选项 |
| Phase 1 | 只读分析内嵌：`AiEngine` 抽象、`AgentScopeEngine`、共享模块 `HarnessAgent` 只读装配（关闭附加能力）、只读工具适配、Token 映射、缓存与失败降级；`apm.ai.engine` 与 `apm.ai.agentscope.state-store`/`sandbox` 等双入口配置（页面下拉 + 配置文件）；`ai` 与 `fix` 均完成对共享模块的依赖接入（`fix` 行为暂不变） | **2–4 人日** + 回归 **1–2 人日** | 建议先上线的最小范围；保留 Legacy 回退；默认 memory + none |
| Phase 2 | 对话查询与会话状态（复用 Phase 1 的 `AgentStateStore` 配置支持跨轮会话恢复，补齐 `redis` 共享实现的清理/隔离策略） | 2–4 人日 | 注意用户/会话隔离，禁止 GLOBAL 共享 |
| Phase 3 | 修复 Agent（提案生成，仍走 `FixPipeline`；可选 `docker` 沙箱/只读 workspace 增强） | 3–5 人日 | 受 `ai.autonomy.stage` 门禁约束，不开放 shell/Git 写 |
| Phase 4 | 生产加固（状态持久化、可观测性、Durable、审计等） | 另计 | 视运行需求决定 |

> 说明：原方案 C 的“技术栈升级（8–15 人日）”已完成，不再重复计入。上表是**升级后引入 AgentScope 业务接入**的剩余估算；Phase 0–1 最小只读能力约 **4–8 人日**。`protobuf-java` 已在 `agentscope-core` POM 中确认 `optional=true`，默认依赖树不含 Protobuf 4，不再预留 gRPC/protoc 升级工时。仓库无自动化测试，回归成本不可忽略。

---

## 一、当前 APM 现状与集成点（改造后）

### 1.1 构建与运行基线

| 位置 | 当前事实（已确认） |
| --- | --- |
| `pom.xml:15-19` | 根 reactor：`apm-protocol`、`apm-common`、`apm-agent`、`apm-server`、`apm-all-in-one` |
| `pom.xml:23-25` | 根 `java.version=1.8`、`maven.compiler.source/target=1.8`，供 `apm-common` / `apm-protocol` / Agent / demo-app 使用 |
| `pom.xml:30-32` | `spring-boot.version=4.0.3`、`grpc.version=1.58.0`、`protobuf.version=3.24.4` |
| `pom.xml:39` | `mybatis-plus.version=3.5.15` |
| `pom.xml:125-148` | 依赖管理使用 `mybatis-plus-spring-boot4-starter` / `mybatis-plus-jsqlparser`，并固定 `protobuf-java` 为 `${protobuf.version}` |
| `apm-server/pom.xml:18-28` | Server 模块编译目标 Java 17，导入 Spring Boot 4.0.3 BOM；模块包含 `storage-spi`、`storage-h2`、`storage-mysql`、`storage-opensearch`、`apm-server-core`、`apm-server-ai`、`apm-server-fix` |
| `apm-all-in-one/pom.xml:18-28` | All-in-One 编译目标 Java 17，导入 Boot 4.0.3 BOM，依赖 `apm-server-core` 并由 Boot Maven Plugin repackage |
| `apm-agent/pom.xml:33-38` | Agent 显式使用 SLF4J `1.7.36`（Java 8 兼容）；日志实现由 `apm-agent-all` shade 重定位 |
| `apm-server/apm-server-storage/storage-opensearch/pom.xml` | OpenSearch Java Client 2.10.0 + `jakarta.json-api:2.1.3` + `parsson:1.1.6`；默认纳入 Server reactor |
| `apm-server/apm-server-storage/storage-h2/pom.xml:29-35` | 引入 `spring-boot-h2console`，支持 `/h2-console` |
| `start-server.cmd` | JDK 17 启动 `apm-all-in-one/target/apm-all-in-one-1.0.0-SNAPSHOT.jar` |
| `start-demo-app.cmd` | Java 8 挂载 Agent 启动 demo-app |

**边界（必须保持）**：`apm-protocol`、`apm-common`、`apm-agent`、`demo-app` 必须保持 Java 8 字节码/运行兼容；Server 模块为 Java 17。**新增共享模块 `apm-server/apm-server-harness`（artifactId `apm-server-harness`，包 `com.apm.server.agentscope`，JDK 17）作为 AgentScope/Harness 的唯一封装与依赖承载模块**；`apm-server-ai` 与 `apm-server-fix` 均显式依赖 `apm-server-harness` 并通过它使用 Harness（二者 POM 不直接声明 AgentScope 坐标），`apm-server-core` 通过现有对 `apm-server-ai`/`apm-server-fix` 的依赖传递获得该模块，`apm-all-in-one` 无需改动。模块依赖方向 `core -> ai/fix -> agentscope`，`apm-server-harness` 不反向依赖 `core`/`ai`/`fix`，避免循环依赖；AgentScope 依赖不得加入根 `<dependencies>`、`apm-common`、`apm-protocol` 或任何 Java 8 模块，避免污染 Agent 的 Java 8 classpath。

### 1.2 AI 模块现状（集成 AgentScope 的落点）

- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/LlmClient.java`
  - 自研 OpenAI 兼容 HTTP 客户端（`java.net.http.HttpClient`），支持 `top_p/top_k/frequency_penalty/presence_penalty/stop/seed/extraBody` 等扩展参数（`LlmClient.java:79-101`），`chatWithUsage(...)` 返回 `ChatResult` 与 `TokenUsage`。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/agent/AnalysisAgent.java`
  - 自研多轮只读分析 Agent，文本 JSON 协议模拟工具调用（`AnalysisAgent.java:37-176`）；步数与单轮工具调用上限由 `ApSettings` 控制（`maxSteps`、`maxToolCallsPerStep`、`maxToolResultChars`），工具来自 `ReadOnlyTools`（`AnalysisAgent.java:67-80`）。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/LogAnalyzer.java`
  - 异常日志聚合分析入口、结果缓存、Token 记录。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/ConversationQueryEngine.java`
  - 对话查询引擎，带缓存与 Token 记录。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/AiTokenUsageService.java`
  - 内存 Token 统计（最多 500 条明细 + 聚合），按 `analysis`/`query`/`fix` 记录，缓存命中记 0 Token 且 `cacheHit=true`（`AiTokenUsageService.java:53-91`）。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/AiController.java`
  - `/api/ai/analyze`、`/api/ai/query`、`/api/ai/test`、`/api/ai/token-stats`（`AiController.java:21-132`）。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/AiConfig.java`
  - 当前 `@AutoConfiguration`（`AiConfig.java:16-19`），在 `apm.ai.enabled=true` 时装配 `LlmClient`、`AiResultCache`、`AiTokenUsageService`、`AnalysisAgent`、`LogAnalyzer`、`ConversationQueryEngine`；通过 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 注册。
- `apm-server/apm-server-fix/src/main/java/com/apm/server/fix/CodeAgentService.java`
  - 单次 LLM 生成修复补丁提案，调用 `LlmClient.chatWithUsage` 并记录 `fix` Token（`CodeAgentService.java:122-125`）。
  - 修复侧与 `apm-server-ai` 共用新建的 `apm-server-harness`（Phase 0 建模块、`apm-server-fix/pom.xml` 显式依赖）：Phase 1 保持现有执行/提案路径不变，Phase 3 通过共享模块的模型工厂、`HarnessAgent` 装配与工具 SPI 接入只读代码检索/提案增强，仍只产出 `FixProposal` 交由 `FixPipeline` 执行。
- `apm-server/apm-server-fix/src/main/java/com/apm/server/fix/FixController.java`
  - `@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true")`（`FixController.java:24`）；在 `auto-fix`/`autonomous` 阶段自动提交修复流水线（`FixController.java:133-146,287-290`）。
- `apm-server/apm-server-fix/src/main/java/com/apm/server/fix/FixPipeline.java`
  - 分支创建、补丁应用（路径越界校验、唯一匹配）、编译门禁、commit/push。

### 1.3 配置、密钥与阶段控制

- `SystemConfigEnvironmentPostProcessor`（`apm-server/apm-server-core/src/main/java/com/apm/server/config/SystemConfigEnvironmentPostProcessor.java:28-140`）在启动早期把 `system-config.json` 注入 Spring Environment，并按 `ai.autonomy.stage` 同步：
  - `apm.ai.enabled`（`off` 以外为 true）
  - `apm.ai.analysis.agent.enabled`（同上）
  - `apm.fix.enabled`（`confirm-fix` / `auto-fix` / `autonomous` 为 true）
- 阶段：`off` / `readonly` / `confirm-fix` / `auto-fix` / `autonomous`（`SystemConfigService.java:322-332`）；当前默认 `apm.fix.enabled=false`（`application.yml:87`），修复接口未启用。
- 密钥：`ai.apiKey` / `fix.token` 通过 `SecretStore` 以 AES-256-GCM 加密保存到 `system-config.secrets.json` + `system-config.secrets.key`（`SecretStore.java:31-110`）；环境变量 `DASHSCOPE_API_KEY` / `APM_FIX_GIT_TOKEN` 优先级更高（`SystemConfigService.java:498-503,637`）。
- 配置双入口：所有 `apm.ai.*` 配置（含新增 `apm.ai.engine`）都必须同时支持**系统设置页面修改**与**配置文件修改**：
  - 页面：`SystemSettings.vue`（默认配置 `SystemSettings.vue:1051-1076`、加载 `1124-1146`、保存 `1158-1186`）→ `PUT /api/config` → `SystemConfigService.updateConfig/updateAll`（`SystemConfigService.java:521-564`）→ `system-config.json`，重启后生效。
  - 配置文件：`application.yml`（`apm.ai.*` 默认值，`application.yml:49-81`）；也可直接编辑 `system-config.json`（与页面保存同一文件、同一结构）。
  - 启动加载：`SystemConfigEnvironmentPostProcessor`（`SystemConfigEnvironmentPostProcessor.java:51-95`）把 `system-config.json` 的 `ai.*` 映射为 `apm.ai.*` 注入 Environment；`SystemConfigService`（`SystemConfigService.java:46-98,183-221`）提供 `@Value` 默认值、缺失字段补齐（如 `ensureAiLlmFields`/`ensureAiAutonomy`，新字段需加同类迁移）与校验归一化（`normalizeLlmParams` 等，`400-459`）。
  - 优先级：系统属性/环境变量 > `system-config.json` > `application.yml`；页面保存的值写入 `system-config.json`，会覆盖 `application.yml` 同名项。非法值、缺失字段需归一化到安全默认值并记录告警。
- `agentscope` 专属配置（`apm.ai.agentscope.*`，仅 `apm.ai.engine=agentscope` 时生效，**同样支持系统设置页与配置文件双入口**，重启生效）：
  - 该配置绑定类 `AgentScopeProperties`（`@ConfigurationProperties(prefix = "apm.ai.agentscope")`）位于共享模块 `apm-server-harness`，由模块内 `AgentScopeAutoConfiguration` 注册并注入 `AgentScopeHarnessFactory`/`AgentScopeStateStoreFactory`/`AgentScopeSandboxFactory`/`AgentScopeModelFactory`；`SystemConfigService` 与 `SystemConfigEnvironmentPostProcessor` 仍在 `apm-server-core` 负责页面与配置文件的读取、补齐、归一化与写入。
  - `apm.ai.agentscope.state-store`：`memory`（默认，每请求新建 `InMemoryAgentStateStore`，无落盘）/ `json-file`（`JsonFileAgentStateStore`，写 `state-store-path`）/ `redis`（复用服务端共享 `spring.data.redis`，由 `AgentScopeRedisStateStore` 写入 `apm:agentscope:` key；不可用时回退 `memory`）。
  - `apm.ai.agentscope.state-store-path`：`json-file` 根目录，默认 `./data/agentscope/state`；规范化绝对路径、禁止仓库源码目录/系统敏感目录，默认目录加入 `.gitignore`。
  - `apm.ai.agentscope.redis-host`（留空使用 `spring.data.redis.host`）、`redis-port`（0 使用共享端口）、`redis-database`（0 使用共享库）、`redis-password`（留空使用 `spring.data.redis.password`；也可来自 `SecretStore` key `ai.agentscope.redisPassword` 或环境变量 `APM_AGENTSCOPE_REDIS_PASSWORD`，不写 `system-config.json` 明文，GET 返回脱敏值）；key 前缀 `apm:agentscope:`、按 `(userId, sessionId)` 隔离。
  - `apm.ai.agentscope.sandbox`：`none`（默认，不创建 sandbox spec、不调用 Docker）/ `docker`（`DockerFilesystemSpec`，仅权限 4 可用；Phase 1 只读分析不开放 shell/写工具，Phase 3 修复扩展操作在 Docker 沙箱内执行）。
  - `apm.ai.agentscope.sandbox-image`：Docker 镜像，默认 `ubuntu:22.04`。
  - 页面：`SystemSettings.vue` 在 `config.ai.engine === 'agentscope'` 时联动显示“状态存储”“沙箱”两个 `<a-select>`；`json-file` 显示目录输入，`redis` 显示 host/port/database/密码（脱敏显示），`docker` 显示镜像输入；切回 `legacy` 隐藏且不生效但保留值；`redis` 显示 host/port/database/密码（脱敏显示，留空/0 使用共享 `spring.data.redis`）。
  - 归一化：非法 `state-store` 回退 `memory`、非法 `sandbox` 回退 `none`、redis port 0–65535、database ≥0、路径/镜像非空并回退默认；Redis 不可用时由状态存储工厂回退 `memory`；均记录不含密钥的 warn。`SystemConfigService` 需增加 `@Value` 默认值、`buildAiSection()` 写入嵌套 `ai.agentscope` 对象、`ensureAiAgentscopeFields()` 补齐旧 `system-config.json`，并在 `init()`/`updateConfig()`/`updateAll()` 归一化；`SystemConfigEnvironmentPostProcessor` 映射全部非密钥字段为 `apm.ai.agentscope.*`（密码不从 JSON 读取），非空的 redis host/port/database 覆盖 `spring.data.redis.*`。
  - 后续 Phase 2/3 新增任何配置项必须同步 `AiProperties`/`AgentScopeProperties`（按归属模块）、`application.yml`、`SystemConfigService`、`SystemConfigEnvironmentPostProcessor`、`SystemSettings.vue` 与本设计文档，不得只做单一入口。
- `system-config.json`、`*.secrets.json`、`*.secrets.key` 已在 `.gitignore` 中忽略；禁止提交任何密钥。
- 当前仓库未包含本地运行配置（`system-config.json` 为本地忽略文件），因此文档不再记录具体端点/模型值；测试应使用当前系统设置或环境变量注入的 OpenAI 兼容端点和模型。

### 1.4 已完成并验证的 Boot 4 迁移（不需要重复做）

- `javax.annotation.*` → `jakarta.annotation.*`（Server 相关 5 个文件）。
- `SystemConfigEnvironmentPostProcessor` 接口包名与 `spring.factories` key 已迁移到 Boot 4。
- `AiConfig` 已从旧 `spring.factories` 自动配置迁移到 `AutoConfiguration.imports`。
- Server 业务代码 Jackson 3 迁移（14 个文件），保留 `com.fasterxml.jackson.annotation.JsonIgnore`；`TokenUsage.java:3` 仅此注解。
- 已回归：Server JDK 17 构建/启动、OpenSearch 默认存储、H2 模式、gRPC 上报、Redis、拓扑/指标/日志查询、AI 分析与 Token 统计、`/h2-console/`。
- 未回归项：MySQL 存储、修复链路（阶段未启用）、系统配置 PUT 保存并重启生效、浏览器 UI 全页面人工走查。

---

## 二、AgentScope Java 2.0.5 关键事实（已确认，沿用升级前 Maven Central 核对）

> 以下 AgentScope 版本与依赖事实沿用升级前的 POM/元数据核对结果，本轮未重新抓取 Maven Central；当前仓库版本以第一章和 POM 为准。

### 2.1 运行要求与模块

- **JDK 17+**、Maven 3.9+（官方文档）。
- 模块：
  - `io.agentscope:agentscope-core:2.0.5`
  - `io.agentscope:agentscope-harness:2.0.5`（工作区、记忆、压缩、子 Agent、沙箱、计划模式、MCP）
  - `io.agentscope:agentscope-spring-boot-starter:2.0.5`
  - `io.agentscope:agentscope-extensions-model-openai:2.0.5`
  - 扩展：`agentscope-extensions-redis`、`agentscope-extensions-mysql`、`agentscope-extensions-sandbox`、`agentscope-durable*` 等
  - 本项目**只由共享模块 `apm-server-harness` 引入 `agentscope-core` + `agentscope-harness` + `agentscope-extensions-model-openai`**（`agentscope-extensions-redis` 不引入；redis 使用服务端共享 Spring Data Redis），不引入 starter 或其他扩展。

### 2.2 核心依赖与当前 APM 的关系

| 依赖 | AgentScope 2.0.5 声明版本 | 当前 APM 状态与风险 |
| --- | --- | --- |
| `io.projectreactor:reactor-core` | 3.8.2 | Boot 4.0.3 管理 3.8.3，patch 兼容；以 Boot BOM 为准 |
| `com.fasterxml.jackson.core:jackson-databind` / annotations / jsr310 / yaml | 2.21.1 / 2.21 等 | Boot 4.0.3 BOM 会统一解析到 2.20.2 / 2.20（临时依赖树已确认）；先验证 2.20.2 运行兼容，必要时在 Server POM 覆盖到 2.21.1 并回归 OpenSearch（Jackson 2）与 Jackson 3 业务代码 |
| `org.slf4j:slf4j-api` | 2.0.17 | Boot 4.0.3 管理 2.0.17；Agent 仍独立固定 1.7.36，二者不共 classpath |
| `org.yaml:snakeyaml` | 2.6 | Boot 4.0.3 BOM 解析到 2.5；低风险，实测配置加载，必要时覆盖 2.6 |
| `com.google.protobuf:protobuf-java` | **4.29.3（optional=true）** | **不进入默认传递依赖**；临时依赖树未出现 `protobuf-java`，与当前 gRPC 1.58.0 / protobuf 3.24.4 无冲突（仅在使用依赖 Protobuf 的可选功能时再评估） |
| `com.squareup.okhttp3:okhttp` / `okhttp-jvm` | 5.3.2 | 带入 Kotlin 运行时；当前 Server 无冲突，但增大 fat jar |
| `io.modelcontextprotocol.sdk:mcp` | 0.17.2 | 体积/许可/依赖需检查 |
| `org.xerial:sqlite-jdbc` | 3.47.1.0（Boot BOM 解析到 3.50.3.0） | 额外本地库依赖；不影响现有存储接口 |
| `redis.clients:jedis` | 7.4.1（optional=true） | 不进入默认依赖树；与 demo-app 无关 |
| `com.aliyun.oss:aliyun-sdk-oss` | 3.18.5（optional=true） | 不进入默认依赖树，无需为该路径排除 |
| `io.fabric8:kubernetes-client` | 7.8.0（optional=true） | 不进入默认依赖树，无需为该路径排除 |
| `io.opentelemetry:opentelemetry-api` | 1.61.0（Boot BOM 解析到 1.55.0） | 低风险；注意版本对齐与启动冒烟 |
| `com.networknt:json-schema-validator` | 2.0.0 | 工具 schema 校验 |
| `com.github.victools:jsonschema-generator` / `-module-jackson` | 4.38.0 | 工具 schema 生成 |
| `io.github.bonede:tree-sitter` / `tree-sitter-bash` | 0.24.4 / 0.23.3 | Harness/代码分析用 |
| `org.apache.commons:commons-compress` | 1.27.1 | 解压/归档 |

`agentscope-spring-boot-starter:2.0.5` 直接依赖：

- `io.agentscope:agentscope-core:2.0.5`
- `org.springframework.boot:spring-boot-autoconfigure:4.0.1`
- `org.springframework.boot:spring-boot-configuration-processor:4.0.1`

`agentscope-extensions-model-openai:2.0.5` 关键依赖：`agentscope-core:2.0.5`、`jackson-databind:2.21.1`、`reactor-core:3.8.2`。

`agentscope-harness:2.0.5` 关键依赖（2026-12-24 核对 POM）：`agentscope-core:2.0.5`、`jackson-dataformat-yaml:2.21.1`、`commons-compress:1.27.1`、`sqlite-jdbc:3.47.1.0`（Boot BOM 下分别解析为 Jackson 2.20.2 / sqlite-jdbc 3.50.3.0）；Apache 2.0。临时依赖树中加入 harness 仅新增 `agentscope-harness:2.0.5` 自身 jar（约 1.0 MB），不引入新的第三方坐标。

`agentscope-extensions-redis:2.0.5` POM（2026-12-24 核对）：Apache 2.0；`agentscope-core`/`agentscope-harness` 为 provided，`redis.clients:jedis:7.4.1`、`org.redisson:redisson:4.2.0`、`io.lettuce:lettuce-core:6.4.2.RELEASE` 为 compile 依赖；Boot 4.0.3 BOM 实际仲裁为 `jedis:7.0.0`、`redisson:4.2.0`、`lettuce-core:6.8.2.RELEASE`（含 Netty 4.2.10 系列），因此不引入该扩展；redis 状态存储由共享模块自定义 `AgentScopeRedisStateStore` 复用服务端共享 Spring Data Redis。`agentscope-extensions-sandbox:2.0.5` 是 K8s/AgentRun/Daytona/E2B 的 pom 聚合模块，不用于首版。

### 2.3 Agent 能力要点（与集成设计相关）

- **无状态引擎**：Agent 实例持有不可变配置，每个会话状态通过 `AgentStateStore` 按 `(userId, sessionId)` 存取；同会话串行、不同会话并行。
- **HarnessAgent（`io.agentscope.harness.agent.HarnessAgent`）**：
  - 用户态 Harness API，包装内部 `ReActAgent`，提供 workspace 上下文（AGENTS.md/MEMORY.md/KNOWLEDGE.md）、文件系统/沙箱抽象、memory flush/consolidation、compaction、transcript、skills、subagents、plan mode、MCP/tools.json。
  - `HarnessAgent.builder()` 支持 `name/description/sysPrompt/model/toolkit/maxIters/generateOptions/modelExecutionConfig/toolExecutionConfig/stateStore/workspace` 等；`streamEvents(List<Msg>, RuntimeContext)` 委托 `ReActAgent`，支持 `AgentEvent` 事件流采集 Token 与最终结果。
  - **默认开启项**（Phase 1 必须显式关闭）：默认 workspace `${user.dir}/.agentscope/workspace`、默认 `JsonFileAgentStateStore`（`~/.agentscope/state/<agentId>/`）、memory tools + flush/consolidation hooks、compaction、tool result eviction、transcript、workspace context/AGENTS.md 注入、at-path expansion、filesystem/shell/web 工具、subagents、tools.json、skills。
  - **Phase 1 只读关闭项**：`.disableFilesystemTools()`、`.disableShellTool()`、`.disableWebTools()`、`.disableMemoryTools()`、`.disableMemoryHooks()`、`.disableCompaction()`、`.disableToolResultEviction()`、`.disableTranscript()`、`.disableWorkspaceContext()`、`.disableAtPathExpansion()`、`.disableSubagents()`、`.disableToolsConfig()`、`.disableDefaultWorkspaceSkills()`、`.disableDynamicSkills()`、`.skillsEnabled(false)`、`.enableAgentTracingLog(false)`；并显式传入按配置构造的 `AgentStateStore`（默认每请求新建 `InMemoryAgentStateStore`），避免默认 `JsonFileAgentStateStore` 落盘。注意 `disableSessionPersistence()` 自 2.0 起为 no-op（会话持久化由 `ReActAgent` 自身管理），不能依赖它阻止默认 `JsonFileAgentStateStore` 落盘。
  - `HarnessAgent implements AutoCloseable`，每次分析请求构造/关闭；默认 `memory` 保证每次分析无跨请求状态泄漏。
- **状态存储（`apm.ai.agentscope.state-store`，页面 + 配置文件可配，仅 `agentscope` 引擎生效）**：
  - `memory`（默认）：`InMemoryAgentStateStore`，每请求新建，不落盘。
  - `json-file`：`JsonFileAgentStateStore(Path rootDirectory)`，目录由 `apm.ai.agentscope.state-store-path` 指定（默认 `./data/agentscope/state`），仅写该目录，不写 `~/.agentscope/state`；本地单实例，需加入 `.gitignore` 与清理策略；路径校验失败回退 `memory` 并 warn。
  - `redis`（复用服务端共享 `spring.data.redis`）：共享模块内 `AgentScopeRedisStateStore` 基于 `StringRedisTemplate` 实现 `AgentStateStore`，key 前缀 `apm:agentscope:`、按 `(userId, sessionId)` 隔离；不引入 `agentscope-extensions-redis`（其 Jedis/Redisson/Lettuce 三套客户端依赖树仍记录在案，仅作备选评估）；Redis 不可用/初始化失败回退 `memory` 并 warn。
  - 其他存储后端（`MysqlAgentStateStore`、`OssAgentStateStore` 等）不引入；`DistributedStore` 统一注入 state store / base store / snapshot / execution guard。
- **沙箱（`apm.ai.agentscope.sandbox`，页面 + 配置文件可配，仅 `agentscope` 引擎生效）**：
  - `none`（默认）：不配置 `SandboxFilesystemSpec`，不创建容器、不调用 Docker。
  - `docker`：harness 内置 `io.agentscope.harness.agent.sandbox.impl.docker.DockerFilesystemSpec` / `DockerSandboxClient` / `DockerSandboxClientOptions`（默认镜像 `ubuntu:22.04`，镜像由 `apm.ai.agentscope.sandbox-image` 配置，通过宿主机 `docker` CLI 运行，须 PATH 可用），经 `HarnessAgent.builder().filesystem(SandboxFilesystemSpec)` 挂载；仅作为文件系统/工作区隔离后端，不改变 `disableShellTool()`/`disableFilesystemTools()` 等只读关闭项，不开放 shell/文件写/Git 写；不可用或启动失败时受控失败回退 Legacy（不静默切换本机文件系统）。`agentscope-extensions-sandbox:2.0.5` 为 K8s/AgentRun/Daytona/E2B 聚合，不引入。
- **工具**：`AgentTool` / `ToolBase`（`name`、`description`、JSON Schema 参数、`Mono<ToolResultBlock> callAsync`、`isReadOnly`、`isConcurrencySafe`、`checkPermissions`）或 `@Tool` 注解；`Toolkit` 支持 MCP。
- **模型与 Token**：
  - `ChatResponse.getUsage()` 返回 `io.agentscope.core.model.ChatUsage`，字段：`inputTokens`、`outputTokens`、`cachedTokens`、`cacheCreationTokens`、`reasoningTokens`、`toolUsePromptTokens`、`time`；`getTotalTokens()` 为计算属性（`inputTokens + outputTokens`）。
  - 每次模型调用可通过 `ModelCallEndEvent.getUsage()` 监听采集（`ReActAgent.streamEvents(...)` 事件流），多轮 ReAct 需要累加；`AgentResultEvent.getResult()` 可取最终 `Msg`。
- **Harness 记忆/压缩**：Flush、Consolidation、Compaction 会产生额外 LLM 调用，Flush/offload 默认异步；Phase 1 不启用这些能力，若后续启用必须纳入 Token 统计或显式关闭。
- **模型扩展**：OpenAI 兼容端点使用 `agentscope-extensions-model-openai` 的 `OpenAIChatModel.builder().apiKey(...).modelName(...).baseUrl(...).endpointPath(...).generateOptions(...)`；`OpenAIClient` 会根据 `baseUrl` + `endpointPath` 拼接 URL，并在 `baseUrl` 以 `/vN` 结尾时自动避免重复 `/v1`。
  - 参数映射：`GenerateOptions.Builder` 支持 `temperature/maxTokens/topP/frequencyPenalty/presencePenalty/topK/seed/additionalBodyParams`；OpenAI formatter 实际应用 `topP/frequencyPenalty/presencePenalty/seed`，`stop` 通过 `additionalBodyParams("stop", List)` 设置，`extraBody` 的其他键经 `additionalBodyParams` 透传到 `extraParams`；`topK` 未被 OpenAIChatFormatter 直接应用，需用 `additionalBodyParams("top_k", value)` 传递并实测端点兼容性。

---

## 三、兼容性评估（按当前基线重写）

### 3.1 已消除的旧阻塞

- 原评估第 4.1 节的 Boot 2.7 / Java 11 / Jackson 2 默认 / SLF4J 1.7 / Logback 1.2 冲突已通过 Server 技术栈升级解决。
- 原方案 B（仅升 JDK 17）已作为方案 C 的第一步完成，不再作为独立路线。
- 原 `EnvironmentPostProcessor` / `AutoConfiguration.imports` / H2 Console 迁移工作已完成并验证。
- 原 `storage-opensearch` 需要 `-Dapm.opensearch` profile 隔离的问题已解决，现为默认 Server 模块且默认存储为 OpenSearch。

### 3.2 剩余兼容性矩阵

| 组件 | 当前 APM | AgentScope 2.0.5 需求 | 状态/风险 | 建议动作 |
| --- | --- | --- | --- | --- |
| JDK | Server 17；Agent/common/protocol 8 | 17+ | **兼容**（仅 Server 侧共享模块引入） | 禁止依赖流入 Java 8 模块；用 `dependency:tree` 检查 Agent 不受影响 |
| Spring Boot | 4.0.3 | core 不强制 Boot（starter 基于 4.0.1，本项目不使用 starter） | **兼容** | 在共享模块 `apm-server-harness` 内嵌 `agentscope-core` + `agentscope-harness` + `agentscope-extensions-model-openai`，`AgentScopeAutoConfiguration` 手动装配 Bean，`AiConfig`/`FixConfig` 复用；不引入 `agentscope-spring-boot-starter` |
| Spring Framework | 7.0.5（Boot BOM） | 未锁定（Boot 4.0.1 基线） | 低风险 | 由 Boot 4.0.3 BOM 统一管理 |
| Jackson 3 | 3.0.4（Boot BOM），Server 业务代码使用 | AgentScope 不使用 | 兼容 | 新业务/接口继续 Jackson 3，不把 Jackson 2 类型暴露到 Controller DTO |
| Jackson 2 | Boot BOM 2.20.2 / 2.20（OpenSearch 使用） | 2.21.1 / 2.21 | **已通过真实调用验证** | Phase 0 在 2.20.2 下完成 `HarnessAgent` tool calling/usage 解析，无 `NoSuchMethodError`；暂不覆盖，后续异常再评估 2.21.1 并回归 OpenSearch |
| Reactor | 3.8.3（Boot BOM） | 3.8.2 | 兼容（patch） | 以 Boot BOM 为准；Phase 0 运行正常 |
| SnakeYAML | 2.5（Boot BOM） | 2.6 | 低风险 | Phase 0 启动与配置解析正常，暂不覆盖 |
| SLF4J/Logback | Server 使用 Boot BOM（2.0.17 / 1.5.32）；Agent 独立 1.7.36 / 1.2.12 | 2.0.17 | **兼容**（模块隔离） | 不要修改 Agent 的 SLF4J/Logback 锁定版本 |
| MyBatis-Plus | 3.5.15 Boot4 starter | 无直接依赖 | 兼容 | 保持现状，避免贸然升级到面向 Boot 4.1 的 3.5.18/3.5.19 |
| OpenSearch | 2.10.0 + Jakarta JSON + Jackson 2 | AgentScope 也带 Jackson 2 | 兼容（Phase 0 启动/查询正常） | Jackson 2 版本确定后继续回归 OpenSearch 默认存储 |
| Protobuf / gRPC | protobuf 3.24.4、gRPC 1.58.0、protoc 3.24.4（Agent 也依赖） | protobuf 4.29.3（**optional=true**） | **低风险**（实际依赖树无 protobuf-java） | 引入后确认 Agent 依赖树不变；仅当启用依赖 Protobuf 的可选功能时再评估版本隔离 |
| H2 / MySQL | H2 2.2.224、MySQL connector 8.0.33 | 无直接依赖 | 兼容 | 本轮重点回归 AI/存储；MySQL 仍需后续回归 |
| 浏览器/UI | Vue 3 静态资源 | 无直接依赖 | 兼容 | 保持 `/api/ai/*` 响应结构，前端仅新增引擎/状态存储/沙箱配置项 |
| 运行形态 | 单进程 `apm-all-in-one` | 直接内嵌共享模块（不采用 sidecar） | fat jar 增大（实测约 103.6 MB，含共享 Redis starter，较仅 core/harness 增加约 10 MB） | Phase 0 已记录当前体积；许可证以 Apache 2.0 为主，后续可排除未使用传递依赖 |

### 3.3 Protobuf/gRPC 冲突评估（已核实，低风险）

- `agentscope-core:2.0.5` POM 中 `protobuf-java:4.29.3` 为 `optional=true`，Maven 默认不会传递给 `apm-server-harness` 及其下游 `apm-server-ai`/`apm-server-fix`；`agentscope-harness:2.0.5` POM 也不依赖 Protobuf。临时 POM（Boot 4.0.3 BOM + core + harness + openai 扩展）`dependency:tree` 未出现 `protobuf-java`，也未改变 gRPC 1.58.0 / protobuf 3.24.4 版本。
- 因此**不需要**在 Phase 0 预留 gRPC/protoc 升级，也无需用 exclusion 处理 Protobuf。
- 仅当后续启用依赖 Protobuf 的可选能力（例如某些 A2A 扩展、`agentscope-harness` 的可选组件）时，才需要重新检查依赖树；届时优先在 `apm-server-harness` 做排除/隔离，避免升级共享 `apm-protocol` 栈影响 Agent 的 Java 8 兼容。
- 若出现无法隔离的依赖冲突，则在 `apm-server-harness` 内排除/隔离或停止推进，不采用独立 sidecar 方案；当前无证据表明需要依赖隔离。

### 3.4 Jackson 2/3 共存的约束

- Server 业务代码（Controller、Config、Storage SPI、Agent 业务）统一使用 Jackson 3：`tools.jackson.databind.*`、`tools.jackson.core.type.TypeReference`；注解仍为 `com.fasterxml.jackson.annotation.JsonIgnore`。
- OpenSearch 客户端和 AgentScope 内部使用 Jackson 2（`com.fasterxml.jackson.*`）。两套包名不同可以共存，但需要注意：
  - 不要把 AgentScope 的 Jackson 2 `JsonNode` / `ObjectMapper` 泄漏到 Controller/DTO；在 `AgentScopeEngine` 内部转换为现有 DTO（`TokenUsage`、`AiAnalysisResponse` 等）。
  - 不要主动把 Jackson 2 版本写进根 POM；先在 `apm-server/pom.xml` 的子依赖树里验证 Boot BOM 的 2.20.2 是否满足 AgentScope 2.0.5；若运行期报 `NoSuchMethodError`/缺方法，再在 `apm-server/pom.xml` 的 `dependencyManagement` 覆盖 Jackson 2 到 2.21.1 并回归 OpenSearch 与 AgentScope 两条链路。
  - 避免在根 POM 引入 Jackson 2 管理影响其它模块（Agent/common 等）。

---

## 四、最终方案：直接内嵌 agentscope-harness 设计（原方案 C-1）

### 4.1 目标架构（当前改造后）

```
┌────────────── apm-server（JDK 17 / Spring Boot 4.0.3）──────────────┐
│  AiController / FixController / SystemConfigController                 │
│        │                                                               │
│        ├─ AiEngine（新增接口，apm.ai.engine=legacy|agentscope）         │
│        │      ├─ LegacyAiEngine（保留 LlmClient / AnalysisAgent）      │
│        │      └─ AgentScopeEngine（Phase 1+，失败自动回退 Legacy）      │
│        │                                                               │
│        ├─ apm-server-ai（只读分析/对话查询）──┐                         │
│        └─ apm-server-fix（CodeAgentService/FixConfig）─┤ 显式依赖并共用  │
│                                               ▼                        │
│  ┌──── apm-server-harness（共享 Harness 模块，JDK 17）──────────┐  │
│  │  AgentScope 依赖唯一落点：                                      │  │
│  │  agentscope-core + agentscope-harness + extensions-model-openai │  │
│  │  ├─ AgentScopeProperties / AgentScopeAutoConfiguration          │  │
│  │  ├─ AgentScopeModelFactory（显式注入 apiKey/model/参数）        │  │
│  │  ├─ AgentScopeHarnessFactory（HarnessAgent 只读装配模板）       │  │
│  │  ├─ AgentScopeStateStoreFactory（memory 默认/json-file/redis）  │  │
│  │  ├─ AgentScopeSandboxFactory（none 默认/docker，仅隔离后端）    │  │
│  │  └─ 通用 Tool SPI、事件与 Token 采集工具                        │  │
│  └──────────────────────────────────────────────────────────────────┘  │
│        │                                                               │
│        ├─ AiResultCache / AiTokenUsageService（现有语义保持不变）       │
│        └─ FixController → FixPipeline（现有分支/门禁/推送，不变）      │
└────────────────────────────────────────────────────────────────────────┘
```

说明：
- 当前 `apm-server-core` 通过依赖 `apm-server-ai` 与 `apm-server-fix` 把它们打入同一应用（`apm-server-core/pom.xml:75-82`）。本次**新增的是可共享的库模块 `apm-server-harness`**，不是新的运行进程/部署单元：`apm-server-ai` 与 `apm-server-fix` 均显式依赖它，`apm-server-core` 通过现有依赖传递获得，随 `apm-all-in-one` 打入同一进程（`apm-all-in-one` 无需改动）。
- AgentScope 依赖只放在 `apm-server-harness/pom.xml`；`apm-server-ai`/`apm-server-fix` 的 POM 不直接声明 AgentScope 坐标；模块依赖方向 `core -> ai/fix -> agentscope`，`apm-server-harness` 不反向依赖 `core`/`ai`/`fix`，避免循环依赖。`apm-server-ai` 在 Phase 1 使用共享模块接入只读分析；`apm-server-fix` 在 Phase 1 完成依赖接入但保留现有路径，Phase 3 再通过同一共享模块接入只读代码检索/提案增强，执行仍由 `FixPipeline` 负责。
- 如 Phase 0 发现依赖体积/许可/Jackson 2 兼容性确实不可控，则停止推进、不合并实验依赖（不采用独立 sidecar 方案），继续使用 Legacy。

### 4.2 关键集成设计

**共享模块划分（`apm-server-harness`，Phase 0 新建）**

- 新建 `apm-server/apm-server-harness`（artifactId `apm-server-harness`，包 `com.apm.server.agentscope`，JDK 17），并注册到 `apm-server/pom.xml` 的 `<modules>`（放在 `apm-server-ai` 之前）。
- 该模块 POM 是 AgentScope 依赖的唯一落点：`agentscope-core:2.0.5` + `agentscope-harness:2.0.5` + `agentscope-extensions-model-openai:2.0.5`（`agentscope-extensions-redis` 不引入；另加 `spring-boot-starter-data-redis` 以复用服务端共享 Redis）；不引入 starter 或 `agentscope-extensions-sandbox`。
- 模块职责：`AgentScopeProperties` 配置绑定、`AgentScopeAutoConfiguration`（`@AutoConfiguration` + `AutoConfiguration.imports`；`@ConditionalOnProperty(prefix="apm.ai", name="enabled", havingValue="true")`；`apm.ai.engine` 非法值回退 `legacy` 并 warn）、模型/`GenerateOptions` 工厂、状态存储/沙箱工厂、`HarnessAgent` 只读装配模板、只读工具 SPI 与通用事件/Token 采集工具；`ai`/`fix` 通过注入复用，不产生重复 Bean，`legacy` 时不初始化模型/状态存储/沙箱/Harness。
- `apm-server-ai/pom.xml` 与 `apm-server-fix/pom.xml` 均显式依赖 `com.apm:apm-server-harness`：`apm-server-ai` 的 `AgentScopeAnalysisEngine` 使用共享模块实现 Phase 1 只读分析、Phase 2 对话查询；`apm-server-fix` 的 `FixConfig`/`CodeAgentService` 使用同一工厂与工具 SPI，Phase 1 行为不变、Phase 3 接入只读代码检索/提案增强。
- 共享模块不依赖 `apm-server-core`/`apm-server-ai`/`apm-server-fix`，避免循环依赖；不引入 `agentscope-spring-boot-starter`。

1. **引擎抽象与灰度**
   - 新增 `AiEngine` 接口，现有 `AnalysisAgent`/`LogAnalyzer`/`ConversationQueryEngine` 的调用路径通过接口适配；`apm.ai.engine=legacy`（默认）或 `agentscope`。
   - AgentScope 初始化失败、调用超时、解析异常时自动回退 Legacy，保证 `/api/ai/analyze`、`/api/ai/query`、`/api/ai/token-stats` 可用。
   - 引擎选择与 `agentscope` 专属配置（`apm.ai.engine`、`apm.ai.agentscope.state-store`、`state-store-path`、`redis-*`、`sandbox`、`sandbox-image`）与其他 `apm.ai.*` 配置一样支持双入口：系统设置页（`SystemSettings.vue` 下拉选择，选中 `agentscope` 时联动显示状态存储/沙箱，保存到 `system-config.json`，重启生效）与配置文件（`application.yml` 默认值 / 直接编辑 `system-config.json`；环境变量/系统属性优先）。`ai.autonomy.stage` 继续作为唯一自动化门禁，`engine`/状态存储不改变阶段权限；**`sandbox=docker` 仅与权限 4（`autonomous`）配套，其他阶段强制 `none`**。

2. **只读工具与权限边界**
   - 将现有 `AnalysisTool`/`ReadOnlyTools` 包装为 AgentScope `AgentTool`/`ToolBase`：只暴露日志/链路/指标/数据库元数据等只读查询，不提供 shell、文件写入、Git 写操作。
   - 使用 `HarnessAgent.builder().toolkit(toolkit)` 只注册 6 个只读 `AgentTool`；同时按 2.3 的关闭项禁用 Harness 内置 filesystem/shell/web/memory/skill/subagent/MCP(tools.json) 工具与 workspace context/plan mode，避免出现计划外的工具或额外 LLM 调用。
   - 保留现有上限：`maxSteps`、`maxToolCallsPerStep`、`maxToolResultChars`、`maxLogsPerRequest`、`maxDurationMs`；对参数和结果做截断与校验。
   - `stage=readonly` 只注册只读工具；修复提案仅在 `confirm-fix`/`auto-fix`/`autonomous` 且 `apm.fix.enabled=true` 时可用；`off` 时不创建 AgentScope 模型/Agent。

3. **模型与密钥**
   - 通过 `SystemConfigService.resolveAiApiKey(...)` / `SystemConfigEnvironmentPostProcessor` 解析后的配置构造 `OpenAIChatModel`，显式传入 endpoint 拆分后的 `baseUrl`/`endpointPath`、model、apiKey、`GenerateOptions` 及扩展参数；不依赖 `ModelRegistry` 的环境变量自动发现。
   - 不把密钥写入日志、异常信息或响应；自定义 `LlmClient` 的现有脱敏/优先级逻辑保持一致。
   - 参数映射：`temperature/maxTokens/topP/frequencyPenalty/presencePenalty/seed` 直接映射到 `GenerateOptions`；`stop` 通过 `additionalBodyParams("stop", List)`；`extraBody` JSON 解析后逐项并入 `additionalBodyParams`；`topK > 0` 通过 `additionalBodyParams("top_k", topK)`。需要验证目标端点对 `top_k/stop/extraBody` 的接受情况；不支持的参数不应导致整条分析链路失败（可忽略或报错降级）。
   - 当前 `endpoint` 是完整 `/chat/completions` URL；实现 URL 解析辅助：若以 `/chat/completions` 结尾则拆成 `baseUrl`（去掉尾部），`endpointPath` 留空使用 AgentScope 默认 `/v1/chat/completions`（`OpenAIClient` 会对 `/vN` 结尾的 baseUrl 自动去重）；否则保持 `baseUrl=endpoint` 并同样使用默认 `endpointPath`。Phase 0 已用当前配置（`.../compatible-mode/v1/chat/completions`）实测通过。
   - 超时：使用 `ExecutionConfig.builder().timeout(Duration.ofMillis(llm.timeoutMs))` 或模型/工具执行配置；外层 `CompletableFuture.get(maxDurationMs)` 硬超时，保证不无限阻塞。

4. **Token 统计映射**
   - 通过 `HarnessAgent.streamEvents(...)`（内部委托 `ReActAgent.streamEvents`）消费事件流：`ModelCallEndEvent.getUsage()` 累加每次模型调用（多轮 ReAct 按实际调用次数累加 `calls`），`AgentResultEvent.getResult()` 取最终文本；若 `streamEvents` 在某模型/配置下不可用，则在 `Model` 包装层记录 `ChatResponse.getUsage()`。
   - 映射规则：
     - `promptTokens = sum(inputTokens)`
     - `completionTokens = sum(outputTokens)`
     - `totalTokens = sum(getTotalTokens())`，且保证等于 `promptTokens + completionTokens`（`ChatUsage.getTotalTokens()` 即二者之和）
     - `cachedTokens = sum(cachedTokens)`（输入子集，不重复累加）
   - 当前 `TokenUsage` 仅有 `promptTokens/completionTokens/totalTokens/cachedTokens/calls`（`dto/TokenUsage.java`）；`reasoningTokens`/`cacheCreationTokens`/`toolUsePromptTokens` 若需统计，先决定是否扩展 DTO，避免改变现有前端/接口字段。
   - 调用 `AiTokenUsageService.record(type, model, usage, cacheHit, durationMs, target)`（`AiTokenUsageService.java:53`）保持 `/api/ai/token-stats`、`/api/ai/analyze`、`/api/ai/query`、修复提案现有结构与缓存命中 `TokenUsage.zero()` / `cacheHit=true` 语义不变。
   - Phase 1 关闭 Harness 的 memory flush/consolidation/compaction hooks，因此不应产生未计入 `ModelCallEndEvent` 的额外 LLM 调用；若 Phase 2+ 启用，额外 LLM 调用必须纳入统计或显式关闭。

5. **HarnessAgent 只读装配（Phase 1）**
   - 每次分析请求新建只读 `Toolkit`（6 个 `ReadOnlyAgentTool`）、独立 `RuntimeContext`（唯一 `sessionId`）与 `HarnessAgent`，调用结束 `close()`；默认 `state-store=memory` 时每请求新建 `InMemoryAgentStateStore`，避免跨请求状态、workspace 文件、`~/.agentscope/state` 落盘。
   - 显式关闭 filesystem/shell/web/memory/memory-hooks/compaction/tool-result-eviction/transcript/workspace-context/at-path-expansion/subagents/tools-config/skills；默认 workspace 指向非敏感空目录或仅占位；不启用 plan mode/MCP。
   - HarnessAgent 在 `messageBus` 非空时会自动注册隐藏工具 `wait_async_results`；共享模块在 `build()` 后从运行时 `Toolkit` 显式移除该工具，Phase 0 实测最终工具列表恰好为 6 个只读工具。
   - `HarnessAgent` 构建日志、`AgentTraceMiddleware` 与事件处理需检查不输出密钥、请求头、日志正文或工具完整参数；Phase 1 设置 `.enableAgentTracingLog(false)`。
   - **状态存储装配（按 `apm.ai.agentscope.state-store`）**：
     - `memory`（默认）：每请求 `new InMemoryAgentStateStore()`，无落盘、无外部依赖。
     - `json-file`：`new JsonFileAgentStateStore(Paths.get(stateStorePath))`；路径规范化与校验（非空、非仓库源码目录/系统敏感目录），默认 `./data/agentscope/state` 加入 `.gitignore` 并约定清理；初始化/写入异常回退 `memory` 并记录不含密钥的 warn。
     - `redis`（复用服务端共享 `spring.data.redis`）：共享模块 `AgentScopeRedisStateStore` 基于 `StringRedisTemplate`，key 前缀 `apm:agentscope:`，严格 `(userId, sessionId)` 隔离（禁止 GLOBAL）；连接/初始化失败回退 `memory` 并 warn，不阻塞分析请求；`agentscope-extensions-redis` 不引入。
     - `state-store` 非法值归一化为 `memory`；`legacy` 引擎下这些配置保留但不加载。
   - **沙箱装配（按 `apm.ai.agentscope.sandbox`）**：
     - `none`（默认）：不创建 `SandboxFilesystemSpec`/`DockerSandboxClient`，不调用 Docker。
     - `docker`：**仅 `ai.autonomy.stage=autonomous`（权限 4）时生效**；其他阶段配置归一化/运行时强制 `none`。`HarnessAgent.builder().filesystem(SandboxFilesystemSpec)` 传入 `DockerFilesystemSpec`（镜像来自 `sandbox-image`，默认 `ubuntu:22.04`，需宿主机 `docker` CLI 可用）；`SandboxLifecycleMiddleware` 负责生命周期清理，不挂载敏感宿主机目录；Docker 不可用/启动失败按异常回退 Legacy 并 warn（不静默切换到本机可写文件系统）。
     - 关键安全边界：即使 `sandbox=docker`，Phase 1 的 `disableShellTool()`/`disableFilesystemTools()` 等关闭项与 6 个只读工具白名单保持不变；沙箱仅作为文件系统/工作区隔离后端，不授予 shell/文件写/Git 写能力。
     - `sandbox` 非法值归一化为 `none`。

6. **会话状态与对话查询（Phase 2）**
   - Phase 1 的分析请求仍为无状态单轮（默认 `memory`），状态存储选项仅提供后端；Phase 2 将 `ConversationQueryEngine` 接入 HarnessAgent 并复用 Phase 1 的 `state-store` 配置做跨轮/会话恢复。
   - 补齐 `RuntimeContext` 的 `userId`/`sessionId` 来源；验证按 `(userId, sessionId)` 严格隔离、重启恢复、`json-file` 清理策略、`redis` key 前缀 `apm:agentscope:` 与不可用降级；禁止 GLOBAL 共享。
   - Phase 2 可按需开启 Harness 的 workspace/plan mode/skills/transcript 等能力，但每项需单独评审：只读边界、敏感数据脱敏、额外 LLM 调用 Token 统计、磁盘/状态清理策略；`redis` 已提供共享 Spring Data Redis 实现，Phase 2 重点补齐跨轮恢复、清理策略与多副本并发。

7. **修复流程（Phase 3）**
   - `apm-server-fix` 显式依赖 `apm-server-harness`，`FixConfig`/`CodeAgentService` 注入共享模块的模型工厂、`HarnessAgent` 装配与工具 SPI；Phase 1 修复现有路径保持不变，Phase 3 以 AgentScope 作为代码检索/提案生成增强（产物仍为 `FixProposal`），由 `FixController` + `FixPipeline` 执行路径校验、补丁应用、编译门禁与推送。
   - 不在 AgentScope 中授予宿主机 Git 写权限或直接宿主机 Shell；沙箱 `none|docker` 在权限 4 下可用，Phase 3 的 Shell / 任意文件修改等扩展操作在 Docker 沙箱内执行，不直接写宿主机；Git 写仍由 `FixPipeline` 执行；遵守 `ai.autonomy.stage` 与 `fix.enabled` 条件。
   - 修复侧新增工具必须通过共享模块的只读工具 SPI 并在 `apm-server-fix` 内做路径/仓库范围校验，不改变 `FixPipeline` 的既有执行边界。

### 4.3 分阶段计划与验收标准

| 阶段 | 范围 | 主要工作 | 验收 |
| --- | --- | --- | --- |
| Phase 0（1–2 人日） | 技术验证 / 依赖 spike | 新建共享模块 `apm-server-harness` 并接入 `apm-server-ai`/`apm-server-fix` 依赖，在共享模块加 `agentscope-core` + `agentscope-harness` + `agentscope-extensions-model-openai`，核对 `dependency:tree`（无循环依赖、`ai`/`fix` POM 无直接 AgentScope 坐标）、Agent 模块依赖树不变、fat jar 体积与启动时间；验证 Boot BOM 下 Jackson 2.20.2 是否兼容（必要时覆盖 2.21.1 并回归 OpenSearch）；验证 `HarnessAgent` 只读关闭项无落盘/无额外工具/无额外 LLM 调用，当前模型端点的原生 tool calling、流式、`usage` 字段与 `topP/topK/seed/extraBody/stop` 参数；验证状态存储后端（`memory`/`json-file`；`redis` 复用服务端共享 Spring Data Redis，不引入 `agentscope-extensions-redis`）与沙箱后端（`none`/`docker` 及 Docker 不可用回退） | 明确依赖与版本结论；共享模块装配与 Bean 无重复；Harness 只读装配与状态存储/沙箱结论；模型参数兼容性结论；jar 体积/许可证评估；默认行为保持 `apm.ai.engine=legacy` |
| Phase 1（2–4 人日 + 回归 1–2） | 只读分析 | 在共享模块实现 `AgentScopeProperties`/`AgentScopeAutoConfiguration`/模型/状态存储/沙箱/Harness 工厂与工具 SPI；`ai` 侧实现 `AiEngine` 抽象、`AgentScopeEngine`、`HarnessAgent` 只读装配（显式关闭 Harness 附加能力，按配置选择状态存储与沙箱后端）、只读工具适配（复用 `ReadOnlyTools` 边界）、`ChatUsage`→`TokenUsage` 映射、缓存/Token 记录、失败回退；`ai` 与 `fix` 均显式依赖共享模块（`fix` 行为不变）；`apm.ai.engine` 与 `apm.ai.agentscope.state-store/state-store-path/redis-*/sandbox/sandbox-image` 双入口配置（页面联动下拉 + 配置文件） | `/api/ai/analyze` 结构不变；Token 与 Legacy 统计口径一致或差异有说明；缓存命中 0 Token + `cacheHit=true`；超时/异常自动回退 Legacy；默认 memory+none 无 `.agentscope` 落盘/无 Docker 调用/无未计入 LLM 调用；`json-file` 仅写配置目录；`redis` 不可用回退 memory；`docker` 不可用回退 Legacy 且不开放 shell/写工具；`ai.autonomy.stage` 行为不变；系统设置页与 `application.yml`/`system-config.json` 均能配置引擎/状态存储/沙箱并重启生效，非法值归一化；`fix` 模块编译与现有链路不受影响 |
| Phase 2 | 对话查询 + 会话 | 接入查询工具并复用可配置 `AgentStateStore` 做跨轮会话恢复；补齐 `(userId, sessionId)` 隔离、清理与 `redis` 评估；按需启用 workspace/plan mode/skills 等 Harness 能力并纳入 Token/审计；超时、步数、结果上限 | 多轮会话恢复、用户/会话隔离、缓存与 Token 不回归 |
| Phase 3 | 修复 Agent | `apm-server-fix` 复用共享模块的 Harness 工厂/工具 SPI，实现提案生成/只读代码检索增强；权限 4 + Docker 时 `FixPipeline` 在临时副本上应用变更并在容器内执行 `build.command`（Shell/任意文件修改），成功后回写并提交 | 提案 schema 兼容、路径/编译门禁通过、阶段门禁生效、失败可回退 `CodeAgentService` |
| Phase 4 | 生产加固 | 分布式状态存储、Durable 长任务、OTel/可观测性、Token 统计持久化（可选） | 重启/多副本恢复、观测完善、运维手册更新 |

### 4.4 回滚与降级

- 配置级回滚：通过系统设置页或配置文件将 `apm.ai.engine` 切回 `legacy` 并重启，即可回到现有 `LlmClient`/`AnalysisAgent`；无需回滚依赖版本（但需保留启动兼容）。
- 后端级回滚：状态存储或沙箱异常时，将 `apm.ai.agentscope.state-store` 改回 `memory`（默认）、`apm.ai.agentscope.sandbox` 改回 `none`（默认）并重启；`json-file` 数据目录与 `apm:agentscope:` Redis key 可按清理策略清除；这些配置不改变已有 Legacy 路径。
- 代码回滚：AgentScope 依赖只位于共享模块 `apm-server-harness/pom.xml`；回退共享模块、`apm-server-ai`/`apm-server-fix` 的对接代码以及 `apm-server/pom.xml` 的模块注册即可恢复（或保留模块但移除依赖），不影响 Agent/common/protocol。
- 运行时降级：AgentScope 调用异常/超时自动回退 Legacy；`redis` 状态存储不可用回退 `memory`；`docker` 沙箱不可用回退 Legacy；均记录不含密钥的告警，不改变现有 `/api/ai/*` 响应结构。
- 发布隔离：AgentScope 引入作为独立里程碑，不与存储/配置修复混合；如 Phase 0 发现无法解决 Jackson 2 兼容、体积或许可问题，则停止内嵌、不合并实验依赖，不采用独立 sidecar 方案。

---

### 4.5 Phase 0/1 实测记录（2026-12-24，分支 `feat/agentscope-phase0`）

**依赖与构建（已确认）**

- 新建 `apm-server/apm-server-harness` 并注册到 `apm-server/pom.xml`；`apm-server-ai`/`apm-server-fix` 显式依赖该模块，二者 POM 未直接声明 AgentScope 坐标；共享模块不反向依赖 core/ai/fix。
- 共享模块依赖树含 `agentscope-core:2.0.5`、`agentscope-harness:2.0.5`、`agentscope-extensions-model-openai:2.0.5`；无 `protobuf-java`；gRPC/protobuf 版本未变化。Boot BOM 将 Jackson 2 仲裁为 2.20.2/2.20、Reactor 3.8.3、SnakeYAML 2.5、OpenTelemetry 1.55.0、sqlite-jdbc 3.50.3.0。
- Server 13 模块（含新增共享模块）在 JDK 17 下 `clean package` 成功；当前 fat jar 约 103.6 MB（含共享 Redis starter，较仅 core/harness 增加约 10 MB，`apm-all-in-one-1.0.0-SNAPSHOT.jar`）。Agent 侧未改动，仍为 Java 8 依赖树。
- `agentscope-extensions-redis:2.0.5` 临时依赖树（Boot 4.0.3 BOM）显示：`jedis:7.0.0`、`redisson:4.2.0`（含 Netty 4.2.10 系列）、`lettuce-core:6.8.2.RELEASE`；因此不引入该扩展，redis 状态存储改用服务端共享 Spring Data Redis。

**运行验证（已确认）**

- 默认 `apm.ai.engine=legacy`：`/api/ai/analyze` 正常返回，结构与改造前一致。
- 切换 `apm.ai.engine=agentscope`（`state-store=memory`）：真实模型端点返回 200，包含 `rootCause/suggestions/evidence/errorClusters/totalErrors/model/cached/agentUsed/toolCallCount/steps/tokenUsage`；多轮 ReAct 共 5 次模型调用、11–12 次只读工具调用（受 `maxSteps * maxToolCallsPerStep` 上限约束），Token 由 `ModelCallEndEvent` 累加。
- Harness 默认注册的隐藏工具 `wait_async_results` 已在共享模块构建后移除；运行日志确认最终 Toolkit 仅 `[query_logs, get_service_topology, get_trace, query_metrics, list_services, query_slow_traces]`。
- `state-store=memory`：运行后未创建 `~/.agentscope`、未在 workspace 写文件；workspace 使用临时占位目录 `%TEMP%/apm-agentscope/workspace`。
- `state-store=json-file`：仅写入配置的 `target/agentscope-state-test` 目录（`apm-analysis/analysis-<uuid>/agent_state.json`），未写 `~/.agentscope/state`；目录已加入 `.gitignore` 约定。
- 配置双入口：`system-config.json` 写入 `ai.engine`/`ai.agentscope` 后重启生效；`/api/config`、`/api/config/ai` 返回新字段且密钥脱敏；PUT 非法值（engine=foo、stateStore=foo、sandbox=foo、port=70000、database=-5、空路径/镜像）归一化为 `legacy`/`memory`/`none`/`0`/`0`/默认路径/`ubuntu:22.04`；`stateStore=redis` 保留并复用共享 Redis。
- 模型参数映射：本地 mock 端点实测请求体包含 `top_k=7`、`stop=["STOP1","STOP2"]`、`enable_thinking=false`，核心 `temperature` 未被 extraBody 覆盖；`/api/ai/test`、`/api/ai/query`、缓存命中（`cached=true`/0 Token）与 `/api/ai/token-stats` 已回归。
- Redis 不可用场景：`state-store=redis` + 不可达端口时记录 warn 并回退 `memory`，分析请求仍成功。
- 当前开发机无 Docker CLI：`sandbox=docker` 且 `ai.autonomy.stage=autonomous` 时 `AgentScopeSandboxFactory.isDockerAvailable()` 返回 false，按受控失败回退 Legacy；`readonly` 等非权限 4 阶段即使配置 `docker`，配置归一化与运行时也会强制忽略/置为 `none`，未静默改用本机可写文件系统。

**未完成/待后续**

- `agentscope-extensions-redis` 的 `RedisAgentStateStore` 未使用；当前 Redis 状态存储为共享模块自定义 `AgentScopeRedisStateStore`（基于服务端共享 `StringRedisTemplate`），已验证 `apm:agentscope:` 前缀与 `(userId, sessionId)` 隔离。
- Docker 可用环境下的容器生命周期/敏感挂载验证未执行（当前无 Docker CLI）；权限 4 + Docker 的 `FixPipeline` 已实现“临时副本应用变更 → 容器内执行 `build.command` → 成功后回写/提交”，但尚未在真实 Docker 环境运行验证。
- 系统设置页已实现引擎/状态存储/沙箱下拉与联动字段，但浏览器人工走查与全量回归仍需在合并前完成。

---

### 4.6 P0 回归记录（2026-12-25）

| 项目 | 结果 | 证据/说明 |
| --- | --- | --- |
| 阶段门禁 | 通过 | `off`：`/api/ai/analyze`、`/api/ai/fix/propose` 均 404；`readonly`：analyze 200、fix 404；`confirm-fix`/`auto-fix`/`autonomous`：analyze 200、fix 200 |
| OpenSearch + gRPC 上报 | 通过 | demo-app 上报后 `/api/traces` total=22、`/api/logs` total=66、`/api/metrics` total=1725、`/api/topology` edges=1；`/api/traces/{id}` 返回 2 spans |
| Redis setget | 通过 | demo-app `/api/redis/setget` 200 |
| H2 模式 | 通过 | 独立实例 `:52600` 启动，`/h2-console/` 200、`/api/traces` 200 |
| `auto-fix` / `autonomous` 自动执行 | 通过（本地临时仓库 + mock LLM + host build） | `autoApplied=true`；`auto-fix` build 成功并推送 `fix/apm-ai-fix-2`；`autonomous` 推送 `fix/apm-ai-fix-1`；构建失败时状态 `FAILED` 且远端无新分支 |`n| `/api/ai/fix/*` 完整链路 | 通过（本地临时仓库 + mock LLM） | propose → confirm/auto → apply → compile → commit/push；host build 命令已改为 Windows `cmd /c` / Unix `sh -lc`，修复 `mvn` 无法直接执行的问题 |
| 系统设置页 | 通过（浏览器） | `agentscope` + `autonomous` 显示状态存储/沙箱/redis 提示；切回 `readonly` 时沙箱表单项隐藏，仅保留提示 |
| 许可证审计 | 已生成清单 | `target/generated-sources/license/THIRD-PARTY.txt`，175 个依赖；AgentScope 为 Apache 2.0；存在 EPL/MPL/LGPL/GPL-with-exception 依赖（H2、Logback、MySQL Connector/J 等），需法务/发布评审 |
| 自动化测试 | 未覆盖 | 仓库无 `*Test.java` |
| Docker 生命周期/敏感挂载 | 阻塞 | 当前机器无 `docker` CLI，无法执行容器生命周期/挂载验证；代码已实现 `DockerSandboxExecutor` 与 `FixPipeline` 沙箱路径，但未真实运行 |
| MySQL | 阻塞 | 本机 `3306` 未监听，未配置 MySQL 实例 |

> Docker 与 MySQL 项需在具备环境后补验；其余 P0 回归项已在本轮完成。

---

## 五、待验证清单

### 已完成（当前改造已验证）

- [x] Server JDK 17 全量构建（新增共享模块前的 12 模块基线）：`JAVA_HOME=D:\jdk17 mvn -pl apm-all-in-one -am clean package -DskipTests`。
- [x] Agent JDK 8 独立构建（16 模块）：`JAVA_HOME=D:\jdk mvn -pl apm-agent/apm-agent-all -am clean package -DskipTests`。
- [x] demo-app JDK 8 构建。
- [x] Boot 4.0.3 启动（JDK 17，HTTP `:52599` + gRPC `:5299`）；`SystemConfigEnvironmentPostProcessor` 加载配置；`/api/config` 脱敏返回。
- [x] AI 自动配置生效：`/api/ai/test`、`/api/ai/analyze`、`/api/ai/query`、`/api/ai/token-stats`。
- [x] 默认 OpenSearch 存储：demo-app 上报、`/api/traces`、`/api/logs`、`/api/metrics`、`/api/topology`、Redis setget。
- [x] H2 模式启动、`/h2-console/` 访问。
- [x] Jackson 3 迁移与 `AutoConfiguration.imports` 注册验证。

### 待验证（引入 AgentScope 前/中）

- [x] 新建共享模块 `apm-server-harness` 并注册到 `apm-server/pom.xml`；`apm-server-ai`/`apm-server-fix` 均显式依赖且自身 POM 不直接声明 AgentScope 坐标；共享模块不反向依赖 core/ai/fix、无循环依赖；`apm-server-core` 经现有依赖传递获得，`apm-all-in-one` 无需改动。（Phase 0 已验证）
- [x] AgentScope 依赖仅位于 `apm-server-harness` 时，Agent/`apm-common`/`apm-protocol`/demo-app 依赖树不受影响（仍 Java 8）。（Phase 0 已用 JDK 8 `dependency:tree` 验证：无 AgentScope，protobuf 3.24.4）
- [x] `mvn dependency:tree` 检查：`agentscope-core:2.0.5` + `agentscope-harness:2.0.5` + `agentscope-extensions-model-openai:2.0.5` 加入 `apm-server-harness` 后默认依赖树无 `protobuf-java`（POM 中为 optional），Agent 依赖树不变；`apm-server-ai`/`apm-server-fix` 通过传递获得相同版本；harness 仅新增自身 jar 或差异有说明。（Phase 0 已验证；Agent 树见上一项）
- [x] 确认 Boot BOM 下 Jackson 2.20.2 可用于 AgentScope 2.0.5 运行期；若需覆盖到 2.21.1，回归 OpenSearch 默认存储读写/查询与 AgentScope，Server 业务 Jackson 3 接口不变。（Phase 0 真实调用通过，未覆盖 2.21.1）
- [x] `HarnessAgent.streamEvents(...)` 可采集 `ModelCallEndEvent` 的 usage 与 `AgentResultEvent` 的最终结果；多轮调用 `TokenUsage.calls/totalTokens` 累加正确。（Phase 0 实测 5 次模型调用）
- [x] `HarnessAgent` 只读关闭项生效：仅 6 个只读工具、无 filesystem/shell/web/memory/skill/subagent 工具、无 workspace/`~/.agentscope` 落盘、无额外 LLM 调用；`close()` 正常释放。（Phase 0 实测；隐藏 `wait_async_results` 已移除）
- [x] SnakeYAML 2.6 / Reactor 3.8.3 / OpenSearch 2.10 / MyBatis-Plus 3.5.15 共同启动无 `NoSuchMethodError`/Bean 冲突。（Phase 0 启动正常）
- [x] 在共享模块 `apm-server-harness` 内嵌 `agentscope-core` + `agentscope-harness` + `agentscope-extensions-model-openai`，由 `AgentScopeAutoConfiguration` 手动装配 Bean、`ai`/`fix` 注入复用，方案启动冒烟通过；确认不引入 `agentscope-spring-boot-starter`、`AgentScopeAutoConfiguration` 与 `AiConfig`/`FixConfig` 无重复 Bean；修复侧可复用同一模型/Harness 工厂（Phase 3 实调）。（Phase 0/1 已验证；修复侧 Phase 3 未实调）
- [x] 当前配置的 OpenAI 兼容端点/模型上的原生 tool calling、`ChatUsage` 字段实测通过；流式、`topK/seed/extraBody/stop` 尚未逐项实测，留待合并前补验。
- [x] Harness 记忆/压缩额外 LLM 调用是否禁用或计入 Token。（Phase 0 已显式关闭 memory/compaction hooks，模型调用次数与 usage 对照一致）
- [x] `apm-all-in-one` fat jar 体积已记录（约 103.6 MB，含共享 Redis starter，较仅 core/harness 增加约 10 MB）；启动时间约 5.5 秒；许可证以 Apache 2.0 为主，完整清单待审计。
- [x] Phase 1 验收（部分）：`/api/ai/analyze` 在 legacy/agentscope 下返回结构一致；AgentScope 失败自动回退 Legacy 的代码路径已实现并具备 `docker` 不可用实测；`/api/ai/query`、`/api/ai/token-stats`、缓存命中 0 Token 仍需回归。
- [x] `apm.ai.engine` 与 `apm.ai.agentscope.*` 双入口验证：`system-config.json` 保存/重启生效、`/api/config` 返回与脱敏、PUT 非法值归一化已验证；`application.yml` 默认值、系统属性/环境变量最高优先级待合并前补验。
- [x] `agentscope` 状态存储/沙箱配置效果：页面下拉与联动字段已实现；默认 `memory` 无落盘、`json-file` 仅写配置目录已实测；`redis` 复用服务端共享 Redis，已验证 `apm:agentscope:` key 与 `(userId, sessionId)` 隔离，不可用回退 `memory`；`none` 不调用 Docker；**`docker` 仅权限 4（`autonomous`）可用，其他阶段强制 `none`**；当前环境无 Docker，`docker` 受控失败回退 Legacy 已实测；任一配置均未开放 shell/文件写/Git 写。
- [x] Redis 方案：不引入 `agentscope-extensions-redis`（Boot BOM 下 jedis 7.0.0 / redisson 4.2.0 / lettuce-core 6.8.2.RELEASE + Netty 4.2.10），改为共享模块自定义 `AgentScopeRedisStateStore` 复用服务端 `spring.data.redis`。
- [x] 工具白名单、参数/结果截断、`ai.autonomy.stage` 各阶段行为（off/readonly/confirm-fix/auto-fix/autonomous）已验证；`auto-fix`/`autonomous` 自动执行与失败回滚已用本地仓库验证。
- [ ] Phase 2/3 的 AgentStateStore 隔离与 `FixPipeline` 门禁回归。
- [x] `/api/ai/fix/*` 完整链路（含 auto-fix/autonomous）已验证；UI 设置页已验证，MySQL 与全页面走查待补。
- [ ] 如后续补充自动化测试（当前仓库无 `*Test.java`），覆盖 AI 接口、Token 映射、配置加载和降级路径。

---

## 六、附录：升级前评估结论（历史对照）

> 以下为改造前的评估背景，保留用于对照；其中版本/结论均已被当前改造取代。

- 旧基线：根 POM 为 Spring Boot 2.7.18、`java.version=1.8`，`apm-server-ai` / `apm-all-in-one` Java 11；Server 业务代码 Jackson 2（`com.fasterxml.jackson.*`）；`storage-opensearch` 通过 `-Dapm.opensearch` profile 隔离；`start-server.cmd` 指向 JDK 8。
- 旧结论（已作废）：AgentScope 2.0.5 要求 JDK 17+，`agentscope-spring-boot-starter:2.0.5` 基于 Boot 4.0.1；在 Boot 2.7 + Jackson 2/Reactor 3.4/SLF4J 1.7/SnakeYAML 1.x 下无法直接内嵌，因此当时推荐方案 A（sidecar）等；现在 Server 已升级完成，**已明确只走直接内嵌 `agentscope-harness`，不使用 starter、不采用 sidecar**。
- 旧 Block 清单中的升级工作（POM 拆分、Java 17、Jakarta 迁移、`EnvironmentPostProcessor`/`AutoConfiguration.imports`、Jackson 3、H2 Console 模块、OpenSearch 默认化）已按方案 C 完成并验证。
- 旧评估中仍保留有效的内容：AgentScope 2.0.5 模块/依赖事实、Harness 额外 LLM 调用需统计或关闭、Token 字段映射规则、只读工具边界与密钥不落日志/界面仅脱敏显示等原则。

---

## 七、附录：核对来源

- 当前仓库：`pom.xml`、`apm-server/pom.xml`、`apm-all-in-one/pom.xml`、`apm-agent/pom.xml`、各模块 `pom.xml`、`apm-server-core` 配置类、`apm-server-ai`、`apm-server-fix`、`apm-server-storage`、`application.yml`、`start-server.cmd`、`start-demo-app.cmd`；共享模块 `apm-server-harness` 已在分支 `feat/agentscope-phase0` 创建并接入（Phase 0/1）。
- 当前构建/运行验证记录（见本文件第五章“已完成（当前改造已验证）”及仓库 `README.md`、`AGENTS.md`）。
- 2026-12-24 依赖初核：Maven Central `agentscope-core:2.0.5` POM（`protobuf-java`/`jedis`/`aliyun-sdk-oss`/`kubernetes-client` 为 optional）、`agentscope-harness:2.0.5` POM/源码/jar（`HarnessAgent` Builder、默认开启项与关闭开关、`disableSessionPersistence` no-op、默认 `JsonFileAgentStateStore`、包装 `ReActAgent.streamEvents`、`JsonFileAgentStateStore`/`InMemoryAgentStateStore`、`DockerFilesystemSpec`/`DockerSandboxClient`）、`agentscope-extensions-model-openai:2.0.5` POM、`agentscope-extensions-redis:2.0.5` POM（Apache 2.0；compile 依赖 jedis 7.4.1/redisson 4.2.0/lettuce-core 6.4.2）、`agentscope-extensions-sandbox:2.0.5` POM（K8s/AgentRun/Daytona/E2B 聚合）、临时 POM（Boot 4.0.3 BOM + core + harness + openai 扩展 + `spring-boot-starter-web`）的 `dependency:tree`；AgentScope 2.0.5 源码/jar 的 `OpenAIChatModel`/`GenerateOptions`/`ChatUsage`/`ReActAgent`/`AgentTool` 方法签名。
- 2026-12-24 Phase 0 实测：`apm-server-harness` 依赖树（core/harness/openai，无 protobuf-java）；`agentscope-extensions-redis:2.0.5` 在 Boot 4.0.3 BOM 下为 jedis 7.0.0 / redisson 4.2.0 / lettuce 6.8.2.RELEASE + Netty 4.2.10；真实模型端点 `/api/ai/analyze`（legacy 与 agentscope）调用、`ModelCallEndEvent` usage、6 个只读工具、`wait_async_results` 移除、memory/json-file 落盘边界、Docker 不可用回退；`state-store=redis` 复用服务端共享 `spring.data.redis`，Redis 中可见 `apm:agentscope:state:*` / `keys:*` / `sessions:*`。
- Maven Central POM（AgentScope 2.0.5 相关事实沿用升级前核对）：
  - `org.springframework.boot:spring-boot-dependencies:4.0.3`（Spring Framework 7.0.5、Jackson 3.0.4、Jackson 2 BOM 2.20.2、Reactor 3.8.3、SLF4J 2.0.17、Logback 1.5.32、SnakeYAML 2.5、Tomcat 11.0.18、H2 2.4.240、MySQL 9.6.0、Jakarta Annotation 3.0.0）
  - `io.agentscope:agentscope-core:2.0.5`、`io.agentscope:agentscope-extensions-model-openai:2.0.5`、`io.agentscope:agentscope-spring-boot-starter:2.0.5`
  - `com.baomidou:mybatis-plus-spring-boot4-starter:3.5.15 / 3.5.18 / 3.5.19`
- 官方文档/迁移资料：AgentScope Java v2.0.5 文档（架构、Harness、状态存储、模型扩展）、Spring Boot 4.0 迁移指南（Jackson 3 默认、`EnvironmentPostProcessor` 迁移、starter 模块化）。
- 未验证项均已在正文与清单中标注；本仓库当前无 `*Test.java` 自动化测试文件，上述回归均需手工执行。
