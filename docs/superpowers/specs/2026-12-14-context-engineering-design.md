# 上下文工程管理设计（Context Engineering）

日期：2026-12-14 · 状态：提案（未实施）· 作者：星辰（与 HL 讨论）

## 0. 一句话

把"每次调用给模型什么"从散落在各 Agent 里的字符串拼接，变成**分层、可声明、可计量、可压缩、可复现、缓存友好**的装配流水线。

现状症结（证据见 `_superpowers/evidence/perf-chapter-generation/baseline-notes.md` 与上一轮上下文盘点）：

- 工作台路径有 8k 字符预算与裁剪顺序，整书路径没有总预算、世界观不封顶；
- 同一份书级上下文在 Writer / Critic / Polisher / 复核里被重复拼进每次调用；
- 拼接顺序按代码书写顺序，动态内容混在中间，前缀缓存基本吃不到；
- 没有"这次调用到底收到了哪些段、被裁了什么"的落盘凭据；
- 角色简报在整书路径只剩"生死/位置/物品"，人设字段丢失。

## 1. 分层：L0–L3

| 层 | 内容 | 变化频率 | 缓存价值 |
|---|---|---|---|
| **L0 契约层** | 输出契约、安全与合规规则、agent 角色定义、格式约束 | 版本级 | 最高（全调用共享） |
| **L1 书级稳定层** | 世界观、设定集主线/结局/人物弧光、正典页目录、风格要求、锁定约束 | 一本书内基本不变 | 高 |
| **L2 章节层** | 章卡、大纲、近 3 章摘要、活跃伏笔、角色状态、检索证据 | 每章变 | 中 |
| **L3 调用层** | 本次任务指令、草稿/原稿、评审问题清单、断点续写前缀 | 每次变 | 无（必须在尾部） |

**铁律：稳定在前、变化在后。** L3 永远在消息数组最末尾；同一 agent 的多轮调用只在尾部追加或替换。

## 2. 装配模型：Section + Profile + Manifest

### 2.1 `ContextSection`

```
ContextSection
  id            // "book.world", "chapter.card", "draft"
  layer         // L0..L3
  priority      // 0-100，预算不够时先砍低优先级
  role          // REQUIRED | OPTIONAL | COMPRESSIBLE
  visibility    // 哪些 agent 可见（矩阵见 2.3）
  budgetHint    // 期望 token 上限
  renderer      // (ctx) -> String
  trimPolicy    // DROP | TRUNCATE_TAIL | SUMMARIZE | REPLACE_BY_RETRIEVAL
```

### 2.2 `PromptAssembler`

单一入口：

```
AssembledPrompt assemble(AgentKind agent, Mode mode, int round, PipelineRequest req, Snapshot snap)
```

- 内部按 layer 顺序取 section → 预算分配 → 裁剪 → 渲染 → 生成 manifest。
- **strict 模式**：未注册的 section 不得进 prompt；有 section 缺内容时记 `missing`，不静默拼接。
- 每个 section 渲染结果做 `contentHash`，相同内容跨调用复用同一个字符串对象（也直接用于缓存度量）。

### 2.3 可见性矩阵（现有语义固化，不新增披露）

| Section | Writer | Critic | Planner | Polisher | 复核 |
|---|---|---|---|---|---|
| 世界观 / 设定集 | ✔ | ✔ | ✔ | ✔ | ✔ |
| 正典页目录 | ✔ | ✔ | ✔ | — | — |
| 角色人设（性格/背景/目标） | ✔ | ✔ | ✔ | — | — |
| 角色状态（生死/位置/物品） | ✔ | ✔ | ✔ | — | — |
| 活跃伏笔（仅描述） | ✔ | — | — | — | — |
| 伏笔排期与逾期 | — | ✔ | ✔ | — | — |
| 近 3 章摘要 | ✔ | ✔ | ✔ | — | — |
| 检索证据 | ✔ | ✔ | ✔ | — | — |
| 章卡/大纲 | ✔ | ✔ | ✔ | ✔ | — |
| 草稿全文 | — | ✔ | — | ✔ | ✔ |

（保持现有安全边界：Writer 不下发伏笔回收排期，防提前兑付。）

## 3. 太大怎么办：三级预算 + 压缩优先级

### 3.1 预算口径

统一用 **token 估算**（中文按 1 字≈0.9 token 估，留 10% 余量），不再用字符数分路径各算各的。

| 层 | 默认配额 | 说明 |
|---|---|---|
| L0 | 800 | 契约层压缩到最少 |
| L1 | 3500 | 书级稳定层，缓存主体 |
| L2 | 3000 | 章节层 |
| L3 | 不设总帽 | 由任务决定（草稿/原稿必须完整） |

工作台与整书共用同一套配额；整书超长世界观按 L1 处理，不再无上限。

### 3.2 压缩手段，按代价从低到高

1. **不送**：低价值 section（例如与本章无关的正典页、无位置角色的空状态）。
2. **目录化**：正典页先给"标题 + 一行摘要 + id"，正文靠检索按需取（`REPLACE_BY_RETRIEVAL`）。这是省 token 最大的一刀。
3. **截尾**：摘要类只留尾部（现有 digest 600 字、章尾 500 字），按配额下调。
4. **结构化摘要**：摘要树（`summaryTree` 开关，现已实现但默认关）；整书前情从"3×500 字原文"换成"全书 300 + 段落 600 + 近 3 章 500"。
5. **生成式压缩**：最后手段，只在预算硬顶时对超长证据做一次小模型压缩，且结果落 manifest 可审计。

### 3.3 永不压缩

锁定约束、硬事实（生死/位置/持有物）、目标字数与视角、安全规则、章卡目标与转折。预算再紧也保留。

## 4. 按调用怎么存

三级存储，正文不重复存。

### 4.1 `prompt_manifest`（每次模型调用一行）

```
task_id, book_id, chapter_key, agent, stage, round, mode,
prompt_version, model,
sections: [{id, layer, hash, chars, tokens, trimmed: bool, trim: drop|tail|retrieval}],
system_hash, messages_hash, input_tokens_est,
cache_hit_tokens (可选), output_tokens, elapsed_ms, error_code, created_at
```

用途：审计"这次调用收到了什么"、按 section 聚合 token 构成、衡量裁剪与缓存效果、做消融实验的事实源。

### 4.2 `context_segment`（内容寻址）

`hash (sha256) → text, ref_count, created_at`。书级段（世界观、正典页单页）、章级段（章卡渲染、摘要）、证据段各存一份，跨调用跨章节去重。prompt 可由 manifest + segment 重建，不需要每次存全文。

### 4.3 原文留档

- 实验期：现有 `PipelineRecordingProperties` 的 JSONL（完整 prompt + 响应）+ MinIO 归档，保持不动。
- 生产默认：只落 manifest + segment hash；正文已在 `creation_stage_artifact`（写作/评审产物），不重复存。
- 隐私：manifest 不含正文；segment 与 artifact 沿用现有归属校验。

### 4.4 与现有表的关系

- `novel_node_checkpoint` / `creation_stage_artifact`：续跑与产物，不动。
- `book_model_call`：调用元数据，补 `prompt_version` 与 `system_hash` 两列即可，不新建大表。
- manifest 明细可先用 JSONB 一列存（`book_model_call.manifest`），避免为观测建新表。

## 5. 提高 KV / 前缀缓存命中率

### 5.1 排序（硬规则）

```
[L0 契约] → [L1 世界观] → [L1 设定集/人物] → [L1 正典目录] → [L2 章卡+大纲+前情+伏笔+证据] → [L3 指令] → [L3 草稿/原稿] → [L3 续写前缀]
```

- 同一章内：Writer 与 Critic 共享完全相同的 L0–L2 前缀；Critic 只在尾部加草稿。
- 重写轮：**不重建前缀**，只在尾部追加"问题清单 + 原稿"。
- 续写：前缀不变，尾部追加"已生成正文 + 续写约束"。

### 5.2 禁止进前缀的内容

时间戳、随机 UUID、当前时间/进度、`HashMap` 遍历顺序、未排序的候选列表、每次变化的统计数字。全部改成稳定排序或移到 L3。

### 5.3 记忆窗口的缓存陷阱（需决策）

`MessageWindowChatMemory(maxMessages=10)` 在超过 5 轮后从**头部**裁剪，头部一变前缀缓存全失效；而 Writer 每次调用已经显式带全量上下文，记忆里的 5 轮本质是重复内容（上一轮的 prompt + 生成稿）。

建议：Writer 生成链路**不挂记忆**（或窗口设 0），靠显式 section 保证连续性；`/chat` 等对话接口继续用记忆。收益：省重复 token、消除 Redis 读写、前缀稳定。

### 5.4 缓存度量

- 若 provider/网关透出缓存命中字段（如 `prompt_cache_hit_tokens`），记入 manifest；没有则用 `system_hash` + 前缀长度估算命中率。
- 看板口径：单章前缀命中率、按 agent 分组的命中率、`prompt_version` 发布前后的对比。
- `prompt_version` 任何变更 = 缓存失效，发布说明里必须标注。

## 6. 工程化管理

1. **单一入口**：所有 agent 只能通过 `PromptAssembler` 拿 prompt；旧拼接方法标 `@Deprecated` 并加断言。
2. **Profile 声明式**：每个 agent 一份 profile（section 列表 + 预算 + 开关），放配置或代码常量，可测试。
3. **黄金快照测试**：每个 agent × 每个 mode 存一份 golden prompt（hash + 摘要），改动必须显式更新并 review。
4. **预算测试**：构造超长世界观/超多正典页，断言不超配额且"永不压缩"项完整。
5. **可见性测试**：断言 Writer 的 prompt 不含排期字段。
6. **观测**：每章汇总"token 构成（按 section）+ 裁剪次数 + 缓存命中率 + 续写率"，落到 manifest 聚合查询。
7. **灰度开关**：`context.assembler.v2`，与 `partial-resume` 独立；关闭走旧路径。
8. **实验友好**：manifest 就是消融实验的分组凭据（某 section 开/关、某压缩策略开/关）。

## 7. 落地顺序

| 阶段 | 内容 | 风险 | 预估 |
|---|---|---|---|
| **P1 可观测** | 排序稳定化（动态内容移到尾部）+ manifest 落 `book_model_call.manifest` + 缓存度量 + 关闭 Writer 记忆 | 低（只是顺序与记录） | 2-3 天 |
| **P2 统一装配** | Section/Profile/Assembler + 两路径共用预算 + 正典页目录化 + 角色简报补人设字段 + 打开摘要树 | 中（改 prompt 内容） | 1 周 |
| **P3 语义压缩** | 按需检索替代正典全文、分段落评审、证据按需扩召回 | 中高（需质量评测） | 1-2 周 |

P1 就能拿到"缓存可度量 + 前缀稳定"的收益；P2 才是省 token 的主力。

## 8. 验收指标

- 单章 input token 下降 20–35%（L1 目录化 + 去重 + 关记忆）；
- 同章多轮前缀缓存命中率（若 provider 透出）> 50%；
- 单章总耗时下降 ≥15%；
- 质量不回退：Critic 通过率、规则违规率、人工抽检不低于基线；
- manifest 覆盖率 100%（每次模型调用都有一行）。

## 9. 非目标

- 不做通用的"向量化上下文拼装引擎"或外部框架引入；
- 不为压缩牺牲硬事实与安全规则；
- 本期不改生成拓扑（分段生成属三期）。

## 10. 风险

| 风险 | 缓解 |
|---|---|
| 正典页目录化导致模型漏设定 | 目录带一行摘要 + 检索兜底；Critic 保留全文可见性开关 |
| 摘要树引入额外模型调用 | 摘要按章增量生成、可缓存；关闭开关即回退 |
| manifest 存储增长 | 只存 hash 与元数据，正文在 segment/artifact 去重 |
| 关闭 Writer 记忆影响多轮连贯 | 上下文已显式携带；用 golden prompt 对比验证 |
| prompt_version 频繁变更导致缓存反复失效 | 版本按"契约/书级/章级"分层，只升变更的层 |
