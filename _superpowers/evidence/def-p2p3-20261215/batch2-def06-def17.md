# DEF-06 / DEF-17 修复证据（2026-12-15 深夜 · 第二批）

范围：2026-12-15 全流程测试报告的「整书链路口子」两项。

| 缺陷 | 修复 | 验证 |
|---|---|---|
| DEF-06 空意图仍创建整书规划任务 | **核实结论**：HEAD 的双端门禁其实已在（前端 `intentValid` 禁用生成按钮、后端 `BookPlanValidator.normalize` 空简介/零字数抛 40000）——测试报告复现于旧实例 jar。本次补上契约锁：服务端空意图拒绝用例（空简介/零目标字数/null → 40000），前端既有「清空简介→按钮禁用」用例已在库 | `BookPlanValidatorTest` +1 例（三连拒绝）；`WholeBookPanel.spec.ts` 既有用例在案 |
| DEF-17 规划任务长时间无完成/失败出口 | 后端：`BookPlanRow` 增加 `createdAt`（`PLAN_QUERY` 补 `p.created_at` 列，无 DDL）；`BookPlanVo` 增加 `stalled` + `generatingMs`；`BookPlanService.toView` 在 GENERATING 超过 15 分钟（`GENERATING_STALLED_AFTER_MS`）时标记卡死并给出已用时——不改后台真实状态机（Kafka 自愈/重试照旧，卡死视图只服务前端出口）。前端：`BookPlanVo` 类型补字段；生成中区块显示「已用时 N 分钟」，`stalled` 时展示异常提示 + 「重新生成」按钮（沿用当前规划意图重新发起，原任务若稍后完成仍保留在规划历史） | `BookPlanServiceTest` +2 例（21 分钟 → stalled=true；30 秒 → 不误报）；`WholeBookPanel.spec.ts` +1 例（卡死出口渲染与点击重试）+ 既有用例补「正常生成无卡死出口」断言 |

## 全量回归（本机实测）

后端（`D:\Javaweb\apache-maven-3.9.6\bin\mvn.cmd test`）：

```
[WARNING] Tests run: 1566, Failures: 0, Errors: 0, Skipped: 3
[INFO] BUILD SUCCESS
```

（基线 1563 → 1566；3 处测试文件的 `BookPlanRow` 构造点随 record 扩展同步补 `createdAt`）

前端（`npm run test:unit -- --run` + `npm run type-check`）：

```
Test Files  96 passed (96)
     Tests  603 passed (603)
```

（基线 602 → 603；vue-tsc 零错误）

## 备注

- DEF-17 的 15 分钟阈值是常量（编译期），与预算阈值同款纪律——「调阈值=关降级」不留后门。
- `created_at` 为 `book_creation_plan` 既有列，本批无 SQL 迁移、无部署前置。
- 卡死重试会创建新规划 revision；旧 GENERATING 任务若真的完成，其规划仍出现在历史列表（服务端恢复入口），不丢数据。
