# Java 项目日志 AI 分析

## 二、自研 APM 项目规划

### 2.1 项目定位

参照 SkyWalking 核心能力，做一个精简版、AI-first 的 APM 系统。面向中小团队 / 学习 / 二次开发场景。 https://skywalking.apache.org/#demo

**与 SkyWalking 的差异：**

| 维度 | SkyWalking | 本项目 |
|------|-----------|--------|
| 体量 | 100万+行代码，200+ 插件 | 精简核心，~20 个高频插件 |
| AI 能力 | 近期加入，偏规则 | AI-first，三大 AI 能力内置 |
| 部署复杂度 | OAP + ES + UI + Agent | 支持 All-in-One 单 jar 启动 |
| 扩展性 | 插件多但学习曲线陡 | 插件 SPI 简化，5 分钟写一个 |
| 目标场景 | 大规模生产 | 中小团队 / 学习 / 二次开发 |

### 2.2 技术约束

**全项目基于 JDK 1.8，不使用 Java 9+ 语法和 API。**

### 2.3 架构总览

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
│  └────────────────────────────────┬────────────────────────────────┘  │
│                                   │                                   │
└───────────────────────────────────┼───────────────────────────────────┘
                                    │
┌───────────────────────────────────▼───────────────────────────────────┐
│                          存储层 (Storage)                              │
│     Elasticsearch 7.x / ClickHouse / MySQL(元数据) / Redis(缓存)      │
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
│       └── metric.proto             ← MetricReport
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
│   │   ├── plugin-springmvc/        ← 拦截 DispatcherServlet
│   │   ├── plugin-beetlsql/         ← 拦截 SQLExecutor
│   │   ├── plugin-mybatis/          ← 拦截 Executor.query/update
│   │   ├── plugin-oracle-jdbc/      ← 拦截 PreparedStatement
│   │   ├── plugin-mysql-jdbc/       ← 同上
│   │   ├── plugin-httpclient/       ← Exit Span
│   │   ├── plugin-okhttp/           ← Exit Span
│   │   ├── plugin-redis/            ← Jedis 命令拦截
│   │   ├── plugin-rocketmq/         ← 生产/消费 Span
│   │   ├── plugin-logback/          ← Appender 注入 traceId
│   │   └── plugin-log4j2/           ← 同上
│   │
│   └── apm-agent-all/               ← 打包模块（shade 为单 jar）
│
├── apm-server/                      ← Server 侧（最终产物：fat jar，含 UI）
│   ├── apm-server-core/             ← OAP 引擎
│   │   └── src/main/java/.../
│   │       ├── receiver/            ← gRPC Service + HTTP 接收
│   │       ├── analyzer/            ← Disruptor + 时间窗聚合
│   │       ├── trace/               ← Trace 聚合 / 拓扑推导
│   │       ├── metric/              ← 指标计算（CPM/RT/P99）
│   │       ├── log/                 ← 日志模板提取（Drain）/ 关联
│   │       ├── alert/               ← 规则引擎 + 通道（Webhook/钉钉/邮件）
│   │       ├── ai/                  ← AI Engine（归因/根因/对话查询）
│   │       ├── query/               ← REST Query API
│   │       └── config/              ← Spring Boot 配置
│   │
│   ├── apm-server-storage/          ← 存储 SPI + 实现
│   │   ├── storage-spi/             ← 接口抽象
│   │   ├── storage-elasticsearch/   ← ES 7.x 实现
│   │   ├── storage-clickhouse/      ← ClickHouse 实现
│   │   ├── storage-mysql/           ← MySQL 实现（元数据）
│   │   └── storage-h2/              ← H2 实现（All-in-One 开发模式）
│   │
│   └── apm-server-ui/               ← 前端（构建产物打入 Server jar）
│       ├── package.json             ← Vue 3 + Vite + Ant Design Vue
│       └── src/
│           ├── views/               ← Trace列表 / 瀑布图 / 拓扑 / 指标 / 日志 / AI
│           ├── components/          ← 通用组件
│           ├── api/                 ← 后端接口封装
│           └── router/              ← 路由
│
├── apm-common/                      ← 公共工具（Agent/Server 共用）
│   └── src/main/java/.../
│       ├── model/                   ← Span / Trace / Metric POJO
│       ├── util/                    ← 工具类
│       └── constants/               ← 常量
│
└── apm-all-in-one/                  ← All-in-One 打包（开发模式单 jar）
    └── 内嵌 H2 + gRPC + 静态 UI 资源
```

### 2.4 关键技术选型

| 层面 | 选型 | 理由 |
|------|------|------|
| Agent 字节码增强 | ByteBuddy 1.12.x | 完美支持 Java 8 |
| Agent-Server 通信 | gRPC 1.5x + Protobuf 3 | 高性能二进制协议 |
| OAP 框架 | Spring Boot 2.7.x + Spring MVC | Java 8 最高可用 Boot 版本 |
| 高吞吐缓冲 | Disruptor + @Async 线程池 | 替代 WebFlux，无锁环形队列 |
| 流式聚合 | 内存时间窗 + ScheduledExecutor | 初期简单，后期可换 Flink |
| Trace/Log 存储 | Elasticsearch 7.x (RestHighLevelClient) | ES 8 Client 要求 Java 11+ |
| 指标存储 | ClickHouse + JDBC 0.3.x | 时序聚合性能优异 |
| 元数据/配置 | MySQL 5.7 / 8.0 | 服务注册、告警规则、用户配置 |
| 缓存 | Redis (Lettuce / Jedis) | AI 响应缓存、热点查询 |
| 前端 | Vue 3 + Ant Design Vue + ECharts | 不受 JDK 限制 |
| 拓扑图可视化 | AntV G6 / D3.js | 服务拓扑、链路瀑布图 |
| AI 大模型 | OpenAI API / Ollama (本地) HTTP 调用 | 灵活切换，支持私有化 |
| 向量检索 (RAG) | Milvus Java SDK 2.x | 日志/Trace 语义检索 |
| 工具库 | Lombok + Guava + Hutool | 弥补 Java 8 语法不足 |

### 2.5 六期实施计划

#### Phase 1：骨架 + 最小链路（2~3 周）

搭建 Maven 多模块工程，跑通 Agent → OAP → UI 最小闭环：Agent 拦截 Spring MVC 生成 Span，gRPC 上报，OAP 接收存储，UI 展示瀑布图。

#### Phase 2：Agent 插件体系 + Trace 完善（3~4 周）

| 任务 | 要点 |
|------|------|
| 插件 SPI 机制 | Plugin 接口 + PluginBootstrap 自动发现 |
| 核心插件 | MyBatis / **BeetlSQL** (SQL Span) / HttpClient / Redis / RocketMQ |
| 数据库驱动插件 | **Oracle JDBC (ojdbc6/7)** / MySQL Connector / Druid 连接池 |
| 跨进程上下文传播 | HTTP Header 注入 traceId+spanId |
| 异步传播 | TransmittableThreadLocal / MQ 消息属性 |
| 采样策略 | 固定比率 / 尾部采样（慢调用/错误必采） |
| Trace 聚合 | OAP 端按 traceId 聚合 → 完整链路树 |
| 拓扑图数据 | 从 Span 关系推导服务间调用拓扑 |

交付物：微服务间调用链完整串联，UI 展示服务拓扑图 + 链路详情。

#### Phase 3：Metrics + Log 采集（3~4 周）

JVM 指标采集（JMX）、服务端指标聚合（CPM/RT/Percentile/ErrorRate）、Logback/Log4j2 Appender 注入 traceId、文件 Tail 采集 + Drain 模板提取、日志-链路关联、ES 存储切换、UI 指标面板与日志查询。

交付物：Trace + Metrics + Log 三支柱可观测能力。

#### Phase 4：AI 智能分析（4~5 周）

| 能力 | 实现 |
|------|------|
| 日志异常 AI 分析 | 错误日志聚类 → 大模型生成归因 + 修复建议 |
| AI 告警 + 根因定位 | Isolation Forest / Prophet 异常识别 + 上下游 Trace 关联 |
| AI 对话式查询 | LLM + RAG（向量化历史日志/Trace），自然语言 → 结构化查询 |
| Prompt 工程 | 系统 Prompt 模板：日志分析 / 根因推理 / 查询翻译 |
| AI 结果缓存 | 相似模式缓存响应，降本 |

交付物：三大 AI 能力上线。

#### Phase 5：告警引擎（2~3 周）

规则引擎（阈值/同比/环比）、告警通道（Webhook / 钉钉 / 邮件）、告警收敛与静默、UI 告警管理。

#### Phase 6：生产加固 + 扩展（持续）

Agent 性能优化、OAP 集群化、数据 TTL / 降采样、多租户、开放 API、插件市场。

### 2.6 时间线

```
Week 1-3    ████ Phase 1: 骨架 + 最小链路
Week 4-7    ████████ Phase 2: 插件体系 + Trace 完善
Week 8-11   ████████ Phase 3: Metrics + Log
Week 12-16  ██████████ Phase 4: AI 智能分析
Week 17-19  ██████ Phase 5: 告警引擎
Week 20+    ──────── Phase 6: 生产加固(持续)
```

总计约 5 个月（1 人全职），多人并行可压缩到 3 个月。

### 2.7 测试策略

| 层面 | 方案 | 工具 |
|------|------|------|
| Agent 插桩单测 | 自定义 ClassLoader + ByteBuddy 验证拦截 | JUnit 4 + Mockito + byte-buddy-agent |
| Agent 集成测试 | 内嵌 Tomcat + 挂载 Agent → 断言 Span 生成 | Spring Boot Test + Testcontainers 1.17.x |
| OAP 服务层 | 模拟数据 → 验证聚合/存储/告警 | Spring Boot Test + H2 |
| 存储层集成 | Testcontainers 起 ES 7.x / MySQL 容器 | Testcontainers |
| AI 模块 | Mock 大模型响应，验证 Prompt + 解析 | WireMock / MockWebServer |
| 端到端 | docker-compose 全组件编排 | Docker Compose + 示例应用 |
| 性能回归 | Agent 延迟影响 / OAP 吞吐 | JMH / Gatling |

### 2.8 性能基线目标

| 指标 | 目标值 |
|------|--------|
| Agent 额外延迟 (P99) | < 1ms |
| Agent 内存开销 | < 50MB 堆外 |
| OAP 单节点 Span 吞吐 | > 50,000 spans/s |
| 队列满时行为 | 自动降级丢弃，不阻塞业务线程 |
| Trace 查询响应 (P95) | < 500ms（7 天内数据） |
| AI 分析响应 | < 10s |
| Agent CPU 开销 | < 3% |

### 2.9 部署形态

**开发模式（All-in-One）：** 单 fat jar 内嵌 gRPC Server + Spring MVC + H2 + 静态 UI，`java -jar apm-all-in-one.jar` 零依赖启动。

**生产模式（分布式）：** OAP 无状态水平扩展，Agent 通过配置指向 OAP 集群地址，ES / ClickHouse / MySQL 独立部署。

**Docker Compose：** 提供一键体验编排文件。

### 2.10 配置机制

Agent 端两级覆盖：JVM `-D` 参数（高优先级）> `apm-config.properties` 文件（低优先级）。核心配置项包括 service_name、backend_url、sample_rate、max_span_count、ignore_suffix、plugins_disabled 等。

OAP 端：标准 Spring Boot `application.yml`，涵盖 receiver 端口、storage 类型与连接、AI provider 与 model、alert 规则等。

### 2.11 数据安全

| 场景 | 措施 |
|------|------|
| Agent → OAP 传输 | gRPC TLS 加密 |
| 日志/SQL 参数脱敏 | Agent 端正则替换（手机号/身份证/银行卡） |
| AI 送审脱敏 | 送模型前二次脱敏，返回后还原 |
| 存储访问控制 | ES X-Pack / MySQL 最小权限 / Redis requirepass |
| API 鉴权 | Token 认证 |
| 敏感配置 | 环境变量注入，不落盘明文 |

### 2.12 版本兼容矩阵

**Agent 支持 JDK：** 1.8（主要目标）/ 11（兼容）/ 17（基本兼容，需 --add-opens）

**插件框架兼容：**

| 插件 | 支持版本 |
|------|----------|
| Spring MVC | 4.0 ~ 5.3.x |
| BeetlSQL | 2.x ~ 3.x |
| MyBatis | 3.2 ~ 3.5.x |
| Oracle JDBC | ojdbc6 / ojdbc7 / ojdbc8 |
| MySQL Connector | 5.1.x / 8.0.x |
| Druid | 1.0 ~ 1.2.x |
| HttpClient | 4.3 ~ 4.5.x |
| OkHttp | 3.x ~ 4.x |
| Redis (Jedis) | 2.9 ~ 4.x |
| RocketMQ | 4.x ~ 5.x |
| Logback | 1.1 ~ 1.2.x |
| Log4j2 | 2.6 ~ 2.17.x |

**注意事项：** Servlet 3.0/3.1 异步差异需分别适配；Spring 4 无 @ControllerAdvice 需 AOP 替代；ojdbc6 无 Maven 中央仓库坐标需私有仓库；CGLIB 代理场景需调整拦截点。

### 2.13 风险与应对

| 风险 | 应对 |
|------|------|
| ByteBuddy 与业务 AOP/热部署冲突 | 插件级开关 + 排除包配置 |
| ES 7.x 后续停维 | 存储层 SPI 设计，可迁移 ES 8 / OpenSearch |
| 大模型 API 不稳定/限流 | 多 Provider 故障转移 + 本地 Ollama 兜底 |
| Java 8 生态库停更 | 锁定版本 + OWASP Dependency Check |
| 高并发内存压力 | Disruptor 背压 + 动态采样率 |

### 2.14 Phase 1 启动清单

1. 创建 Maven 父工程，定义模块结构和依赖 BOM
2. 编写 `apm-protocol` 的 `.proto` 文件（TraceSegmentReport、LogReport）
3. 实现 `apm-agent-core`：AgentBootstrap.premain() 入口、ByteBuddy AgentBuilder、TraceContext（ThreadLocal 栈）+ Span 生命周期、GRPCReporter 异步批量上报
4. 实现 Spring MVC 插件：拦截 DispatcherServlet.doDispatch
5. OAP Receiver：gRPC Service 接收 → Disruptor 队列 → 写入 MySQL
6. Query API：`GET /api/traces` + `GET /api/traces/{traceId}`
7. UI：Trace 列表页 + 瀑布图详情页（Vue 3 + Ant Design Vue）

---

## 三、参考来源

- [LogAI GitHub](https://github.com/ranjan-mohanty/logai)
- [Apache SkyWalking](https://skywalking.apache.org/)
- [SkyWalking 全面拥抱 AI](https://blog.csdn.net/m0_73571447/article/details/162972492)
- [SkyWalking 核心架构解析](https://blog.csdn.net/qq_41187124/article/details/157510328)
- [SkyWalking 架构深度解析](https://blog.csdn.net/gitblog_00119/article/details/154886415)
- [Loglizer 完全指南](https://m.blog.csdn.net/gitblog_00347/article/details/153907129)
- [LogDeep 日志异常检测](https://m.blog.csdn.net/gitblog_00346/article/details/155370837)
- [Grafana Loki AI Agent](https://medium.com/@nourhan.khalifa12/build-an-ai-agent-and-grafana-chatbot-to-query-analyze-and-retrieve-loki-logs-c6f27abc2b7b)
- [awesome-log-analysis](https://m.blog.csdn.net/gitblog_00969/article/details/144744871)
