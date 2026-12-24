# AGENTS.md

## 工作偏好

- 每次启动或重启 demo-app 或 APM server 后，生成一些测试数据（调用 demo-app 接口），便于验证追踪链路和 UI 展示。
- 服务运行状态确认：`lsof -ti :8080`（demo）、`lsof -ti :52599`（server）。

## 服务端口与运行方式

- APM Server (apm-all-in-one): HTTP `:52599`，gRPC `:5299`，需 JDK 17 运行（本机 `D:\jdk17`）
- Demo app: `:8080`，需用 Java 8 运行（本机 `C:\Program Files\Java\jre1.8.0_421\bin\java.exe`）
- Agent 保持 JDK 8 兼容（`maven.compiler.source/target=1.8`），Server 模块为 JDK 17
- Server 与 demo-app 均需后台启动（`&` + `disown`），且不要在启动命令中夹带长 sleep/curl 循环（会导致进程被 kill）。

## Demo 测试数据端点

- `POST /api/crud/users`，参数 name、email
- `POST /api/crud/orders`，参数 userId、product、amount
- `GET /api/db/users`、`GET /api/db/orders`、`GET /api/db/slow`、`GET /api/db/test`
- `GET /api/users/U001/stats`、`GET /api/users/U001/orders`
- `GET /api/redis/setget?key=xxx&value=xxx`（需 Redis 启动，端口 6379）
- `GET /api/crud/execute?sql=...`（SELECT/INSERT/UPDATE/DELETE 均可，注意 URL 编码）
- `GET /api/orders/{orderId}/fault` 生成 error trace

## APM 验证接口

- `GET /api/traces?start=<epoch_ms>&end=<epoch_ms>&limit=20&offset=0`
- `GET /api/traces/{traceId}` 查看 span 详情
- `GET /api/logs?start=<epoch_ms>&end=<epoch_ms>`
- 生成数据后 sleep 2-3 秒再查询，等待上报与落库。

## 构建步骤（改动 agent / UI 后）

1. UI: `cd apm-server/apm-server-ui && npm run build`（输出到 apm-server-core/src/main/resources/static）
2. Server: `mvn -q -pl apm-all-in-one -am clean package -DskipTests`（`JAVA_HOME` 用 JDK 17，按 `D:\jdk17`）
3. Agent: `mvn -q -pl apm-agent/apm-agent-all -am clean package -DskipTests`（`JAVA_HOME` 用 JDK 8，按 `D:\jdk`）
4. 重启 server / demo-app 后生成测试数据并验证。
5. AgentScope 依赖只位于共享模块 `apm-server/apm-server-harness`（JDK 17）；`apm-server-ai`/`apm-server-fix` 通过它复用模型/Harness 工厂，禁止把 AgentScope 依赖加入根 POM 或 Java 8 模块。`apm.ai.engine` 默认 `legacy`，切到 `agentscope` 后需重启验证（详见 `docs/agentscope-java-integration-design.md` 4.5）。

## 敏感信息与提交约定

- 禁止把真实 API Key、Git Token、数据库口令、`.env`、日志导出等提交到仓库；`system-config.json`、`*.secrets.json`、`*.secrets.key`、`*.log`、`apm-logs.sql` 均已在 `.gitignore` 中忽略。
- LLM API Key / Git Token 通过系统设置页保存（AES-GCM 加密到 `system-config.secrets.json`）或通过环境变量注入（`DASHSCOPE_API_KEY`、`APM_FIX_GIT_TOKEN`、`OPENSEARCH_*` 等），不要写回 `application.yml` 或文档。
- 提交前执行 `git status` / `git diff --cached` 检查，确认暂存区无敏感数据与本地运行文件。

## 浏览器缓存提示

UI 改动后，Chrome 需 Cmd+Shift+R 硬刷新才能看到新样式。
