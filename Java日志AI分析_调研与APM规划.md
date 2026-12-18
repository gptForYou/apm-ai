# 自研 APM 系统 —— 调研规划与实施记录

> 面向中小团队 / 学习 / 二次开发场景的轻量级、AI-first 分布式链路追踪与日志分析系统。
> 架构：**Java Agent（ByteBuddy 无侵入埋点）→ gRPC 上报 → Spring Boot OAP → Web UI**，对标 SkyWalking 简化实现。
> 本文件为调研结论、总体规划与实施进度的统一文档（实施进度实时更新）。

---

## 一、调研与定位

### 1.1 调研背景

围绕「Java 项目日志 AI 分析」完成调研，重点参考了 LogAI、SkyWalking 的 AI 演进、Loglizer / LogDeep 日志异常检测、Loki AI Agent 等方案（完整来源见第五节）。核心结论：

- 传统日志分析停留在「规则匹配 + 人工检索」，无法回答**异常根因**与**修复建议**；
- APM 三支柱（Trace / Metrics / Log）是 AI 分析的**数据底座**，需先建好采集与关联能力；
- SkyWalking 的 AI 能力「偏规则」，本项目定位 **AI-first**，把三大 AI 能力（日志归因 / 根因定位 / 对话式查询）作为内置核心。

### 1.2 项目定位

参照 SkyWalking 核心能力，做一个精简版、AI-first 的 APM 系统。 https://skywalking.apache.org/#demo

**与 SkyWalking 的差异：**

| 维度 | SkyWalking | 本项目 |
|------|-----------|--------|
| 体量 | 100万+行代码，200+ 插件 | 精简核心，~20 个高频插件 |
| AI 能力 | 近期加入，偏规则 | AI-first，三大 AI 能力内置 |
| 部署复杂度 | OAP + ES + UI + Agent | 支持 All-in-One 单 jar 启动 |
| 扩展性 | 插件多但学习曲线陡 | 插件 SPI 简化，5 分钟写一个 |
| 目标场景 | 大规模生产 | 中小团队 / 学习 / 二次开发 |

### 1.3 技术约束

**全项目基于 JDK 1.8，不使用 Java 9+ 语法和 API。**

---

## 二、总体规划

### 2.1 架构总览

项目分为两个独立部署单元：**Agent**（挂载在业务应用侧）和 **Server**（包含后端引擎 + UI 界面）。

```
┌───────────────────────────────────────────────────────────────────────┐
│                         Server（独立部署）                             │
│                                                                       │
│  ┌─────────────────────────────────────────────────────────────────┐  │
│  │  UI 层 (Vue 3 + Ant Design Vue + ECharts + 拓扑图)              │  │
│  │  内嵌于 Server，通过 REST / WebSocket 与后端交互                  │  │
│  └────────────────────────────────┬────────────────────────────────┘  │
│                                   │                                   │
│  ┌────────────────────────────────▼────────────────────────────────┐  │
│  │  OAP 引擎 (Spring Boot 2.7)                                     │  │
│  │  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌───────────────────┐  │  │
│  │  │ Receiver │ │ Analyzer │ │  Alert   │ │   AI Engine       │  │  │
│  │  │ (gRPC/   │ │(Disruptor│ │ (规则+   │ │ (日志归因/根因/   │  │  │
│  │  │  HTTP)   │ │ +时间窗) │ │  AI告警) │ │  对话式查询)      │  │  │
│  │  └──────────┘ └──────────┘ └──────────┘ └───────────────────┘  │  │
│  │  └──── 另有：Topology（拓扑推导）/ Diagnose（Arthas 诊断） ────┘  │  │
│  └────────────────────────────────┬────────────────────────────────┘  │
│                                   │                                   │
└───────────────────────────────────┼───────────────────────────────────┘
                                    │
┌───────────────────────────────────▼───────────────────────────────────┐
│                          存储层 (Storage)                              │
│   OpenSearch（日志/向量 RAG）/ MySQL(元数据) / Redis(缓存)            │
│   （已落地：H2 内嵌 / MySQL / OpenSearch 三套，`apm.storage.type` 统一切换）│
└───────────────────────────────────▲───────────────────────────────────┘
                                    │ gRPC / HTTP
┌───────────────────────────────────┴───────────────────────────────────┐
│                    Agent（挂载于业务应用，独立 jar）                    │
│        ByteBuddy 字节码增强 / 插件 SPI / 异步批量上报                  │
└───────────────────────────────────────────────────────────────────────┘
```

**Maven 工程结构：**

```
apm-parent/                          ← 父 POM（依赖 BOM + 插件管理）
│
├── apm-protocol/                    ← Protobuf 定义（.proto → gRPC Stub）
│   └── src/main/proto/
│       ├── trace.proto              ← TraceSegmentReport / SpanObject
│       ├── log.proto                ← LogReport
│       └── metric.proto             ← MetricReport（JVM / 服务指标）
│
├── apm-agent/                       ← Agent 侧（最终产物：独立 jar）
│   ├── apm-agent-core/              ← 核心引擎
│   │   └── src/main/java/.../
│   │       ├── AgentBootstrap.java  ← premain() 入口
│   │       ├── bytebuddy/           ← AgentBuilder + ElementMatcher
│   │       ├── context/             ← TraceContext / Span / ThreadLocal 栈
│   │       ├── reporter/            ← GRPCReporter（异步批量上报）
│   │       ├── config/              ← 配置加载（properties + -D 参数）
│   │       └── plugin/              ← Plugin SPI 接口定义
│   │
│   ├── apm-agent-plugins/           ← 插件集合（每个插件一个子目录）
│   │   ├── plugin-springmvc/        ← 拦截 DispatcherServlet（Entry Span）
│   │   ├── plugin-service/          ← 拦截 @Service/@Controller（Local Span）
│   │   ├── plugin-jdbc/             ← JDBC 通用驱动拦截（SQL Exit Span）
│   │   ├── plugin-mysql/            ← MySQL Connector 拦截
│   │   ├── plugin-oracle/           ← Oracle JDBC (ojdbc6/7) 拦截
│   │   ├── plugin-beetlsql/         ← BeetlSQL 拦截
│   │   ├── plugin-httpclient/       ← 跨进程调用（HttpURLConnection/OkHttp/Apache）
│   │   ├── plugin-redis/            ← Jedis 命令拦截（Exit Span，拓扑 REDIS 节点）
│   │   ├── plugin-log4j2/           ← Appender 注入 traceId + 日志上报
│   │   └── plugin-jvm-metrics/      ← JVM 指标采集（JMX：堆/线程/GC/CPU）
│   │
│   └── apm-agent-all/               ← 打包模块（shade 为单 jar）
│
├── apm-server/                      ← Server 侧（最终产物：fat jar，含 UI）
│   ├── apm-server-core/             ← OAP 引擎
│   │   └── src/main/java/.../
│   │       ├── receiver/            ← gRPC Service（Trace/Log/Metric 接收）
│   │       ├── analyzer/            ← Span 事件处理（Producer/Handler）
│   │       ├── topology/            ← 服务拓扑推导（ExitSpan peer 关联）
│   │       ├── diagnose/            ← Arthas 在线诊断（网关/调度/注册/结果）
│   │       ├── query/               ← REST Query API（traces/topology/logs/database/metrics）
│   │       └── config/              ← Spring Boot 配置
│   │
│   ├── apm-server-storage/          ← 存储 SPI + 实现
│   │   ├── storage-spi/             ← 接口抽象（Trace/Log/JvmMetric + MyBatis 骨架）
│   │   ├── storage-mysql/           ← MySQL 实现
│   │   ├── storage-h2/              ← H2 实现（All-in-One 开发模式）
│   │   └── storage-opensearch/      ← OpenSearch 实现（Trace/Log/JVM 指标 + 全文检索）
│   │
│   └── apm-server-ui/               ← 前端（构建产物打入 Server jar）
│       ├── package.json             ← Vue 3 + Vite + Ant Design Vue + ECharts
│       └── src/
│           ├── views/               ← Trace列表/详情、拓扑、日志、数据库、JVM、诊断
│           ├── api/                 ← 后端接口封装
│           └── router/              ← 路由
│
├── apm-common/                      ← 公共工具（Agent/Server 共用）
│   └── src/main/java/.../
│       ├── model/                   ← Span / Trace / Metric POJO（含 Topology DTO）
│       ├── context/                 ← 上下文模型
│       └── constants/               ← 常量
│
├── apm-all-in-one/                  ← All-in-One 打包（开发模式单 jar）
│   └── 内嵌 H2 + gRPC + 静态 UI 资源
│
└── demo-app/                        ← 示例应用（演示埋点/慢/异常/跨进程/Redis）
```

### 2.2 关键技术选型

| 层面 | 选型 | 理由 |
|------|------|------|
| Agent 字节码增强 | ByteBuddy 1.10.x | 完美支持 Java 8 |
| Agent-Server 通信 | gRPC 1.58 + Protobuf 3 | 高性能二进制协议 |
| OAP 框架 | Spring Boot 2.7.18 + Spring MVC | Java 8 最高可用 Boot 版本 |
| 高吞吐缓冲 | Disruptor 3.4 + @Async 线程池 | 替代 WebFlux，无锁环形队列 |
| 流式聚合 | 内存时间窗 + ScheduledExecutor | 初期简单，后期可换 Flink |
| Trace/Log 存储 | H2（开发） / MySQL 8.0（生产） / **OpenSearch（全文检索）** | 三套已落地，`apm.storage.type` 统一切换；OpenSearch BM25 检索支撑 AI |
| 指标存储 | JVM 指标存 H2/MySQL | 时序聚合（ClickHouse）预留 |
| 元数据/配置 | MySQL 5.7 / 8.0 | 服务注册、告警规则、用户配置 |
| 缓存 | Redis (Lettuce / Jedis) | AI 响应缓存、热点查询 |
| 前端 | Vue 3 + Ant Design Vue + ECharts | 不受 JDK 限制 |
| 拓扑图可视化 | ECharts 力导向图 | 服务拓扑、链路瀑布图 |
| AI 大模型 | OpenAI API / 兼容接口（Ollama 私有化可选） | 灵活切换，支持私有化（预留） |
| 向量检索 (RAG) | **OpenSearch k-NN（替代 Milvus）** | 日志/Trace 语义检索，与全文检索共库做 Hybrid Search（Phase 4 增强项） |
| 工具库 | Lombok + Guava + Hutool | 弥补 Java 8 语法不足 |

### 2.3 六期实施计划

#### Phase 1：骨架 + 最小链路（2~3 周）✅

搭建 Maven 多模块工程，跑通 Agent → OAP → UI 最小闭环：Agent 拦截 Spring MVC 生成 Span，gRPC 上报，OAP 接收存储，UI 展示瀑布图。

#### Phase 2：Agent 插件体系 + Trace 完善（3~4 周）✅

| 任务 | 要点 | 状态 |
|------|------|------|
| 插件 SPI 机制 | Plugin 接口 + PluginBootstrap 自动发现 | ✅ |
| 核心插件 | Service / **JDBC** (SQL Span) / HttpClient / Redis / BeetlSQL | ✅ |
| 数据库驱动插件 | **Oracle JDBC (ojdbc6/7)** / MySQL Connector | ✅ |
| 跨进程上下文传播 | HTTP Header 注入 `X-APM-TraceId/SpanId/Service` | ✅ |
| 异步传播 | TransmittableThreadLocal / MQ 消息属性 | 预留 |
| 采样策略 | 固定比率（`apm.sample_rate`） | 部分（尾部采样预留） |
| Trace 聚合 | OAP 端按 traceId 聚合 → 完整链路树 | ✅ |
| 拓扑图数据 | 从 Span 关系推导服务间调用拓扑 | ✅（ECharts 力导向图） |

交付物：微服务间调用链完整串联，UI 展示服务拓扑图 + 链路详情。

#### Phase 3：Metrics + Log 采集（3~4 周）✅

JVM 指标采集（JMX）✅、服务端指标聚合、Log4j2 Appender 注入 traceId ✅、日志-链路关联 ✅、**日志存储切换 OpenSearch ✅**、UI 指标面板 ✅ 与日志查询 ✅。**日志内容模糊搜索 + 高亮 ✅**、**拓扑图 service_name 修复 ✅**、**JVM 磁盘/网络吞吐跨平台采集 ✅**。

交付物：Trace + Metrics + Log 三支柱可观测能力（核心能力已具备）。

#### Phase 4：AI 智能分析（4~5 周）✅ 基本完成

> 检索底座：**OpenSearch**。初版用 **BM25 全文检索**（不依赖本地 Ollama / embedding），先完成日志检索与 AI 上下文取数；向量检索（k-NN Hybrid Search）列为 Phase 4 增强项。

| 能力 | 实现 | 状态 |
|------|------|------|
| 日志异常 AI 分析 | 错误日志聚类 → 大模型生成归因 + 修复建议 | ✅ |
| AI 对话式查询 | LLM 翻译自然语言 → 结构化查询（traces/logs/database/topology/diagnose） | ✅ |
| Prompt 工程 | 系统 Prompt 模板：日志分析 / 查询翻译（含服务名自动补全） | ✅ |
| AI 结果缓存 | LRU 内存缓存（跳过重复 LLM 调用，数据每次重新执行） | ✅ |
| AI 告警 + 根因定位 | Isolation Forest / Prophet 异常识别 + 上下游 Trace 关联 | ⬜ 预留 |
| 向量检索增强 | OpenSearch k-NN + Hybrid Search（embedding） | ⬜ 预留 |

交付物：三大 AI 能力上线。

#### Phase 5：告警引擎（2~3 周）⬜ 待启动

规则引擎（阈值/同比/环比）、告警通道（Webhook / 钉钉 / 邮件）、告警收敛与静默、UI 告警管理。

#### Phase 6：生产加固 + 扩展（持续）⬜ 待启动

Agent 性能优化、OAP 集群化、多租户、开放 API、插件市场。**数据 TTL** ✅ 已完成（定时清理 Trace/Log/Metric，默认保留 7 天）。

### 2.4 时间线与实际进度

```
Week 1-3    ████ Phase 1: 骨架 + 最小链路          ✅ 已完成
Week 4-7    ████████ Phase 2: 插件体系 + Trace 完善  ✅ 已完成
Week 8-11   ████████ Phase 3: Metrics + Log          ✅ 已完成（含日志内容查询/高亮、拓扑修复、磁盘网络吞吐）
Week 12-16  ██████████ Phase 4: AI 智能分析          ✅ 基本完成（BM25+LLM 归因/对话查询/缓存；告警+向量检索预留）
Week 17-19  ██████ Phase 5: 告警引擎                ⬜ 待启动
Week 20+    ──────── Phase 6: 生产加固(持续)        ⬜ 待启动
Phase 7     ──────── AI 自动修复 (Code Agent)      ⬜ 规划中
```

原计划约 5 个月（1 人全职），Phase 1~4 已实际落地；Phase 5（告警）与 Phase 6（生产加固）待启动。

### 2.5 测试策略

| 层面 | 方案 | 工具 |
|------|------|------|
| Agent 插桩单测 | 自定义 ClassLoader + ByteBuddy 验证拦截 | JUnit 4 + Mockito + byte-buddy-agent |
| Agent 集成测试 | 内嵌 Tomcat + 挂载 Agent → 断言 Span 生成 | Spring Boot Test + Testcontainers 1.17.x |
| OAP 服务层 | 模拟数据 → 验证聚合/存储/告警 | Spring Boot Test + H2 |
| 存储层集成 | Testcontainers 起 OpenSearch / MySQL 容器 | Testcontainers |
| AI 模块 | Mock 大模型响应，验证 Prompt + 解析 | WireMock / MockWebServer |
| 端到端 | docker-compose 全组件编排 | Docker Compose + 示例应用 |
| 性能回归 | Agent 延迟影响 / OAP 吞吐 | JMH / Gatling |

> 当前以 **demo-app 手工造数据 + 全链路实测** 为主要验证方式（见 3.10）。

### 2.6 性能基线目标

| 指标 | 目标值 |
|------|--------|
| Agent 额外延迟 (P99) | < 1ms |
| Agent 内存开销 | < 50MB 堆外 |
| OAP 单节点 Span 吞吐 | > 50,000 spans/s |
| 队列满时行为 | 自动降级丢弃，不阻塞业务线程 |
| Trace 查询响应 (P95) | < 500ms（7 天内数据） |
| AI 分析响应 | < 10s |
| Agent CPU 开销 | < 3% |

### 2.7 部署形态

**开发模式（All-in-One）：** 单 fat jar 内嵌 gRPC Server + Spring MVC + H2 + 静态 UI，`java -jar apm-all-in-one.jar` 零依赖启动。✅ 已落地。

**生产模式（分布式）：** OAP 无状态水平扩展，Agent 通过配置指向 OAP 集群地址，OpenSearch / MySQL 独立部署。✅ OpenSearch 已可用（`apm.storage.type=opensearch`）。

**Docker Compose：** 提供一键体验编排文件。⬜ 预留。

### 2.8 配置机制

Agent 端两级覆盖：JVM `-D` 参数（高优先级）> `apm-config.properties` 文件（低优先级）。核心配置项包括 `apm.agent.service.name`、`apm.backend_url`、`apm.sample_rate`、`apm.max_span_count`、`apm.ignore_suffix`、`apm.plugins_disabled`、`apm.agent.scan.packages` 等。

OAP 端：标准 Spring Boot `application.yml`，涵盖 receiver 端口（gRPC :5299 / HTTP :52599）、storage 类型（`h2` / `mysql` / `opensearch`，统一切换全部数据）与连接、Arthas 诊断 `apm.diagnose.*` 等。

### 2.9 数据安全

| 场景 | 措施 |
|------|------|
| Agent → OAP 传输 | gRPC TLS 加密（预留） |
| 日志/SQL 参数脱敏 | Agent 端正则替换（手机号/身份证/银行卡） |
| AI 送审脱敏 | 送模型前二次脱敏，返回后还原 |
| 存储访问控制 | OpenSearch Security / MySQL 最小权限 / Redis requirepass |
| API 鉴权 | Token 认证（预留） |
| 敏感配置 | 环境变量注入，不落盘明文 |

### 2.10 版本兼容矩阵

**Agent 支持 JDK：** 1.8（主要目标）/ 11（兼容）/ 17（基本兼容，需 --add-opens）

**插件框架兼容：**

| 插件 | 支持版本 | 状态 |
|------|----------|------|
| Spring MVC | 4.0 ~ 5.3.x | ✅ 已落地 |
| Service | @Service / @Controller（按扫描包） | ✅ 已落地 |
| JDBC 通用 | Driver / Connection / Statement | ✅ 已落地 |
| BeetlSQL | 2.x ~ 3.x | ✅ 已落地 |
| Oracle JDBC | ojdbc6 / ojdbc7 / ojdbc8 | ✅ 已落地 |
| MySQL Connector | 5.1.x / 8.0.x | ✅ 已落地 |
| HttpClient | JDK HttpURLConnection / OkHttp / Apache HttpClient | ✅ 已落地 |
| Redis (Jedis) | 2.9 ~ 4.x | ✅ 已落地 |
| Log4j2 | 2.6 ~ 2.17.x | ✅ 已落地 |
| JVM 指标 | JMX（任意 JDK 8 应用） | ✅ 已落地 |
| MyBatis | 3.2 ~ 3.5.x | 预留 |
| Druid | 1.0 ~ 1.2.x | 预留 |
| RocketMQ | 4.x ~ 5.x | 预留 |
| Logback | 1.1 ~ 1.2.x | 预留 |

**注意事项：** Servlet 3.0/3.1 异步差异需分别适配；Spring 4 无 @ControllerAdvice 需 AOP 替代；ojdbc6 无 Maven 中央仓库坐标需私有仓库；CGLIB 代理场景需调整拦截点。

### 2.11 风险与应对

| 风险 | 应对 |
|------|------|
| ByteBuddy 与业务 AOP/热部署冲突 | 插件级开关 + 排除包配置 |
| OpenSearch 与 ES 生态迁移 | 存储层 SPI 设计 + `storage-opensearch` 已实现官方 opensearch-java 客户端，可无缝迁移 OpenSearch / ES 8 |
| JDK 8 与 OpenSearch 客户端版本 | agent 需 JDK 8，但 server 独立部署，启动用 JDK 11+/21 即可直接用官方 opensearch-java（需 11+）；代码仍按 Java 8 编译，opensearch 模块通过 `-Dapm.opensearch=true` profile 单独构建 |
| 大模型 API 不稳定/限流 | 多 Provider 故障转移 + 私有化部署（可选） |
| Java 8 生态库停更 | 锁定版本 + OWASP Dependency Check |
| 高并发内存压力 | Disruptor 背压 + 动态采样率 |

---

## 三、实施进度（已落地）

> 与「二、总体规划」中的计划一一对照，实时更新。以下模块均已实现并通过 demo-app 实测。

### 3.1 阶段进度总览

| 阶段 | 内容 | 状态 |
|------|------|------|
| Phase 1 | 骨架 + 最小链路（Agent → gRPC → H2 → UI） | ✅ 完成 |
| Phase 2 | 插件体系（10 插件）+ 跨进程传播 + 拓扑 | ✅ 完成 |
| Phase 3 | JVM 指标 + 日志采集关联 + UI（数据库/JVM/日志）+ OpenSearch 存储 | ✅ 完成 |
| Phase 4 | AI 智能分析（BM25 日志归因 + LLM 对话查询 + 缓存） | ✅ 基本完成（告警+向量检索预留） |
| Phase 5 | 告警引擎 | ⬜ 待启动 |
| Phase 6 | 生产加固 + 扩展 | ⬜ 待启动（TTL ✅） |
| Phase 7 | AI 自动修复（Code Agent） | ⬜ 规划中 |
| 附加 | Arthas 在线深度诊断 | ✅ 完成 |

### 3.2 Agent 插件体系（10 个已落地）

| 插件 | 拦截目标 | 产出 Span / 数据 |
| --- | --- | --- |
| `plugin-springmvc` | `DispatcherServlet#doDispatch` | ENTRY Span（HTTP 入口） |
| `plugin-service` | `@Service` / `@Controller` 方法（按 `apm.agent.scan.packages`） | LOCAL Span（`类.方法`） |
| `plugin-jdbc` | JDBC `Driver#connect`、`Connection`、`Statement` | EXIT Span（DB），自动解析 URL 得真实 peer（mysql/oracle/h2/sqlite 等），打 `db.type` / `db.peer` |
| `plugin-mysql` | MySQL Connector | DB EXIT Span |
| `plugin-oracle` | Oracle JDBC (ojdbc6/7) | DB EXIT Span |
| `plugin-beetlsql` | BeetlSQL 执行器 | SQL 执行上下文 |
| `plugin-httpclient` | JDK HttpURLConnection / OkHttp / Apache HttpClient | EXIT Span + 跨进程 Header 传播 |
| `plugin-redis` | Jedis 命令 | EXIT Span，拓扑生成 REDIS 节点 |
| `plugin-log4j2` | log4j2 事件 | 日志上报并关联当前 TraceId（ERROR 级别带完整 traceId） |
| `plugin-jvm-metrics` | JMX | JVM 指标（堆/非堆/线程/类/GC/CPU） |

> **DB Span 命名规范**：`<数据库类型>/<操作>/JDBC`，如 `Mysql/SELECT/JDBC`、`Oracle/UPDATE/JDBC`，由 `ExecuteAdvice` / `StatementExecuteAdvice` 统一生成。

### 3.3 跨进程链路传播

HttpClient 插件在 HTTP 请求头注入 `X-APM-TraceId` / `X-APM-SpanId` / `X-APM-Service`，服务端 Entry 从 Header 读取并重建父子关系，实现跨服务（跨进程）链路串联。

### 3.4 数据库 SQL 监控

- Agent 侧统一拦截 JDBC / MySQL / Oracle，生成 DB EXIT Span 并携带 `db.statement.sql`；
- Server 侧 `SqlQueryController`（`GET /api/database`）提供数据库调用列表 / 详情；
- UI「数据库」页（`Database.vue`）支持 SQL 语句复制（复制成功提示）、按服务筛选。

### 3.5 JVM 指标监控

- `plugin-jvm-metrics` 采集 JVM 指标，`MetricReceiverService` 接收，`JvmMetricStorage`（H2/MySQL/OpenSearch）存储；
- UI「JVM 指标」页（`JvmMetrics.vue`）展示堆内存 / 线程 / GC / CPU / **磁盘使用率/读写吞吐** / **网络收发吞吐** 时序曲线；
- 磁盘/网络吞吐按 OS 分派：Linux 读 `/proc/diskstats` + `/proc/net/dev`；**macOS** 调用 `netstat -ib`（网络收发字节累计差值）+ `iostat -d -I`（磁盘窗口增量），Windows 下自动跳过。

### 3.6 存储层（已落地 H2 / MySQL / OpenSearch）

| 存储 | 说明 | 状态 |
| --- | --- | --- |
| `storage-spi` | Trace / Log / JvmMetric 三组接口 + MyBatis 抽象基类 | ✅ |
| `storage-h2` | 内嵌 H2，All-in-One 默认（零配置） | ✅ |
| `storage-mysql` | MySQL 8.0，`apm.storage.type=mysql` 一键切换 | ✅ |
| `storage-opensearch` | OpenSearch：Trace/Log/JVM 指标统一存储 + BM25 全文检索，AI RAG 底座 | ✅ 已落地（**默认存储**） |
| `storage-clickhouse` | 时序聚合（指标） | ⬜ 预留 |

> 已知限制：H2 为**内存库，服务重启即清空** Trace / 日志 / 指标 / 诊断记录；生产请切换 MySQL 或 OpenSearch。
> **统一切换**：仅用 `apm.storage.type` 一个配置项（`h2` / `mysql` / `opensearch`）控制 Trace / Log / JVM 指标**全部**存储实现，不做存储粒度拆分。

### 3.6.1 OpenSearch 存储（已落地 ✅）

- **配置**：`apm.storage.type=opensearch` 即切换**全部**数据（Trace/Log/JVM 指标 → OpenSearch 索引）；`apm.storage.opensearch.uris=http://localhost:9200`（可多节点，支持基本认证）。**默认存储已切换为 opensearch**（`application.yml` 默认 `type: opensearch`）。
- **接入**：`storage-opensearch` 模块同时实现 `TraceStorage` / `LogStorage` / `JvmMetricStorage` 三组接口，使用官方 **`opensearch-java`** 客户端。**构建/运行**：代码统一按 Java 8 编译；opensearch 模块默认不参与 reactor（opensearch-java 需 JDK 11+，与 agent 的 JDK8 tools.jar 依赖冲突），以 `-Dapm.opensearch=true` profile 单独构建；server 用 **JDK 11+/21 启动**（本机 `jdk21.0.2`），agent 仍挂 JDK 8 业务应用。
- **索引设计**（已实现）：`apm-trace`（span + trace 聚合双文档，painless 脚本跨批幂等合并）/ `apm-log-YYYY.MM.dd`（按天滚动，含索引模板）/ `apm-metric`；`service_name` / `log_level` / `trace_id` / `log_time` 为 keyword/range 过滤字段，`message` 全文（BM25）；预留 `message_embedding`（`knn_vector`）供后续向量检索。
- **span service_name 兜底**：`saveSpans` 写入时用上报的 `serviceName` 参数填充 span 文档缺失的 `service_name` 字段，解决拓扑分析与 trace 查询的源节点缺失问题。
- **日志内容模糊搜索 + 高亮**：`LogStorage` SPI 新增 `content` 参数（默认方法，不破坏 H2/MySQL 实现），OpenSearch 实现用 `match_phrase` 全文检索 + `highlight` 高亮，命中片段写入 `LogDTO.highlightedMessage`，前端用 `<mark>` 标签渲染高亮。
- **AI 对接（Phase 4）**：初版 **BM25** 全文检索命中日志/错误聚类 → 上下文喂给 LLM 归因/根因；向量 Hybrid Search 为增强项（embedding 可用外部 API 或 OpenSearch ML Commons，不依赖本地 Ollama）。

### 3.7 服务端 REST API

| 接口 | 说明 |
| --- | --- |
| `GET /api/traces?service=&start=&end=&traceId=&endpoint=&status=error\|ok&minDuration=&maxDuration=&sort=&order=&limit=&offset=` | Trace 列表（多条件过滤，start/end 为 epoch 毫秒） |
| `GET /api/traces/{traceId}` | 单条 Trace 详情（含全部 Span） |
| `GET /api/topology?duration=` | 服务拓扑（时间窗口，默认 1 小时） |
| `GET /api/logs?start=&end=&level=&traceId=&content=&limit=&offset=` | 日志查询（级别过滤 + TraceId 关联 + **内容模糊搜索 + 高亮**） |
| `GET /api/database` | 数据库 SQL 监控 |
| `GET /api/metrics` | JVM 指标 |
| `POST /api/diagnose` / `GET /api/diagnose` / `GET /api/diagnose/{id}` | Arthas 诊断（详见第四节） |

### 3.8 Web UI 功能（Vue 3 + Ant Design Vue + ECharts）

| 路由 | 页面 | 功能 |
| --- | --- | --- |
| `/` | TraceList | 链路列表（搜索卡片、多条件过滤、耗时按阈值绿/橙/红、状态圆点） |
| `/trace/:traceId` | TraceDetail | 链路详情 + 瀑布图（Span 详情弹窗：元信息/标签/异常，SQL 复制） |
| `/topology` | Topology | 服务拓扑图（ECharts 力导向，含 REDIS 节点） |
| `/logs` | LogQuery | 日志查询（级别圆点、ERR/WARN 着色、**内容模糊搜索 + 高亮**） |
| `/database` | Database | 数据库 SQL 监控 |
| `/jvm` | JvmMetrics | JVM 指标曲线 |
| `/diagnose` | Diagnose | Arthas 诊断记录 / 手动触发 / 重跑 / 自动刷新 |

### 3.9 示例应用 demo-app

JDK 8 / Spring Boot 2.7.18，挂载 agent 演示埋点，接口分组：

| 分组 | 路径 | 用途 |
| --- | --- | --- |
| `/api/chain` | `call / echo/headers / error / slow` | 跨进程传播、异常、慢方法（Arthas 触发） |
| `/api/db` | `test / query / users / orders / slow` | DB 查询与慢 SQL |
| `/api/crud` | `users / orders / execute`（GET/POST） | CRUD 造数 |
| `/api/orders` | `orders/{id} / fault / stats` | 订单查询与异常（fault） |
| `/api/redis` | `setget / get / hash / list / del` | Redis 命令（需本地 Redis :6379） |

### 3.10 测试数据与验证

按需通过 demo-app 批量造数据，验证链路完整性：

- **造数**：`POST /api/crud/users|orders` 批量生成（约 40 用户 + 40 订单）；`/api/db/*`、`/api/redis/*` 混合查询；`/api/orders/{id}/fault` 生成异常 Trace；
- **量级参考**：一轮造数后 Trace 约 100~200 条、Error 5~8 条、日志 400~600 条；
- **验证**：`GET /api/traces` 统计 total/error，日志接口核对 traceId 关联。

### 3.11 待推进事项

- **Phase 4 增强**：AI 告警 + 根因定位（Isolation Forest / Prophet 异常识别 + 上下游 Trace 关联）⬜；向量检索增强（OpenSearch k-NN + Hybrid Search）⬜；
- **Phase 5：告警引擎**（规则 + Webhook/钉钉/邮件通道）⬜；
- **Arthas MCP 联动**：对接 Phase 4，由 LLM 自动发起诊断并总结根因（P5 预留）；
- ClickHouse 指标存储、Redis 缓存接入、跨进程 MQ 传播、MyBatis/Druid/RocketMQ/Logback 插件。

### 3.12 今日新增与待完善（2026-12-18）

#### 今日新增

- **多厂商模型配置**：系统设置支持 OpenAI、Anthropic、Google Gemini、DeepSeek、xAI、Moonshot、Mistral、智谱、Cohere、Perplexity、Groq、七牛云、SenseNova、火山方舟、Ollama 等厂商；模型 ID 改为整行展示，支持搜索与手动输入。
- **连接测试与错误提示**：连接测试统一放在“系统设置 → AI 智能分析”；429/401/404 返回更明确的中文提示；免费模型增加限流风险提示。
- **阶段开关与权限矩阵**：新增“只读分析 / 人工确认修复 / 自动修复（未开放）/ 完全自主（未开放）”四个阶段开关，并在界面展示对应权限边界。
- **AI 分析页面调整**：移除页面顶部“测试连接”，将“刷新”移动到“查询”按钮旁。
- **只读分析开关持久化**：`apm.ai.analysis.agent.enabled` 及轮次/工具数/超时等参数可通过系统设置保存。

#### 待完善

1. **模型目录动态化**
   - 当前 `providerPresets` 为前端静态维护，厂商新增/下线模型后需要改代码发版。
   - 增加“从厂商 `/v1/models` 同步模型列表”能力；七牛云已有可用接口，其他厂商需按鉴权方式适配。
   - 补充模型别名、下线状态、上下文长度、是否支持工具调用/思考模式等元数据。

2. **多厂商密钥隔离**
   - 当前系统只有一个 `ai.apiKey`，切换厂商会覆盖同一密钥。
   - 建议按 provider 保存独立密钥：`ai.providers.{provider}.apiKey`，测试连接和分析时按当前 provider 取密钥。
   - 支持每个 provider 独立 Base URL、模型、超时、温度等参数，避免切换厂商时相互影响。

3. **阶段权限后端化**
   - 目前只读分析使用 `apm.ai.analysis.agent.enabled`，人工修复使用 `apm.fix.enabled`；自动修复/完全自主仅在前端禁用。
   - 增加统一 `AutonomyStage` 枚举与权限策略：`READ_ONLY` / `HUMAN_APPROVED` / `AUTO_FIX` / `FULL_AUTO`。
   - 后端启动校验：高阶段未实现时拒绝启动或拒绝请求；所有写操作统一走权限检查，不能只依赖 UI 禁用。
   - 增加 RBAC、审批人、审计日志；阶段切换需要二次确认并记录操作人。

4. **自动修复 / 完全自主落地前提**
   - 沙箱执行、最小权限、命令白名单、文件路径白名单、网络出口控制。
   - 低风险规则与风险评估、灰度发布、自动回滚、预算与限流。
   - 评测集、失败样本库、回放机制；没有这些能力前不建议开放阶段 3/4。

5. **错误处理与降级**
   - 当前仅“测试连接”做了友好错误映射，正式分析仍可能透出厂商原始错误。
   - 统一错误码；免费模型 429 时支持自动降级到备用模型/provider（可配置）。
   - Agent 失败降级为单次分析已实现，但缺少降级原因与工具调用过程的可视化提示。

6. **厂商兼容性矩阵**
   - Anthropic、Gemini、Cohere 等 OpenAI 兼容层对 `system`、`max_tokens`、`thinking`、`tools`、`response_format` 支持不一致。
   - 增加 provider capability matrix，按能力裁剪请求参数，避免“连接成功但分析失败”。

7. **UI 交互**
   - 模型列表较长，建议增加分组、最近使用、收藏和更明显的搜索。
   - 增加“获取模型列表”按钮及同步结果展示。
   - 阶段开关保存后需重启生效，UI 应明确显示“待重启”状态。

8. **测试与回归**
   - 增加阶段权限单测/集成测试：关闭只读分析时不得调用工具；关闭修复时 `/api/ai/fix/*` 应拒绝；高阶段请求应被拒绝。
   - 增加多厂商 mock 测试与七牛云/SenseNova 真实回归：免费模型 429、付费模型成功、401 密钥错误、404 模型错误。
   - 补充配置迁移测试，确保旧的单 provider 配置可平滑升级。

9. **配置与文档**
   - `system-config.json` 目前只保存单个 `endpoint/model`，多 provider 配置需要设计迁移方案。
   - 补充密钥轮换、provider 切换、阶段权限变更的操作文档与回滚说明。

---


## 四、Arthas 在线深度诊断（已落地）

> 目标：把 [Arthas](https://github.com/alibaba/arthas) 整合进本 APM 监测体系，用于诊断耗时代码块 / 线上异常。
> 方式：APM Server 识别慢 Trace 或异常 Trace 后，**自动/手动触发 Arthas 诊断命令**（`trace` / `watch` / `line` / `stack` / `thread`），结构化回传并在 UI 展示，形成「监测发现问题 → 在线定位根因」闭环。
> **状态：P0~P4 已完成并通过实测；P5（MCP/AI 联动）预留。**

### 4.1 背景与现状

本项目已具备：

- `apm-agent`：ByteBuddy 无侵入埋点，上报 ENTRY/EXIT/LOCAL Span、日志、JVM 指标（gRPC :5299）。
- `apm-server`：Spring Boot 聚合/存储 Trace，REST API :52599，内置 Web UI。
- `demo-app`：示例 Spring Boot 应用（JDK 8 / SB 2.7.18），含慢/异常可复现接口（`/api/chain/slow|error|call`、`/api/db/*`、`/api/redis/*`、`/api/crud/*`、`/api/orders/*` 等）。

现有能力只能看到「某方法/接口慢、某 Span 抛异常」，但无法回答：
- 方法**内部哪一行**耗时高？（`line` 命令）
- 方法入参/局部变量/返回值的现场？（`watch` / `trace` 命令）
- 异常的真实调用栈与当前线程状态？（`stack` / `thread` 命令）

Arthas 恰好补齐这一层「在线深度诊断」。

### 4.2 集成形态与调研结论（2026-08 实测）

| 项 | 结论 |
| --- | --- |
| 版本 | **arthas 4.3.4**（`arthas-tools/arthas-boot.jar`，`--use-version 4.3.4` 本地化） |
| 集成形态 | arthas-boot 动态 attach 到 demo-app（HTTP API :8563 / telnet :3658），与内嵌 ByteBuddy agent 可共存 |
| 自动化入口 | **Http API**：`POST http://127.0.0.1:8563/api`，`{"action":"exec","command":"...","execTimeout":...}`，返回结构化 JSON —— 服务端驱动命令的统一入口 |
| 远程/多机 | Arthas Tunnel Server/Client（WebSocket 7777 + Web 8080），统一管理多个 Agent（预留） |
| AI 联动 | Arthas MCP Server（可对接 Phase 4「AI 日志分析」模块，预留） |

### 4.3 总体架构

```
┌─ 业务应用（demo-app, JDK8）───────────────────────────────────────┐
│  apm-agent（ByteBuddy 埋点，gRPC 上报）                            │
│  + Arthas 4.3.4（attach 注入，HTTP API :8563，telnet :3658）       │
└──────┬─────────────── ▲                                            │
       │ gRPC 5299      │ POST /api  (exec trace/stack/...)          │
       ▼                │                                            │
┌─ apm-server（SB，:52599）──────────────────────────────────────────┐
│  Trace 聚合/存储      Diagnose 模块（已实现）                       │
│  ├─ AutoDiagnoseScheduler（周期扫描慢/错 Trace，自动触发）          │
│  ├─ ArthasCommandGateway / HttpArthasCommandGateway（POST :8563）  │
│  ├─ ArthasDiagnoseService（命令构建/执行/限流/结果存储）            │
│  ├─ ArthasInstanceRegistry（实例注册心跳 / TTL 下线 / 多端口隔离）  │
│  └─ ArthasDiagnoseController（POST/GET /api/diagnose）             │
│  Web UI「Arthas 诊断」页（列表/详情/手动触发/重跑/自动刷新）        │
└─────────────────────────────────────────────────────────────────────┘
```

- **生产多机**：agent 启动后自 attach（arthas-boot），上报 `host/arthasUrl` 到实例注册表；Server 按 `serviceInstance → arthasUrl` 路由诊断目标（多端口隔离），UI 展示实例面板与目标地址，可横向扩展（本地演示用 localhost）。

### 4.4 已实现功能（P0~P4）

**P0 环境准备 ✅**：`arthas-boot.jar`(4.3.4) 本地化于 `arthas-tools/`，attach demo-app 成功，telnet :3658 + HTTP API :8563 可用。

**P1 人工验证 ✅**：`trace com.apm.demo.controller.ChainController slow -n 5` 手动捕获 2.9s 慢方法分布（`ChainController.slow → SlowService.run(line 74)`）；`stack` 捕获异常现场。

**P2 服务端诊断模块 ✅** `com.apm.server.diagnose`（10 个类）：

| 类 | 职责 |
| --- | --- |
| `ArthasCommandGateway` / `HttpArthasCommandGateway` | 命令执行抽象 + POST :8563/api 实现 |
| `DiagnoseRequest` / `DiagnoseResult` / `ArthasExecResult` | 请求 / 结果 / Arthas 响应模型 |
| `ArthasDiagnoseService` | 命令构建、同步执行、限流、结果内存注册表（max-results 200）；超时中断时保留已捕获命中 |
| `ArthasDiagnoseController` | REST：`POST /api/diagnose`、`GET /api/diagnose?limit=`、`GET /api/diagnose/{id}` |
| `ArthasDiagnoseProperties` | 配置绑定 `apm.diagnose.*` |
| `ArthasInstanceRegistry` | 实例注册心跳、TTL 下线、多端口隔离 |
| `AutoDiagnoseScheduler` | 自动扫描 + 触发（见 P3） |

**P3 自动触发诊断 ✅** `AutoDiagnoseScheduler`：
- 扫描：每 10s 扫描最近 `poll-window-ms`(30s) 窗口；异常 Trace（`error=true`）与慢 Trace（duration ≥ `slow-threshold-ms` 2000）自动触发
- 规则：慢 Trace 取最慢 LOCAL Span（operationName=`类.方法`）→ 自动 `trace <类> <方法> -n 5`；异常 Span → 自动 `stack <类> <方法> -n 3`
- 慢方法清单：>200ms 慢方法独立清单，`trace` 成本条件过滤（阈值可配置），agent 未就绪时补偿探测
- 去重/限流：同一 traceId 只诊断一次；`auto-rate-limit-per-minute`(6) 全局限流
- 诊断执行线程池（2 线程）与扫描线程分离，避免慢命令阻塞扫描
- 结果关联 traceId，UI 可反查

**P4 UI 展示 ✅**：
- 新增「Arthas 诊断」页（路由 `/diagnose`）：记录列表（状态/原因/命令/耗时/TraceID/时间）、详情抽屉（**摘要** + **原始输出** rawJson，可复制）、手动触发表单（**直接命令** 或 **按 Trace 自动定位**）、单条「重跑」、10s/30s 自动刷新。
- 实例面板：实例列表（心跳/TTL/arthasUrl），Trace 详情页可经 TraceID 反查诊断记录。

### 4.5 配置项（application.yml）

```yaml
apm:
  diagnose:
    enabled: true
    base-url: http://127.0.0.1:8563   # Arthas Http API（agent 侧）
    exec-timeout-ms: 20000            # 单命令执行超时兜底
    auto-enabled: true
    slow-threshold-ms: 2000           # 慢 Trace 阈值
    error-auto-diagnose: true
    auto-rate-limit-per-minute: 6     # 自动触发全局限流
    manual-rate-limit-per-minute: 30  # 手动触发全局限流
    max-results: 200
    poll-window-ms: 30000             # 扫描最近时间窗
```

### 4.6 自动化命令模板

| 场景 | 命令 |
| --- | --- |
| 慢方法整体 | `trace com.apm.demo.controller.ChainController slow -n 5` |
| 方法内部行级 | `line --class com.apm.demo.controller.ChainController --method slow --line 74 -n 3` |
| 异常现场 | `stack com.apm.demo.controller.ChainController errorCall -n 3` |
| 入参/返回/异常 | `watch com.apm.demo.controller.ChainController errorCall '{params, returnObj, throwExp}' -n 5 -x 2` |
| 线程热点 | `thread -n 3` |
| 收尾还原 | `reset`（还原被增强的类） |

> 连续输出类命令（trace/watch/line/stack）必须带 `-n` 并设置 `execTimeout`，避免挂起；服务端统一兜底。

### 4.7 实测验证记录

- **自动诊断闭环**：制造 `/api/chain/slow?millis=2500` 慢请求 → server 自动生成 `trace ChainController slow -n 5` → 捕获 `ChainController.slow 2903ms → SlowService.run 2903ms (line 74)` → 状态 `SUCCEEDED`。
- **异常诊断**：`/api/chain/error`、`/api/orders/{id}/fault` → 自动 `stack` 捕获异常堆栈（如 `faultOrder`：8 帧预览 + 共 51 帧）。
- **结构化结果**：诊断记录均关联 traceId，`GET /api/diagnose/{id}` 返回 `summary` 与 `rawJson`。
- **边界**：诊断窗口内无新命中的链路判为 `TIMEOUT`（正常）；并发 `trace` 偶发 `Exec command failed:null`（Arthas 会话冲突，2 线程池缓解）。

### 4.8 已知事项与构建注意

- 存储为**内存 H2：服务重启会清空 Trace 与诊断记录**；切换 MySQL 见 `apm-server-core/application.yml` 注释。
- **all-in-one fat jar 构建**：先停服务（jar 被运行进程锁定）→ `mvn -pl apm-all-in-one -am clean package -DskipTests` → 再启动。直接 `mvn package` 可能因 maven-jar-plugin 增量跳过 + spring-boot repackage 复用旧包导致代码/UI 未更新。
- `/diagnose` 等 SPA 深链刷新返回 404（history 路由无 fallback，与 `/topology`、`/logs` 一致）；从 `http://localhost:52599/` 进入后由前端路由跳转。
- 终端打印中文乱码仅为捕获编码问题，接口返回为 UTF-8，UI 渲染正常。
- UI 改动后浏览器需 **Ctrl+Shift+R 硬刷新**（Vite 产物 lazy chunk 缓存）。

### 4.9 安全与性能约束

- **权限**：诊断接口仅限内网/受控网络；建议加简单鉴权（后续）。
- **性能**：一次诊断只允许少量命中（`-n 3~5`）、短超时（20s）、全局限流，诊断完可 `reset` 还原字节码。
- **冲突**：与 ByteBuddy/SkyWalking 等字节码增强工具共存时注意 `options unsafe` 与类重定义顺序；如遇 `ClassFormatError` 需关闭冲突方增强或错峰。
- **端口**：agent 默认 telnet :3658 / http :8563，需内网可达或经 tunnel。

### 4.10 后续规划（P5，预留）

- 对接 **Arthas MCP Server**，与 Phase 4「AI 日志分析」合并：由 LLM 自动发起诊断并总结根因。
- 多机 tunnel-server 横向扩展、诊断接口鉴权、诊断结果持久化（MySQL）。

#### Phase 7：AI 自动修复（Code Agent）⬜ 规划中

> 从「发现问题」到「修复问题」的最后一公里：点击 AI 修复按钮 → 自动拉取仓库代码 → 定位问题代码 → 生成修复方案 → 一键修复并推送。

##### 7.1 背景

Phase 4 已实现「AI 分析」（日志归因 + 修复建议文本）和「AI 诊断」（Arthas 在线定位），但修复建议仍停留在**文字层面**——用户需要手动找到代码位置、理解上下文、修改代码、编译、提交。本 Phase 将这一链路自动化，实现**从异常日志到代码修复的端到端闭环**。

##### 7.2 总体架构

```
┌─ Web UI ──────────────────────────────────────────────────────────┐
│  AI 分析页 → 点击「AI 修复」按钮                                    │
│  → 弹出修复确认框（文件位置 / 变更预览 / 取消/确认）                  │
│  → 确认后：自动编译 → 推送仓库 → 展示修复结果                       │
└──────────────────┬────────────────────────────────────────────────┘
                   │ REST API
┌──────────────────▼────────────────────────────────────────────────┐
│  apm-server                                                       │
│  ┌──────────────┐  ┌──────────────┐  ┌────────────────────────┐  │
│  │ GitService   │  │ CodeAgent    │  │ FixController          │  │
│  │ (JGit 拉取/  │  │ (LLM 代码   │  │ POST /api/ai/fix       │  │
│  │  推送/提交)  │  │  分析+生成)  │  │ GET  /api/ai/fix/{id}  │  │
│  └──────┬───────┘  └──────┬───────┘  └────────────────────────┘  │
│         │                 │                                       │
│         ▼                 ▼                                       │
│  ┌──────────────────────────────────────────────────────────────┐ │
│  │  FixPipeline（修复流水线）                                     │ │
│  │  1. clone/pull 仓库 → 2. 定位文件 → 3. AI 分析生成 diff      │ │
│  │  → 4. 应用变更 → 5. 编译验证 → 6. git commit + push          │ │
│  └──────────────────────────────────────────────────────────────┘ │
└───────────────────────────────────────────────────────────────────┘
```

##### 7.3 模块划分

| 模块 | Maven 模块 | 职责 | 关键类 |
|------|-----------|------|--------|
| Git 操作 | `apm-server-fix` | JGit 仓库克隆、拉取、分支管理、提交、推送 | `GitService`, `GitProperties` |
| Code Agent | `apm-server-fix` | 调用 LLM 分析代码上下文，生成修复方案与 diff | `CodeAgentService`, `FixPromptTemplates` |
| 修复流水线 | `apm-server-fix` | 编排完整修复流程，状态管理，结果持久化 | `FixPipeline`, `FixTask`, `FixResult` |
| REST API | `apm-server-fix` | 修复触发、状态查询、结果获取 | `FixController` |
| 前端 UI | `apm-server-ui` | 修复确认弹框、变更预览、进度展示、结果反馈 | `AiFixModal.vue` |

##### 7.4 详细流程

**Step 1：用户触发**

在 AI 分析页（`AiAnalysis.vue`），点击日志行的「🔧 AI 修复」按钮。当前已实现 `fixSingle(record)` 方法，本 Phase 增强其行为：

- 将日志的 `traceId`、`errorMessage`、`errorStack`、`operationName` 等上下文发送到后端
- 后端启动修复流水线

**Step 2：仓库拉取**

```
GitService
├── cloneRepository(repoUrl, branch)   → 首次克隆到本地缓存目录
├── pullRepository(repoDir)            → 后续增量拉取
└── 本地缓存目录：{data-dir}/git-cache/{projectId}/
```

- 首次调用时自动 clone（JGit），后续 pull 增量更新
- 支持 HTTPS + SSH 协议（SSH 需预配置密钥）
- 仓库地址从「系统设置 → 代码仓库」配置读取，支持多仓库

**Step 3：代码定位**

```
CodeAgentService.locateIssue(traceContext)
├── 从 traceContext 提取：className, methodName, errorMessage, stackTrace
├── 在仓库中搜索匹配的源文件（文件名 + 包路径）
├── 读取文件内容 + 相关上下文（import、同类其他方法）
└── 返回 CodeContext(filePath, content, relevantMethods)
```

- 按 `operationName`（如 `com.apm.demo.controller.OrderController.faultOrder`）定位类和方法
- 如果是 SQL 异常，额外关联 `db.statement.sql` 标签定位 DAO 层代码
- 支持多文件关联（Controller → Service → DAO 调用链）

**Step 4：AI 分析与方案生成**

```
CodeAgentService.analyzeAndFix(codeContext, traceContext)
├── 构建 Prompt（FixPromptTemplates.FIX_ANALYSIS）
│   ├── 系统 Prompt：你是资深 Java 开发，根据异常信息和代码上下文修复问题
│   ├── 输入：源代码 + 异常信息 + 堆栈 + AI 分析结论
│   └── 输出格式：JSON { changes: [{ file, location, description, originalCode, fixedCode, diff }] }
├── 调用 LLM（通义千问/DeepSeek/GPT）
└── 解析响应，生成 FixProposal
```

**输出示例：**

```json
{
  "summary": "NPE 异常：OrderController.faultOrder 中 order 可能为 null",
  "confidence": 0.92,
  "changes": [
    {
      "file": "src/main/java/com/apm/demo/controller/OrderController.java",
      "lineStart": 35,
      "lineEnd": 42,
      "description": "增加 null 检查，避免空指针异常",
      "originalCode": "public Order faultOrder(@PathVariable Long orderId) {\n    Order order = orderService.getById(orderId);\n    return order; // 此处 order 可能为 null\n}",
      "fixedCode": "public Order faultOrder(@PathVariable Long orderId) {\n    Order order = orderService.getById(orderId);\n    if (order == null) {\n        throw new IllegalArgumentException(\"Order not found: \" + orderId);\n    }\n    return order;\n}",
      "diff": "--- a/src/main/java/...\n+++ b/src/main/java/...\n@@ -35,4 +35,7 @@\n     Order order = orderService.getById(orderId);\n-    return order;\n+    if (order == null) {\n+        throw new IllegalArgumentException(\"Order not found: \" + orderId);\n+    }\n+    return order;"
    }
  ]
}
```

**Step 5：确认弹框（前端）**

```vue
<!-- AiFixModal.vue -->
<a-modal v-model:open="visible" title="AI 修复方案" :width="900">
  <!-- 修复摘要 -->
  <a-alert type="info" :message="proposal.summary" show-icon />

  <!-- 变更文件列表 -->
  <a-collapse>
    <a-collapse-panel v-for="change in proposal.changes" :key="change.file">
      <template #header>
        <i class="fas fa-file-code" /> {{ change.file }}
        <a-tag color="blue">行 {{ change.lineStart }}-{{ change.lineEnd }}</a-tag>
      </template>

      <!-- 变更描述 -->
      <p>{{ change.description }}</p>

      <!-- Diff 预览（语法高亮） -->
      <div class="diff-view">
        <pre><code v-html="renderDiff(change.diff)" /></pre>
      </div>

      <!-- 可选：允许用户编辑修复代码 -->
      <a-textarea v-model:value="change.fixedCode" :auto-size="{ minRows: 3 }" />
    </a-collapse-panel>
  </a-collapse>

  <!-- 操作按钮 -->
  <template #footer>
    <a-button @click="cancel">取消</a-button>
    <a-button type="primary" @click="confirmFix" :loading="fixing">
      确认修复并推送
    </a-button>
  </template>
</a-modal>
```

**Step 6：执行修复**

用户点击「确认修复」后，`FixPipeline` 执行：

```
FixPipeline.execute(fixProposal)
├── 1. checkout fix 分支（fix/{traceId}-{timestamp}）
├── 2. 应用代码变更（逐文件 diff → patch）
├── 3. 编译验证（Maven compile，可选）
├── 4. git add + commit（message: "[APM-AI] fix: {summary}"）
├── 5. git push origin fix/{branch}
├── 6. （可选）创建 Pull Request / Merge Request
└── 7. 返回 FixResult（commitId, branch, prUrl）
```

**Step 7：结果展示**

修复完成后，界面展示：
- 修复分支名 + commit hash（可点击跳转仓库）
- 修复的文件列表与变更摘要
- 编译状态（成功/失败）
- 推送状态
- 如创建了 PR，展示 PR 链接

##### 7.5 配置项

```yaml
apm:
  fix:
    enabled: true
    # 代码仓库配置（从系统设置页面读取，以下为默认值）
    git:
      cache-dir: ./git-cache            # 本地仓库缓存目录
      default-branch: main              # 默认分支
      clone-timeout-ms: 60000           # 克隆超时
      pull-timeout-ms: 30000            # 拉取超时
    # 编译配置
    build:
      enabled: true                     # 修复后是否编译验证
      command: mvn compile -q -DskipTests
      timeout-ms: 120000                # 编译超时
    # 推送配置
    push:
      auto-push: true                   # 是否自动推送
      create-branch: true               # 是否创建修复分支
      branch-prefix: fix/apm-ai         # 分支前缀
    # AI 配置（复用 apm.ai.* 的 LLM 配置）
    agent:
      max-tokens: 4096                  # 代码生成最大 token
      temperature: 0.1                  # 低温度，生成稳定代码
```

##### 7.6 UI 变更

| 页面 | 变更 | 说明 |
|------|------|------|
| `AiAnalysis.vue` | 操作列「🔧」按钮增强 | 点击后弹出修复确认框而非直接调用 LLM |
| `AiFixModal.vue` | **新增** | 修复方案确认弹框：摘要 + 文件列表 + Diff 预览 + 取消/确认 |
| `SystemSettings.vue` | 新增「代码仓库」Tab | 配置仓库地址、分支、认证方式、编译命令 |
| `App.vue` | 无需变更 | 已有菜单结构 |

##### 7.7 接口设计

| 接口 | 方法 | 说明 |
|------|------|------|
| `POST /api/ai/fix/propose` | POST | 提交修复请求，返回 proposalId（异步分析） |
| `GET /api/ai/fix/{proposalId}` | GET | 查询修复方案状态与结果 |
| `POST /api/ai/fix/{proposalId}/confirm` | POST | 确认修复，触发流水线执行 |
| `POST /api/ai/fix/{proposalId}/cancel` | POST | 取消修复 |
| `GET /api/ai/fix/{proposalId}/status` | GET | 查询修复执行状态（编译/推送进度） |

##### 7.8 安全约束

| 风险 | 措施 |
|------|------|
| 代码泄露 | LLM 调用仅传输必要代码片段，不传整个文件；敏感配置文件（application.yml 等）排除 |
| 误修复 | 修复前必须用户确认；diff 预览支持逐行审核；修复在独立分支进行，不影响主分支 |
| 仓库权限 | 仓库认证信息（token/密钥）加密存储，仅在 git 操作时解密使用 |
| 编译沙箱 | 编译在独立进程执行，超时终止，输出限制大小 |
| AI 幻觉 | 修复方案置信度评分；低置信度（< 0.7）时警告用户；修复后编译验证作为最终兜底 |

##### 7.9 实施计划

| 子阶段 | 内容 | 预计工时 |
|--------|------|----------|
| P1 | GitService（JGit clone/pull/push）+ GitProperties 配置 | 2~3 天 |
| P2 | CodeAgentService（代码定位 + LLM Prompt + diff 生成） | 3~4 天 |
| P3 | FixPipeline（流水线编排：分支→patch→编译→提交→推送） | 3~4 天 |
| P4 | FixController REST API + 状态管理 | 1~2 天 |
| P5 | AiFixModal.vue（修复确认弹框 + Diff 预览） | 2~3 天 |
| P6 | SystemSettings 代码仓库配置 Tab | 1 天 |
| P7 | 端到端联调 + demo-app 验证 | 2~3 天 |
| **合计** | | **14~19 天** |

##### 7.10 与现有模块的关系

```
Phase 4（AI 分析）          Phase 7（AI 修复）
┌─────────────┐            ┌─────────────────────────────┐
│ LogAnalyzer │──上下文──→  │ CodeAgentService            │
│ AI 分析结论 │            │  ├─ 代码定位（仓库搜索）     │
│ 修复建议文本│            │  ├─ AI 代码分析（LLM）       │
└─────────────┘            │  └─ 修复方案生成（diff）     │
                           ├─────────────────────────────┤
Phase 4（AI 诊断）         │ FixPipeline                 │
┌─────────────┐            │  ├─ Git 操作（JGit）        │
│ Arthas 诊断 │──上下文──→  │  ├─ 代码变更应用            │
│ 异常堆栈    │            │  ├─ 编译验证（Maven）        │
│ 方法耗时    │            │  └─ 提交推送（git push）     │
└─────────────┘            └─────────────────────────────┘
```

---

## 五、参考来源

- [LogAI GitHub](https://github.com/ranjan-mohanty/logai)
- [Apache SkyWalking](https://skywalking.apache.org/)
- [SkyWalking 全面拥抱 AI](https://blog.csdn.net/m0_73571447/article/details/162972492)
- [SkyWalking 核心架构解析](https://blog.csdn.net/qq_41187124/article/details/157510328)
- [SkyWalking 架构深度解析](https://blog.csdn.net/gitblog_00119/article/details/154886415)
- [Loglizer 完全指南](https://m.blog.csdn.net/gitblog_00347/article/details/153907129)
- [LogDeep 日志异常检测](https://m.blog.csdn.net/gitblog_00346/article/details/155370837)
- [Grafana Loki AI Agent](https://medium.com/@nourhan.khalifa12/build-an-ai-agent-and-grafana-chatbot-to-query-analyze-and-retrieve-loki-logs-c6f27abc2b7b)
- [awesome-log-analysis](https://m.blog.csdn.net/gitblog_00969/article/details/144744871)
