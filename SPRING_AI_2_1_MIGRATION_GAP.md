# Spring AI 2.1 升级可行性 / 迁移差距审计报告

> 审计日期：2026-12-27  
> 代码分支：`feat/ai-spring-ai-hardening`  
> 当前基线：Spring Boot `3.4.13` + Spring AI `1.1.2` + Spring AI Alibaba `1.1.2.0`  
> 目标基线：Spring AI `2.1.x` + Spring AI Alibaba `2.1.x`  
> 结论：**不原地升级 2.1**。本分支只在 1.1.2 上做低/中风险正确性加固；2.1 需要先完成 Spring Boot 4.x 大版本迁移和 Redis 记忆/工具回调等架构替换，按独立迁移项目推进。

---

## 1. 结论摘要

1. **版本门槛硬阻塞**：Spring AI 2.1.x 对应 Spring Boot 4.2.x / Spring Framework 7，而本项目当前是 Boot 3.4.13（`lingmo-server/pom.xml:33`）、Spring AI 1.1.2（`pom.xml:50`）、Spring AI Alibaba 1.1.2.0（`pom.xml:45`）。直接改 BOM 会造成编译与自动配置全面不兼容，不能作为一次依赖小版本升级处理。
2. **Redis 对话记忆链路不可平滑升级**：`spring-ai-alibaba-starter-memory-redis` 无 2.x 对应版本（本地 BOM/仓库可确认最高仍为 `1.1.2.x`），升级 Spring AI 2.1 后必须改用 Spring AI 官方 Redis ChatMemory 仓库（`spring-ai-starter-model-chat-memory-repository-redis`）或 Session Memory / 自研 `ChatMemoryRepository`。此外 Spring AI 2.1 中 `ChatMemory` 已标记 deprecated，需同步规划 API 迁移。
3. **2.1 有多处编译级破坏性变更**：`ChatClient.options/defaultOptions`、`ToolCallingChatOptions.internalToolExecutionEnabled`、`spring-ai-advisors-vector-store` 坐标、`VectorStore` 过滤/删除重载、`ChatClient` 自动注册 `ToolCallingAdvisor`、`MessageChatMemoryAdvisor` 上下文要求等，均直接影响当前 `lingmo-server` 源码。
4. **本分支已在 1.1.2 落地的 8 项加固**（见第 5 节）可先吸收一部分 2.1 语义风险，但不会消除版本迁移工作。
5. 建议路径：**Phase A 稳定 1.1.2（当前分支，已完成） → Phase B Spring Boot 4.x 独立升级 → Phase C Spring AI 2.1 + Alibaba 2.1 迁移 → Phase D Redis 记忆/工具链/RAG 行为回归**。

---

## 2. 当前基线与依赖矩阵

| 组件 | 当前版本 | 位置 | 2.1 升级影响 |
|---|---:|---|---|
| Spring Boot | 3.4.13 | `lingmo-server/pom.xml:33` | 2.1 要求 Boot 4.2.x；Servlet/Jakarta/Spring Framework 7 级联升级 |
| Spring AI BOM | 1.1.2 | `lingmo-server/pom.xml:49-50` | 目标 2.1.x |
| Spring AI Alibaba BOM | 1.1.2.0 | `lingmo-server/pom.xml:45` | 目标 2.1.x，但 memory-redis starter 无 2.x |
| `spring-ai-advisors-vector-store` | 1.1.2 | `pom.xml:169` | 2.1 坐标改名为 `spring-ai-vector-store-advisor` |
| `spring-ai-rag` | 1.1.2 | `pom.xml:174` | 保留，但需核对 `ContextualQueryAugmenter`/Retriever API |
| `spring-ai-alibaba-starter-memory-redis` | 1.1.2.0 | `pom.xml:180` | **无 2.x 版本，必须替换** |
| `spring-ai-starter-vector-store-pgvector` | 1.1.2 | `pom.xml:199` | 保留；2.1 `PgVectorStore` 新增保留 metadata key `distance` |
| `spring-ai-starter-model-openai` | 1.1.2 | `pom.xml:203` | 保留；OpenAi options / Builder 有签名变化 |
| `spring-ai-tika-document-reader` | 1.1.2 | `pom.xml:212` | Tika 2.0.3 起 10,000,000 字符上限 |
| knife4j-next | 5.9.1 | `pom.xml:41` | 依赖 springdoc 2.9.1，需确认 Boot 4 / Spring Framework 7 兼容版本 |
| MyBatis-Plus | 3.5.14 | `pom.xml:37` | 当前使用 `mybatis-plus-spring-boot3-starter`，Boot 4 需升级 boot4 starter |
| Redisson | 3.34.1 | `pom.xml:49` | 需确认 Boot 4 auto-configuration / Spring Data Redis 兼容 |
| MinIO | 8.6.0 | `pom.xml:52` | 依赖 okhttp 4.12；Boot 4 BOM 可能再次仲裁 okhttp 5.x，需保留 pin 并回归 |
| okhttp | 4.12.0（显式 pin） | `pom.xml:57-60` | 不要移除该 override；Boot 升级后需重新验证 MinIO |

---

## 3. 2.1 API 破坏性变更与仓库影响点

以下基于本地 1.1.2 / 2.1.1 jar 签名与源码核对。

| # | 2.1 变化 | 当前仓库影响点 | 迁移动作 |
|---|---|---|---|
| 1 | `ChatClient.options()` / `defaultOptions()` 只接受 `ChatOptions.Builder`（或新 Builder API） | `WriterAgent.java:259-271` 使用 `OpenAiChatOptions.builder()` 后 `spec.options(options)`；其他 `defaultOptions(...)` 调用见 `UserModelResolver.java:106`、`BookChatModel.java:32`、`VectorStoreConfig.java:46`、`CriticAgent.java:151` | 统一改为 2.1 Builder 入参；保留“单次构建 options 不覆盖”的现语义 |
| 2 | `ToolCallingChatOptions.internalToolExecutionEnabled(false)` 移除 | `BookChatModel.java:32`、`AgentRuntime.java:137-138`、`ToolRegistry.java:27-28` 注释与工具执行契约 | 改用 2.1 工具执行控制方式（由调用链/自动配置控制内部工具执行），重新验证“工具执行只走 ToolRegistry”红线 |
| 3 | `spring-ai-advisors-vector-store` 改名 `spring-ai-vector-store-advisor` | `pom.xml:169` | 替换依赖坐标；确认是否还需显式引入 `spring-ai-rag` |
| 4 | `ChatClient` 自动注册 `ToolCallingAdvisor`；占位 `FunctionToolCallback` 可能被自动执行 | `ToolRegistry.java:81-95`、`AgentProtocol.java:50-81` 注册占位 callback（函数体为 `"unused"`）；`AgentRuntime` 工具链 | 二选一：使用 `AdvisorParams.toolCallingAdvisorAutoRegister(false)` 显式关闭自动工具 advisor；或移除占位 callback 改为直连 `ChatModel` / 非自动注册路径；补测试断言占位函数执行次数为 0 |
| 5 | `MessageChatMemoryAdvisor` 要求请求 context 提供 conversationId；`ChatMemory` 在 2.1 deprecated | `ChatClientConfig.java:37-38` 默认 advisor；`WriterAgent.java:98,118-120,255` 通过 `CONVERSATION_ID` 参数传递；`NovelAICreationService.java:82` | 所有调用入口必须注入 conversationId；评估弃用 `MessageWindowChatMemory`/`ChatMemory`，迁移至 `ChatMemoryRepository` / Session Memory API |
| 6 | Alibaba `memory-redis` 无 2.x 对应 starter；原实现使用 `JedisRedisChatMemoryRepository` + 私有 key 前缀/TTL 包装 | `RedisMemoryConfig.java`、`ChatClientConfig.java:25-27`、`pom.xml:180` | 替换为 Spring AI 官方 Redis repository starter，或新建项目内 `ChatMemoryRepository` 适配 Redis DB 15 + TTL；保留 DB 15 与 7 天过期语义，不沿用 Alibaba `CUSTOM_KEY_PREFIX` 静态全局字段 |
| 7 | `BeanOutputConverter` 仍在 `org.springframework.ai.converter`，但 `.entity()` 对过滤/拒答响应抛 `ContentFilteredException` / `GuardrailRefusalException`；`convert` 对空/非法 JSON 抛 `RuntimeException` | `CriticAgent.java:523-543`、`ExtractionAgent.java:80-105,275-295`、`PlannerAgent.java:99`、`BookPlannerAgent.java:66,96`、`BookBibleAgent.java:58`、`BookReviewAgent.java:69`、`BookVolumePlannerAgent.java:79`、`WikiCuratorAgent.java:57` | 迁移前把 `.entity()`/`convert` 包装统一为领域异常/降级；额外 catch ContentFiltered/Guardrail 类异常（若用 `.entity()`），避免被旧降级逻辑误判 |
| 8 | `VectorStore.delete(String)` 过时/移除；1.1.2 的 `delete(String)` 是兼容桥（经 `SearchRequest.filterExpression(String)`）；2.1 应直接传 `Filter.Expression` | `EmbeddingIndexService.java:92,103,177,187,201,262-270` | 本分支已完成 `FilterExpressionBuilder` 类型化重构；2.1 需再次核对 `Filter.Expression` 与 `PgVectorStore` 的 `Filter.Expression` 类型一致 |
| 9 | `PgVectorStore` 新增保留 metadata key `distance`；`vector_store.metadata` 仍为 `json`（非 jsonb）时过滤 kNN 有 Seq Scan 风险 | `VectorStoreConfig.java:66`、`EmbeddingIndexService` metadata 写入、`RetrievalRouter.java:150-158`、`RagAdvisorFactory.java:58-64` | 确认业务 metadata 不含 `distance` 冲突键；继续按 `lingmo-server/sql/vector_store_metadata_jsonb.sql` 在规模增长前切 jsonb 索引；2.1 升级后用执行计划复核 |
| 10 | `ContextualQueryAugmenter` 默认 `allowEmptyContext=false`（空检索会被改写为拒答） | `RagAdvisorFactory.java:19,69,87,98`、`NovelAICreationService.java:86-94` | 本分支旧入口已补 `RagAdvisorFactory::augmentQuery`，与主链路对齐；2.1 升级需验证模板拼装与新 `Query`/`Document` API 兼容 |
| 11 | `TikaDocumentReader` 2.0.3 起限制 10,000,000 字符 | `EventConsumer.java:172`、`CustomizeKnowledgeBaseServiceImpl.java:218` | 对超大文档增加显式大小/字符数前置校验与明确错误码，避免升级后静默截断或抛底层异常 |
| 12 | `RetrievalAugmentationAdvisor` / `VectorStoreDocumentRetriever` builder / filter 表达式 API 可能有签名调整 | `RagAdvisorFactory.java:58-69`、`NovelAICreationService.java:86-94`、`CriticAgent.java:186`、`RetrievalRouter.java:150-158` | 升级后按 2.1 API 重新编译并单测过滤表达式结构（bookId 数字类型、AND/OR 层级） |
| 13 | `StreamAdvisor` / `CallAdvisor` API 细节需在 2.1 下回归 | `ModelCallRecorder.java:34-96` | 本分支补了流式录制；2.1 升级后需验证 `StreamAdvisorChain`、`ChatClientResponse` 聚合和错误传播签名未变 |
| 14 | Spring AI 2.1 要求 Spring Boot 4.2 / Spring Framework 7 级联变化 | 全局（Controller、Servlet 过滤器、Kafka、Redis、Testcontainers、knife4j） | 独立 Boot 4 升级分支先完成编译、启动、测试，再叠加 Spring AI 2.1 |

---

## 4. 可行性判定

### 4.1 为什么不能原地升级

- Spring AI 2.1.x 的依赖树要求 Spring Boot 4.2.x，和当前 Boot 3.4.13 不属于同一大版本线；升级会同时影响 Spring Framework 7、Jakarta/Servlet、Spring Data、自动配置与第三方 starter。
- `spring-ai-alibaba-starter-memory-redis` 在 Alibaba 2.1 BOM 中无对应 2.x 版本，直接升级会导致 `JedisRedisChatMemoryRepository` 类不存在或无法自动配置。
- 当前 `ChatClient` 大量使用 1.1.x 的 `options(...)` / `defaultOptions(...)` / `internalToolExecutionEnabled(false)` / 占位 `FunctionToolCallback` 模式，2.1 需要源码改动和工具链行为回归，不是单纯改版本号。
- knife4j-next 5.9.1（springdoc 2.9.1）、MyBatis-Plus 3.5.14（boot3 starter）、Redisson 3.34.1、MinIO 8.6.0 + okhttp 4.12 pin、Testcontainers 集成测试均需在 Boot 4 / Spring Framework 7 下重新验证。

### 4.2 是否值得升级（收益 vs 成本）

- **短期（当前分支）**：先修复 1.1.2 下的正确性问题，收益高、风险低；本分支已完成。
- **中期**：若要获得 Spring AI 2.1 的 Session Memory / 新 ToolCallingAdvisor / 新 VectorStore 特性，需把 Boot 4.x 迁移作为独立前置项目；Redis 记忆替换是必做工作项。
- **建议**：不要在同一分支中混做“1.1.2 正确性修复 + Boot 4 + Spring AI 2.1”。保持本分支可随时合并，2.1 另开迁移分支并先跑 Boot 4 基线。

---

## 5. 本分支已在 1.1.2 落地的加固（迁移前稳定基线）

1. 旧入口 `NovelAICreationService` RAG advisor 挂载 `RagAdvisorFactory::augmentQuery`，空检索不再被默认 augmenter 改成拒答。
2. `WriterAgent` 合并两次 `.options(...)` 为单次构造，避免候选 `streamUsage(true)` 与变体 `temperature(0.9)` 互相覆盖；流式超时改用 `.timeout(writeTimeout)` + cause 链识别 `TimeoutException`，不再依赖异常消息文本。
3. `UserModelConfigService.testConnection` 沿 cause 链识别 HTTP 401/403、404+模型不存在（读取响应体）、`SocketTimeoutException`/`TimeoutException`，分类为 AUTH / MODEL / TIMEOUT / BASE_URL / OTHER。
4. `RedisMemoryConfig` 将 Alibaba Jedis 记忆仓库显式对齐 `spring.data.redis.database`（默认 15），并在 `saveAll` 后对同一会话键设置 7 天 TTL；`ChatClientConfig` 改为面向 `ChatMemoryRepository`。
5. `CriticAgent` / `ExtractionAgent` 对 1.1.2 `BeanOutputConverter.convert` 抛 RuntimeException 做兜底：审查/润色复核/判优降级语义可达，章节/连续性抽取空响应或非法 JSON 转显式 `IllegalStateException`。
6. `EmbeddingIndexService` 改为 `FilterExpressionBuilder` 构造 `Filter.Expression`，向量写入走 `VectorStore.add`，删除走 `vectorStore.delete(Filter.Expression)`，并保持失败上抛供重试。
7. `ModelCallRecorder` 增加 `StreamAdvisor` 流式录制：聚合增量文本，完成时记录一条，失败时记录 error 并原样传播。
8. 全量后端测试通过：`mvn test` → `Tests run: 1673, Failures: 0, Errors: 0, Skipped: 3`（`lingmo-server`）。

---

## 6. 分阶段迁移清单

### Phase A：1.1.2 稳定（当前分支）
- [x] 完成第 5 节 8 项加固与新增单测。
- [x] `mvn test` 全绿（1673 tests，3 skipped）。
- [ ] 合并本分支前确认不触碰工作区未跟踪设计稿/截图。

### Phase B：Spring Boot 4.x 前置迁移（独立分支）
- [ ] 确认目标版本矩阵：Spring Boot 4.2.x、Spring AI 2.1.x、Alibaba 2.1.x、MyBatis-Plus boot4 starter、knife4j-next / springdoc 支持 Boot 4 的版本、Redisson、MinIO、okhttp 4.12 pin。
- [ ] 先仅升级 Boot 4（暂不升 Spring AI），修复 Spring Framework 7 / Jakarta / 自动配置 / 测试兼容。
- [ ] 回归：`mvn test`、`mvn -Pwhole-book-integration verify`、启动 smoke、Swagger `/v3/api-docs`、Auth/WebMvc 排除路径、Redis/Kafka/MinIO 配置。
- [ ] 验证 `application.yml` 中 Redis DB 15、Kafka、MinIO 在 Boot 4 属性绑定下行为不变。

### Phase C：Spring AI 2.1 + Alibaba 2.1 迁移
- [ ] 更新 BOM 到 Spring AI 2.1.x / Alibaba 2.1.x，替换 `spring-ai-advisors-vector-store` 为 `spring-ai-vector-store-advisor`。
- [ ] 编译修复 `ChatClient` options/defaultOptions Builder 签名、`internalToolExecutionEnabled` 移除、`RetrievalAugmentationAdvisor` 等 API。
- [ ] 处理工具自动注册：关闭 `ToolCallingAdvisor` 自动注册或移除占位 callback，补“占位函数零执行”测试。
- [ ] 替换 `spring-ai-alibaba-starter-memory-redis`：优先评估 Spring AI 官方 `spring-ai-starter-model-chat-memory-repository-redis`；确认 DB 15 / key 前缀 / TTL（或改写 `RedisMemoryConfig` 为官方仓库适配）。
- [ ] 所有 `MessageChatMemoryAdvisor` 调用点确认 conversationId context；评估 `ChatMemory` deprecated 迁移路径（Session Memory / Repository）。
- [ ] 统一结构化输出异常处理：在 `.entity()` 路径捕获 `ContentFilteredException` / `GuardrailRefusalException`，`BeanOutputConverter` 空/非法 JSON 继续走既有领域降级。
- [ ] 验证 `VectorStore.add/delete(Filter.Expression)`、metadata 不写保留键 `distance`、`vector_store.metadata` jsonb 迁移脚本与过滤 kNN 执行计划。
- [ ] Tika 10,000,000 字符上限前置校验与错误提示。
- [ ] 回归 RAG 空检索/非空边界模板、旧入口 `/api/book/create/ai` 与主流水线、Critic/Extraction/Writer 流式与非流式链路、`ModelCallRecorder` 流式录制。

### Phase D：验收与回滚策略
- [ ] 在独立分支完成全量单测 + Testcontainers 集成测试 + 启动 smoke；指标无回归后再合并。
- [ ] 保留回滚点：依赖 BOM、Redis 记忆实现、工具注册策略分别可回退；数据库 DDL 变更（metadata jsonb、distance 相关无 schema 变更）保持向后兼容。
- [ ] 记录迁移后行为差异（特别是工具执行、空检索拒答、记忆 TTL、输出解析失败降级）并更新运维文档。

---

## 7. 附：核对依据

- 本地 Maven 仓库：`D:\Javaweb\apache-maven-3.9.6\mvn_repo`
- Spring AI 1.1.2 源码解压：`C:\Users\HL\AppData\Local\Temp\opencode\sai-1.1.2-src`
- Spring AI Alibaba memory-redis 1.1.2.0 源码：`C:\Users\HL\AppData\Local\Temp\opencode\alibaba-redis-src`
- 2.1.1 jar 签名核对项：`ChatClient` options/defaultOptions、`ToolCallingChatOptions`、`AdvisorParams.toolCallingAdvisorAutoRegister`、`StreamAdvisor`、`BeanOutputConverter`、`PgVectorStore`、`ContextualQueryAugmenter`、`TikaDocumentReader`、`spring-ai-vector-store-advisor` 坐标。
