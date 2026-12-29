# Spring AI 2.1 升级可行性 / 迁移差距审计报告

> 初始审计日期：2026-12-27（基线分支：`feat/ai-spring-ai-hardening`）  
> 最近更新：2026-12-29（治理分支：`feat/ai-spring-ai-governance`）  
> 当前基线：Spring Boot `3.4.13` + Spring AI `1.1.2`（`spring-ai-alibaba-bom`、`spring-ai-alibaba-starter-memory-redis`、`jedis` 与未用 `spring-ai-pdf-document-reader` 均已移除）  
> 目标基线：Spring AI `2.1.x`（配合 Spring Boot `4.2.x`）  
> 结论：**不原地升级 2.1**。本分支在 1.1.2 上已完成正确性加固与工程化收敛（含移除 Alibaba `memory-redis`/Jedis 并替换为自研 `LettuceRedisChatMemoryRepository`）；2.1 仍需先完成 Spring Boot 4.x 大版本迁移并适配 2.1 API 破坏性变更，按独立迁移项目推进。

---

## 1. 结论摘要

1. **版本门槛硬阻塞**：Spring AI 2.1.x 对应 Spring Boot 4.2.x / Spring Framework 7，而本项目当前是 Boot 3.4.13（`lingmo-server/pom.xml`）、Spring AI 1.1.2（`lingmo-server/pom.xml`）。直接改 BOM 会造成编译与自动配置全面不兼容，不能作为一次依赖小版本升级处理。
2. **Redis 对话记忆链路阻塞已在 `feat/ai-spring-ai-governance` 提前解除**：原 `spring-ai-alibaba-starter-memory-redis` 无 2.x 对应版本，且引入了独立的 Jedis 连接池。`feat/ai-spring-ai-governance` 分支已正式移除 `spring-ai-alibaba-bom`、`spring-ai-alibaba-starter-memory-redis` 和 `jedis`，改为基于 `StringRedisTemplate`（Lettuce）自研的 `LettuceRedisChatMemoryRepository`（原子 Lua `DEL + RPUSH + PEXPIRE`、DB 15、7 天 TTL、兼容历史 Alibaba JSON 格式）。升级 2.1 时不再受 Alibaba starter 缺失阻塞，仅需评估 `ChatMemory` 接口在 2.1 标记 deprecated 后的平滑迁移路径（是否转向官方 Redis repository / Session Memory）。
3. **2.1 仍有编译级与行为级破坏性变更**：`ChatClient.options/defaultOptions`、`ToolCallingChatOptions.internalToolExecutionEnabled`、`spring-ai-advisors-vector-store` 坐标、`VectorStore` 过滤/删除重载、`ChatClient` 自动注册 `ToolCallingAdvisor`、`MessageChatMemoryAdvisor` 上下文要求等，仍直接影响 `lingmo-server` 源码；但经 `ModelBuilders` / `ChatClientFactory` 单点收敛、`StructuredOutputs` 解析收口及 `VectorStore` 接口解耦后，后续 2.1 改动面已显著收窄。
4. **Phase A 加固 + `feat/ai-spring-ai-governance` 工程化收敛**（见第 5 节）已先行消除一批 1.1.2 缺陷并清理了死依赖（`spring-ai-pdf-document-reader`）、空壳类（`RedisChatMemory`）与冗余演示资源，但不会消除 Boot 4.x 与 Spring AI 2.1 的跨代迁移工作。
5. 建议路径：**Phase A 稳定与治理收敛（1.1.2，当前分支已完成） → Phase B Spring Boot 4.x 独立升级 → Phase C Spring AI 2.1 迁移 → Phase D Redis 记忆/工具链/RAG 行为回归**。

---

## 2. 当前基线与依赖矩阵

| 组件 | 当前版本 | 位置 | 2.1 升级影响 |
|---|---:|---|---|
| Spring Boot | 3.4.13 | `lingmo-server/pom.xml` | 2.1 要求 Boot 4.2.x；Servlet/Jakarta/Spring Framework 7 级联升级 |
| Spring AI BOM | 1.1.2 | `lingmo-server/pom.xml` | 目标 2.1.x |
| Spring AI Alibaba BOM / `memory-redis` / `jedis` | **已移除** | `lingmo-server/pom.xml`（`feat/ai-spring-ai-governance` 已删除） | **阻塞已解除**：已替换为自研 `LettuceRedisChatMemoryRepository`（复用 `spring-boot-starter-data-redis` / Lettuce） |
| `spring-ai-advisors-vector-store` | 1.1.2 | `lingmo-server/pom.xml` | 2.1 坐标改名为 `spring-ai-vector-store-advisor` |
| `spring-ai-rag` | 1.1.2 | `lingmo-server/pom.xml` | 保留，但需核对 `ContextualQueryAugmenter`/Retriever API |
| `spring-ai-starter-vector-store-pgvector` | 1.1.2 | `lingmo-server/pom.xml` | 保留；2.1 `PgVectorStore` 新增保留 metadata key `distance`（业务层已面向 `VectorStore` 接口解耦） |
| `spring-ai-starter-model-openai` | 1.1.2 | `lingmo-server/pom.xml` | 保留；OpenAi options / Builder 有签名变化（构建已收敛至 `ModelBuilders`） |
| `spring-ai-pdf-document-reader` | **已移除** | `lingmo-server/pom.xml` | 未被源码使用，已清理移除 |
| `spring-ai-tika-document-reader` | 1.1.2 | `lingmo-server/pom.xml` | Tika 2.0.3 起 10,000,000 字符上限 |
| knife4j-next | 5.9.1 | `lingmo-server/pom.xml` | 依赖 springdoc 2.9.1，需确认 Boot 4 / Spring Framework 7 兼容版本 |
| MyBatis-Plus | 3.5.14 | `lingmo-server/pom.xml` | 当前使用 `mybatis-plus-spring-boot3-starter`，Boot 4 需升级 boot4 starter |
| Redisson | 3.34.1 | `lingmo-server/pom.xml` | 需确认 Boot 4 auto-configuration / Spring Data Redis 兼容 |
| MinIO | 8.6.0 | `lingmo-server/pom.xml` | 依赖 okhttp 4.12；Boot 4 BOM 可能再次仲裁 okhttp 5.x，需保留 pin 并回归 |
| okhttp | 4.12.0（显式 pin） | `lingmo-server/pom.xml` | 不要移除该 override；Boot 升级后需重新验证 MinIO |

---

## 3. 2.1 API 破坏性变更与仓库影响点

以下基于本地 1.1.2 / 2.1.1 jar 签名与源码核对。

| # | 2.1 变化 | 当前仓库影响点 | 迁移动作 |
|---|---|---|---|
| 1 | `ChatClient.options()` / `defaultOptions()` 只接受 `ChatOptions.Builder`（或新 Builder API） | `ModelBuilders`（统一 `OpenAiChatModel` 默认 options 构建）、`ChatClientFactory`（统一 `ChatClient` 装配）、`WriterAgent`、`StructuredOutputs.applyJsonObjectModeIfEnabled`、`BookChatModel`、`CriticAgent` | `OpenAiChatModel` 与 `ChatClient` 构建已收归 `ModelBuilders`/`ChatClientFactory` 单点；2.1 升级时统一改为 2.1 Builder 入参，保留“单次构建 options 不覆盖”的现语义 |
| 2 | `ToolCallingChatOptions.internalToolExecutionEnabled(false)` 移除 | `BookChatModel.java:32`、`AgentRuntime.java:137-138`、`ToolRegistry.java:27-28` 注释与工具执行契约 | 改用 2.1 工具执行控制方式（由调用链/自动配置控制内部工具执行），重新验证“工具执行只走 ToolRegistry”红线 |
| 3 | `spring-ai-advisors-vector-store` 改名 `spring-ai-vector-store-advisor` | `pom.xml:169` | 替换依赖坐标；确认是否还需显式引入 `spring-ai-rag` |
| 4 | `ChatClient` 自动注册 `ToolCallingAdvisor`；占位 `FunctionToolCallback` 可能被自动执行 | `ToolRegistry.java:81-95`、`AgentProtocol.java:50-81` 注册占位 callback（函数体为 `"unused"`）；`AgentRuntime` 工具链 | 二选一：使用 `AdvisorParams.toolCallingAdvisorAutoRegister(false)` 显式关闭自动工具 advisor；或移除占位 callback 改为直连 `ChatModel` / 非自动注册路径；补测试断言占位函数执行次数为 0 |
| 5 | `MessageChatMemoryAdvisor` 要求请求 context 提供 conversationId；`ChatMemory` 在 2.1 deprecated | `ChatClientFactory.withMemory`（装配 `MessageChatMemoryAdvisor`）；`WriterAgent` 通过 `CONVERSATION_ID` 参数传递；`NovelAICreationService` | 所有调用入口继续确保注入 conversationId；评估弃用 `MessageWindowChatMemory`/`ChatMemory`，迁移至 `ChatMemoryRepository` / Session Memory API |
| 6 | 原 Alibaba `memory-redis` 无 2.x 对应 starter（`JedisRedisChatMemoryRepository` + 私有 key 前缀/TTL 包装） | **已在 `feat/ai-spring-ai-governance` 解决**：`RedisMemoryConfig` + `LettuceRedisChatMemoryRepository` | 已移除 `spring-ai-alibaba-starter-memory-redis` 与 `jedis`，替换为基于 `StringRedisTemplate`（Lettuce）的 `LettuceRedisChatMemoryRepository`（DB 15、原子 Lua 写与 7 天 TTL、`SCAN` 遍历、兼容历史 Alibaba JSON 格式）；2.1 仅需评估是否切换官方 Redis repository starter |
| 7 | `BeanOutputConverter` 仍在 `org.springframework.ai.converter`，但 `.entity()` 对过滤/拒答响应抛 `ContentFilteredException` / `GuardrailRefusalException`；`convert` 对空/非法 JSON 抛 `RuntimeException` | **解析已集中收口到 `StructuredOutputs`**（覆盖 `CriticAgent`、`ExtractionAgent`、`PlannerAgent`、`BookPlannerAgent`、`BookBibleAgent`、`BookReviewAgent`、`BookVolumePlannerAgent`、`WikiCuratorAgent`） | 2.1 迁移时只需在 `StructuredOutputs` 单点补充 `ContentFilteredException` / `GuardrailRefusalException` 处理（若切到 `.entity()`），避免各 Agent 重复实现与降级漏判 |
| 8 | `VectorStore.delete(String)` 过时/移除；1.1.2 的 `delete(String)` 是兼容桥；2.1 应直接传 `Filter.Expression` | `EmbeddingIndexService`（类型化 `FilterExpressionBuilder`）；**业务与 KB 层（`VectorStoreConfig`、`RagAdvisorFactory`、`EmbeddingIndexService`、`RetrievalRouter`）已全面面向 `VectorStore` 接口解耦** | 2.1 需复核 `Filter.Expression` 与 `PgVectorStore` 实现兼容性；接口解耦后业务层不再直接绑定 `PgVectorStore` 具体类 |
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
- （注：原 Alibaba `spring-ai-alibaba-starter-memory-redis` 无 2.x 版本导致的 Jedis 阻塞**已在 `feat/ai-spring-ai-governance` 中通过自研 `LettuceRedisChatMemoryRepository` 彻底移除并解决**，不再构成 2.1 升级阻塞。）
- 当前 `ChatClient` / `ModelBuilders` / `ChatClientFactory` / Agent 调用点仍使用 1.1.x 的 `options(...)` / `defaultOptions(...)` / `internalToolExecutionEnabled(false)` / 占位 `FunctionToolCallback` 模式，2.1 需要源码改动和工具链行为回归，不是单纯改版本号。
- knife4j-next 5.9.1（springdoc 2.9.1）、MyBatis-Plus 3.5.14（boot3 starter）、Redisson 3.34.1、MinIO 8.6.0 + okhttp 4.12 pin、Testcontainers 集成测试均需在 Boot 4 / Spring Framework 7 下重新验证。

### 4.2 是否值得升级（收益 vs 成本）

- **短期（当前分支）**：先完成 1.1.2 下的正确性修复（Phase A）与工程化收敛（`feat/ai-spring-ai-governance`），收益高、风险低；当前已完成。
- **中期**：若要获得 Spring AI 2.1 的 Session Memory / 新 ToolCallingAdvisor / 新 VectorStore 特性，需把 Boot 4.x 迁移作为独立前置项目；Redis 记忆替换已完成前置去 Alibaba 化，2.1 仅剩 API 适配评估。
- **建议**：不要在同一分支中混做“1.1.2 治理收敛 + Boot 4 + Spring AI 2.1”。保持本分支可随时合并，2.1 另开迁移分支并先跑 Boot 4 基线。

---

## 5. 本分支已在 1.1.2 落地的加固（迁移前稳定基线）

1. 旧入口 `NovelAICreationService` RAG advisor 挂载 `RagAdvisorFactory::augmentQuery`，空检索不再被默认 augmenter 改成拒答。
2. `WriterAgent` 合并两次 `.options(...)` 为单次构造，避免候选 `streamUsage(true)` 与变体 `temperature(0.9)` 互相覆盖；流式超时改用 `.timeout(writeTimeout)` + cause 链识别 `TimeoutException`，不再依赖异常消息文本。
3. `UserModelConfigService.testConnection` 沿 cause 链识别 HTTP 401/403、404+模型不存在（读取响应体）、`SocketTimeoutException`/`TimeoutException`，分类为 AUTH / MODEL / TIMEOUT / BASE_URL / OTHER。
4. `RedisMemoryConfig` 将 Alibaba Jedis 记忆仓库显式对齐 `spring.data.redis.database`（默认 15），并在 `saveAll` 后对同一会话键设置 7 天 TTL；`ChatClientConfig` 改为面向 `ChatMemoryRepository`。
5. `CriticAgent` / `ExtractionAgent` 对 1.1.2 `BeanOutputConverter.convert` 抛 RuntimeException 做兜底：审查/润色复核/判优降级语义可达，章节/连续性抽取空响应或非法 JSON 转显式 `IllegalStateException`。
6. `EmbeddingIndexService` 改为 `FilterExpressionBuilder` 构造 `Filter.Expression`，向量写入走 `VectorStore.add`，删除走 `vectorStore.delete(Filter.Expression)`，并保持失败上抛供重试。
7. `ModelCallRecorder` 增加 `StreamAdvisor` 流式录制：聚合增量文本，完成时记录一条，失败时记录 error 并原样传播。
8. Phase A 基线全量后端测试通过（2026-12-27）：`mvn test` → `Tests run: 1673, Failures: 0, Errors: 0, Skipped: 3`（`lingmo-server`）。

### 5.1 `feat/ai-spring-ai-governance` 工程化收敛与债务清理（在 Phase A 基础上新增）

1. **去 Alibaba `memory-redis` 与 Jedis**：移除 `spring-ai-alibaba-bom`、`spring-ai-alibaba-starter-memory-redis` 与 `jedis`，自研 `LettuceRedisChatMemoryRepository`（`RedisMemoryConfig`），复用 Spring Data Redis（Lettuce / DB 15），通过原子 Lua 脚本完成 `DEL + RPUSH + PEXPIRE` 并保持 7 天 TTL、支持 `SCAN` 枚举及历史 Alibaba JSON 兼容反序列化。
2. **配置拆耦与观测接入**：拆分 `LlmModelConfig` 与 `VectorStoreConfig`，外置 `novel.kb.vector-store.initialize-schema` 并移除全局 Bean 覆盖开关；接入 `ObservationRegistry`、统一 HTTP 读超时配置（`LlmHttpTimeoutProperties` / `LlmHttpClients`）并落地 Critic 60s 独立通道。
3. **`ModelBuilders` 与 `ChatClientFactory` 单点收敛**：全仓 `OpenAiChatModel` 构建收敛到 `ModelBuilders`（`openAiDefault` / `singleAttempt`），全仓 `ChatClient` 装配收敛到 `ChatClientFactory`（`plain` / `recorded` / `withMemory`）。
4. **`StructuredOutputs` 集中收口**：统一结构化 JSON 解析（`parseOrThrow` / `parseOrNull`）与可选 `JSON_OBJECT` 模式（`applyJsonObjectModeIfEnabled`），覆盖各结构化输出 Agent。
5. **`VectorStore` 接口解耦与向量事务治理**：`VectorStoreConfig`、`RagAdvisorFactory`、`EmbeddingIndexService`、`RetrievalRouter` 全面面向 `VectorStore` 接口而非 `PgVectorStore` 具体类；向量化 HTTP 移出数据库事务，采用 Write-New-Then-Swap 原子切流与 DashScope 批大小策略。
6. **工具命名规范与 L2 录制回放**：工具名规范化为 OpenAI 合规下划线（保留历史点号账本重放兼容）；`ModelCallRecorder` + `ModelReplay` + `ReplayChatModel` 默认开启流式 usage 统计、以 `doOnTerminate` 消除流式记账竞态，并补齐 L2 工具调用录制回放。
7. **死依赖与冗余资源清理**：移除未使用的 `spring-ai-pdf-document-reader` 依赖、空壳类 `RedisChatMemory`、`resources/data/` 下演示 PDF/txt 及 `resources/statis/logback-spring.xml`。
8. **全量验证通过（2026-12-29）**：`mvn -f lingmo-server/pom.xml -o clean test` → `Tests run: 1758, Failures: 0, Errors: 0, Skipped: 3`（`BUILD SUCCESS`）。

---

## 6. 分阶段迁移清单

### Phase A：1.1.2 稳定与治理收敛（`feat/ai-spring-ai-hardening` → `feat/ai-spring-ai-governance`）
- [x] 完成第 5 节 Phase A 8 项加固与新增单测（Phase A 基线 `1673 tests`，3 skipped）。
- [x] 完成第 5.1 节工程化收敛与债务清理（去 Alibaba `memory-redis`/Jedis、`ModelBuilders`/`ChatClientFactory` 单点收敛、`StructuredOutputs` 集中收口、`VectorStore` 接口解耦、清理死依赖与演示资源）。
- [ ] 合并本分支前确认不触碰工作区未跟踪文件（如 `benchmark_results.csv` 与设计稿/截图）。

### Phase B：Spring Boot 4.x 前置迁移（独立分支）
- [ ] 确认目标版本矩阵：Spring Boot 4.2.x、Spring AI 2.1.x、MyBatis-Plus boot4 starter、knife4j-next / springdoc 支持 Boot 4 的版本、Redisson、MinIO、okhttp 4.12 pin（不再需要对齐 `spring-ai-alibaba` BOM）。
- [ ] 先仅升级 Boot 4（暂不升 Spring AI），修复 Spring Framework 7 / Jakarta / 自动配置 / 测试兼容。
- [ ] 回归：`mvn test`、`mvn -Pwhole-book-integration verify`、启动 smoke、Swagger `/v3/api-docs`、Auth/WebMvc 排除路径、Redis/Kafka/MinIO 配置。
- [ ] 验证 `application.yml` 中 Redis DB 15、Kafka、MinIO 在 Boot 4 属性绑定下行为不变。

### Phase C：Spring AI 2.1 迁移
- [x] **移除 `spring-ai-alibaba-bom` / `spring-ai-alibaba-starter-memory-redis` / `jedis`**（已在 `feat/ai-spring-ai-governance` 提前完成：替换为自研 `LettuceRedisChatMemoryRepository` + `RedisMemoryConfig`，DB 15 / 7 天 TTL / 原子 Lua 过期已落地，2.1 不再受 Alibaba starter 缺失阻塞）。
- [x] **业务层面向 `VectorStore` 接口解耦、构建/结构化输出单点收敛**（已在 `feat/ai-spring-ai-governance` 完成 `ModelBuilders`、`ChatClientFactory`、`StructuredOutputs` 与 `VectorStore` 接口解耦）。
- [ ] 更新 BOM 到 Spring AI 2.1.x，替换 `spring-ai-advisors-vector-store` 为 `spring-ai-vector-store-advisor`。
- [ ] 编译修复 `ModelBuilders` / `ChatClientFactory` / `WriterAgent` / `StructuredOutputs` 等处的 `ChatClient` options/defaultOptions Builder 签名、`internalToolExecutionEnabled` 移除、`RetrievalAugmentationAdvisor` 等 API。
- [ ] 处理工具自动注册：关闭 `ToolCallingAdvisor` 自动注册或移除占位 callback，补“占位函数零执行”测试。
- [ ] 确认所有 `MessageChatMemoryAdvisor` 调用点注入 conversationId context；评估 `ChatMemory` deprecated 迁移路径（继续沿用 `LettuceRedisChatMemoryRepository` 对接官方新 API，或评估 Spring AI 2.1 官方 Redis repository / Session Memory）。
- [ ] 在 `StructuredOutputs` 单点补充 2.1 `ContentFilteredException` / `GuardrailRefusalException` 异常处理（若切到 `.entity()`），保持既有降级与快失败契约。
- [ ] 验证 `VectorStore.add/delete(Filter.Expression)`、metadata 不写保留键 `distance`、`vector_store.metadata` jsonb 迁移脚本与过滤 kNN 执行计划。
- [ ] Tika 10,000,000 字符上限前置校验与错误提示。
- [ ] 回归 RAG 空检索/非空边界模板、旧入口 `/api/book/create/ai` 与主流水线、Critic/Extraction/Writer 流式与非流式链路、`ModelCallRecorder` 流式录制与 L2 工具回放。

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
