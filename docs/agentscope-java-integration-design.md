# AgentScope Java 集成到 apm-ai 的设计与评估（方案 C 实施后复评）

> 项目品牌名：`apm-ai`（技术坐标保持 `apm-*`、包名 `com.apm.*`、配置前缀 `apm.*` 不变）。
>
> 日期：2026-12-24（方案 C 第一版技术栈升级完成后的复评）
>
> 状态：前次评估基于升级前的 Spring Boot 2.7.18 + Java 11 基线，结论为“不能直接内嵌 AgentScope，优先 sidecar”。当前 Server 已完成 JDK 17 + Spring Boot 4.0.3 + Jackson 3 + MyBatis-Plus Boot4 升级并验证，**原前提已改变，本版按当前代码重新评估**：AgentScope 2.0.5 仍尚未引入；旧评估内容见文末附录。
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
| 构建/启动验证 | Server JDK 17（12 模块）、Agent JDK 8（16 模块）、demo-app JDK 8 构建成功；OpenSearch/H2 启动、gRPC 上报、AI 分析/查询/缓存/Token 统计、H2 Console 已验证 | 见第五章“已完成（当前改造已验证）” |

**结论变化**：现在已具备直接内嵌 AgentScope 的运行时前提；**Sidecar 不再是首选路线，而是作为 Protobuf 冲突或依赖体积无法接受的兜底方案**。

### 0.2 剩余关键风险排序（改造后）

1. **Protobuf 4.29.3 vs 3.24.4 + gRPC 1.58.0 / protoc 3.24.4（最大风险，未验证）**
   - `pom.xml:32` 固定 `protobuf-java:3.24.4`；`pom.xml:31` 为 `grpc 1.58.0`；`apm-protocol` 由 protoc 3.24.4 生成。
   - AgentScope 2.0.5 依赖 `protobuf-java:4.29.3`。
   - 若直接加依赖，根/Server 的依赖管理会把 AgentScope 的 Protobuf 传递依赖压到 3.24.4（或反之升级全局导致 gRPC 1.58 风险）。必须先做 Phase 0 实测，并注意 Agent 也依赖 gRPC/protobuf 且必须保持 Java 8。
2. **依赖体积与审计（中高风险）**
   - 仅 `agentscope-core:2.0.5` 就会带入 OkHttp/Kotlin、MCP SDK、K8s client、Aliyun OSS、Jedis、SQLite JDBC、tree-sitter、OpenTelemetry 等大量传递依赖，`apm-all-in-one` fat jar 会明显膨胀，需要评估排除不用的模块并做许可证审计。
3. **Jackson 2/3 共存与版本覆盖（中风险）**
   - 当前 Server 业务代码使用 Jackson 3；OpenSearch 客户端使用 Jackson 2；AgentScope 使用 Jackson 2.21.1，而 Boot 4.0.3 BOM 管理 Jackson 2 BOM 2.20.2。引入 AgentScope 时需显式锁定到 2.21.1 并回归 OpenSearch 读写/查询。
4. **模型能力与扩展参数兼容性（中风险，未验证）**
   - AgentScope `OpenAIChatModel` 对当前 OpenAI 兼容端点的原生 tool calling、usage 字段以及 `topK/seed/extraBody/stop` 等扩展参数支持度未知；当前自研 `LlmClient` 已支持这些参数（`LlmClient.java:79-101`）。
5. **手工回归成本（中风险）**
   - 仓库仍无 `*Test.java` 自动化测试；引入 AgentScope 后需要手工回归 AI 分析/查询、Token 统计、UI 字段、降级开关和 gRPC/存储。
6. **starter 自动配置版本差异（中低风险）**
   - `agentscope-spring-boot-starter:2.0.5` 基于 Spring Boot 4.0.1；当前为 4.0.3。理论上 patch 兼容，但自动配置可能和现有 `AiConfig` 产生重复 Bean。**建议优先只用 `agentscope-core` + `agentscope-extensions-model-openai` 手动建 Bean，不先引入 starter**。

### 0.3 推荐路线：在已完成升级的基础上继续方案 C，直接内嵌

| 路线 | 改造后评估 | 建议 |
| --- | --- | --- |
| **C-1（推荐）：内嵌 `agentscope-core` + `agentscope-extensions-model-openai`**，在 `AiConfig` 手动装配模型/Agent Bean，不继承 Boot starter | 运行时前提已满足；保留现有 `AiProperties`、密钥优先级、阶段开关；依赖风险仍集中在 Protobuf/体积 | **首选**。先做 Phase 0 依赖验证，再接入只读分析 |
| C-2：内嵌 `agentscope-spring-boot-starter:2.0.5` | 可用，但多一层 Boot 4.0.1 自动配置依赖，且与现有 `AiConfig` 的自动配置/Bean 所有权需要协调 | 仅当 Phase 0 证明 starter 简化收益明显且无 Bean 冲突时再选 |
| A：独立 sidecar 运行时（JDK 17，不继承 Server Boot BOM） | 天然隔离 Protobuf/Jackson/Kotlin 依赖；代价是多进程、内部 HTTP + 工具回调、并发/超时/降级设计 | **降级兜底**：若 Phase 0 无法在 1–2 人日内解决 Protobuf 与 gRPC 共存，或 fat jar 体积/许可不可接受，再退回 A |

**核心策略不变**：
- `ai.autonomy.stage` 仍是唯一自动化总开关（`SystemConfigEnvironmentPostProcessor.java:54-115`）；新增引擎开关用运维配置 `apm.ai.engine=legacy|agentscope`（默认 `legacy`），不放进系统设置 UI，避免与阶段模型冲突。
- 保留现有 `LlmClient` + `AnalysisAgent` 作为降级实现；AgentScope 接入通过 `AiEngine` 抽象逐步替换，失败可回退。
- 密钥继续以 `system-config.secrets.json`（AES-GCM）+ 环境变量（`DASHSCOPE_API_KEY`、`APM_FIX_GIT_TOKEN`）为唯一来源，不引入 `ModelRegistry` 环境变量自动发现，避免破坏“环境变量/系统属性 > system-config.json > application.yml”的优先级（`SystemConfigService.java:35-36,498-503,637`）。
- `apm.fix` 执行链仍是 `FixPipeline`；AgentScope 只负责生成提案/代码检索，不允许直接执行 shell 或推送。

### 0.4 改造后剩余工作量估算（1 名熟悉本仓库的开发者）

| 阶段 | 内容 | 估算 | 说明 |
| --- | --- | --- | --- |
| Phase 0 | 依赖验证 spike：加依赖、`dependency:tree`、Protobuf/gRPC 共存、starter/核心 Bean、模型 tool calling/usage/参数实测 | **1–2 人日**（若需升级 gRPC/protoc/protobuf 并回归，再 **+1–3 人日**） | 可在独立分支/可选模块进行，不直接合并到主链 |
| Phase 1 | 只读分析内嵌：`AiEngine` 抽象、`AgentScopeEngine`、只读工具适配、Token 映射、缓存与失败降级 | **2–4 人日** + 回归 **1–2 人日** | 建议先上线的最小范围；保留 Legacy 回退 |
| Phase 2 | 对话查询与会话状态（`AgentStateStore`：Redis/JSON） | 2–4 人日 | 注意用户/会话隔离，禁止 GLOBAL 共享 |
| Phase 3 | 修复 Agent（提案生成，仍走 `FixPipeline`） | 3–5 人日 | 受 `ai.autonomy.stage` 门禁约束 |
| Phase 4 | 生产加固（状态持久化、可观测性、Durable、审计等） | 另计 | 视运行需求决定 |

> 说明：原方案 C 的“技术栈升级（8–15 人日）”已完成，不再重复计入。上表是**升级后引入 AgentScope 业务接入**的剩余估算；Phase 0–1 最小只读能力约 **4–8 人日**（另加 Protobuf 升级潜在 1–3 人日）。仓库无自动化测试，回归成本不可忽略。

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

**边界（必须保持）**：`apm-protocol`、`apm-common`、`apm-agent`、`demo-app` 必须保持 Java 8 字节码/运行兼容；Server 模块为 Java 17。AgentScope 依赖**只能加入 `apm-server-ai`（或 `apm-server-fix` 等 Server 侧模块）**，不得加入根 `<dependencies>`、`apm-common` 或 `apm-protocol`，避免污染 Agent 的 Java 8 classpath。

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

### 2.2 核心依赖与当前 APM 的关系

| 依赖 | AgentScope 2.0.5 声明版本 | 当前 APM 状态与风险 |
| --- | --- | --- |
| `io.projectreactor:reactor-core` | 3.8.2 | Boot 4.0.3 管理 3.8.3，patch 兼容；以 Boot BOM 为准 |
| `com.fasterxml.jackson.core:jackson-databind` / annotations / jsr310 / yaml | 2.21.1 / 2.21 等 | Boot 4.0.3 的 Jackson 2 BOM 为 2.20.2；需覆盖到 2.21.1 并回归 OpenSearch（Jackson 2）与 Jackson 3 业务代码 |
| `org.slf4j:slf4j-api` | 2.0.17 | Boot 4.0.3 管理 2.0.17；Agent 仍独立固定 1.7.36，二者不共 classpath |
| `org.yaml:snakeyaml` | 2.6 | Boot 4.0.3 管理 2.5；需覆盖或验证（低风险） |
| `com.google.protobuf:protobuf-java` | **4.29.3** | **与当前固定 3.24.4 + gRPC 1.58.0 + protoc 3.24.4 冲突（高风险）** |
| `com.squareup.okhttp3:okhttp` / `okhttp-jvm` | 5.3.2 | 带入 Kotlin 运行时；当前 Server 无冲突，但增大 fat jar |
| `io.modelcontextprotocol.sdk:mcp` | 0.17.2 | 体积/许可/依赖需检查 |
| `org.xerial:sqlite-jdbc` | 3.47.1.0 | 额外本地库依赖 |
| `redis.clients:jedis` | 7.4.1 | 额外客户端；与 demo-app 无关（demo-app 使用自身 Jedis） |
| `com.aliyun.oss:aliyun-sdk-oss` | 3.18.5 | 体积较大，需评估是否可排除未使用路径 |
| `io.fabric8:kubernetes-client` | 7.8.0 | 体积较大，需评估是否可排除未使用路径 |
| `io.opentelemetry:opentelemetry-api` | 1.61.0 | 可观测 API，注意版本冲突 |
| `com.networknt:json-schema-validator` | 2.0.0 | 工具 schema 校验 |
| `com.github.victools:jsonschema-generator` / `-module-jackson` | 4.38.0 | 工具 schema 生成 |
| `io.github.bonede:tree-sitter` / `tree-sitter-bash` | 0.24.4 / 0.23.3 | Harness/代码分析用 |
| `org.apache.commons:commons-compress` | 1.27.1 | 解压/归档 |

`agentscope-spring-boot-starter:2.0.5` 直接依赖：

- `io.agentscope:agentscope-core:2.0.5`
- `org.springframework.boot:spring-boot-autoconfigure:4.0.1`
- `org.springframework.boot:spring-boot-configuration-processor:4.0.1`

`agentscope-extensions-model-openai:2.0.5` 关键依赖：`agentscope-core:2.0.5`、`jackson-databind:2.21.1`、`reactor-core:3.8.2`。

### 2.3 Agent 能力要点（与集成设计相关）

- **无状态引擎**：Agent 实例持有不可变配置，每个会话状态通过 `AgentStateStore` 按 `(userId, sessionId)` 存取；同会话串行、不同会话并行。
- **状态存储**：`InMemoryAgentStateStore`、`JsonFileAgentStateStore`、`RedisAgentStateStore`（`agentscope-extensions-redis`）、`MysqlAgentStateStore`（`agentscope-extensions-mysql`）、`OssAgentStateStore`；`DistributedStore` 统一注入 state store / base store / snapshot / execution guard。
- **工具**：`AgentTool` / `ToolBase`（`name`、`description`、JSON Schema 参数、`Mono<ToolResultBlock> callAsync`、`isReadOnly`、`isConcurrencySafe`、`checkPermissions`）或 `@Tool` 注解；`Toolkit` 支持 MCP。
- **模型与 Token**：
  - `ChatResponse.getUsage()` 返回 `io.agentscope.core.model.ChatUsage`，字段：`inputTokens`、`outputTokens`、`cachedTokens`、`cacheCreationTokens`、`reasoningTokens`、`toolUsePromptTokens`、`time`；**没有 totalTokens**。
  - 每次模型调用可通过 `ModelCallEndEvent.getUsage()` 监听采集，多轮 ReAct 需要累加。
- **Harness 记忆/压缩**：Flush、Consolidation、Compaction 会产生额外 LLM 调用，Flush/offload 默认异步；Phase 1 不启用这些能力，若后续启用必须纳入 Token 统计或显式关闭。
- **模型扩展**：OpenAI 兼容端点使用 `agentscope-extensions-model-openai` 的 `OpenAIChatModel.builder().apiKey(...).modelName(...)`；对 `topK`、`seed`、`extraBody`、`stop` 的支持度未验证。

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
| JDK | Server 17；Agent/common/protocol 8 | 17+ | **兼容**（仅 Server 侧引入） | 禁止依赖流入 Java 8 模块；用 `dependency:tree` 检查 Agent 不受影响 |
| Spring Boot | 4.0.3 | starter 基于 4.0.1；core 不强制 Boot | **基本兼容**（starter 有 patch 级差异） | C-1 手动 Bean，不引 starter；如引 starter 则做启动冒烟与 Bean 冲突检查 |
| Spring Framework | 7.0.5（Boot BOM） | 未锁定（Boot 4.0.1 基线） | 低风险 | 由 Boot 4.0.3 BOM 统一管理 |
| Jackson 3 | 3.0.4（Boot BOM），Server 业务代码使用 | AgentScope 不使用 | 兼容 | 新业务/接口继续 Jackson 3，不把 Jackson 2 类型暴露到 Controller DTO |
| Jackson 2 | Boot BOM 2.20.2（OpenSearch 使用） | 2.21.1 | **需覆盖/验证** | 在 `apm-server/pom.xml` 显式覆盖 Jackson 2 版本到 2.21.1，回归 OpenSearch 读写/查询 |
| Reactor | 3.8.3（Boot BOM） | 3.8.2 | 兼容（patch） | 以 Boot BOM 为准 |
| SnakeYAML | 2.5（Boot BOM） | 2.6 | 低风险 | 显式覆盖到 2.6 或实测 2.5 下 AgentScope 配置解析 |
| SLF4J/Logback | Server 使用 Boot BOM（2.0.17 / 1.5.32）；Agent 独立 1.7.36 / 1.2.12 | 2.0.17 | **兼容**（模块隔离） | 不要修改 Agent 的 SLF4J/Logback 锁定版本 |
| MyBatis-Plus | 3.5.15 Boot4 starter | 无直接依赖 | 兼容 | 保持现状，避免贸然升级到面向 Boot 4.1 的 3.5.18/3.5.19 |
| OpenSearch | 2.10.0 + Jakarta JSON + Jackson 2 | AgentScope 也带 Jackson 2 | 需回归 | 锁定 Jackson 2 版本后回归 OpenSearch 默认存储 |
| Protobuf / gRPC | protobuf 3.24.4、gRPC 1.58.0、protoc 3.24.4（Agent 也依赖） | protobuf 4.29.3 | **高风险** | Phase 0 实测；优先验证排除/隔离 AgentScope 的 protobuf；否则评估升级 gRPC/protoc 并确认 Agent JDK8 兼容，或退回 sidecar |
| H2 / MySQL | H2 2.2.224、MySQL connector 8.0.33 | 无直接依赖 | 兼容 | 本轮重点回归 AI/存储；MySQL 仍需后续回归 |
| 浏览器/UI | Vue 3 静态资源 | 无直接依赖 | 兼容 | 保持 `/api/ai/*` 响应结构，前端不改字段语义 |
| 运行形态 | 单进程 `apm-all-in-one` | 内嵌或 sidecar | fat jar 增大 | Phase 0 记录 jar 体积/启动时间/依赖许可证；必要时排除未使用模块 |

### 3.3 Protobuf/gRPC 冲突的可行处理路径（Phase 0 重点）

1. **先验证 AgentScope 的只读分析路径是否真的加载 Protobuf 4 类**
   - 仅在 `apm-server-ai` 引入 `agentscope-core` + `agentscope-extensions-model-openai`，检查 `mvn dependency:tree`；若只读分析/Tool calling 不触达 Protobuf 依赖类，评估是否可通过 exclusion 移除（必须运行期验证，不能只编译通过）。
2. **升级共享 gRPC/protobuf 栈**
   - 需要同时改根 `pom.xml` 的 `grpc.version` / `protobuf.version`、`apm-protocol` 的 protoc 生成链、Server 与 Agent 的 gRPC 实现。
   - **约束**：Agent 必须保持 Java 8 兼容；`apm-protocol` 被 Agent 与 Server 共同使用。若 gRPC/protobuf 升级路径要求 Java 11+，必须改为 Agent/Server 分离版本或放弃共享升级，因此风险显著高于普通依赖升级，需单独评估。
3. **回退 sidecar（方案 A）**
   - 若 1–2 人日内无法证明核心路径兼容、且 2 人不希望承担 gRPC/Agent 兼容性风险，则 sidecar 仍是可靠选择：AgentScope 独立 jar/进程，Server 保留现有 gRPC/protobuf 3.24.4。

### 3.4 Jackson 2/3 共存的约束

- Server 业务代码（Controller、Config、Storage SPI、Agent 业务）统一使用 Jackson 3：`tools.jackson.databind.*`、`tools.jackson.core.type.TypeReference`；注解仍为 `com.fasterxml.jackson.annotation.JsonIgnore`。
- OpenSearch 客户端和 AgentScope 内部使用 Jackson 2（`com.fasterxml.jackson.*`）。两套包名不同可以共存，但需要注意：
  - 不要把 AgentScope 的 Jackson 2 `JsonNode` / `ObjectMapper` 泄漏到 Controller/DTO；在 `AgentScopeEngine` 内部转换为现有 DTO（`TokenUsage`、`AiAnalysisResponse` 等）。
  - 通过 `apm-server/pom.xml` 的 `dependencyManagement` 覆盖 Jackson 2 版本到 2.21.1（覆盖 Boot 4.0.3 BOM 的 2.20.2）；升级后回归 OpenSearch 与 AgentScope 两条链路。
  - 避免在根 POM 引入 Jackson 2 管理影响其它模块（Agent/common 等）。

---

## 四、推荐方案：方案 C-1 内嵌设计

### 4.1 目标架构（当前改造后）

```
┌────────────── apm-server（JDK 17 / Spring Boot 4.0.3）──────────────┐
│  AiController / FixController / SystemConfigController                 │
│        │                                                               │
│        ├─ AiEngine（新增接口，apm.ai.engine=legacy|agentscope）         │
│        │      ├─ LegacyAiEngine（保留 LlmClient / AnalysisAgent）      │
│        │      └─ AgentScopeEngine（Phase 1+，失败自动回退 Legacy）      │
│        │                                                               │
│        ├─ AgentScope core + extensions-model-openai（仅 Server 侧依赖） │
│        │      ├─ OpenAIChatModel（显式注入 apiKey/model/参数）          │
│        │      ├─ ReActAgent（Phase 2+ 按需 HarnessAgent）              │
│        │      └─ ReadOnly AgentTool 适配（复用 ReadOnlyTools/Storage）  │
│        │                                                               │
│        ├─ AiResultCache / AiTokenUsageService（现有语义保持不变）       │
│        └─ FixController → FixPipeline（现有分支/门禁/推送，不变）      │
└────────────────────────────────────────────────────────────────────────┘
```

说明：
- 当前 `apm-server-core` 通过依赖 `apm-server-ai` 与 `apm-server-fix` 把它们打入同一应用（`apm-server-core/pom.xml:75-82`），因此 Phase 1 不需要新建运行模块；AgentScope 依赖放在 `apm-server-ai/pom.xml` 即可。
- 如果 Phase 0 发现依赖隔离/体积确实不可控，保留原方案 A 的独立 sidecar 作为兜底（见第六章）。

### 4.2 关键集成设计

1. **引擎抽象与灰度**
   - 新增 `AiEngine` 接口，现有 `AnalysisAgent`/`LogAnalyzer`/`ConversationQueryEngine` 的调用路径通过接口适配；`apm.ai.engine=legacy`（默认）或 `agentscope`。
   - AgentScope 初始化失败、调用超时、解析异常时自动回退 Legacy，保证 `/api/ai/analyze`、`/api/ai/query`、`/api/ai/token-stats` 可用。
   - 引擎选择属于运维配置（`application.yml`/环境变量/系统属性），**不放入系统设置 UI**；`ai.autonomy.stage` 继续作为唯一自动化门禁。

2. **只读工具与权限边界**
   - 将现有 `AnalysisTool`/`ReadOnlyTools` 包装为 AgentScope `AgentTool`/`ToolBase`：只暴露日志/链路/指标/数据库元数据等只读查询，不提供 shell、文件写入、Git 写操作。
   - 保留现有上限：`maxSteps`、`maxToolCallsPerStep`、`maxToolResultChars`、`maxLogsPerRequest`、`maxDurationMs`；对参数和结果做截断与校验。
   - `stage=readonly` 只注册只读工具；修复提案仅在 `confirm-fix`/`auto-fix`/`autonomous` 且 `apm.fix.enabled=true` 时可用；`off` 时不创建 AgentScope 模型/Agent。

3. **模型与密钥**
   - 通过 `SystemConfigService.resolveAiApiKey(...)` / `SystemConfigEnvironmentPostProcessor` 解析后的配置构造 `OpenAIChatModel`，显式传入 endpoint/model/apiKey/timeout 及扩展参数；不依赖 `ModelRegistry` 的环境变量自动发现。
   - 不把密钥写入日志、异常信息或响应；自定义 `LlmClient` 的现有脱敏/优先级逻辑保持一致。
   - Phase 0 需对比 `LlmClient.java:79-101` 与 `OpenAIChatModel` 对 `topP/topK/frequencyPenalty/presencePenalty/stop/seed/extraBody` 的支持；不支持的参数需评估降级策略或保留 Legacy 处理。

4. **Token 统计映射**
   - 监听 `ModelCallEndEvent.getUsage()` 累加每次模型调用（多轮 ReAct 按实际调用次数累加 `calls`）：
     - `promptTokens = sum(inputTokens)`
     - `completionTokens = sum(outputTokens)`
     - `totalTokens = promptTokens + completionTokens`（`ChatUsage` 无 total）
     - `cachedTokens = sum(cachedTokens)`（输入子集，不重复累加）
   - 当前 `TokenUsage` 仅有 `promptTokens/completionTokens/totalTokens/cachedTokens/calls`（`dto/TokenUsage.java`）；`reasoningTokens`/`cacheCreationTokens`/`toolUsePromptTokens` 若需统计，先决定是否扩展 DTO，避免改变现有前端/接口字段。
   - 调用 `AiTokenUsageService.record(type, model, usage, cacheHit, durationMs, target)`（`AiTokenUsageService.java:53`）保持 `/api/ai/token-stats`、`/api/ai/analyze`、`/api/ai/query`、修复提案现有结构与缓存命中 `TokenUsage.zero()` / `cacheHit=true` 语义不变。
   - Phase 1 不启用 Harness 的 memory flush/consolidation/compaction；若 Phase 3+ 启用，额外 LLM 调用必须纳入统计或显式关闭。

5. **会话状态（Phase 2+）**
   - Phase 1 无状态：每次分析独立 run，不引入长期记忆。
   - Phase 2 再决定 `RedisAgentStateStore`（复用项目已有 Redis 依赖/基础设施）或 `JsonFileAgentStateStore`；key 前缀 `apm:agentscope:`，严格按 `(userId, sessionId)` 隔离，禁止 GLOBAL 共享；注意 Redis 不可用时的降级。

6. **修复流程（Phase 3）**
   - `CodeAgentService` 继续负责修复提案；AgentScope 可作为代码检索/提案生成增强，产物仍为 `FixProposal`，由 `FixController` + `FixPipeline` 执行路径校验、补丁应用、编译门禁与推送。
   - 不在 AgentScope 中授予 Git 写权限、shell 沙箱默认关闭/仅用于 Phase 3 可选实验；遵守 `ai.autonomy.stage` 与 `fix.enabled` 条件。

### 4.3 分阶段计划与验收标准

| 阶段 | 范围 | 主要工作 | 验收 |
| --- | --- | --- | --- |
| Phase 0（1–2 人日，Protobuf 额外 +1–3） | 技术验证 / 依赖 spike | 在 `apm-server-ai` 临时/分支加 AgentScope 依赖，核对 `dependency:tree`、Jackson 2.21.1 覆盖、Protobuf/gRPC 共存、Agent 模块不受影响、fat jar 体积；验证当前模型端点的原生 tool calling、流式、`usage` 字段与 `topK/seed/extraBody/stop` | 明确依赖冲突解决方案；模型参数兼容性结论；jar 体积/许可证评估；不改变默认行为（`apm.ai.engine=legacy`） |
| Phase 1（2–4 人日 + 回归 1–2） | 只读分析 | `AiEngine` 抽象、`AgentScopeEngine`、只读工具适配（复用 `ReadOnlyTools` 边界）、`ChatUsage`→`TokenUsage` 映射、缓存/Token 记录、失败回退、配置解析 | `/api/ai/analyze` 结构不变；Token 与 Legacy 统计口径一致或差异有说明；缓存命中 0 Token + `cacheHit=true`；禁用 AgentScope/超时/异常自动回退；`ai.autonomy.stage` 行为不变 |
| Phase 2 | 对话查询 + 会话 | 接入查询工具与 `AgentStateStore`（Redis/JSON）；超时、步数、结果上限 | 多轮会话恢复、用户/会话隔离、缓存与 Token 不回归 |
| Phase 3 | 修复 Agent | 提案生成/代码检索增强，仍由 `FixPipeline` 执行；可选沙箱 | 提案 schema 兼容、路径/编译门禁通过、阶段门禁生效、失败可回退 `CodeAgentService` |
| Phase 4 | 生产加固 | 分布式状态存储、Durable 长任务、OTel/可观测性、Token 统计持久化（可选） | 重启/多副本恢复、观测完善、运维手册更新 |

### 4.4 回滚与降级

- 配置级回滚：`apm.ai.engine=legacy` 即可切回现有 `LlmClient`/`AnalysisAgent`；无需回滚依赖版本（但需保留启动兼容）。
- 运行时降级：AgentScope 调用异常/超时自动回退 Legacy 并记录告警，不改变现有 `/api/ai/*` 响应结构。
- 发布隔离：AgentScope 引入作为独立里程碑，不与存储/配置修复混合；如 Phase 0 发现无法解决 Protobuf/体积问题，则停止内嵌，改用第六章 sidecar 方案。

---

## 五、待验证清单

### 已完成（当前改造已验证）

- [x] Server JDK 17 全量构建（12 模块）：`JAVA_HOME=D:\jdk17 mvn -pl apm-all-in-one -am clean package -DskipTests`。
- [x] Agent JDK 8 独立构建（16 模块）：`JAVA_HOME=D:\jdk mvn -pl apm-agent/apm-agent-all -am clean package -DskipTests`。
- [x] demo-app JDK 8 构建。
- [x] Boot 4.0.3 启动（JDK 17，HTTP `:52599` + gRPC `:5299`）；`SystemConfigEnvironmentPostProcessor` 加载配置；`/api/config` 脱敏返回。
- [x] AI 自动配置生效：`/api/ai/test`、`/api/ai/analyze`、`/api/ai/query`、`/api/ai/token-stats`。
- [x] 默认 OpenSearch 存储：demo-app 上报、`/api/traces`、`/api/logs`、`/api/metrics`、`/api/topology`、Redis setget。
- [x] H2 模式启动、`/h2-console/` 访问。
- [x] Jackson 3 迁移与 `AutoConfiguration.imports` 注册验证。

### 待验证（引入 AgentScope 前/中）

- [ ] AgentScope 依赖仅加入 `apm-server-ai` 后，Agent/`apm-common`/`apm-protocol`/demo-app 依赖树不受影响（仍 Java 8）。
- [ ] `mvn dependency:tree` 检查：`agentscope-core:2.0.5` + `agentscope-extensions-model-openai:2.0.5` 的 Protobuf 4.29.3 传递依赖处理方案；核心路径是否真的需要 Protobuf 4。
- [ ] 若需升级 gRPC/protoc/protobuf：确认 Agent 仍可在 JDK 8 编译运行、gRPC 收发与 `apm-protocol` 生成代码兼容。
- [ ] Jackson 2 覆盖到 2.21.1 后，OpenSearch 默认存储读写/查询与 AgentScope 均正常；Server 业务 Jackson 3 接口不变。
- [ ] SnakeYAML 2.6 / Reactor 3.8.3 / OpenSearch 2.10 / MyBatis-Plus 3.5.15 共同启动无 `NoSuchMethodError`/Bean 冲突。
- [ ] 不使用 starter 的手动 Bean 方案启动冒烟；如用 `agentscope-spring-boot-starter:2.0.5` 与 Boot 4.0.3 做兼容验证（Bean 冲突/自动配置）。
- [ ] 当前配置的 OpenAI 兼容端点/模型上的原生 tool calling、流式、`ChatUsage` 字段与 `topK/seed/extraBody/stop` 支持实测。
- [ ] Harness 记忆/压缩额外 LLM 调用是否禁用或计入 Token。
- [ ] `apm-all-in-one` fat jar 体积、启动时间、依赖许可证审计；确认可排除的未使用传递依赖。
- [ ] Phase 1 验收：`/api/ai/analyze`、`/api/ai/query`、`/api/ai/token-stats` 返回结构不变；缓存命中 0 Token + `cacheHit=true`；AgentScope 失败自动回退 Legacy。
- [ ] 工具白名单、参数/结果截断、`ai.autonomy.stage` 各阶段行为（off/readonly/confirm-fix/auto-fix/autonomous）验证。
- [ ] Phase 2/3 的 AgentStateStore 隔离与 `FixPipeline` 门禁回归。
- [ ] 未回归的既有项：MySQL 存储模式、`system-config.json` PUT 保存并重启生效、`/api/ai/fix/*` 完整链路、UI 全页面人工走查。
- [ ] 如后续补充自动化测试（当前仓库无 `*Test.java`），覆盖 AI 接口、Token 映射、配置加载和降级路径。

---

## 六、兜底方案：独立 sidecar 运行时（原方案 A，保留）

> 仅当第六章的“直接内嵌”在 Phase 0 无法解决 Protobuf/gRPC 冲突或 fat jar 体积/许可不可接受时采用；此时当前 Server 已升级到 Boot 4.0.3，但 sidecar 仍有依赖隔离优势。

```
┌──────────────────── apm-server（JDK 17，Boot 4.0.3，现有）────────────────────┐
│  AiController / LogAnalyzer / ConversationQueryEngine / CodeAgentService       │
│        ├─ AiEngine ── LegacyAiEngine（现有 LlmClient / AnalysisAgent）          │
│        │           └── AgentScopeEngine（本机 HTTP 调 sidecar，失败自动降级）   │
│        └─ /internal/agent/tools/*（工具回调，复用 ReadOnlyTools 边界）          │
└───────────────────────────────┬─────────────────────────────────────────────────┘
                                │ 本机 HTTP/JSON + 每次启动随机内部 Token
┌───────────────────────────────▼─────────────────────────────────────────────────┐
│ apm-agentscope-runtime（新增独立模块，JDK 17，不继承 apm-parent/Server BOM）     │
│  /internal/v1/analysis  /internal/v1/query  /internal/v1/fix/propose  /health    │
│  ReActAgent（Phase 2+ 按需 HarnessAgent）+ OpenAIChatModel + UsageCollector     │
│  工具执行回调 APM Server（sidecar 不持有数据库/Git 凭据）                        │
└─────────────────────────────────────────────────────────────────────────────────┘
```

关键设计沿用前版：
- 独立模块只依赖 `agentscope-core` + `agentscope-extensions-model-openai`，**不引 `agentscope-spring-boot-starter`**，避免 Boot 版本耦合；HTTP 服务用轻量实现。
- sidecar 启动失败/超时/响应异常自动回退 Legacy。
- 工具回调由 Server 校验内部 Token 与 runId、白名单、阶段权限和结果上限；shell/仓库写/存储凭据不下发到 sidecar。
- 密钥由 Server 通过受保护内部接口传入，显式构造 `OpenAIChatModel`，不落盘/不进日志。
- 注意回调形成 Server→sidecar→Server 嵌套调用，需要独立连接器/超时/并发限制，避免 Servlet 线程池耗尽。

---

## 七、附录：升级前评估结论（历史对照）

> 以下为改造前的评估背景，保留用于对照；其中版本/结论均已被当前改造取代。

- 旧基线：根 POM 为 Spring Boot 2.7.18、`java.version=1.8`，`apm-server-ai` / `apm-all-in-one` Java 11；Server 业务代码 Jackson 2（`com.fasterxml.jackson.*`）；`storage-opensearch` 通过 `-Dapm.opensearch` profile 隔离；`start-server.cmd` 指向 JDK 8。
- 旧结论：AgentScope 2.0.5 要求 JDK 17+，`agentscope-spring-boot-starter:2.0.5` 基于 Boot 4.0.1；在 Boot 2.7 + Jackson 2/Reactor 3.4/SLF4J 1.7/SnakeYAML 1.x 下无法直接内嵌，因此推荐方案 A（sidecar），方案 B（仅升 JDK 17）不足以解决依赖冲突，方案 C（升级 Boot 4 + JDK 17 + Jackson 3 + MyBatis-Plus Boot4）估算 8–15 人日。
- 旧 Block 清单中的升级工作（POM 拆分、Java 17、Jakarta 迁移、`EnvironmentPostProcessor`/`AutoConfiguration.imports`、Jackson 3、H2 Console 模块、OpenSearch 默认化）已按方案 C 完成并验证。
- 旧评估中仍保留有效的内容：AgentScope 2.0.5 模块/依赖事实、Harness 额外 LLM 调用需统计或关闭、Token 字段映射规则、只读工具边界与密钥不落日志/不入 UI 等原则。

---

## 八、附录：核对来源

- 当前仓库：`pom.xml`、`apm-server/pom.xml`、`apm-all-in-one/pom.xml`、`apm-agent/pom.xml`、各模块 `pom.xml`、`apm-server-core` 配置类、`apm-server-ai`、`apm-server-fix`、`apm-server-storage`、`application.yml`、`start-server.cmd`、`start-demo-app.cmd`。
- 当前构建/运行验证记录（见本文件第五章“已完成（当前改造已验证）”及仓库 `README.md`、`AGENTS.md`）。
- Maven Central POM（AgentScope 2.0.5 相关事实沿用升级前核对）：
  - `org.springframework.boot:spring-boot-dependencies:4.0.3`（Spring Framework 7.0.5、Jackson 3.0.4、Jackson 2 BOM 2.20.2、Reactor 3.8.3、SLF4J 2.0.17、Logback 1.5.32、SnakeYAML 2.5、Tomcat 11.0.18、H2 2.4.240、MySQL 9.6.0、Jakarta Annotation 3.0.0）
  - `io.agentscope:agentscope-core:2.0.5`、`io.agentscope:agentscope-extensions-model-openai:2.0.5`、`io.agentscope:agentscope-spring-boot-starter:2.0.5`
  - `com.baomidou:mybatis-plus-spring-boot4-starter:3.5.15 / 3.5.18 / 3.5.19`
- 官方文档/迁移资料：AgentScope Java v2.0.5 文档（架构、Harness、状态存储、模型扩展）、Spring Boot 4.0 迁移指南（Jackson 3 默认、`EnvironmentPostProcessor` 迁移、starter 模块化）。
- 未验证项均已在正文与清单中标注；本仓库当前无 `*Test.java` 自动化测试文件，上述回归均需手工执行。
