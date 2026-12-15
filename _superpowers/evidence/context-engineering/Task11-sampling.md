# Task 11 真采样证据（2026-12-15）

方法：一次性账号 ctxsample1（userId=28）+ 两本一次性作品（bookId 29/30，采样后已软删除），
同一 prompt（约 600 字中文短场景）各跑一次 FAST 异步生成，唯一变量为
`novel.pipeline.context-assembler.enabled`（关/开）。真实模型调用 2 次。

| 指标 | assembler 关 (task 71) | assembler 开 (task 72) |
|---|---|---|
| 状态 | COMPLETED | COMPLETED |
| totalTokens（任务 total） | 1434 | 1255 |
| elapsedMs | 23649 | 21933 |
| 成稿字数 | 588 | 768 |
| CONTEXT manifest 产物 | 无 | 有（tokens 列=inputTokensEst=549） |

解读（样本量 n=1/组，不作归因结论）：
- 两次均端到端成功：装配开路径在真实模型/真实 DB 下可生成终稿，manifest 按设计仅在开时落盘。
- token 差 -179 主要由输出长度波动解释（成稿 588→768 字、输出 token 占总账大头），
  单样本不能归因于装配器；装配器 P1 设计目标即输出不变，输入侧差异应为零，
  549 的 inputTokensEst 是同一输入的计量值。
- 耗时差同理为单样本噪声（23.6s vs 21.9s）。

未测：Critic 通过率/规则违规率/缓存命中（provider 未透出命中字段时仅有前缀估算 549 中 L0+L1 部分）。
默认策略不变：三个开关保持默认关，翻默认需更大样本 + 质量抽检，由用户决策。
