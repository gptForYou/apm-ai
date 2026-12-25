# apm-ai

apm-ai 是一个轻量级分布式链路追踪与 APM 系统（含 AI 日志分析、在线诊断与 AI 修复流水线），采用 Java Agent + gRPC 上报 + Spring Boot 服务端 + Vue 3 Web UI 的架构，对标 SkyWalking 简化实现。

> 品牌名为 `apm-ai`；为保持兼容，Maven 坐标（`com.apm:*` / `apm-*`）、Java 包名（`com.apm.*`）与配置前缀（`apm.*`）保持不变。

## 特性

- **链路追踪**：Java Agent 通过 ByteBuddy 无侵入埋点，采集 ENTRY / EXIT / LOCAL 三类 Span，支持跨服务传播（`X-APM-TraceId` / `X-APM-SpanId` / `X-APM-Service`）
- **服务拓扑**：基于 ExitSpan 的 `peer` 与服务端 Entry 关联自动推导拓扑关系，ECharts 力导向图展示节点、调用关系、CPM、延迟与错误率
- **日志与 JVM 指标**：log4j2 插件按 TraceId 关联上报日志；Agent 采集 JVM 指标，Server 提供指标查询
- **存储可插拔**：默认 OpenSearch（BM25 全文检索），可切换 H2（内嵌零配置）或 MySQL，通过配置一键切换
- **AI 日志分析**：异常日志自动聚合与手动分析，支持只读多轮 Agent、对话查询、结果缓存、Token 用量统计，兼容 OpenAI 协议的多个模型厂商及扩展采样参数
- **AI 修复流水线（阶段门禁）**：以 `ai.autonomy.stage` 为唯一自动化开关，支持修复提案、人工确认、分支创建、补丁应用、编译门禁与推送；默认处于 `readonly` 阶段且修复未启用
- **在线诊断**：集成 Arthas HTTP API，支持异常/慢请求自动诊断与手动诊断，按实例路由
- **内置 Web UI**：Vue 3 + ant-design-vue + ECharts，提供 Trace 查询/详情、拓扑图、日志查询、JVM 监控、数据库调用、AI 分析、系统设置与诊断页面

## 架构

```
┌──────────────────────────────────────────────────────────────┐
│                        业务应用（JDK 8+）                       │
│  apm-agent-all（-javaagent 挂载）                              │
│  springmvc / service / jdbc / mysql / oracle / beetlsql /     │
│  redis / httpclient / log4j2 / jvm-metrics                    │
└───────────────┬──────────────────────────────────────────────┘
                │ gRPC :5299（批量上报 Trace / Log / Metric）
                ▼
┌──────────────────────────────────────────────────────────────┐
│                apm-server（JDK 17 / Spring Boot 4）           │
│  TraceReceiver / LogReceiver / MetricReceiver                 │
│  TopologyAnalyzer / AutoDiagnose / AI 分析 / Fix 流水线        │
│        │                                                      │
│        ▼                                                      │
│  TraceStorage / LogStorage / MetricStorage                    │
│  OpenSearch（默认）｜ H2 ｜ MySQL                               │
│        │                                                      │
│        ▼                                                      │
│  REST API :52599 + 内嵌 Web UI（Vue 3 静态资源）                │
└──────────────────────────────────────────────────────────────┘
```

## 模块结构

| 模块 | 说明 |
| --- | --- |
| `apm-protocol` | Protobuf 协议定义（trace / log / metric），保持 Java 8 字节码 |
| `apm-common` | 公共模型与常量：Span、TraceContext、DTO 等，保持 Java 8 字节码 |
| `apm-agent/apm-agent-core` | Agent 启动引导、ByteBuddy 插桩、gRPC 上报、配置加载 |
| `apm-agent/apm-agent-plugins` | 插件：`plugin-springmvc`、`plugin-service`、`plugin-jdbc`、`plugin-mysql`、`plugin-oracle`、`plugin-beetlsql`、`plugin-redis`、`plugin-httpclient`、`plugin-log4j2`、`plugin-jvm-metrics` |
| `apm-agent/apm-agent-all` | Agent 聚合产物（shade 打包，含 ByteBuddy / gRPC 等依赖） |
| `apm-server/apm-server-core` | Spring Boot 服务端核心：gRPC 接收、拓扑分析、查询 API、系统配置、诊断、Web UI 静态资源 |
| `apm-server/apm-server-harness` | 共享 AgentScope/Harness 模块（JDK 17）：`agentscope-core` + `agentscope-harness` + OpenAI 模型扩展的唯一依赖落点，提供模型/状态存储/沙箱工厂与只读 Harness 装配，供 AI 与修复模块共用 |
| `apm-server/apm-server-ai` | AI 分析：LLM 客户端、只读 AnalysisAgent/AgentScope 引擎、对话查询、缓存与 Token 统计 |
| `apm-server/apm-server-fix` | AI 修复提案、Git 操作、编译门禁与推送流水线（复用共享 Harness 模块，执行仍由 FixPipeline 负责） |
| `apm-server/apm-server-agentflow` | Multi-Agent Phase A：分析 → 代码定位 → 补丁提案 → confirm-fix 人工确认 / auto-fix+autonomous 自动执行（复用 FixPipeline） |
| `apm-server/apm-server-storage` | 存储 SPI（MyBatis-Plus Boot4）及 `storage-h2` / `storage-mysql` / `storage-opensearch` 实现 |
| `apm-server/apm-server-ui` | 前端源码（Vue 3 + Vite + ECharts），构建产物拷入 server-core 静态目录 |
| `apm-all-in-one` | 可执行聚合 jar（包含 Server 与 OpenSearch 存储模块），开发模式一键启动 |
| `demo-app` | 示例应用（Spring Boot 2.7 / Java 8 + H2 + BeetlSQL），用于演示埋点、链路、日志与诊断 |
| `docs/` | 设计与评估文档（如 `docs/agentscope-java-integration-design.md`） |

## 快速开始

### 环境要求

- **Server**：JDK 17+（开发环境可用 `D:\jdk17`）、Maven 3.6+
- **Agent / `apm-common` / `apm-protocol` / demo-app**：保持 Java 8 兼容，使用 JDK 8 构建（均要求 `maven.compiler.source/target=1.8`）
- **OpenSearch**：默认存储为 OpenSearch 2.x，默认地址 `http://127.0.0.1:9200`；可使用 `--apm.storage.type=h2` 零依赖启动
- **Redis**：demo-app 的 Redis 测试接口与 AgentScope `state-store=redis`（复用服务端共享 `spring.data.redis`）共用（默认端口 `6379`）

### 1. 构建

Server 与 Agent 的目标 JDK 不同，请分开构建并分别指定 `JAVA_HOME`：

```bash
# 服务端 + all-in-one（JDK 17）
JAVA_HOME=/path/to/jdk17 mvn -pl apm-all-in-one -am clean package -DskipTests

# Agent（JDK 8）
JAVA_HOME=/path/to/jdk8 mvn -pl apm-agent/apm-agent-all -am clean package -DskipTests

# 示例应用（JDK 8，独立父子 POM）
JAVA_HOME=/path/to/jdk8 mvn -f demo-app/pom.xml package -DskipTests

# 前端（修改 UI 后执行；产物自动拷入 apm-server-core/src/main/resources/static）
cd apm-server/apm-server-ui && npm install && npm run build
```

Windows 下可直接使用根目录脚本（按本机 JDK/产物路径调整）：

- `start-server.cmd`：使用 JDK 17 启动 `apm-all-in-one`，日志写入 `apm-server-stdout.log` / `apm-server-stderr.log`
- `start-demo-app.cmd`：使用 Java 8 挂载 Agent 启动 `demo-app`，日志写入 `demo-app-stdout.log` / `demo-app-stderr.log`

产物：

- Agent：`apm-agent/apm-agent-all/target/apm-agent-all-1.0.0-SNAPSHOT.jar`
- 服务端：`apm-all-in-one/target/apm-all-in-one-1.0.0-SNAPSHOT.jar`
- 示例应用：`demo-app/target/demo-app-1.0.0.jar`

### 2. 启动服务端（JDK 17）

```bash
# 默认使用 OpenSearch 存储，需先启动 OpenSearch（127.0.0.1:9200）
java -jar apm-all-in-one/target/apm-all-in-one-1.0.0-SNAPSHOT.jar

# 或使用 H2 零依赖启动
java -jar apm-all-in-one/target/apm-all-in-one-1.0.0-SNAPSHOT.jar --apm.storage.type=h2
```

- gRPC 接收端口：`5299`（可用 `--apm.receiver.grpc-port` 或 `-Dapm.receiver.grpc-port` 覆盖）
- Web 端口：`52599`，浏览器访问 http://localhost:52599
- H2 控制台：http://localhost:52599/h2-console（`spring.h2.console.enabled=true`，需 `spring-boot-h2console` 模块）
- 本地运行配置默认读取工作目录下的 `system-config.json`；可用 `-Dapm.system-config.file=/path/to/system-config.json` 指定其他位置
- 启动后会在日志中打印 `[SystemConfig] Loaded config from ...`

### 3. 启动示例应用（JDK 8 + Agent）

```bash
java -javaagent:apm-agent/apm-agent-all/target/apm-agent-all-1.0.0-SNAPSHOT.jar \
     -Dapm.agent.service.name=demo-app \
     -Dapm.backend_url=localhost:5299 \
     -jar demo-app/target/demo-app-1.0.0.jar
```

`demo-app` 未携带本地数据源配置，默认使用内存 H2；如需连接 MySQL，可通过 `--spring.datasource.*` 参数或本地 profile 配置传入。访问 `http://localhost:8080/api/orders/1001` 产生调用链，然后在 UI 中查看 Trace 与拓扑图。

常用测试接口：

- `POST /api/crud/users`（`name`、`email`）、`POST /api/crud/orders`（`userId`、`product`、`amount`）
- `GET /api/db/users`、`GET /api/db/orders`、`GET /api/db/slow`、`GET /api/db/test`
- `GET /api/users/U001/stats`、`GET /api/users/U001/orders`
- `GET /api/redis/setget?key=xxx&value=xxx`（需 Redis）
- `GET /api/orders/{orderId}/fault`（生成 error trace，返回 500）
- `GET /api/chain/call`、`GET /api/chain/error`、`GET /api/chain/slow`（跨服务/异常/慢调用测试）

## Agent 配置

配置优先级：**JVM `-D` 参数 > `apm-config.properties` 文件 > 默认值**。配置文件需位于应用的 classpath 根目录。

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `apm.agent.service.name` | `unknown-service` | 服务名 |
| `apm.backend_url` | `localhost:5299` | 服务端 gRPC 地址（别名 `apm.agent.server.address`） |
| `apm.sample_rate` | `1.0` | 采样率（0~1） |
| `apm.max_span_count` | `300` | 单 Trace 最大 Span 数 |
| `apm.report_batch_size` | `50` | 批量上报条数 |
| `apm.report_interval_ms` | `2000` | 上报间隔（毫秒） |
| `apm.ignore_suffix` | `.jpg,.css,.js,.png,.gif,.ico` | 忽略的请求后缀 |
| `apm.plugins_disabled` | （空） | 禁用的插件，逗号分隔（如 `springmvc,service`） |
| `apm.agent.scan.packages` | （空） | ServicePlugin 扫描的业务包前缀（逗号分隔） |
| `apm.agent.arthas.enabled` | `false` | 是否自 attach Arthas 并上报实例地址 |
| `apm.agent.arthas.port` | `8563` | Arthas HTTP API 端口 |
| `apm.agent.arthas.telnet-port` | 自动推导（端口-4905，最小 3658） | Arthas telnet 端口 |
| `apm.agent.arthas.home` | （空） | Arthas 安装目录（含 `arthas-boot.jar`） |
| `apm.agent.arthas.java` | （空） | 运行 Arthas 的 JDK `java` 路径（需要 `tools.jar`） |
| `apm.debug.log` | （空） | Agent 调试日志文件路径 |
| `apm.log4j.sql.path` | （空） | log4j2 插件可选 SQL 落盘路径（本地调试用，勿提交） |

示例 `apm-config.properties`：

```properties
apm.agent.service.name=demo-app
apm.backend_url=localhost:5299
apm.report_batch_size=10
apm.report_interval_ms=1000
```

## 插件列表

| 插件 | 拦截目标 | 采集内容 |
| --- | --- | --- |
| `springmvc` | `DispatcherServlet#doDispatch` | HTTP 入口 Span（ENTRY） |
| `service` | `@Service` / `@Controller` 方法（按 `apm.agent.scan.packages`） | 本地方法 Span（LOCAL） |
| `jdbc` | JDBC `Driver#connect`、`Connection#prepareStatement` 执行 | 数据库 Span（EXIT），自动解析 JDBC URL 得到真实 peer（mysql/oracle/h2 等），打 `db.type` / `db.peer` tag |
| `mysql` | MySQL 驱动连接 | MySQL 连接与 SQL 执行增强采集 |
| `oracle` | Oracle 驱动连接 | Oracle 驱动版本适配与 SQL 执行采集 |
| `beetlsql` | BeetlSQL 拦截器 | SQL 执行上下文与数据库 Span |
| `redis` | Jedis 命令 | Redis 调用 Span（EXIT） |
| `httpclient` | Apache HttpClient 请求 | 外部 HTTP 调用 Span（EXIT） |
| `log4j2` | log4j2 日志事件 | 日志上报并与当前 TraceId 关联 |
| `jvm-metrics` | 定时采集 | JVM 指标（堆、线程、GC 等）上报 |

## 配置与密钥管理

服务端配置遵循优先级：**JVM 系统属性 / 环境变量 > `system-config.json` > `application.yml` 默认值**。其中 `system-config.json` 中的配置由 `SystemConfigEnvironmentPostProcessor` 在启动早期注入 Spring Environment，因此保存后需重启服务生效。

### 敏感信息处理

- `ai.apiKey`、`fix.token` 等敏感字段不会明文写入 `system-config.json`：通过系统设置页面保存时，由 `SecretStore` 使用 **AES-256-GCM** 加密后写入同目录的 `system-config.secrets.json`，密钥保存在同目录的 `system-config.secrets.key`；查询接口只返回脱敏值（`****`）。
- 环境变量优先级高于加密文件，推荐生产环境使用环境变量注入：

| 环境变量 | 用途 |
| --- | --- |
| `DASHSCOPE_API_KEY` | 对应 `apm.ai.llm.apiKey`（默认百炼模型密钥） |
| `APM_AGENTSCOPE_REDIS_PASSWORD` | 覆盖 `apm.ai.agentscope.redisPassword`（AgentScope Redis 状态存储密码，留空使用 `spring.data.redis.password`） |
| `APM_REDIS_HOST` / `APM_REDIS_PORT` / `APM_REDIS_DATABASE` / `APM_REDIS_PASSWORD` | 服务端共享 Redis 连接（`spring.data.redis.*`），AgentScope `state-store=redis` 复用该连接 |
| `APM_FIX_GIT_TOKEN` | 对应 `apm.fix.git.token`（Git 仓库 Personal Access Token） |
| `APM_FIX_REPO_URL` | 对应 `apm.fix.git.repo-url` |
| `OPENSEARCH_URIS` | OpenSearch 地址列表，逗号分隔 |
| `OPENSEARCH_USERNAME` / `OPENSEARCH_PASSWORD` | OpenSearch 认证信息 |
| `OPENSEARCH_INDEX_PREFIX` | 索引前缀（默认 `apm-`） |
| `OPENSEARCH_MAX_RESULT_WINDOW` / `OPENSEARCH_MAX_LOG_DAYS` / `OPENSEARCH_TIME_ZONE` | OpenSearch 查询窗口、日志保留天数、时区 |

- `application.yml` 中不再包含真实密钥，敏感项默认均为 `${ENV_VAR:}` 占位。
- `.gitignore` 已忽略 `system-config.json`、`*.secrets.json`、`*.secrets.key`、`*.log`、`apm-logs.sql` 等本地运行数据；**请勿将任何密钥、令牌、数据库口令提交到 Git**。若密钥曾出现在提交历史或公开渠道，应立即轮换/作废，而不能只依赖历史重写。

### 分析引擎与 AgentScope

`apm.ai.engine` 选择只读分析实现，默认 `legacy`（现有 `LlmClient` + `AnalysisAgent`），可选 `agentscope`（共享模块 `apm-server-harness` 的 `HarnessAgent` 只读分析；初始化/调用失败自动回退 legacy）。该配置与 `apm.ai.agentscope.*` 均支持系统设置页（下拉选择，保存到 `system-config.json`）与配置文件（`application.yml` / 直接编辑 `system-config.json`；系统属性/环境变量优先），**保存后重启生效**：

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `apm.ai.engine` | `legacy` | `legacy` / `agentscope`；非法值回退 `legacy` |
| `apm.ai.agentscope.state-store` | `memory` | `memory`（无落盘）/ `json-file`（写 `state-store-path`）/ `redis`（复用服务端共享 `spring.data.redis`，不可用时回退 `memory`） |
| `apm.ai.agentscope.state-store-path` | `./data/agentscope/state` | 仅 `json-file` 使用；不得指向源码/系统敏感目录，默认目录已加入 `.gitignore` |
| `apm.ai.agentscope.sandbox` | `none` | `none` / `docker`；**仅权限 4（`autonomous`）可用**，其他阶段强制 `none`；权限 4 + Docker 时 `FixPipeline` 在临时副本上应用变更并在容器内执行 `build.command`（可含 Shell / 任意文件修改），成功后回写并提交；Git 写仍由 FixPipeline 控制 |
| `apm.ai.agentscope.sandbox-image` | `ubuntu:22.04` | 仅 `docker` 使用，需宿主机 Docker CLI 可用；不可用时修复失败，不回退宿主机执行 |

`agentscope` 引擎仅注册 6 个只读工具（日志/Trace/慢链路/指标/拓扑/服务列表），仍受 `ai.autonomy.stage` 门禁约束；默认 `memory` + `none` 不落盘、不调用 Docker。**`sandbox=docker` 仅与权限 4（`autonomous`）配套使用，其他阶段会强制 `none`。** 详细设计与 Phase 0/1 验证记录见 `docs/agentscope-java-integration-design.md`。

### AI 自动化阶段

`ai.autonomy.stage` 是 AI 自动化的唯一总开关（保存到系统配置后需重启生效）：

| 阶段 | AI 分析 | AI 修复 | 行为 |
| --- | --- | --- | --- |
| `off` | 关闭 | 关闭 | `apm.ai.enabled=false`、`apm.ai.analysis.agent.enabled=false`、`apm.fix.enabled=false` |
| `readonly`（默认） | 开启 | 关闭 | 只读分析与查询；不注册修复接口 |
| `confirm-fix` | 开启 | 开启 | 生成修复提案，需人工调用确认接口后执行流水线 |
| `auto-fix` | 开启 | 开启 | 生成修复提案并自动提交流水线执行 |
| `autonomous` | 开启 | 开启 | 同 `auto-fix` 自动执行逻辑；权限 4 + Docker 时 `FixPipeline` 在临时副本上应用变更并在容器内执行 `build.command`（Shell / 任意文件修改），成功后回写并提交 |

启用修复前还需配置 `fix.git.repo-url`（或 `APM_FIX_REPO_URL`）、默认分支与可选的仓库令牌。

## REST API

| 接口 | 说明 |
| --- | --- |
| `GET /api/traces?service=&start=&end=&traceId=&endpoint=&status=error\|ok&minDuration=&maxDuration=&sort=startTime\|duration&order=desc\|asc&limit=20&offset=0` | Trace 列表（多条件过滤） |
| `GET /api/traces/{traceId}` | 单条 Trace 详情（含全部 Span） |
| `GET /api/topology?duration=3600000` | 服务拓扑（`duration` 时间窗口，毫秒，默认 1 小时） |
| `GET /api/logs?start=&end=&level=&traceId=&limit=100&offset=0` | 日志查询 |
| `GET /api/metrics?` / `GET /api/metrics/services` | JVM 指标查询 / 服务列表 |
| `GET /api/database/sqls` / `GET /api/database/instances` | 数据库 SQL 调用查询 / 实例列表 |
| `GET /api/config` / `GET /api/config/{section}` | 获取全部或指定分区配置（脱敏） |
| `PUT /api/config/{section}` / `PUT /api/config` | 保存配置（敏感字段加密落盘，重启生效） |
| `POST /api/config/ai/test` | 测试当前 AI 配置连通性 |
| `GET /api/ai/test` | AI 连通性/配置测试 |
| `POST /api/ai/analyze` / `POST /api/ai/query` | AI 日志分析 / 对话查询（带缓存与 Token 统计） |
| `GET /api/ai/token-stats` | AI 分析/查询/修复的 Token 用量与缓存命中统计 |
| `POST /api/ai/fix/propose` | 生成修复提案（需 `apm.fix.enabled=true`） |
| `GET /api/ai/fix/{proposalId}` / `GET /api/ai/fix/{proposalId}/status` | 查看修复提案 / 执行状态 |
| `POST /api/ai/fix/{proposalId}/confirm` / `POST /api/ai/fix/{proposalId}/cancel` | 人工确认执行 / 取消修复提案 |
| `GET /api/diagnose/instances` / `GET /api/diagnose` / `POST /api/diagnose` / `GET /api/diagnose/{id}` | Arthas 实例、诊断记录与触发诊断 |

## 存储切换

默认使用 **OpenSearch**（`apm.storage.type: opensearch`），需先启动 OpenSearch 2.x；开发调试可使用内嵌 H2（`--apm.storage.type=h2`）。也可在 `application.yml` 或 `system-config.json` 中切换为 MySQL（`apm.storage.type: h2 | mysql | opensearch`）。

OpenSearch 默认配置见 `apm-server/apm-server-core/src/main/resources/application.yml`，可通过环境变量覆盖（见上表）。切换 MySQL 示例：

```yaml
apm:
  storage:
    type: mysql        # h2 | mysql | opensearch
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/apm?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai
    driver-class-name: com.mysql.cj.jdbc.Driver
    username: root
    password: ${APM_DB_PASSWORD:}
```

> 数据库口令请通过环境变量或密钥管理系统注入，不要写入 `application.yml` 或提交到仓库。

## 前端开发

```bash
cd apm-server/apm-server-ui
npm install
npm run dev      # 开发模式，Vite 代理 API 到 :52599
npm run build    # 构建产物拷贝至 apm-server-core/src/main/resources/static
```

修改 UI 后需重新构建 Server；浏览器请硬刷新（Ctrl/Cmd+Shift+R）以加载新的静态资源。

## 技术栈

- Java 17（Server / All-in-One）、Java 8（Agent、`apm-common`、`apm-protocol`、demo-app）、Maven 多模块
- Spring Boot 4.0.3、Spring Framework 7、Jackson 3、MyBatis-Plus 3.5.15（`mybatis-plus-spring-boot4-starter`）
- gRPC 1.58、Protobuf 3.24
- ByteBuddy 1.10（Agent 无侵入插桩）
- OpenSearch Java Client 2.10 / H2 2.x / MySQL 8.0
- Vue 3、ant-design-vue、ECharts 5、Vite

## 文档索引

- `docs/multi-agent-fix-design.md`：Multi-Agent 修复系统设计（问题分析 → 代码定位 → 补丁 → 验证 → 审查 → 提交/推送）
- `docs/agentscope-java-integration-design.md`：AgentScope Java 集成评估、共享 `apm-server-harness` 设计、Phase 0/1 验证记录与回滚策略
- `docs/agentscope-java-integration-plan.md`：apm-ai 引入 AgentScope Java 2.0.5 的分阶段实施计划（Phase 0 依赖与 HarnessAgent 只读装配验证 → Phase 1 只读分析 → Phase 2 会话状态 → Phase 3 修复提案 → Phase 4 生产加固）
- `Java日志AI分析_调研与APM规划.md`：AI 日志分析调研与 APM 规划
- `AGENTS.md`：开发约定、端口/脚本与构建回归步骤
- 提交历史与远程仓库：`https://gitee.com/willdas/apm-ai.git`、`https://github.com/gptForYou/apm-ai.git`
