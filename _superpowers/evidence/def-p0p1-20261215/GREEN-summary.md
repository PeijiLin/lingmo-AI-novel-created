# DEF-01/02/03/04/05 修复证据（2026-12-15 晚）

范围：2026-12-15 全流程测试报告的 P0/P1 五项缺陷。RED→GREEN 均按 TDD 执行。

## 修复内容与验证对应

| 缺陷 | 修复 | 验证 |
|---|---|---|
| DEF-05 弱口令可注册/改密 | 新增 `utils/PasswordPolicy`（服务端）：常见弱口令名单（约 50 条）、纯数字、4 位以上连续/重复模式、与用户名相同/包含用户名；接入注册 `verify()` 与 `changePassword`。前端 `utils/passwordPolicy.ts` 同规则镜像，接入 RegisterView 提交拦截与 `validatePasswordChangeForm` | `PasswordPolicyTest` 4 例、注册/改密各 +1 拒绝用例、前端 `passwordPolicy.spec.ts` 4 例 |
| DEF-04 回环 SSRF | `UserModelProperties` 新增 `allow-loopback-base-url`（默认 false）+ `loopback-allowed-ports`（默认 11434）；校验器回环默认拒绝、放行时仅 http + 白名单端口；URL 路径穿越（`..`/`//`）拒绝；测试连接错误信息不再回显任何完整 URL | `UserModelConfigValidatorTest` +3（默认拒/白名单/穿越）、`UserModelConfigServiceTest` +1（无 URL 回显） |
| DEF-03 自配模型保存失败暴露环境变量 | 错误归类 `OPERATION_ERROR`(50001)、文案不含环境变量名（运维提示落日志）；新增 `GET /user/model-configs/status`（selfConfigEnabled/allowLoopback）；前端 MyModelConfigCard 预检置灰 + Ollama 预设按 allowLoopback 隐藏 | `UserModelConfigServiceTest` +2、`MyModelConfigCard.spec` +1（未启用拦截不弹窗） |
| DEF-02 CORS/端口漂移 | 后端默认白名单加 `http://localhost:5174`；Vite `port=5173 + strictPort`（占用即失败不漂移）；前端非 JSON 403 明示「跨域或来源被拒」 | `CrossOriginCorsTest` +1、`http.spec.ts` +2（403 语义 / 502 对照） |
| DEF-01 后端整体挂起（根因未闭环） | 新增 `GET /health/diagnostics`（匿名，纯 JVM/连接池内存态指标：线程数/死锁/Hikari 水位，秒回不触 DB）；`SlowRequestLoggingFilter`（>10s WARN，`novel.pipeline.slow-request-warn-ms` 可配）；排障手册 `docs/runbooks/instance-hang-triage.md`（含复现收集步骤） | `HealthDiagnosticsControllerTest` 1 例；**根因本身未定位**——原始线程转储未落盘，手册明确「下次复现先抓 jstack 再重启」 |

## 全量回归（本机实测）

后端（`D:\Javaweb\apache-maven-3.9.6\bin\mvn.cmd test`）：

```
[WARNING] Tests run: 1554, Failures: 0, Errors: 0, Skipped: 3
[INFO] BUILD SUCCESS
```

（基线 1541 → 1554，新增 13 例；3 Skipped 为既有真实模型冒烟）

前端（`npm run test:unit -- --run` + `npm run type-check`）：

```
Test Files  95 passed (95)
     Tests  596 passed (596)
```

（基线 589 → 596，新增 7 例；vue-tsc 零输出通过）

## 备注

- 未做整 jar 启动冒烟：本机 8088 有旧实例在跑（避免抢占端口），且全量套件含 Spring 装配类用例；
  建议下次 dev 启动时顺带人工点一次「我的大模型」与注册弱口令路径。
- DEF-04 行为变化提示：默认关闭回环后，已存的 Ollama 本地预设保存/测试会被拒，需管理员开
  `novel.user-model.allow-loopback-base-url=true`（默认仅放行 11434 端口）。
- DEF-02 行为变化提示：Vite 端口固定 5173，被占用时启动直接报错（不再漂移到 5174+）。
