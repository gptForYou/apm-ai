# AgentScope Java 集成到 apm-ai 的设计与评估

> 项目品牌名：`apm-ai`（技术坐标保持 `apm-*`、包名 `com.apm.*`、配置前缀 `apm.*` 不变）。
>
> 日期：2026-12-24
>
> 状态：最初为设计评估文档；现已按**方案 C** 完成第一版技术栈升级（Server 升级到 JDK 17 + Spring Boot 4.0.3 + Jackson 3 + MyBatis-Plus Boot4 starter，Agent 保持 JDK 8 兼容），AgentScope 2.0.5 依赖尚未引入。实施与验证状态见“零、实施状态记录”。
>
> 标记约定：
> - **已确认**：来自当前仓库代码、Maven Central POM/元数据或 AgentScope 官方文档/源码的直接事实。
> - **未验证**：尚未在本项目实际编译/运行验证。

---

## 零、实施状态记录（2026-12-24，方案 C 第一版）

### 已实现（已提交）

- **POM / 构建**：根 POM 移除 Boot BOM 与全局 SLF4J，`maven.compiler.source/target` 统一为 1.8；Boot 4.0.3 BOM 下沉到 `apm-server/pom.xml` 与 `apm-all-in-one/pom.xml`；Server 模块统一 Java 17；`storage-opensearch` 纳入默认 reactor；`storage-spi` 改用 `mybatis-plus-spring-boot4-starter:3.5.15` + `mybatis-plus-jsqlparser`；`storage-h2` 增加 `spring-boot-h2console`；`apm-agent` 显式声明 SLF4J 1.7.36 与 Logback 1.2.12；`apm-agent-core` 移除 `tools.jar` 系统依赖。
- **Boot 4 注册迁移**：`javax.annotation.*` → `jakarta.annotation.*`（5 个文件）；`SystemConfigEnvironmentPostProcessor` 迁到 `org.springframework.boot.EnvironmentPostProcessor` 并更新 `spring.factories` key；`AiConfig` 改为 `@AutoConfiguration` 并迁移到 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`。
- **Jackson 3 迁移**：Server 源码 14 个文件 Jackson 2 import → Jackson 3（`tools.jackson.*`），保留 `com.fasterxml.jackson.annotation.JsonIgnore`；修复 `JsonNode.fieldNames()` → `propertyNames()`、`fields()` → `properties().iterator()`。
- **脚本与文档**：`start-server.cmd` 改为 JDK 17 启动并使用 `apm-all-in-one/target` 产物，`start-server.cmd` / `start-demo-app.cmd` 路径统一为 `E:\other\apm-ai`；`AGENTS.md`、`README.md` 同步 JDK 17 / JDK 8 构建运行要求、技术栈、配置与密钥管理规定。
- **安全清理**：从 Git 历史与代码树移除 `system-config.json`、`apm-logs.sql` 以及历史配置中的 LLM API Key 与数据库口令；`system-config.json` 等本地运行配置/密钥文件加入 `.gitignore`，仅保留本地未跟踪副本；仓库远程更新为 `https://gitee.com/willdas/apm-ai.git`。

### 已验证

- Server JDK 17 全量构建成功（12 模块）：`JAVA_HOME=D:\jdk17 mvn -pl apm-all-in-one -am clean package -DskipTests`。
- Agent JDK 8 独立构建成功（16 模块）：`JAVA_HOME=D:\jdk mvn -pl apm-agent/apm-agent-all -am clean package -DskipTests`。
- demo-app JDK 8 构建成功：`JAVA_HOME=D:\jdk mvn -f demo-app/pom.xml package -DskipTests`。
- Spring Boot 4.0.3 启动成功（JDK 17.0.14，Tomcat 11，HTTP `:52599` + gRPC `:5299`）；`SystemConfigEnvironmentPostProcessor` 成功加载 `system-config.json`，`/api/config` 返回已脱敏 apiKey（`****`）。
- AI 自动配置生效：`/api/ai/test`、`/api/ai/analyze`（只读 AnalysisAgent + 结果缓存命中 `cached=true`、命中时 Token 为 0）、`/api/ai/query`、`/api/ai/token-stats` 正常。
- 默认 OpenSearch 存储：demo-app（JDK 8 + Agent）gRPC 上报成功，`/api/traces`、`/api/traces/{id}`、`/api/logs`、`/api/metrics`、`/api/topology` 返回 200 且有数据；Redis `setget` 正常；`/h2-console/` 返回 200。
- H2 模式（`--apm.storage.type=h2`）启动成功，`/api/traces`、`/api/logs`、`/api/ai/token-stats`、`/h2-console/` 返回 200（空库）。

### 未启用 / 未验证

- **未引入 AgentScope 2.0.5 依赖**，AgentScope 业务接入未开始；`protobuf 4.29.3` 与 `gRPC 1.58 / protoc 3.24.4` 冲突尚未实测验证。
- MySQL 存储模式、`system-config.json` PUT 保存并重启生效、`/api/ai/fix/*` 修复链路、UI 全页面人工走查未回归。
- 仓库仍无自动化测试（无 `*Test.java`）。

---

## 一、结论摘要

### 1. AgentScope Java 2.0.5 可以直接补强当前自研 Agent 能力

当前 APM 的 AI 能力由自研 `LlmClient` + `AnalysisAgent`（文本 JSON 模拟工具调用）实现，缺口是原生 tool calling、会话状态、持久化、工具权限、沙箱、长任务恢复等。AgentScope Java 2.0.5 提供了：

- `ReActAgent` / `HarnessAgent`：标准 ReAct 工具调用循环、工作区、记忆、子 Agent、MCP、技能；
- `AgentTool` / `ToolBase` / `Toolkit`：JSON Schema 工具定义、只读/并发安全标记、权限检查；
- 无状态引擎 + `AgentStateStore`（内存/JSON 文件/Redis/MySQL/OSS）与 `DistributedStore`；
- `ChatUsage`、`ModelCallEndEvent`：可采集每次模型调用的 Token；
- 沙箱（如 `DockerFilesystemSpec`）、Durable 长任务恢复（可选）。

### 2. 不能把 AgentScope 2.0.5 直接塞进当前 APM Server

- AgentScope Java 2.0.5 要求 **JDK 17+**。
- 其 `agentscope-spring-boot-starter:2.0.5` 的 POM 直接依赖 **Spring Boot 4.0.1**（`spring-boot-autoconfigure`、`spring-boot-configuration-processor`）——**已确认**。
- 当前 APM 根 POM 是 **Spring Boot 2.7.18**（`pom.xml:29`），根模块源码目标 **Java 8**（`pom.xml:23-25`），`apm-server-ai` / `apm-all-in-one` 源码目标 **Java 11**（`apm-server/apm-server-ai/pom.xml:39-40`、`apm-all-in-one/pom.xml:25-26`）。
- 即使不用 starter，只引 `agentscope-core:2.0.5`，也会与当前 Boot 2.7 BOM 管理的 Jackson 2.13.x / Reactor 3.4.x / SLF4J 1.7.36 / Logback 1.2.12 / SnakeYAML 1.x 冲突。

### 3. 推荐路线

| 路线 | 内容 | 估算工作量 | 建议 |
|---|---|---|---|
| **A. 同仓库独立 sidecar 运行时（推荐）** | 新增独立 JDK 17 模块 `apm-agentscope-runtime`（`agentscope-core` + OpenAI 模型扩展，不用 Boot starter），Server 保持 Spring Boot 2.7.18，通过本机 HTTP 内部接口 + 工具回调桥接入；保留 `LlmClient`/`AnalysisAgent` 作为降级 | Phase 0 验证 1–3 人日；Phase 1 只读分析约 3–5 人日；后续阶段另计 | **只在当前目标是把 AgentScope 接入 APM 时选 A**，风险和改动面最小，不需要先升级 Boot 4 |
| **B. 仅把 Server 基线升到 JDK 17（保持 Boot 2.7.18）** | Server 模块编译/运行基线统一 JDK 17，不动 Spring Boot | **约 2–4 人日** | 可作为独立治理项先做，但**不能**让 AgentScope 直接内嵌（Boot 2.7 依赖冲突仍在） |
| **C. Server 技术栈对齐 AgentScope（JDK 17 + Spring Boot 4.0.x）** | 升级到 Boot 4.0.x + MyBatis-Plus Boot 4 starter + Jackson 3（或兼容层），解决依赖收敛后可直接内嵌 `agentscope-spring-boot-starter:2.0.5` | **约 8–15 人日（2–3 周）可信回归**；不含 AgentScope 业务接入本身 | 若团队本来就要把 Server 升到 Boot 4/JDK 17，可按此路线，一劳永逸移除 sidecar 进程边界；否则投入产出比不如 A |

结论：**“让 Server 与 AgentScope 保持一致”的工作量不是“JDK 17 的 2–4 人日”，而是“JDK 17 + Spring Boot 2.7 → 4.0.x + Jackson/MyBatis/H2/gRPC 依赖收敛 + 全量回归”的 8–15 人日（约 2–3 周）**，且还不包含 AgentScope 接入 APM 业务逻辑本身的开发。

---

## 二、AgentScope Java 2.0.5 关键事实（已确认）

### 2.1 运行要求与模块

- **JDK 17+**、Maven 3.9+（官方文档）。
- 模块：
  - `io.agentscope:agentscope-core:2.0.5`
  - `io.agentscope:agentscope-harness:2.0.5`（工作区、记忆、压缩、子 Agent、沙箱、计划模式、MCP）
  - `io.agentscope:agentscope-spring-boot-starter:2.0.5`
  - `io.agentscope:agentscope-extensions-model-openai:2.0.5`
  - 扩展：`agentscope-extensions-redis`、`agentscope-extensions-mysql`、`agentscope-extensions-sandbox`、`agentscope-durable*` 等

### 2.2 核心依赖（Maven Central POM 核对）

`agentscope-core:2.0.5` 的关键直接依赖：

| 依赖 | AgentScope 声明版本 | 与 Boot 4.0.3 / 当前 APM 的关系 |
|---|---|---|
| `io.projectreactor:reactor-core` | 3.8.2 | Boot 4.0.3 管理 Reactor 3.8.3，patch 兼容 |
| `com.fasterxml.jackson.core:jackson-databind` | **2.21.1** | Boot 4.0.3 的 Jackson 2 BOM 为 **2.20.2**，需覆盖版本或验证兼容 |
| `com.fasterxml.jackson.core:jackson-annotations` | 2.21 | 同上 |
| `com.fasterxml.jackson.datatype:jackson-datatype-jsr310` | 2.21.1 | 同上 |
| `com.fasterxml.jackson.dataformat:jackson-dataformat-yaml` | 2.21.1 | 同上 |
| `org.slf4j:slf4j-api` | 2.0.17 | Boot 4.0.3 相同版本 |
| `org.yaml:snakeyaml` | 2.6 | Boot 4.0.3 管理 2.5，需覆盖或验证 |
| `com.squareup.okhttp3:okhttp` / `okhttp-jvm` | 5.3.2 | 会带入 Kotlin 运行时；APM 当前无冲突 |
| `com.google.protobuf:protobuf-java` | **4.29.3** | 当前 APM 根 POM 固定 **3.24.4**，gRPC 1.58.0 + protoc 3.24.4，**重点冲突/风险项** |
| `io.modelcontextprotocol.sdk:mcp` | 0.17.2 | 体积/许可/依赖需检查 |
| `org.xerial:sqlite-jdbc` | 3.47.1.0 | 额外本地库 |
| `redis.clients:jedis` | 7.4.1 | 额外客户端 |
| `com.aliyun.oss:aliyun-sdk-oss` | 3.18.5 | 体积较大 |
| `io.fabric8:kubernetes-client` | 7.8.0 | 体积较大 |
| `io.opentelemetry:opentelemetry-api` | 1.61.0 | 可观测 |
| `com.networknt:json-schema-validator` | 2.0.0 | 工具 schema 校验 |
| `com.github.victools:jsonschema-generator` / `-module-jackson` | 4.38.0 | 工具 schema 生成 |
| `io.github.bonede:tree-sitter` / `tree-sitter-bash` | 0.24.4 / 0.23.3 | Harness/代码分析用 |
| `org.apache.commons:commons-compress` | 1.27.1 | 解压/归档 |

`agentscope-spring-boot-starter:2.0.5` 的直接依赖：

- `io.agentscope:agentscope-core:2.0.5`
- `org.springframework.boot:spring-boot-autoconfigure:4.0.1`
- `org.springframework.boot:spring-boot-configuration-processor:4.0.1`

`agentscope-extensions-model-openai:2.0.5` 关键依赖：`agentscope-core:2.0.5`、`jackson-databind:2.21.1`、`reactor-core:3.8.2`。

### 2.3 Agent 能力要点

- **无状态引擎**：Agent 实例持有不可变配置，每个会话状态通过 `AgentStateStore` 按 `(userId, sessionId)` 存取；同会话串行、不同会话并行。
- **状态存储**：`InMemoryAgentStateStore`、`JsonFileAgentStateStore`、`RedisAgentStateStore`（`agentscope-extensions-redis`）、`MysqlAgentStateStore`（`agentscope-extensions-mysql`）、`OssAgentStateStore`；`DistributedStore` 统一注入 state store / base store / snapshot / execution guard。
- **工具**：`AgentTool` / `ToolBase`（`name`、`description`、JSON Schema 参数、`Mono<ToolResultBlock> callAsync`、`isReadOnly`、`isConcurrencySafe`、`checkPermissions`）或 `@Tool` 注解；`Toolkit` 支持 MCP。
- **模型与 Token**：
  - `ChatResponse.getUsage()` 返回 `io.agentscope.core.model.ChatUsage`，字段：`inputTokens`、`outputTokens`、`cachedTokens`、`cacheCreationTokens`、`reasoningTokens`、`toolUsePromptTokens`、`time`；**没有 totalTokens**。
  - 每次模型调用可通过 `ModelCallEndEvent.getUsage()` 监听采集，多轮 ReAct 需要累加。
- **Harness 记忆/压缩**：Flush、Consolidation、Compaction 会产生**额外 LLM 调用**，Flush/offload 默认异步；若不关闭/不纳入统计，会导致 Token 漏报。Phase 1 建议不启用这些能力。
- **模型扩展**：OpenAI 兼容端点使用 `agentscope-extensions-model-openai` 的 `OpenAIChatModel.builder().apiKey(...).modelName(...)`；对 `topK`、`seed`、`extraBody`、`stop` 等当前 APM 扩展参数的支持度**未验证**。

---

## 三、升级前 APM 现状与集成点（已确认，历史快照）

> 本节记录方案 C 实施前的仓库状态（Spring Boot 2.7.18 / Java 11），用于说明升级动因；升级后的实际实现与验证见“零、实施状态记录”。

### 3.1 构建与运行基线

| 位置 | 事实 |
|---|---|
| `pom.xml:15-19` | 根 reactor 模块：`apm-protocol`、`apm-common`、`apm-agent`、`apm-server`、`apm-all-in-one` |
| `pom.xml:23-25` | `java.version=1.8`、`maven.compiler.source/target=1.8` |
| `pom.xml:29` | `spring-boot.version=2.7.18`，通过 `spring-boot-dependencies` BOM 统一管理 |
| `pom.xml:31` | `protobuf.version=3.24.4` |
| `pom.xml:38` | `mybatis-plus.version=3.5.3.2` |
| `pom.xml:46-47` | `slf4j.version=1.7.36`、`logback.version=1.2.12` |
| `pom.xml:135` | 依赖管理仍为 `mybatis-plus-boot-starter` |
| `pom.xml:149` | 依赖管理显式固定 `protobuf-java:3.24.4` |
| `pom.xml:190` | 根 `<dependencies>` 显式声明 `slf4j-api:1.7.36`（会覆盖 BOM 版本） |
| `apm-server/pom.xml:17-23` | Server 模块：`storage-spi`、`storage-h2`、`storage-mysql`、`apm-server-core`、`apm-server-ai`、`apm-server-fix` |
| `apm-server/pom.xml:29-38` | `storage-opensearch` 默认不在 reactor，需要 `-Dapm.opensearch=true` 才激活（原因注释：opensearch 需 JDK11+，与 agent 的 JDK8 `tools.jar` 无法同一次全量构建） |
| `apm-server/apm-server-ai/pom.xml:39-40` | 源码目标 Java 11 |
| `apm-all-in-one/pom.xml:25-26` | 源码目标 Java 11 |
| `apm-all-in-one/pom.xml:33-35` | 打包插件为 Spring Boot Maven Plugin，主类 `com.apm.server.ApmServerApplication` |
| `start-server.cmd` | 启动命令仍指向 `D:\jdk\bin\java.exe`（当前环境 JDK 8）；实际运行中的 Server 进程使用的是 `D:\jdk17\bin\java.exe` |
| `apm-agent/apm-agent-core/pom.xml` | 依赖 `com.sun:tools:1.8`（JDK8 tools.jar）；`apm-agent-all/pom.xml` 用 shade 把 `com.apm.common`、`org.slf4j`、`ch.qos.logback` 等重定位进 Agent 单一 jar |

**边界**：`apm-protocol` / `apm-common` 被 Java 8 的 Agent 和 `demo-app` 消费，**必须保持 Java 8 字节码**；Agent 模块继续用 JDK 8 构建；Server / All-in-One 可升 JDK 17。

### 3.2 AI 模块现状

- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/LlmClient.java`：自研 OpenAI 兼容 HTTP 客户端，使用 `java.net.http.*`（JDK 11+），支持 `topP/topK/frequencyPenalty/presencePenalty/stop/seed/extraBody`，解析常见 usage 字段。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/agent/AnalysisAgent.java`：自研多轮只读分析 Agent，文本 JSON 协议模拟工具调用，累加 Token usage。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/LogAnalyzer.java`：分析入口、结果缓存、Token 记录。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/ConversationQueryEngine.java`：对话查询、缓存、Token 记录。
- `apm-server/apm-server-ai/src/main/java/com/apm/server/ai/AiTokenUsageService.java`：Token 内存统计（最多 500 条明细 + 聚合），按 `analysis/query/fix` 记录；缓存命中记 0 Token 且 `cacheHit=true`。
- `apm-server/apm-server-fix/src/main/java/com/apm/server/fix/CodeAgentService.java`：单次 LLM 生成修复补丁提案；调用 `LlmClient.chatWithUsage` 并记录 `fix` Token。
- `apm-server/apm-server-fix/src/main/java/com/apm/server/fix/FixPipeline.java`：分支、补丁应用（路径越界校验、唯一匹配）、编译门禁、commit/push。

### 3.3 配置与阶段

- `system-config.json` + AES-GCM 加密的 `system-config.secrets.json`；环境变量优先，保存后重启生效。
- `apm-server/apm-server-core/src/main/java/com/apm/server/config/SystemConfigEnvironmentPostProcessor.java`：将 JSON 配置注入 Spring Environment，按 `ai.autonomy.stage` 同步 `apm.ai.enabled`、`apm.ai.analysis.agent.enabled`、`apm.fix.enabled`。
- 阶段单选：`off` / `readonly` / `confirm-fix` / `auto-fix` / `autonomous`。
- **当前配置状态**：`stage=readonly`、`fix.enabled=false`、`repoUrl` 为空，修复推送链路尚未实际启用（`system-config.json`）。

### 3.4 当前 Spring 相关代码面

- Spring Boot API 导入很少（扫描 `apm-server` / `apm-common`）：
  - `org.springframework.boot.autoconfigure.condition.ConditionalOnExpression/ConditionalOnProperty`
  - `org.springframework.boot.autoconfigure.SpringBootApplication`
  - `org.springframework.boot.context.properties.ConfigurationProperties/EnableConfigurationProperties`
  - `org.springframework.boot.env.EnvironmentPostProcessor`
  - `org.springframework.boot.SpringApplication`
- 无 `javax.servlet` / `jakarta.servlet` 导入；无自定义 `WebMvcConfigurer` / `FilterRegistrationBean`。
- `javax.annotation` 导入共 6 行 / 5 个文件：
  - `apm-server/apm-server-core/src/main/java/com/apm/server/config/SystemConfigService.java:10`
  - `apm-server/apm-server-core/src/main/java/com/apm/server/config/GrpcServerConfig.java:19`
  - `apm-server/apm-server-core/src/main/java/com/apm/server/analyzer/SpanEventProducer.java:10`
  - `apm-server/apm-server-core/src/main/java/com/apm/server/diagnose/AutoDiagnoseScheduler.java:9-10`
  - `apm-server/apm-server-core/src/main/java/com/apm/server/topology/TopologyAnalyzer.java:10`
- 使用 Jackson 2（`com.fasterxml.jackson.*`）的 Java 文件共 **14 个**：
  - `apm-server-ai`：`AnalysisAgent.java`、`AnalysisTool.java`、`ReadOnlyTools.java`、`TokenUsage.java`（仅 `@JsonIgnore`）、`ConversationQueryEngine.java`、`LlmClient.java`、`LogAnalyzer.java`
  - `apm-server-core`：`SecretStore.java`、`SystemConfigEnvironmentPostProcessor.java`、`SystemConfigService.java`、`HttpArthasCommandGateway.java`
  - `apm-server-fix`：`CodeAgentService.java`
  - `storage-spi`：`AbstractMybatisJvmMetricStorage.java`、`AbstractMybatisTraceStorage.java`
  - 主要 API：`ObjectMapper`（11 次导入）、`JsonNode`（9 次）、`TypeReference`（3 次）、`ArrayNode`、`ObjectNode`、`com.fasterxml.jackson.annotation.JsonIgnore`（1 次）

---

## 四、兼容性分析

### 4.1 直接嵌入当前 Spring Boot 2.7 不可行

1. `agentscope-spring-boot-starter:2.0.5` 声明 Spring Boot **4.0.1** 依赖，不能用于 Boot 2.7.18。
2. 不使用 starter、直接引 `agentscope-core:2.0.5` 也会被根 POM 的 Boot 2.7 BOM 降级：
   - Jackson 2.21.1 → 2.13.x
   - Reactor 3.8.2 → 3.4.x
   - SLF4J 2.0.17 → 1.7.36（根 POM 还显式声明了 `slf4j-api:1.7.36`）
   - Logback 1.2.12（与 SLF4J 2.x 不兼容）
   - SnakeYAML 2.6 → 1.x
3. `agentscope-core` 是 JDK 17 字节码，当前 Server 模块虽然有部分在 JDK 17 上运行，但 AI/Fix/All-in-One 编译目标是 Java 11。

### 4.2 Server 对齐 AgentScope 后的目标技术栈（建议）

| 组件 | 目标版本 | 说明 |
|---|---|---|
| JDK | **17** | AgentScope 2.0.5 硬性要求；Server / All-in-One 编译目标 17；`apm-common` / `apm-protocol` 保持 Java 8 字节码 |
| Spring Boot | **4.0.3（4.0.x）** | AgentScope starter 2.0.5 基于 4.0.1；选 4.0.x 而不是 4.1/4.2，避免生态超前 |
| Spring Framework | 7.0.5（Boot 4.0.3 BOM 管理） | Jackson 3 默认，Jackson 2 兼容但已弃用 |
| Jackson | 服务端代码使用 **Jackson 3**（`tools.jackson.*`）；AgentScope / OpenSearch 继续使用 **Jackson 2.21.1**（`com.fasterxml.jackson.*`） | 两套 Jackson 包名不同可共存；需在 BOM 覆盖 Jackson 2 版本到 2.21.1 |
| SLF4J / Logback | 2.0.17 / 1.5.32（Boot 4.0.3 BOM 管理） | 根 POM 的 1.7.36/1.2.12 不能带入 Server |
| MyBatis-Plus | `mybatis-plus-spring-boot4-starter` **3.5.15**（面向 Boot 4.0.0，`mybatis-spring 3.0.5`） | 3.5.18/3.5.19 的 Boot4 starter 基于 Boot 4.1.0 / `mybatis-spring 4.1.0`，与 Boot 4.0.3 不匹配，不建议直接选 |
| H2 | Boot 4.0.3 管理 2.4.240；当前项目固定 2.2.224 | 可保留 2.2.224 先降低变量，或升级并回归 H2 SQL |
| MySQL | 当前 `mysql:mysql-connector-java:8.0.33`；Boot 4 管理 `com.mysql:mysql-connector-j:9.6.0` | 建议保留 8.0.33 或切换新坐标并回归 |
| OpenSearch | `opensearch-java:2.10.0` + `jakarta.json-api:2.1.3` + `parsson:1.1.6` | 已手动固定 Jakarta JSON，继续用 Jackson 2 与 Jackson 3 共存；需回归 |
| Protobuf / gRPC | **冲突项**：当前 `protobuf-java:3.24.4` + `gRPC 1.58.0` + `protoc 3.24.4`；AgentScope 需要 `protobuf-java:4.29.3` | 必须单独验证/升级，可能需升级 gRPC/protoc 或隔离 AgentScope 的 protobuf 传递依赖 |

### 4.3 升级到 Spring Boot 4.0.x 必须完成的代码/构建改动

#### A. 构建拆分与 POM 调整（已确认需要）

1. **隔离 Agent 与 Server 的依赖版本**：
   - 当前根 POM 既给 Agent 又给 Server 提供 Boot BOM、SLF4J 1.7.36、Logback 1.2.12。
   - 建议根 POM 只保留公共属性/插件/内部模块；`apm-agent` 继续使用 Java 8 + Boot 2.7/旧日志版本（或仅保留 Agent 实际需要的依赖管理）；`apm-server` 导入 Boot 4.0.3 BOM 并设源码目标 17；`apm-all-in-one` 同样使用 Boot 4.0.3。
2. 把 `apm-server-ai/pom.xml:39-40`、`apm-all-in-one/pom.xml:25-26` 的 Java 11 替换为 17；`apm-common` / `apm-protocol` 保持 8（显式 `release=8`）。
3. `storage-spi/pom.xml:25` 换为 `mybatis-plus-spring-boot4-starter`；根 `pom.xml:135` 依赖管理同步替换。
4. `apm-all-in-one/pom.xml:33-35` 的 `spring-boot-maven-plugin` 升到 4.0.3。
5. 拆分构建/默认 reactor：把 Agent 移出默认模块或使用 profile，Server 构建统一用 JDK 17；`storage-opensearch` 不再需要因为 Agent 的 JDK8 工具链而单独用 `-Dapm.opensearch` 隔离（可常驻默认 Server reactor）。
6. 更新 `start-server.cmd`（当前指向 Java 8 的 `D:\jdk\bin\java.exe`）、`AGENTS.md`、`README.md` 的构建/启动说明。

#### B. 源码迁移（已确认需要，量不大）

| 改动 | 范围 | 说明 |
|---|---|---|
| `javax.annotation.*` → `jakarta.annotation.*` | 5 个文件、6 行导入（见 3.4） | Boot 4 / Jakarta EE 11 基线，`jakarta.annotation-api:3.0.0` |
| `EnvironmentPostProcessor` 迁移 | `SystemConfigEnvironmentPostProcessor.java:6,28`；`apm-server-core/src/main/resources/META-INF/spring.factories` | Boot 4 接口迁到 `org.springframework.boot.EnvironmentPostProcessor`，`spring.factories` 的 key 也要改为 `org.springframework.boot.EnvironmentPostProcessor`。**若只改 import 不改 key，配置会静默不加载**，必须启动验证系统设置是否生效 |
| 自动配置注册迁移 | `apm-server-ai/src/main/resources/META-INF/spring.factories`（当前 `org.springframework.boot.autoconfigure.EnableAutoConfiguration=AiConfig,AiProperties`）；`AiConfig.java:17` | 迁移到 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`；建议 `AiConfig` 使用 `@AutoConfiguration`；Boot 4 不再推荐/支持旧的 `spring.factories` 自动配置注册 |
| Jackson 3 迁移 | 14 个文件（见 3.4），约 28 处 databind/core 导入 | `com.fasterxml.jackson.databind.*` → `tools.jackson.databind.*`；`com.fasterxml.jackson.core.type.TypeReference` → `tools.jackson.core.type.TypeReference`；`@JsonIgnore` 等注解仍在 `com.fasterxml.jackson.annotation`，无需改。Jackson 3 异常改为非受检异常；当前代码多使用 `catch (Exception)`，需编译确认。`ObjectMapper` 可改为注入/构建 `JsonMapper`。 |
| Jackson 2 过渡替代方案 | 若想先少改代码 | Boot 4 提供已弃用的 `spring-boot-jackson2` 模块与 `spring.jackson.use-jackson2-defaults=true` / `spring.http.converters.preferred-json-mapper=jackson2` 桥接，但只是临时过渡（Spring Framework 7.x 计划逐步停用 Jackson 2 自动支持），且既然最终要引入依赖 Jackson 2.21.1 的 AgentScope，仍建议服务端代码迁到 Jackson 3。 |
| H2 Console | `application.yml` 的 `spring.h2.console.enabled=true`，路径 `/h2-console` | Boot 4 将 H2 Console 自动配置拆为独立 `spring-boot-h2console` 模块（Maven Central 存在 4.0.3）；升级后需确认是否要显式添加该依赖并验证 `/h2-console` 可访问 |
| 其余 Boot API | 很少 | 扫描未发现自定义 Servlet、`WebMvcConfigurer`、`spring.factories` 之外的特殊 Boot 集成；`@SpringBootApplication`/`@ConfigurationProperties`/`@ConditionalOnProperty`/`@EnableAsync`/`@Scheduled` 均为 Boot 4 保留用法 |

#### C. 依赖收敛与 AgentScope 冲突（重点风险）

1. **Jackson 2 版本**：Boot 4.0.3 BOM 的 `jackson-2-bom` 为 2.20.2，AgentScope 2.0.5 要求 2.21.1。方案：在 Server 依赖管理中显式覆盖 Jackson 2 为 2.21.1（`jackson-bom` / `jackson-2-bom`），并回归 OpenSearch 2.10（同样使用 Jackson 2）与 AgentScope；Jackson 3 继续由 Boot 4 BOM 管理（3.0.4）。
2. **Protobuf 4.29.3 vs 3.24.4**（最大风险）：
   - AgentScope core 直接依赖 `protobuf-java:4.29.3`；
   - APM 当前根 POM 显式固定 `protobuf-java:3.24.4`（`pom.xml:31,149`），协议由 `protoc 3.24.4` 生成，gRPC 为 `1.58.0`；
   - gRPC Java 1.58 基于 Protobuf 3.x 生成/编译，运行时切到 4.29.3 存在兼容风险；反向把 AgentScope 压到 3.24.4 也可能触发其运行时 `NoSuchMethodError`（取决于它实际用到的 Protobuf API）。
   - 可选处理：
     - 验证 AgentScope 是否只在 MCP/部分模块使用 Protobuf，排除其传递依赖并实测核心路径；
     - 或把 gRPC / protoc / protobuf 一起升级到与 Protobuf 4.33+ 兼容的新版本并回归 gRPC 收发；
     - 这项需要 Phase 0 实测，是估算中不确定性最大的部分（可能额外 1–3 人日）。
3. **Reactor**：AgentScope 3.8.2 vs Boot 4.0.3 管理的 Reactor 3.8.3，patch 兼容，以 Boot BOM 为准。
4. **SnakeYAML**：AgentScope 2.6 vs Boot 4.0.3 管理的 2.5；可覆盖到 2.6（同一大版本，风险低，需启动回归）。
5. **MyBatis-Plus**：必须换成 `mybatis-plus-spring-boot4-starter`。与 Boot 4.0.3 配套优先选 3.5.15；3.5.16/3.5.17 未核对 POM，3.5.18/3.5.19 明确面向 Boot 4.1.0，不建议用于 4.0.3。
6. **OpenSearch 2.10.0 + Boot 4**：`storage-opensearch/pom.xml:25` 的 `spring-boot-autoconfigure` 由 Boot 4 BOM 管理（4.0.3），保留 `jakarta.json-api:2.1.3` 与 `parsson:1.1.6`；需回归 OpenSearch 读写/查询。`OpenSearchStorageConfig` 使用 `@ConditionalOnProperty` 等 Boot 4 仍保留的 API。
7. **体积与依赖膨胀**：引入 `agentscope-core:2.0.5`（即使不用 harness）会带来 OkHttp/Kotlin、MCP SDK、K8s client、Aliyun OSS、Jedis、SQLite JDBC、tree-sitter、OpenTelemetry 等大量传递依赖，fat jar 体积和依赖审计成本明显上升。

---

## 五、方案 A：独立 sidecar 运行时（推荐）

### 5.1 架构

```
┌──────────────────── APM Server（现有，Boot 2.7.18，JDK 17 运行）────────────────────┐
│  AiController / LogAnalyzer / ConversationQueryEngine / CodeAgentService            │
│        │                                                                            │
│        ├─ AiEngine（新增接口）── LegacyAiEngine（现有 LlmClient / AnalysisAgent）     │
│        │                    └── AgentScopeEngine（HTTP 调 sidecar，失败自动降级）     │
│        ├─ AiTokenUsageService / AiResultCache（语义保持不变）                        │
│        └─ /internal/agent/tools/*（工具回调桥，复用 ReadOnlyTools 边界与截断）        │
└───────────────────────────────┬─────────────────────────────────────────────────────┘
                                │ 本机 HTTP/JSON + 每次启动随机内部 Token
┌───────────────────────────────▼─────────────────────────────────────────────────────┐
│ apm-agentscope-runtime（新增独立模块，JDK 17，agentscope 2.0.5，不继承根 POM BOM）   │
│  /internal/v1/analysis  /internal/v1/query  /internal/v1/fix/propose  /health        │
│  ReActAgent（Phase 2+ 按需 HarnessAgent）+ OpenAIChatModel + UsageCollector          │
│  工具执行回调 APM Server（sidecar 不持有数据库/Git 凭据）                            │
└─────────────────────────────────────────────────────────────────────────────────────┘
```

### 5.2 关键设计

- **独立模块**：`apm-agentscope-runtime` 使用独立 `pom.xml`，不继承 `apm-parent`（彻底避开 Boot 2.7 BOM 对 Jackson/Reactor/SLF4J 的版本降级），JDK 17 编译。Phase 1 仅依赖 `agentscope-core` + `agentscope-extensions-model-openai`，**不依赖 `agentscope-spring-boot-starter`**，避免 Boot 版本耦合和额外自动配置；HTTP 服务用轻量实现（不引 Spring 或仅用独立最小容器）。
- **接入方式**：Server 侧新增 `AiEngine` 接口与 `AgentScopeEngine`，通过本机 HTTP 调用 sidecar；sidecar 启动失败/超时/响应异常时自动降级到 Legacy 实现，`LlmClient` 与 `AnalysisAgent` 保留。
- **工具留在 Server**：sidecar 中注册的 `AgentTool`/`ToolBase` 只做协议适配，实际执行回调 `POST /internal/agent/tools/{name}`，由 Server 校验：
  - 内部 Token 与 `runId` 绑定；
  - 工具白名单 + 当前 `stage` 权限（`readonly` 等阶段仅只读工具）；
  - 复用 `ReadOnlyTools` 的时间窗、`maxLogsPerRequest`、结果截断与参数边界；
  - 不向 sidecar 提供 shell / 仓库写 / 存储凭据。
  - 注意回调形成 Server→sidecar→Server 的嵌套调用，需要限制 Agent 并发数、独立超时，必要时使用独立内部连接器/异步，防止 Servlet 线程池耗尽或死锁。
- **模型密钥**：仍以 `system-config.secrets.json`（AES-GCM）为唯一真源；Server 解密后通过内部受保护接口/受保护内存传给 sidecar；显式构造 `OpenAIChatModel.builder().apiKey(...).modelName(...)`，不使用 `ModelRegistry` 环境变量自动发现，避免破坏“环境变量 > 系统设置”的优先级。sidecar 日志禁止打印密钥。
- **Token 统计映射**：
  - 监听 `ModelCallEndEvent.getUsage()` 并累加每次模型调用（多轮 ReAct 数量 = `llmCalls`）：
    - `promptTokens = sum(inputTokens)`
    - `completionTokens = sum(outputTokens)`
    - `totalTokens = promptTokens + completionTokens`（`ChatUsage` 无 total）
    - `cachedTokens = sum(cachedTokens)`（输入子集，不重复累加）
  - sidecar 响应返回聚合 `usage`，Server 转为现有 `TokenUsage` 并调用 `AiTokenUsageService.record(type, model, usage, cacheHit, durationMs, target)`，保持 `/api/ai/token-stats`、`/api/ai/analyze`、`/api/ai/query`、修复提案现有结构不变。
  - `AiResultCache` 命中时仍不调用 sidecar，记录 `TokenUsage.zero()` 且 `cacheHit=true`。
  - **注意**：Harness 的 memory flush / consolidation / compaction 有额外 LLM 调用且可能异步；Phase 1 不启用，Phase 3 若启用必须纳入统计或显式关闭。
- **阶段控制**：`ai.autonomy.stage` 仍是唯一自动化开关，现有 `SystemConfigEnvironmentPostProcessor` 继续同步 `apm.ai.enabled`、`apm.ai.analysis.agent.enabled`、`apm.fix.enabled`；引擎开关用运维配置 `apm.ai.engine=legacy|agentscope`（默认 `legacy`），不放进系统设置 UI，避免与阶段模型冲突；`stage=off` 时不调用 sidecar，`readonly` 只注册只读工具，修复阶段才允许修复提案。
- **会话与持久化**：Phase 1 每次分析独立 `runId`、无长期记忆；Phase 2 对话查询可按需启用 `RedisAgentStateStore`（复用现有 Redis）或 `JsonFileAgentStateStore`，key 前缀 `apm:agentscope:`，隔离 `SESSION`/`USER`，禁止 `GLOBAL` 共享；Phase 3 修复继续由 `FixPipeline` 执行路径校验、唯一匹配、编译门禁、commit/push，Agent 仅产出提案。

### 5.3 分阶段计划

| 阶段 | 范围 | 主要工作 | 验收 |
|---|---|---|---|
| Phase 0（1–3 人日） | 技术验证 | 建最小 sidecar；验证当前模型服务（`sensenova-6.9-flash` 端点）的原生 tool calling、流式、`usage` 字段、`topK/seed/extraBody/stop` 透传 | 明确模型与参数兼容性；不接生产入口 |
| Phase 1（约 3–5 人日） | 只读分析 | `AiEngine`/`AgentScopeEngine`/HTTP 客户端；内部鉴权；工具回调桥；`ChatUsage`→`TokenUsage` 映射与记录；失败降级 | `/api/ai/analyze` 结构不变；Token 正确；sidecar 停机时自动回退；阶段行为不变 |
| Phase 2 | 对话查询 + 会话 | 接入查询工具与 `AgentStateStore`（Redis/JSON）；超时、步数、结果上限 | 多轮会话恢复、用户隔离、缓存与 Token 不回归 |
| Phase 3 | 修复 Agent | 修复提案 Agent（仓库只读检索 + 结构化 `FixProposal`），仍由 `FixPipeline` 执行；可选 Docker 沙箱 | 提案 schema 兼容、补丁门禁通过、失败回退 `CodeAgentService` |
| Phase 4 | 生产加固 | 分布式状态存储、Durable 长任务、OTel 链路、Token 统计持久化（可选） | 重启/多副本恢复、观测完善 |

---

## 六、方案 B：Server 对齐 AgentScope（JDK 17 + Spring Boot 4.0.x，内嵌）

> 目标：让 APM Server 与 AgentScope 2.0.5 使用同一代运行时（JDK 17 + Boot 4.0.x），从而可以直接引入 `agentscope-spring-boot-starter:2.0.5` / `agentscope-core:2.0.5`，无需 sidecar 进程和 HTTP 桥。

### 6.1 必须完成的工作清单与工作量

| 工作项 | 具体内容 | 估算（1 名熟悉项目的开发） |
|---|---|---|
| **1. 构建/模块拆分与 POM 升级** | 根 POM 与 Agent 解耦（Agent 保留 JDK8 + 旧 Boot/日志版本）；`apm-server` 引入 Boot 4.0.3 BOM、Java 17；`apm-all-in-one` 用 Boot 4.0.3 插件；`apm-common`/`apm-protocol` 保持 Java 8；MyBatis-Plus 换 `mybatis-plus-spring-boot4-starter:3.5.15`；默认 reactor/构建脚本拆分；`start-server.cmd`、README/AGENTS 更新 | 2–3 人日 |
| **2. Boot 4 源码适配** | `javax.annotation`→`jakarta.annotation`（5 文件 6 行）；`EnvironmentPostProcessor` 包迁移 + `spring.factories` key 更新；`AiConfig` 自动配置迁到 `AutoConfiguration.imports`；14 个文件 Jackson 2→3 迁移（或暂时用 `spring-boot-jackson2` 桥接）；H2 Console 模块确认 | 1.5–3 人日 |
| **3. 依赖收敛与冲突处理** | Jackson 2 覆盖 2.21.1；Protobuf 4.29.3 与 gRPC 1.58/3.24.4 的冲突验证/升级（可能需升级 gRPC 与 protoc 并回归 gRPC 收发）；OpenSearch 2.10 + Jakarta JSON 回归；MySQL/H2 驱动与 Boot 4/HikariCP 7 回归；MyBatis-Plus Boot4 starter 3.5.15 回归；AgentScope 传递依赖体积/冲突检查 | 2–4 人日（Protobuf/gRPC 可能再 +1–3 人日） |
| **4. 打包与全量回归** | 仓库当前**无自动化测试文件**，需手工回归：启动 `apm-all-in-one`（JDK17）；H2 / MySQL / OpenSearch 三种存储 profile；gRPC 接收与 Demo App（Java 8）上报；系统设置保存/重启生效（尤其 `EnvironmentPostProcessor` 注册）；UI 页面与 `/h2-console`；AI 分析/查询/Token 统计；Fix 编译门禁；AgentScope starter 启动冒烟 | 3–5 人日 |
| **合计（升级到可嵌入 AgentScope 的 Server 基线）** | — | **8–15 人日（约 2–3 周）**；保守预算 3–4 周 |
| **后续 AgentScope 业务接入** | 同方案 A 的 Phase 1–4（引擎抽象、工具桥/工具权限、Token 映射、分析/查询/修复流程、灰度降级） | 另计，不在上述 8–15 人日内 |

说明：
- 若只追求“能编译通过、本地能启动、只跑 H2 冒烟”，最快可能 **4–6 人日**，但不满足上线可信度；多存储（MySQL/OpenSearch）、gRPC、Agent、修复链路以及配置生效验证是回归的主要成本。
- 之前“仅升 JDK 17”的 2–4 人日，是方案 B 第 1 项的一部分；**仅升 JDK 17 无法消除 Boot 2.7 与 AgentScope 的依赖冲突**。
- 该估算默认由熟悉本仓库的开发者完成；若不熟悉 Boot 4/依赖冲突排查，建议乘 1.3–1.5 倍。

### 6.2 关键改动点（代码级）

1. **根 POM 拆分**：`pom.xml:14-19` 默认 reactor 去掉 `apm-agent` 或改为 profile；`pom.xml:29` 的 Boot 版本不能全局改到 4.0.3 而影响 Agent；将 Boot 4.0.3 BOM 下沉到 `apm-server/pom.xml` 与 `apm-all-in-one/pom.xml`；根 `pom.xml:190` 的 `slf4j-api:1.7.36` 移出或仅在 Agent 作用域保留。
2. **Java 目标**：`pom.xml:23-25` 根保持 1.8（供 `apm-common`/`apm-protocol`/Agent），Server 模块统一 17（删除 `apm-server-ai/pom.xml:39-40`、`apm-all-in-one/pom.xml:25-26` 的 11）。
3. **`apm-server/pom.xml:29-38` 的 opensearch profile**：Agent 拆出后，Server 全部 JDK 17，可直接把 `storage-opensearch` 纳入默认 Server reactor（减少 profile 特判）。
4. **存储 POM**：
   - `storage-spi/pom.xml:25` → `mybatis-plus-spring-boot4-starter`；
   - `storage-mysql/pom.xml:25` 建议改 `com.mysql:mysql-connector-j`（或保留 8.0.33 显式版本并回归）；
   - `storage-h2/pom.xml:25` H2 2.2.224 可先保留，需要时升 Boot 4 管理的 2.4.240；
   - `storage-h2` 增加 `spring-boot-h2console`（若 H2 Console 仍需使用）；
   - `storage-opensearch/pom.xml:25` 的 `spring-boot-autoconfigure` 无需改坐标，但版本由 Boot 4 管理，需回归 `OpenSearchStorageConfig`。
5. **Boot 4 注册文件**：
   - `apm-server/apm-server-core/src/main/resources/META-INF/spring.factories`：
     `org.springframework.boot.EnvironmentPostProcessor=com.apm.server.config.SystemConfigEnvironmentPostProcessor`
   - `apm-server/apm-server-ai/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`：
     `com.apm.server.ai.AiConfig`（`AiConfig` 的 `@Configuration` 可改为 `@AutoConfiguration`）
6. **Jackson 迁移清单**（1 处注解无需改）：
   - 修改 import：
     - `com.fasterxml.jackson.databind.ObjectMapper` → `tools.jackson.databind.ObjectMapper`（或 `tools.jackson.databind.json.JsonMapper`）
     - `com.fasterxml.jackson.databind.JsonNode` → `tools.jackson.databind.JsonNode`
     - `com.fasterxml.jackson.databind.node.ObjectNode/ArrayNode` → `tools.jackson.databind.node.ObjectNode/ArrayNode`
     - `com.fasterxml.jackson.core.type.TypeReference` → `tools.jackson.core.type.TypeReference`
   - 保留：`com.fasterxml.jackson.annotation.JsonIgnore`（`TokenUsage.java:3,55`）
   - 重点回归：`ObjectMapper` 默认配置差异、异常处理、REST 响应 JSON 字段/空值/时间格式（当前接口包含 DTO 与 `Map` 响应）。

### 6.3 方案 B 的风险

| 风险 | 说明 | 缓解 |
|---|---|---|
| **Boot 4 大版本升级行为变化** | Tomcat 11 / Servlet 6.1、HikariCP 7、Jackson 3 默认、自动配置模块拆分、`EnvironmentPostProcessor` 包与 key 迁移；仓库没有自动化测试，回归成本高 | 先做 JDK17 基线；再单独做 Boot 4 升级并建立接口冒烟；配置注册写启动断言/日志 |
| **Protobuf 4 与 gRPC 1.58 不兼容** | `apm-protocol` 使用 protoc 3.24.4 生成、gRPC 1.58；AgentScope 强制 protobuf-java 4.29.3 | Phase 0 实测；必要时同步升级 gRPC/protoc 到支持 Protobuf 4.33+ 的版本并回归；或隔离 AgentScope 的传递依赖 |
| **双 Jackson 体系（2.x + 3.x）** | 服务端 MVC 用 Jackson 3，AgentScope/OpenSearch 用 Jackson 2；两套包名不同可共存，但注解/序列化/依赖管理复杂 | 固定服务端业务代码统一 Jackson 3；AgentScope/OpenSearch 的 Jackson 2 隔离并锁定 2.21.1；编写 JSON 冒烟验证 |
| **MyBatis-Plus/生态版本错配** | Boot 4.0.x 与 `mybatis-plus-spring-boot4-starter` 版本需匹配（3.5.15 对 Boot 4.0.0，3.5.18/3.5.19 对 4.1.0） | 锁定 3.5.15 验证；不要贸然用 Boot 4.1/4.2 |
| **jar 体积/依赖审计** | AgentScope core 传递依赖多（OkHttp/Kotlin、K8s client、Aliyun OSS、Jedis、SQLite、tree-sitter 等） | 确认实际使用的模块；评估排除不用的扩展；核对许可证 |
| **模型与参数兼容未验证** | AgentScope OpenAI 扩展对当前模型端点、原生 tool calling、`topK/extraBody/seed` 的兼容性未知 | Phase 0 用真实端点验证并记录请求/响应 |
| **配置静默失效** | `EnvironmentPostProcessor` 新 key 错误时 Spring Boot 不报错，系统设置 JSON 不生效 | 启动后验证 `system-config.json` 中 AI/修复/TTL/Arthas 配置生效并写日志 |

---

## 七、路线对比与建议

| 维度 | A. sidecar（Boot 2.7 不动） | C. Server 对齐 AgentScope（Boot 4.0.3 + JDK17） |
|---|---|---|
| 前期升级成本 | 仅 sidecar 模块 JDK17；现有 Server 零 Boot 升级 | 8–15 人日（2–3 周）+ 风险缓冲 |
| 对现有功能回归面 | 小：只新增内部接口与引擎开关，旧链路保留 | 大：整个 Server 运行时、存储、gRPC、配置、UI、AI、Fix 都要回归 |
| AgentScope 依赖隔离 | 天然进程/依赖隔离，无 Boot 2.7/Jackson/protobuf 冲突 | 需在同一个 classpath 解决 Jackson 2/3、Protobuf 4、Reactor 等 |
| 运行形态 | 多一个本地进程（需管理启动/停止/端口/健康检查） | 单进程，部署更简单 |
| 调用开销 | 本机 HTTP + 工具回调（嵌套调用，需线程池/超时设计） | 进程内调用，无 HTTP 往返 |
| 官方 starter 支持 | 不用 starter，直接 core/扩展 | 可直接用 `agentscope-spring-boot-starter:2.0.5` |
| 适用场景 | 只为接入 AgentScope；希望快速验证、可回退 | 团队本来计划升级 Boot 4/统一 JDK17 运行时，或希望长期单进程内嵌 Agent |

**建议**：

1. 如果当前唯一目标是“让 AgentScope 尽快在 APM AI 能力里落地”，**优先方案 A（sidecar）**：用 Phase 0（1–3 人日）验证模型 tool calling / usage / 扩展参数，再做 Phase 1；无需碰 Boot 2.7 和全量存储回归。
2. 如果已经决定要把 Server 现代化到 Boot 4 + JDK 17，则把“JDK 17 基线（2–4 人日）”作为第一步，然后按 **方案 B/C 的 8–15 人日升级 Server**；升级期间用现有 `LlmClient` 保持 AI 功能可用，Boot 4 稳定后再直接内嵌 AgentScope，可省去 sidecar 的 HTTP/工具桥长期维护成本。
3. 若选择方案 C，建议先只做“升级基线 + 原功能回归”，**不要与 AgentScope 业务接入同批上线**；AgentScope 依赖（starter/模型扩展）在单独里程碑加入，以便问题归因。

---

## 八、待验证清单

- [ ] Phase 0：`agentscope-core:2.0.5` + `agentscope-extensions-model-openai:2.0.5` 在真实模型端点（`system-config.json` 当前 `endpoint` / `model=sensenova-6.9-flash`）上的原生 tool calling、流式、`ChatUsage` 字段与 `topK/seed/extraBody/stop` 支持。
- [ ] 若走方案 C：Boot 4.0.3 + `agentscope-spring-boot-starter:2.0.5` 的启动冒烟（starter 基于 Boot 4.0.1）。
- [ ] Protobuf 4.29.3 与 gRPC 1.58.0 / `protoc 3.24.4` 的兼容性实测及最小修复方案。
- [ ] MyBatis-Plus `3.5.15` Boot4 starter 与 Boot 4.0.3、H2 2.2.224/2.4.240、MySQL 8.0.33/9.6.0 的兼容性。
- [ ] Jackson 3 REST 输出与现有前端/接口字段一致；双 Jackson 共存下 OpenSearch/AgentScope 正常。
- [ ] Boot 4 下 `EnvironmentPostProcessor`（`org.springframework.boot.EnvironmentPostProcessor` key）与 `AutoConfiguration.imports` 加载生效，系统设置重启后确实生效。
- [ ] `/h2-console` 在 Boot 4 下可访问（确认是否需 `spring-boot-h2console` 依赖）。
- [ ] sidecar 模式下内部 Token 鉴权、只读工具白名单、回调并发/超时、失败降级。
- [ ] Harness 记忆/压缩额外 LLM 调用是否计入 Token（或禁用）。
- [ ] AgentScope core 传递依赖体积/许可证审计。

---

## 九、附录：本次核对来源

- 当前仓库：`pom.xml`、`apm-server/pom.xml`、各模块 `pom.xml`、`apm-server-core` 配置类、`apm-server-ai`、`apm-server-fix`、`apm-server-storage`、`apm-agent` POM、`system-config.json`、`application.yml`、`start-server.cmd`。
- Maven Central POM：
  - `org.springframework.boot:spring-boot-dependencies:4.0.3`（Spring Framework 7.0.5、Jackson 3.0.4、Jackson 2 BOM 2.20.2、Reactor 2025.0.3 → 3.8.3、SLF4J 2.0.17、Logback 1.5.32、SnakeYAML 2.5、Tomcat 11.0.18、H2 2.4.240、MySQL 9.6.0、Jakarta Annotation 3.0.0）
  - `org.springframework.boot:spring-boot-starter-web:4.0.3`、`spring-boot-starter-jackson:4.0.3`、`spring-boot-jackson2:4.0.3`、`spring-boot-starter-jdbc:4.0.3`、`spring-boot-h2console:4.0.3`
  - `io.agentscope:agentscope-core:2.0.5`、`agentscope-extensions-model-openai:2.0.5`、`agentscope-spring-boot-starter:2.0.5`
  - `com.baomidou:mybatis-plus-spring-boot4-starter:3.5.15 / 3.5.18 / 3.5.19`
- 官方文档/迁移资料：AgentScope Java v2.0.5 文档（架构、Harness、状态存储、模型扩展）、Spring Boot 4.0 迁移指南（Jackson 3 默认、`EnvironmentPostProcessor` 迁移、starter 模块化）。
- 未验证项均已在正文与清单中标注；本仓库当前无 `*Test.java` 自动化测试文件，上述回归均需手工执行。
