# Spring AI / Spring AI Alibaba 工程化修复方案

> 制定日期：2026-12-27
> 基线分支：`feat/ai-spring-ai-hardening`（合并后新开 `feat/ai-engineering-consolidation`）
> 依赖基线：Spring Boot 3.4.13 + Spring AI 1.1.2 + Spring AI Alibaba 1.1.2.0
> 输入来源：三轮代码审查（①Spring AI 工程化 ②ChatClient 重复装配追查 ③功能影响核查与提示词盘点），证据见附录 A
> 关联文档：`SPRING_AI_2_1_MIGRATION_GAP.md`（2.1 迁移差距审计，Phase A–D）
> 性质：**修复方案，未执行任何代码改动**。含 2 个需拍板的决策点（D-1/D-2），见 §3.2。

---

## 1. 背景与范围

AI 创作链路（`lingmo-server`）对 Spring AI 1.1.x 的 API 用法总体正确、红线防护完整（工具唯一执行通道、空检索保真、结构化输出降级、流式超时 cause 链判定均有单测锁定）。本次修复针对的是**工程化收敛问题**，不是用法错误：

- 模型构建（`OpenAiChatModel`）散落 5 处，ChatModel 存在手工 bean 与 starter 自动配置双轨；
- ChatClient 装配在 15 个类中重复 31 处，其中 12 处 `clientFor(ModelRef)` 样板导致用户自配模型路径每次调用现建客户端，`ModelCallRecorder` 需 12 处手工复挂；
- Spring AI Alibaba 使用面收缩至 1 个 starter，残留半注释死代码；
- 配置文件存在三层 api-key 占位与真实环境凭据入库。

**修复总原则**：

1. **行为等价优先**：所有批次均为行为保持重构，唯一允许的行为变化在 §4 中逐条显式声明；
2. **与 2.1 迁移同改动面合批**：B1 的改动点（options 构造、工具执行控制、advisor 挂载）与 `SPRING_AI_2_1_MIGRATION_GAP.md` Phase C 的适配点完全重叠，本方案先行收敛，使 2.1 迁移只改一个工厂；
3. **每批可独立回滚**：无数据库 schema 变更，回滚即 git revert，无 DDL 回滚负担；
4. 红线不回退：`ToolRegistry` 唯一执行通道、`executionCount` 断言、空检索保真、options 单次构建等不变式在每批验证中必须保持。

---

## 2. 问题总清单

| 编号 | 严重度 | 问题 | 关键证据 |
|---|---|---|---|
| J-1 | P1 | Spring AI Alibaba 使用面收缩为 1 个 starter（memory-redis），`RagConfig.java` 整类死代码、pom 中 dashscope starter 半注释，BOM 与实际使用不对等 | `common/config/RagConfig.java:3-13`；`pom.xml:257-258`；`pom.xml:179` |
| J-2 | P1 | ChatModel 双轨并存：`VectorStoreConfig.chatModel()` 手工 bean 与 `spring-ai-starter-model-openai` 自动配置的 `openAiChatModel` 同时存在；`application.yml` 存在三层 api-key（顶层 / chat / embedding） | `VectorStoreConfig.java:37-47`；`DefaultLlmGateway.java:29-31`（注释记录真实启动实证）；`application.yml:64-80` |
| J-3 | P1 | `OpenAiChatModel` 构建散落 5 处：VectorStoreConfig 默认构建、`BookChatModel.create`（单次重试+120s 读超时）、`UserModelResolver.build` 两分支、`CriticAgent.resolveCriticModel` 异源模型（第 5 处，审查第二轮新发现） | `CriticAgent.java:136-153`；`UserModelResolver.java:100-108`；`BookChatModel.java:19-34` |
| J-4 | P1 | ChatClient 重复装配 **两种形态**（审查第二轮核心发现）：<br>①15 个类构造期各自装配（31 处 `ChatClient.builder`），无共享装配点；<br>②12 处 `clientFor(ModelRef)` 复制粘贴——用户自配模型引用时每次调用现建 ChatClient + `ModelCallRecorder`。`WriterAgent.clientFor` 的记忆 advisor 条件逻辑写了两遍；各 Agent 的 clientFor 语义已开始分叉。性能无感知（ChatClient 轻量、底层 ChatModel 由 `UserModelResolver` 缓存），代价是 12 处必须同步维护的隐式不变式与 2.1 迁移改动面 ×12 放大 | 见附录 A.2；`WriterAgent.java:111-123`（条件重复）；`PlannerAgent.java:73-80`（样板代表） |
| J-5 | P2 | `application.yml` 配置卫生：Redis/MinIO 真实内网地址与弱口令入库；顶层 `spring.ai.openai.api-key: sk-xxxx` 占位与 chat/embedding 段并存 | `application.yml:39-47,64-80,93-97` |
| J-6 | P2 | `RagAdvisorFactory.forBook/routedForBook` 以 `null` 表示 RAG 关闭，调用方须逐处判空，新增调用点漏判风险 | `RagAdvisorFactory.java:54-56,77-79`；守卫示例 `WriterAgent.java:277-280` |
| J-7 | P2 | `ToolRegistry.timedExecute` 用公共 ForkJoinPool 跑工具；`future.cancel(true)` 对已执行任务不做真实中断（假中断），仅 10s 硬超时后自然结束 | `ToolRegistry.java:230-251` |
| J-8 | P3 | Alibaba `JedisRedisChatMemoryRepository.findConversationIds` 的实现是否 SCAN 全库**未查证**（本仓库无业务调用该接口，实际风险可能为零） | `RedisMemoryConfig.java:70-72`（纯透传） |
| J-9 | P3 | `ModelCallRecorder.getName()` 返回动态名 `ModelCallRecorder-{agent}`，与 Spring AI advisor 以 name 标识的惯例不一致（2.1 若用 name 做去重/排序有隐患） | `ModelCallRecorder.java:112-115` |
| J-10 | P3 | 提示注入防御模板与协议文本硬编码在 Java 常量，不可配置（变更频率低，仅备注） | `AgentProtocol.java:31,63-77` |
| J-11 | P3 | ChatMemory 窗口 10 条硬编码于 `ChatClientConfig`，不同 Agent 场景无法差异化 | `ChatClientConfig.java:24-30` |
| J-12 | P2 | （第三轮追加）提示词工程全部硬编码：约 148 处 `prompt.append` / 35 处 `buildXxxPrompt` 方法 / 11 个文件，覆盖全部 Agent 系统提示词、user 段骨架、协议安全模板、RAG 注入模板、FAST 入口；且 `NovelAICreationService` 与 `WriterAgent` 的创作类型 switch 文本近乎逐字重复，两处独立演化会导致 FAST 入口与主流水线提示词悄然分叉 | 见附录 A.4；`NovelAICreationService.java:147-167` vs `WriterAgent.java:520-526` |

> 原第一轮审查中的 P2-1（记忆 advisor 挂载点分散）已并入 J-4，由 B1 统一解决。

---

## 3. 修复路线图

### 3.1 批次总览

| 批次 | 内容 | 解决 | 预估 | 依赖 | 风险 |
|---|---|---|---|---|---|
| **B0** 清理与配置卫生 | 删死代码、凭据出库、api-key 收敛 | J-1、J-5 | 0.5 天 | D-1 拍板 | 低（配置改动需启动 smoke 验证） |
| **B1** 模型与 ChatClient 收敛（核心） | 新建 `ChatClientFactory` + `ModelBuilders`，15 类 31 处装配、12 处 clientFor 全切换 | J-2、J-3、J-4 | 3 天（含测试） | B0 合入；J-2 走法见 D-2 | 中（触 15+ 文件，靠既有 1673 测试 + 新增不变式单测兜底） |
| **B2** RAG 关闭语义显式化 | 工厂返回 `Optional<Advisor>` / `enabled()` 门面 | J-6 | 0.5 天 | 无 | 低 |
| **B3** 工具执行运行时治理 | 专用线程池 + 协作式中断 | J-7 | 1 天 | 无 | 低（行为不变：超时仍落失败回执） |
| **B4** 低优先级杂项 | 窗口参数化、findConversationIds 查证、recorder name、模板备注 | J-8、J-9、J-11 | 0.5 天 | 无 | 低 |
| **B5** 提示词外置（第三轮追加，见 §4 B5） | 4 份 YAML 提示词库 + `PromptTexts` 组件 + golden 快照测试 | J-10、J-12 | 2.5 天 | B1 合入后（避免 15 类文件二次重构） | 中（纯文本搬迁，byte 相等由 golden 担保） |
| 合计 | | | **≈8 人日** | | |

依赖关系：B1 依赖 B0（避免在即将删除的死代码上重构）；B2/B3/B4 相互独立可并行；B5 排在 B1 合入之后（WriterAgent 等 15 类文件在 B1 中大改，同文件二次重构冲突高）。

### 3.2 决策点（需拍板后方可动工）

- **D-1（J-1，B0 前置）**：DashScope 接入意图去留。
  - **方案 A（推荐）**：确认放弃，删除 `RagConfig.java` 与 pom 注释段，在 pom 显式注释声明「模型接入统一走 OpenAI 兼容协议 + 中转网关」，保留 memory-redis starter（其替换已由迁移报告 Phase C 规划）。
  - 方案 B：恢复使用 DashScope，需把 Alibaba 全栈纳入 2.1 迁移矩阵，与当前「OpenAI 兼容中转」方向冲突，不推荐。
- **D-2（J-2，B1 内分两步）**：默认 ChatModel 通道收敛走法。
  - **两步实施（推荐）**：B1.1 只做「单点收敛」（所有构建收进工厂，仍为手工 bean）；B1.2 再切到 starter 自动配置 bean（`openAiChatModel`），`BookChatModel`/用户模型保留手工语义但由同一工厂产出。两步各自独立提交，B1.2 失败可单独回退。
  - 一步到位（不推荐）：同一次提交里既收敛又换轨，回滚粒度太粗。

### 3.3 与 Spring AI 2.1 迁移的衔接

1. **顺序**：本方案全部批次在 1.1.2 上完成并合入 → 再启动迁移报告的 Phase B（Boot 4）→ Phase C（Spring AI 2.1）。禁止与本方案同分支混做（同迁移报告 §4.2 结论）。
2. **B1 落地后**，在 `SPRING_AI_2_1_MIGRATION_GAP.md` Phase C 清单中补一行：2.1 的 `options/defaultOptions` Builder 签名变更、`internalToolExecutionEnabled` 移除、`ToolCallingAdvisor` 自动注册、`MessageChatMemoryAdvisor` conversationId、memory-redis 替换——**适配点全部位于 `ChatClientFactory` / `ModelBuilders` 单点**，Phase C 实施时只需改工厂与两类构建器。
3. 迁移报告 §3 表中「当前仓库影响点」列引用的 12+ 文件坐标，在 B1 合入后应更新为工厂单点坐标。

### 3.4 分支策略

1. 先按迁移报告 Phase A 清单合入当前 `feat/ai-spring-ai-hardening`（合入前确认不触碰工作区未跟踪设计稿/截图，见该文档 §6 Phase A）；
2. 从合入点新开 `feat/ai-engineering-consolidation`；
3. 每批一组提交（B1 内 B1.1/B1.2 再拆分），批间打 tag（`b0` … `b4`），供回滚定点；
4. 本方案文档本身不随代码提交入库，是否纳入版本管理由项目负责人决定。

---

## 4. 分批详细设计

### B0 · 清理与配置卫生（J-1、J-5）

**改动**：
1. （D-1 方案 A）删除 `common/config/RagConfig.java`；删除 `pom.xml:257-258` dashscope 注释段；pom 依赖区加一行注释声明模型接入策略。注意：`RagConfig.java` 无任何类引用（全注释体），删除零编译影响，仍需全量编译验证。
2. `application.yml`：
   - 删除顶层 `spring.ai.openai.api-key` 占位（`application.yml:67`）。删除前用全仓搜索确认无消费者，并跑启动 smoke；保留 `chat` / `embedding` 两段。
   - Redis/MinIO 改为环境变量占位并保留开发默认值：`${SPRING_DATA_REDIS_HOST:192.168.220.138}` 等（host/port/password/database、minio endpoint/access-key/secret-key）。开发机零改动可启动，生产以环境变量注入真实值。
3. Kafka 同口径处理（`bootstrap-servers`）。

**行为变化声明**：仅配置来源变化；应用运行行为不变。
**验证**：`mvn test` 全量；启动 smoke（Redis/Kafka/MinIO 连接、`/v3/api-docs`、一次 FAST 入口对话）。
**回滚**：单提交 revert。

### B1 · 模型与 ChatClient 收敛（J-2、J-3、J-4）——本方案核心

**目标架构**（两层单点，模型层与客户端层分开）：

```
[业务 Agent ×15]                    ── 只保留 prompt/options/业务语义
      │ 获取客户端
      ▼
ChatClientFactory（新增）            ── 客户端层唯一装配点
  · chatClient(task, agentName, spec)
  · advisor 组合按 ClientSpec 显式声明复刻现状矩阵（§5.2-1，非统一默认）
  · 选择语义（会话路由/异源豁免/candidate）留在 Agent
      │ 获取 ChatModel
      ▼
LlmGateway（既有，扩展 ModelBuilders） ── 模型层唯一构建点
  · 平台 PIPELINE / BOOK_LEDGER / 用户模型解析（既有逻辑不变）
  · ModelBuilders 收编 5 处 OpenAiChatModel 构建
  · B1.2：默认通道切 starter 自动配置 bean
```

**新组件设计草案**（示意，非提交代码）：

```java
// common/gateway/ModelBuilders.java —— 收编 J-3 的 5 处构建
// 统一表达「通道 × 超时 × 重试」语义矩阵，矩阵写成常量并配单测锁定
public final class ModelBuilders {
    public static ChatModel openAiDefault(OpenAiApi api, String model) { ... }        // 原 VectorStoreConfig / UserModelResolver.PIPELINE 分支 / CriticAgent 非候选
    public static ChatModel singleAttempt(OpenAiApi api, String model) { ... }         // 原 BookChatModel.create / CriticAgent 候选
}

// common/gateway/ChatClientFactory.java —— 收编 J-4
// 原则（经 §5.2 影响核查修正）：工厂只统一「装配样板」（builder+advisor 组合），
// 「选哪个客户端/模型」的选择语义留在 Agent——ExtractionAgent 会话路由、
// Critic 用户引用异源豁免、candidate 通道切换是业务语义，工厂不吸收。
public class ChatClientFactory {
    public ChatClient client(ModelTask task, String agentName, ClientSpec spec) { ... }
    public ChatClient client(ModelTask task, String agentName, ModelRef ref, ClientSpec spec) { ... }

    // ClientSpec 三开关，默认全关（实证矩阵见 §5.2-1）——工厂零默认，全部由调用方显式声明：
    //  · withRecorder —— 仅 Planner/Critic/Extraction/Book×5/Director/3×L2 挂；
    //    Writer 主写、Polisher、FAST 入口当前无 recorder，必须照抄原状
    //  · withMemory —— 仅 Writer 旧拼接路径与 FAST 入口挂；
    //    「assembler 开启不挂（保护前缀缓存）」只表达一次
    //  · modelDecorator —— Critic 异源模型（resolveCriticModel 语义以入参表达）
}
```

**迁移点清单**（15 类 31 处 + 12 处 clientFor 全部改调工厂，删各自手工样板）：

| 类 | 现状 | 改后 |
|---|---|---|
| WriterAgent | 2 构造期 + clientFor（含重复的记忆 advisor 条件） | 全走工厂，`withMemory` 条件只表达一次 |
| CriticAgent | 2 构造期 + clientFor + `resolveCriticModel` 第 5 处模型构建 | 异源决策经 `modelDecorator` 传入工厂；模型构建收进 ModelBuilders |
| PlannerAgent / PolisherAgent / WikiCuratorAgent / ExtractionAgent / BookDirectorAgent | 各 1-2 构造期 + 部分 clientFor / `extractionClient()` | 全走工厂 |
| BookBible / BookPlanner / BookReview / BookVolumePlanner 4 个 Book*Agent | 构造期 + clientFor | 全走工厂 |
| CriticL2Gateway / PlannerL2Gateway / WriterL2Gateway | 构造期 + clientFor | 全走工厂 |
| `ChatClientConfig.chatClientInit`（FAST 入口 bean） | 自建 | 改调工厂（`agentName="FAST"`） |
| `VectorStoreConfig.chatModel()` | 手工 bean | B1.1 保留（构建逻辑收进 ModelBuilders）；B1.2 删除、改吃自动配置 `openAiChatModel`，`DefaultLlmGateway` 的 `@Qualifier("chatModel")` 同步调整 |
| `UserModelResolver.build` | 内联两分支 | 转调 ModelBuilders |

**必须保持的不变式**（每项都有既有/新增单测锚定；第 1/6/7 条为 §5.2 影响核查后修正与补充）：
1. 每个客户端的 advisor 组合与现状逐一相等——`ChatClientFactoryTest` 按客户端矩阵断言：该挂 recorder 的挂，不该挂的（Writer 主写/Polisher/FAST）advisor 数量为 0（修正前误写为「统一挂 recorder」，详见 §5.2-1）；
2. 平台引用复用构造期、用户引用经网关解析、解析失败回落平台（既有 `GatewayRoutingAgentsTest` / `L2GatewayRoutingTest` / `UserModelRoutingAgentsTest` 迁到工厂后全量保留）；
3. Writer 记忆 advisor：assembler 关闭时挂 / 开启时不挂（既有 `WriterPromptAssemblyTest` 不变式保持）；
4. options 单次构建（`WriterAgentOptionsTest` 保持）；
5. `internalToolExecutionEnabled(false)` 工具红线与 `executionCount` 断言（`ToolRegistryTest` / `ToolAuthorizationTest` / `AgentRuntimeLoopTest` 全量回归，期望零改动通过——这是「行为等价」的最强证据）；
6. 全仓始终保持恰好 1 个 `ChatClient` bean（`chatClientInit`）——`NovelAICreationService` 按类型注入（`NovelAICreationService.java:45`），多一个 bean 即启动歧义失败；工厂客户端一律普通对象、不注册为 bean（`ChatClientFactoryTest` 内加 ApplicationContext 断言）；
7. 测试接缝不动：`CriticL2/PlannerL2/WriterL2Gateway`、`BookDirectorAgent` 的「直传预制 ChatClient」测试构造器签名保持，脚本化模型替身/回放桩继续可用（B1 只改生产构造器与 `clientFor` 内部）。

**行为变化声明**：无（B1.2 仅 bean 来源切换，调用语义不变）。
**验证**：`mvn test` 全量 + 上述新增/迁移单测；关键链路 smoke（FAST 入口、章节流水线一次、整书集成 `mvn -Pwhole-book-integration verify`）。
**回滚**：B1.1 / B1.2 独立 revert；tag 定点。

### B2 · RAG 关闭语义显式化（J-6）

**改动**：`RagAdvisorFactory` 挂载方法改为返回 `Optional<Advisor>`（或新增 `boolean enabled()` 门面，`ragEnabled` 判断收进工厂一处）；调用方（`WriterAgent`、Critic 检索历史、`NovelAICreationService`）由判 null 改为 Optional 消费，`NovelAICreationService` 的 `AiKeyProbe.isConfigured` 门面与工厂 `enabled()` 统一为一处判断。

**验证**：`RagAdvisorFactoryTest` 增 disabled/enabled 两分支断言；空检索保真用例保持。
**回滚**：单提交 revert。

### B3 · 工具执行运行时治理（J-7）

**改动**：`ToolRegistry` 新增专用线程池（固定小池 + 具名线程 `tool-exec-N`，池随 bean 生命周期 `@PreDestroy` 关闭）；`timedExecute` 改为向该池提交；超时语义不变（10s → 失败回执）。在 `AgentTool` 契约文档中声明：长 IO 工具应响应中断（检查 `Thread.currentThread().isInterrupted()`），框架通过 `future.cancel(true)` 传达。

**行为变化声明**：超时/失败回执的外部可见行为完全不变；变化仅在执行线程与可中断性。
**验证**：新增 `ToolRegistryInterruptTest`：①超时落失败回执（断言回执 ok=false）；②协作式工具（自旋并检查中断标志的桩工具）在超时后被置 interrupted；③池线程名断言。`ToolRegistryTest` 全量回归。
**回滚**：单提交 revert。

### B4 · 低优先级杂项（J-8、J-9、J-10、J-11）

| 项 | 改动 | 验证 |
|---|---|---|
| J-11 | 窗口提为属性 `novel.pipeline.memory.window-messages`，默认 10（不配置时行为不变） | 缺省/自定义两分支单测 |
| J-8 | 查证 Alibaba memory-redis 源码中 `findConversationIds` 实现（源码位置见迁移报告 §7）。若为 SCAN 全库：本仓库无业务调用，仅在 `RedisMemoryConfig` 注释登记，不改代码 | 结论写回本方案附录 |
| J-9 | `getName()` 改为固定值 `"ModelCallRecorder"`，agentName 移入实例字段参与日志（Phase C 前顺手消除 name 隐患） | 现有 recording 单测回归 |
| J-10 | 提示注入模板随 B5 外置到 `protocol.yaml`（安全敏感标注，修改需评审）；不再单独备注 | golden 快照覆盖 |

### B5 · 提示词外置（J-10 部分、J-12，第三轮追加）

**现状盘点**（第三轮审查实证）：静态提示词全部硬编码于 Java —— 全仓 148 处 `prompt.append`、35 处 `buildXxxPrompt` 方法、11 个文件，分三类：
1. **Agent 提示词**：Writer（system/首写/重写/续写硬约束/变体要求）、Critic（含 L2 材料渲染）、Planner（含 L2）、Polisher、Extraction（含 `CONTINUITY_SYSTEM_PROMPT`）、Book×5 + Director、WikiCurator、3 个 L2Gateway、FAST 入口 `buildSystemPrompt`；
2. **协议与安全模板**：`AgentProtocol` 协议块/步提示/修复指令/重试指令/混合顺延提示、`UNTRUSTED_PREFIX`；`RagAdvisorFactory.augmentQuery` 注入防御模板；
3. **段切分对应**：`PromptAssembler` 与 `buildXxxPrompt` 两路径要求逐字对应（注释 ×6，如 `WriterAgent.java:343/402/416`）。

**漂移隐患实证**：`NovelAICreationService.java:147-167` 与 `WriterAgent.java:520-526` 的创作类型 switch（续写/对话/情节/描写/润色/灵感）文本近乎逐字重复——两处独立演化会导致 FAST 入口与主流水线提示词悄然分叉（J-12 直接动机）。

**外置设计（默认方案，形态可按团队偏好调整，不构成阻塞决策）**：
- **位置**：`src/main/resources/prompts/` 按域 4 份：`pipeline.yaml`（Writer/Critic/Planner/Polisher/Extraction/L2×3/FAST）、`book.yaml`（Book×5/Director/WikiCurator）、`protocol.yaml`（AgentProtocol 全部静态文本）、`rag.yaml`（augmentQuery 模板）；每份头部 `version: N`；
- **形态**：**只外置静态文本，动态数据拼接留在代码**（`.formatted()`/`append` 保留）；第一阶段不引入模板引擎——提示词内含大量 JSON 示例与 `{}`（如 `FINISH_ARGS_SCHEMA`），模板引擎转义风险高，且「双路径逐字对应」约束最安全的达成方式就是搬文本、不改拼装；
- **组件**：`PromptTexts`（@Component）：启动一次性加载 YAML → 不可变 Map；缺 key / 非 UTF-8 / 加载异常一律启动 fail-fast；**禁止热重载**——kill-resume 重放确定性与 `ModelCallRecorder` 回放确定性均依赖运行期文本不变；
- **版本与回放**：`version` 写入 `ModelCallRecorder` 录制行（新增 promptVersion 字段），提示词跨版本差异在回放对账时可识别；历史记录不回溯改写；
- **安全模板**：`protocol.yaml` 文件头注明「安全敏感文本，修改需安全评审」，同批外置但不提供任何运行时可修改路径；
- **FAST/Writer 重复消除**：创作类型 switch 文本收为单一 key，两处引用同源。

**迁移与验证方式**：每个提示词先双源并存（代码字符串与 YAML 同值）+ 一次性 golden 快照测试断言两源 byte 相等（显式覆盖尾随空白/换行/全角字符），全绿后删代码内字符串；golden 测试此后保留为版本锚。`PromptAssembler` 逐字对应测试全量保留不动。

**行为变化声明**：无——文本只换物理位置，byte 相等由 golden 担保；旧拼接路径与装配路径共用同一 build 方法，同步切换。
**回滚**：按域文件拆 4 个提交，可独立 revert。

---

## 5. 改造对现有功能的影响评估（第三轮核查结论）

> 回答「B0–B5 会不会影响原来的功能」。静态核查可验证项已在 §4 修正/加护栏；残余风险见 5.6，必须运行时验证。

### 5.1 结论总表

| 批次 | 功能影响结论 | 依据 |
|---|---|---|
| B0 | 无行为变化（死代码删除 + 配置来源替换） | 5.2-5（api-key 优先级等值论证） |
| B1 | 行为等价重构；本节修正了原方案 1 处设计错误（5.2-1），修正后逐项有单测锚定 | 5.2 |
| B2 | 无行为变化（null→Optional，3 个调用点编译期全覆盖） | §4 B2 |
| B3 | 外部契约不变（超时→失败回执/幂等/计数照旧），仅执行线程变化 | §4 B3 |
| B4 | 默认值全保留（窗口 10；recorder name 改固定值需同步测试） | §4 B4 |
| B5 | 无行为变化（纯文本搬迁，golden byte 相等担保） | §4 B5 |

### 5.2 B1 影响核查（已回写 §4）

- **5.2-1 客户端矩阵修正（最重要）**：各 Agent 的 advisor 配置并非「统一挂 recorder」，实证矩阵：

  | 客户端 | recorder | 记忆 | 现状依据 |
  |---|---|---|---|
  | Writer 主写 | **无**（计量走流内 `BookModelUsage.observe`） | 有（assembler=null 时） | `WriterAgent.java:96-100,257,287` |
  | Writer 候选 | 无 | 无 | `WriterAgent.java:101` |
  | WriterL2 | 有（WRITER-L2） | **无**（javadoc 明示「不挂记忆/RAG，确定性」） | `WriterL2Gateway.java:117-120` |
  | Planner/Critic/Extraction/Book×5/Director/PlannerL2/CriticL2 | 有 | 无 | 各构造器 |
  | Polisher | **无** | 无 | `PolisherAgent.java:57-61` |
  | FAST 入口 bean | **无** | 有 | `ChatClientConfig.java:35-40` |

  若按原方案「统一挂 recorder」执行，会给 Writer/Polisher/FAST 凭空加 advisor——改变 advisor 链顺序与录制范围，干扰 Writer 计量路径。§4 B1 的 ClientSpec 已改为三开关、默认全关，工厂按上表逐项复刻；`ChatClientFactoryTest` 以「该挂的挂、不该挂的为 0」断言锚定。

- **5.2-2 ChatClient bean 唯一性**：`NovelAICreationService:45` 按类型注入 `ChatClient`；当前全仓唯一 bean 是 `chatClientInit`。工厂客户端一律普通对象，不注册 bean；不变式 6 加 ApplicationContext 断言护栏。
- **5.2-3 选择语义留在 Agent**：`ExtractionAgent.extractionClient()` 会话路由（`BookModelUsage.current()` 存在→BOOK_LEDGER）、Critic 用户引用异源豁免（`CriticAgent.java:155-167`）不进工厂；原方案越界表述已收敛。
- **5.2-4 测试接缝保留**：4 个类的「直传预制 ChatClient」测试构造器签名不变（不变式 7）。
- **5.2-5 B0 顶层 api-key 的隐形消费者**：`spring.ai.openai.api-key` 在 Java 代码零消费者（grep 实证）；实际消费者是 starter 自动装配的 `openAiChatModel`（源码不可见）。按 Spring AI 属性优先级 chat 级覆盖 base 级，且当前 chat/embedding 各持同值占位，删除顶层 key 后自动装配取值不变；仍需启动 smoke 复核（属性绑定不在静态可查范围）。

### 5.3 B2/B3/B4 影响核查
- B2：调用方仅 3 处（`WriterAgent`/Critic 检索/`NovelAICreationService`），改 Optional 后编译期穷举；RAG 挂载/跳过行为不变。
- B3：对外契约 = 超时→失败回执、幂等重放、真实执行计数，均不变；`ToolRegistryTest` 无时序敏感断言，仅池线程名变化。
- B4：窗口缺省 10 不变；`getName()` 改固定值需同步 recording 测试断言。

### 5.4 B5 影响核查
文本搬迁；golden byte 相等担保逐字节不变；`PromptAssembler` 双路径与旧拼接共用 build 方法同步切换。风险仅在搬迁手误（尾随空白/换行），由 golden 测试兜底。

### 5.5 与既有功能的交互面（无破坏项）
- `AgentRuntime`/`AgentTask` 未触碰，`task.chatClient()` 机制不变；
- `MessageChatMemoryAdvisor` 会话隔离（conversationId 前缀）、RAG 行为（空检索保真/注入边界）不变；
- REST/SSE 契约、Kafka 事件、数据 DDL 不触碰。

### 5.6 残余风险（静态核查无法担保，必须运行时验证）
1. 全量 `mvn test` 与 `mvn -Pwhole-book-integration verify`（本轮**未执行**；每批合入时按 §6 DoD 运行）；
2. 启动 smoke 验证 B0 属性绑定（api-key 优先级、Redis/MinIO 环境变量注入）；
3. Critic 异源模型路由等价（既有 CriticAgent 路由单测回归）。

---

## 6. 验证与验收标准（DoD）

1. **每批合入前**：
   - `mvn test` 全量通过（基线 1673 tests / 0 failures / 0 errors / 3 skipped，以合入时实际重跑为准——迁移报告第 5 节数据未在本轮复核）；
   - 本批新增/迁移单测绿（B1：`ChatClientFactoryTest` + 3 个路由测试迁移；B2：工厂 disabled 分支；B3：中断测试；B4：窗口缺省测试）；
   - 启动 smoke：`/v3/api-docs` 正常、Redis/Kafka/MinIO 连接正常；
   - B1 另跑 `mvn -Pwhole-book-integration verify`；
   - B5 合入时 golden 快照（新旧两源 byte 相等）全绿，合入后保留为版本锚。
2. **红线回归**（每批都跑，预期零改动通过）：
   - `ToolRegistryTest`：占位函数零执行、幂等重放、重试预算熔断；
   - `ToolAuthorizationTest`：作用域授权；
   - `AgentRuntimeLoopTest`：循环出口与混合调用顺延；
   - `RagAdvisorFactoryTest`：空检索保真 + 注入边界模板；
   - `RedisMemoryConfigTest`：DB15 对齐 + TTL；
   - `WriterAgentOptionsTest`：options 单次构建；
   - B1 增：`ChatClientFactoryTest` 客户端矩阵断言 + ChatClient bean 唯一性断言；
   - B5 增：四份提示词文件与代码文本 golden byte 相等。
3. **全部批次完成后**：
   - J-1…J-12 逐项销项（解决或显式登记不改及理由）；
   - 更新 `SPRING_AI_2_1_MIGRATION_GAP.md`：§3 影响点坐标改为工厂单点；Phase C 清单补工厂适配行；
   - 输出变更文件清单与本方案核对。

---

## 7. 风险与回滚总表

| 批次 | 主要风险 | 缓解 | 回滚方式 |
|---|---|---|---|
| B0 | 配置来源变化影响本地/部署启动 | 删除占位前全仓搜索 + smoke；环境变量带开发默认值 | 单提交 revert |
| B1 | 触 15+ 文件，装配遗漏（漏挂 recorder、漏记忆 advisor） | 不变式单测锚定（§4 B1 清单）；既有 1673 测试是最强行为等价证据；B1.1/B1.2 拆分提交 | 按提交/ tag `b1.1`、`b1.2` revert |
| B2 | 调用方漏改判空分支 | 调用方仅 3 处，编译期可穷举 | 单提交 revert |
| B3 | 工具池与业务线程池争抢资源 | 专用小池与业务池隔离，池大小常量化 | 单提交 revert |
| B4 | 窗口默认值变化（无——默认 10 保持） | 缺省单测 | 单提交 revert |
| B5 | 搬迁手误（尾随空白/换行）、YAML 编码问题 | golden byte 相等；加载 fail-fast；显式 UTF-8 | 按域文件 4 提交独立 revert |

无数据库 schema 变更；无外部接口契约变更；所有批次均不发送对外请求。

---

## 8. 预估变更文件清单

**新增**（3 类 + 4 资源）：`common/gateway/ModelBuilders.java`、`common/gateway/ChatClientFactory.java`、`common/config/PromptTexts.java`、`resources/prompts/pipeline.yaml` / `book.yaml` / `protocol.yaml` / `rag.yaml`
**删除**（1）：`common/config/RagConfig.java`
**修改 - 代码**（约 20 + B5 的 11 个提示词宿主文件）：15 个 Agent/Gateway 类 + `ChatClientConfig`、`VectorStoreConfig`（B1.2）、`UserModelResolver`、`CriticAgent`（异源决策搬移）、`RagAdvisorFactory`、`NovelAICreationService`（B0 段落 + B5 消除与 Writer 重复文本）、`ToolRegistry`（B3）、`ModelCallRecorder`（B4-J9 + B5 promptVersion）、`AgentProtocol`（B5）
**修改 - 配置**（1-2）：`application.yml`（B0）；`application-dev.yml` 同口径核对
**修改 - 测试**（约 12）：3 个路由测试迁移至工厂；新增 `ChatClientFactoryTest`（客户端矩阵 + bean 唯一性断言）、`ToolRegistryInterruptTest`、`RagAdvisorFactoryTest` 增分支、`ChatClientConfig` 窗口测试、B5 golden 快照测试
**修改 - 文档**（1）：`SPRING_AI_2_1_MIGRATION_GAP.md`（§3/Phase C 更新）

---

## 附录 A · 证据索引（审查来源）

### A.1 第一轮：Spring AI 工程化审查

- 记忆/Redis/TTL：`ChatClientConfig.java:24-40`、`RedisMemoryConfig.java:38-102`、`NovelAICreationService.java:75-82`、`WriterAgent.java:254-255`
- 工具红线：`ToolRegistry.java:81-100,107-220`、`AgentRuntime.java:130-152`、`AgentProtocol.java:54-87`
- RAG：`RagAdvisorFactory.java:54-109`、`EmbeddingIndexService.java:92-264`、`RetrievalRouter.java:150-158`
- 结构化输出降级：`CriticAgent.java:521-542`
- 双轨与构建散落：`VectorStoreConfig.java:37-47`、`DefaultLlmGateway.java:28-31`、`BookChatModel.java:19-34`、`UserModelResolver.java:100-108`、pom.xml:45-83,169-212
- 配置：`application.yml:39-98`

### A.2 第二轮：ChatClient 重复装配追查

- 全仓 `ChatClient.builder` 31 处 / 15 个类：ExtractionAgent(73,76)、CriticAgent(114,118,163)、ChatClientConfig(37)、WriterAgent(96,101,116,118)、WriterL2Gateway(118,144)、WikiCuratorAgent(30)、PolisherAgent(60,68)、PlannerL2Gateway(94,117)、PlannerAgent(67,77)、CriticL2Gateway(123,150)、BookVolumePlannerAgent(38,47)、BookReviewAgent(32,41)、BookPlannerAgent(30,38)、BookDirectorAgent(70,100)、BookBibleAgent(31,65)
- 12 处 `clientFor(ModelRef)` 方法体（用户引用每调用现建）：上述后 12 类，`private ChatClient clientFor(...)` 行号见 §附录 A.2 首段；`ExtractionAgent.extractionClient():80` 亦为分散构造点
- 条件重复：`WriterAgent.java:111-123`（记忆 advisor 条件在构造期 96-100 与 clientFor 各写一遍）
- 语义分叉实例：`CriticAgent.clientFor` 用户引用注释「该档位无平台异源概念」（CriticAgent.java:155-167）
- 性能无感知的依据：`UserModelResolver.java:62-77`（ChatModel 按 configId/version/task 缓存），ChatClient 为轻量包装，重资源在模型层

### A.3 佐证文档

- `SPRING_AI_2_1_MIGRATION_GAP.md`：基线矩阵（§2）、2.1 破坏性变更 14 项（§3）、1.1.2 加固 8 项与全量测试结论（§5，未在本轮复核）

### A.4 第三轮：功能影响核查 + 提示词盘点

- 客户端 advisor 矩阵（§5.2-1 修正依据）：Writer 主写无 recorder/流内计量（`WriterAgent.java:96-100,257,287`）；WriterL2「不挂记忆/RAG」（`WriterL2Gateway.java:117-120`）；Polisher 无 recorder（`PolisherAgent.java:57-61`）；Extraction 双客户端+会话路由（`ExtractionAgent.java:72-82`）；FAST 仅 memory（`ChatClientConfig.java:35-40`）
- ChatClient bean 唯一性依据：`NovelAICreationService.java:45` 按类型注入，全仓唯一 ChatClient bean = `chatClientInit`
- 顶层 api-key 零 Java 消费者（grep）；隐形消费者 = starter 自动装配 `openAiChatModel`
- 提示词盘点：148 处 `prompt.append`、35 处 `buildXxxPrompt`（11 文件）；重复实证 `NovelAICreationService.java:147-167` vs `WriterAgent.java:520-526`；PromptAssembler 逐字对应注释 ×6（`WriterAgent.java:343,402,416` 等）；`AgentProtocol.java` 全部静态纯函数文本（kill-resume 重放确定性来源，外置后禁止热重载的依据）

---

## 9. 执行记录（2026-12-27，分支 `feat/ai-engineering-consolidation`）

已按推荐方案落地 B0–B4 全量 + B5 核心部分；每批独立提交，可逐批 revert。

### 9.1 提交清单

| 批次 | 提交 | 说明 |
|---|---|---|
| B0 | `7f77315` | 删 `RagConfig.java` / pom dashscope 注释段（D-1 方案 A）；`application.yml` 顶层 api-key 删除，DB/Redis/Kafka/MinIO 改环境变量占位（保留开发默认值） |
| B1 | `ac62288` + `25f2792` | `ModelBuilders`（收编 5 处构建）；`ChatClientFactory`（static 装配单点：plain / recorded / withMemory 显式矩阵）迁移 15 类 31 处 builder；`VectorStoreConfig.chatModel()` 手工 bean 删除，`DefaultLlmGateway` 切自动配置 `openAiChatModel`（D-2 两步合并）；新增 `ChatClientFactoryTest` / `ModelBuildersTest` |
| B2 | `086e014` | `RagAdvisorFactory` 返回 `Optional` + `enabled()` = ragEnabled && embedding 已配置；Writer/Critic/NovelAICreationService 改 Optional 消费；旧入口删自建 advisor 复用工厂；测试更新 |
| B3 | `ecc8b48` | `ToolRegistry` 专用具名线程池 + `ExecutorService.submit`/`Future` 真中断；新增 `ToolRegistryInterruptTest` |
| B4 | `8c2af04` | 记忆窗口参数 `novel.pipeline.memory.window-messages`（默认 10）；`ModelCallRecorder.getName()` 固定名；`findConversationIds` 的 KEYS 全库扫描风险注释（1.1.2.0 sources 实证，业务无调用） |
| B5 | `a8bfd7a` | `prompts/pipeline.yaml`+`book.yaml`+`rag.yaml` + `PromptLibrary`（fail-fast、不可变、无热重载）；Writer/FAST 任务 switch 合并同源（J-12）；迁移 Extraction 连续性提示、WikiCurator、BookBible/BookPlanner×2/BookReview/BookVolumePlanner 系统提示、RAG 边界声明模板；新增 `PromptLibraryTest`（旧址文本逐字锚定） |

### 9.2 实施中新发现并修复的两个原代码缺陷

1. **ModelCallRecorder 录制永不触发**（`ac62288`）：`getOrder()` 与框架 `ChatModelCallAdvisor` 同为 `LOWEST_PRECEDENCE`；Spring AI 1.1.2 建链时模型调用 advisor 排在同值 recorder 之前并直接终止链 → 所有 Agent 的录制/回放数据实际未产生（原单测只直测 `adviseCall`）。修复为 `LOWEST_PRECEDENCE - 1`，`ChatClientFactoryTest` 走真实 ChatClient 链断言。
2. **工具超时假中断**（`ecc8b48` 内）：`CompletableFuture.cancel(true)` 不打断运行线程（JDK 语义）；改 `Future`（`ExecutorService.submit`），`cancel(true)` 真中断；协作式自旋工具测试断言。

### 9.3 与方案的偏差（有意）

- `ChatClientFactory` 实现为静态工具类（非 `@Component`）：零构造器签名变更、零测试接缝破坏；三者「显式方法」等价于 ClientSpec 三开关，默认全关语义保持。
- `ModelCallRecorder`/`AgentRuntime` 未改；4 个类的「直传预制 ChatClient」测试构造器全部保留。
- B1.1/B1.2 合并为一个提交（`25f2792`）：两改动同批文件交叉，拆提交无净收益。

### 9.4 尚未迁移（B5 第二阶段候选）

- `AgentProtocol` 协议块/步提示/修复/重试文本（重放确定性敏感，需逐字对比后迁移）
- Writer/Critic/Planner/Polisher 的动态 system/user 拼接段（PromptAssembler 逐字对应约束）
- `ModelCallRecorder` 录制行加 `promptVersion` 字段（`PromptLibrary` 已预留 version）

### 9.5 验证记录

- 分阶段目标测试：B1 相关 68 个（修复 recorder 顺序后全绿）；B2 14/14；B3 29/29；B5 相关 25/25（含 `PromptLibraryTest` 6/6）
- **全量 `mvn test`：Tests run: 1688, Failures: 0, Errors: 0, Skipped: 3 —— BUILD SUCCESS**
- 未执行：启动 smoke（需真实 Redis/Kafka/MinIO/DB 环境）与 `mvn -Pwhole-book-integration verify`（需服务端环境）。本地启动时请复核：B0 环境变量默认值生效、自动配置 `openAiChatModel` 正常装配（属性按 chat 级覆盖 base 级，已按 1.1.2 源码核实）。
