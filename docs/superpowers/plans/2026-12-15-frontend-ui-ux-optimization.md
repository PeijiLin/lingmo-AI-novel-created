# 前端 UI 与交互优化实施计划（方案 A 完整档）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development（推荐）或 superpowers:executing-plans 逐任务实施。Steps 使用 checkbox 语法跟踪。
>
> **提交约束覆盖模板（AGENTS.md 优先于技能默认）**：本计划所有任务**不包含 `git commit` 步骤**。仓库规则为「只在用户明确说『提交』时才执行 git commit」。每任务以验证步骤和工作区检查收尾；提交时机与信息由用户在实施全部或部分完成后指示。

**Goal:** 在既有「纸墨书卷」设计系统内补齐对比度、组件状态与核心链路四态反馈：Workbench → Creator → Reader → Discover/Bookshelf 全链路达到加载/空/错一致、播报可达、键盘可用的验收标准。

**Architecture:** 三层推进——基础层（tokens 对比度 + 基础组件状态 + 共享状态组件 + AppShell）、核心链路逐页接入、Dialog 包装层核实与全量验证。后层任务只依赖已定型的前层接口（`--ink-tertiary` token、`InkEmpty`/`InkError` 组件、加载状态外层模式、Toast 职责分工），Creator/Reader 完整档允许新增页面级状态分支的模板重排，但 script 层（composables 数据流、SSE 时序、Tiptap 配置）冻结。

**Tech Stack:** Vue 3.5、Vite 7、TypeScript、Tailwind CSS 4（CSS-first `@theme`）、reka-ui 2、lucide-vue-next、Pinia、Vitest + jsdom。无新增生产依赖。

**Spec:** `docs/superpowers/specs/2026-12-15-frontend-ui-ux-optimization-design.md`

## Global Constraints

- 颜色/间距/圆角/动效只经 `src/styles/tokens.css` 双轨 tokens 引用，组件内不得新增硬编码 hex（阅读区 sepia/night 覆盖块内沿现状新增取值）。
- 唯一强调色纪律不变：朱砂仅用于最关键动作；品牌主色靛蓝承担常规交互；不得引入第二强调色。
- 信息性文本对比度 ≥4.5:1（大文本 ≥3:1 并标注），覆盖纸面 `#f7f6f2`、白面 `#ffffff` 与阅读区 sepia/night 三组表面，交付实测对比度表。
- 加载失败走内联错误 + 重试且不双发 toast；操作失败继续 `toast.error`。错误播报用 `role="alert"`，其余状态用 `role="status"`。
- 不改后端 API、不新增路由、不新增生产依赖、不替换既有字体栈；不给 Auth 页新增校验逻辑。
- 既有测试断言的语义文案、可访问名称、`data-*` 钩子保持稳定（Workbench 的 `data-service-unavailable`、InkEmpty 的 `data-ink-empty`、Creator 的 `data-confirm-delete-chapter` 等）；确需变更时同步改对应 spec 并在任务完成报告中标注。
- 前端门禁（在 `lingmo-web/` 下执行，Windows 用 `npm.cmd`）：单任务用 `npm.cmd run test:unit -- --run <spec 路径>`；收尾全量为 `npm.cmd run type-check && npm.cmd run test:unit -- --run && npm.cmd run build`。
- 只在用户明确说「提交」时才 `git commit`；本计划内任何任务不自行提交。
- 新增动效必须复用 `motion.css` tokens 并登记进 `html[data-motion='off']` 与 `prefers-reduced-motion` 降级清单；hover 不改变布局尺寸。

## Review Focus

1. 【Creator 切章】骨架分支若误卸载 Tiptap 编辑器或丢弃未保存草稿/SSE 流，用户会看到内容回滚——合理预期：切章加载期间编辑器实例与 `saveState` 不变。由 Task 8 的 Creator spec 断言钉住。
2. 【Reader 三主题】新增 `--ink-tertiary` 若在 sepia/night 覆盖块漏取值或取值错误，阅读区元信息对比度倒退回不达标——合理预期：三主题各自 ≥4.5:1。由 Task 1 对比度表 + Task 10 Reader spec 钉住。
3. 【mist 全站迁移】机械替换若误伤边框类/装饰类或改错 placeholder 在阅读容器内的取值，表现为细节闪变或规格测试因类名断言大面积失败——合理预期：仅信息性文字迁移，allowlist 外 grep 零命中且各页 spec 行为不变。由 Task 2 的 grep 审计 + 受影响 spec 钉住。
4. 【加载失败改内联】去掉加载失败 toast 后，若内联错误无重试或重试重复触发加载函数，用户陷入死页或请求风暴——合理预期：错误可见、可一键重试、一次点击一次加载。由 Task 7/11 的 spec 钉住。
5. 【Button 移动端 min-h】移动断点抬高小尺寸按钮可能挤爆 Creator 密集工具栏在 375px 的布局——合理预期：375px 下工具栏不溢出、按钮不重叠。由 Task 5 Creator spec 回归 + Task 13 的 375px 手工清单钉住。

## File Structure

新建/修改的责任边界（其余文件仅在任务中按 grep 结果列出修改面）：

- `lingmo-web/src/styles/tokens.css`：新增 `--ink-tertiary` 三主题取值及 `@theme` 映射；`--mist` 纪律注释更新。
- `lingmo-web/src/styles/base.css`：焦点不被遮挡的 `scroll-padding-top`。
- `lingmo-web/src/components/ui/Input.vue`、`Textarea.vue`、`Select.vue`：placeholder 色随 token 迁移；Select 显式转发 ARIA 至 trigger。
- `lingmo-web/src/components/ui/Button.vue`：小尺寸移动断点 `min-h`。
- `lingmo-web/src/components/ui/ToastHost.vue`：error 变体 assertive。
- `lingmo-web/src/components/ui/Dialog.vue`、`Sheet.vue`、`DropdownMenu.vue`：包装层焦点行为核实与补齐（Task 12）。
- `lingmo-web/src/components/base/InkEmpty.vue`：可选 `title` prop 扩展；`lingmo-web/src/components/base/InkError.vue`：新建错误态组件（与 InkEmpty 同族：根 `data-ink-error`、说明文案、`action` slot）。
- `lingmo-web/src/layouts/AppShell.vue`：移动端触达与焦点遮挡收尾。
- 核心页面：`src/views/WorkbenchView.vue`、`CreatorView.vue`、`ReaderView.vue`、`Discover.vue`、`Bookshelf.vue`。
- Auth 页仅接已有错误展示（`LoginView.vue`、`RegisterView.vue`、`ForgotPasswordView.vue`）。

统一的状态外层模式（Task 5 定型、各页面任务复用）：

```vue
<section aria-busy="loading">
  <p v-if="loading" class="sr-only" role="status" data-loading-status>加载中…</p>
  <!-- Skeleton 网格 / 正文骨架 -->
</section>
```

---

### Task 1: Tokens 对比度基础（--ink-tertiary 三主题）

**Files:**
- Modify: `lingmo-web/src/styles/tokens.css`
- Test: 无新增单测文件；以对比度实测命令为验收（CSS token 无 JS 行为面）

**Interfaces:**
- Produces: CSS 变量 `--ink-tertiary`，Tailwind 类 `text-ink-tertiary`（经 `@theme` 的 `--color-ink-tertiary`）；浅色/sepia/night 三处取值均独立定值。

- [ ] **Step 1: 计算候选值**

在 `--mist #97a0a8` 与 `--ink-secondary #5a6068` 之间为浅色面、sepia 面取偏暗侧候选，为 night 面（底 `#20201e`）取比 `--mist` 的 night 值 `#8a877f` 更亮的候选；逐一用相对亮度公式实测，迭代到对各表面均 ≥4.5:1。实测命令（Windows，`lingmo-web` 的仓库根下执行）：

```python
python -c "
def lum(h):
    h=h.lstrip('#'); rgb=[int(h[i:i+2],16)/255 for i in (0,2,4)]
    rgb=[c/12.92 if c<=0.03928 else ((c+0.055)/1.055)**2.4 for c in rgb]
    return 0.2126*rgb[0]+0.7152*rgb[1]+0.0722*rgb[2]
def cr(a,b):
    la,lb=lum(a),lum(b); return (max(la,lb)+0.05)/(min(la,lb)+0.05)
print('浅色面-纸', round(cr('#候选','#f7f6f2'),2))
print('浅色面-白', round(cr('#候选','#ffffff'),2))
print('sepia面', round(cr('#候选','#f7f0e2'),2))
print('night面', round(cr('#候选','#20201e'),2))
"
```

Expected：四个结果全部 ≥4.5。

- [ ] **Step 2: 写入 tokens.css**

`:root` 新增实测定值及注释「元信息文字：需被读到的辅助文字专用，勿作边框」；`@theme` 新增 `--color-ink-tertiary: var(--ink-tertiary);`；`.reader-surface[data-theme='sepia']` 与 `[data-theme='night']` 块各新增覆盖取值。`--mist` 原值不变，仅更新其注释标明「装饰/边框用，信息文字禁用，见 --ink-tertiary」。

- [ ] **Step 3: 验证对比度表并跑类型检查**

Run: 上方 python 命令（代入最终值）+ `npm.cmd run type-check`（在 `lingmo-web/`）
Expected：对比度表全 ≥4.5（记录进任务完成报告）；type-check 通过。
- [ ] **Step 4: 检查点**

确认仅 `tokens.css` 被改（`git status --short`），无提交。

### Task 2: text-mist 信息性使用全站迁移与 allowlist

**Files:**
- Modify: 全仓 `lingmo-web/src/**/*.{vue,ts,css}` 中信息性 `text-mist` 使用点（预计含 `components/ui/Input.vue`、`Textarea.vue`、`Select.vue` 的 placeholder/data-placeholder，`components/base/InkEmpty.vue` 的正文段，及各 view 的元信息文字）
- Test: 受影响的既有 spec 套件（迁移后逐个跑相关 spec）；grep 审计为验收命令

**Interfaces:**
- Consumes: Task 1 的 `text-ink-tertiary` 类。
- Produces: allowlist（登记在 tokens.css 的 `--mist` 注释块内：位置模式 + 豁免理由）与「allowlist 外信息性 text-mist 零命中」状态，供 Task 13 终验复用同一审计命令。

- [ ] **Step 1: 生成候选清单**

Run（仓库根）：`git grep -n "text-mist" -- lingmo-web/src`
逐处按决议分类：信息性（正文/标签/计数/placeholder/说明）→ 迁移；豁免（纯装饰标语、边框色、`hover:` 前态图标色等）→ 写入 allowlist 并注明理由。注意组合类如 `placeholder:text-mist`、`data-[placeholder]:text-mist` 均属信息性。

- [ ] **Step 2: 逐文件迁移**

信息性使用点改为 `text-ink-tertiary`（placeholder 组合类对应改 `placeholder:text-ink-tertiary`）。阅读区容器内的使用点同样迁移类名，实际取值由 Task 1 的 sepia/night 覆盖自动生效，不在组件内写主题判断。

- [ ] **Step 3: 跑审计与受影响测试**

Run: `git grep -n "text-mist" -- lingmo-web/src` 对照 allowlist 复核 + 对改动文件所属目录跑:
`npm.cmd run test:unit -- --run src/components src/views src/layouts`（在 `lingmo-web/`；如有类名断言失败，属文案/类名变更，须同步改 spec 并标注，不得删除断言）
Expected：审计零超范围命中；测试全绿或仅剩已同步修正的断言更新。
- [ ] **Step 4: 检查点**

`git diff --stat` 确认改动仅为类名迁移与注释；无提交。

### Task 3: 共享状态组件（扩展 InkEmpty + 新建 InkError）

**Files:**
- Modify: `lingmo-web/src/components/base/InkEmpty.vue`
- Create: `lingmo-web/src/components/base/InkError.vue`
- Test: `lingmo-web/src/components/base/__tests__/InkEmpty.spec.ts`（扩展）、`lingmo-web/src/components/base/__tests__/InkError.spec.ts`（新建）

**Interfaces:**
- Produces（Task 7/8/9/10/11 依赖，签名以此为准）:
  - `InkEmpty`：新增可选 prop `title?: string`；保留既有 `text: string` 与默认 `action` slot；`title` 存在时渲染标题行（`text-sm font-medium text-ink`），其下为 `text` 段；根元素保留 `data-ink-empty` 与墨晕装饰（`aria-hidden`）。
  - `InkError`：props `{ title: string; description?: string }`，具名 slot `action`，根元素 `data-ink-error`；渲染结构与 InkEmpty 同族（墨点装饰 `aria-hidden` + 标题 + 描述 + action slot）；组件自身不发 emit，重试按钮由调用方经 slot 放入。

- [ ] **Step 1: 写失败测试**

>InkError.spec.ts：mount 后断言标题/描述文本、`[data-ink-error]` 存在、action slot 按钮可点击触发回调；InkEmpty.spec.ts 追加：传 `title` 时标题可见、不传时不渲染标题行（既有断言不变）。

- [ ] **Step 2: Run 确认 InkError 测试失败**

Run: `npm.cmd run test:unit -- --run src/components/base/__tests__/InkError.spec.ts src/components/base/__tests__/InkEmpty.spec.ts`
Expected：InkError 文件不存在/导入失败；InkEmpty 新断言失败。

- [ ] **Step 3: 实现两组件**

按 Interfaces 签名实现；InkEmpty 的 `text` 段类名已在 Task 2 改为 `text-ink-tertiary`，本任务不回退。InkError 装饰与配色沿 InkEmpty 范式（纸面、`border-mist-line` 边框面不另加；标题 `text-ink`，描述 `text-ink-tertiary`）；装饰动效复用既有 `motion-ink-blot` 类（已在 motion.css 的 `data-motion='off'` 与 reduced-motion 降级清单内），不新增 keyframes、不新增降级登记项。

- [ ] **Step 4: Run 确认通过**

Run: 同 Step 2 命令 + `npm.cmd run type-check`
Expected：全绿。
- [ ] **Step 5: 检查点**

确认 Reader/RelationGraph/WikiGraph 既有 InkEmpty 用法未被破坏（跑三者相关 spec）；无提交。

### Task 4: 表单错误协议组件层（Select 转发 + Auth 已有错误接线）

**Files:**
- Modify: `lingmo-web/src/components/ui/Select.vue`
- Modify: `lingmo-web/src/views/LoginView.vue`、`RegisterView.vue`、`ForgotPasswordView.vue`（仅其已有的错误展示区域）
- Test: Create `lingmo-web/src/components/ui/__tests__/Select.spec.ts`；既有 `src/views/__tests__/LoginView.spec.ts`、`ForgotPasswordView.spec.ts`

**Interfaces:**
- Produces: Select 的 ARIA 透传契约——调用方传入的 `id`、`aria-label`、`aria-describedby`、`aria-invalid` 落到 reka `SelectTrigger` 根元素上（Task 7/11 的表单与排序控件依赖此契约）。Input/Textarea 沿既有单根元素透传，不改组件。
- 协议定式（各页任务共用）：错误元素 `<p :id="\`${fieldId}-error\`">` + 控件 `:aria-invalid="true"` 与 `:aria-describedby="\`${fieldId}-error\`"`（多个提示并存时空格分隔）。

- [ ] **Step 1: 写失败测试**

>Select.spec.ts：mount Select 并传 `id="sort" aria-describedby="sort-hint"`，断言渲染出的 trigger 元素（`[data-slot]` 或 button 角色节点，以 reka 实际输出为准）带有这两个属性。

- [ ] **Step 2: Run 确认失败**

Run: `npm.cmd run test:unit -- --run src/components/ui/__tests__/Select.spec.ts`
Expected：FAIL（属性落在 SelectRoot 而非 trigger）。

- [ ] **Step 3: 实现转发**

Select.vue 设 `inheritAttrs: false`，`const attrs = useAttrs()`，将 `v-bind="attrs"` 绑到 `SelectTrigger`；类名合并逻辑不变。

- [ ] **Step 4: Auth 页接线**

逐页核对其现有错误提示元素：已有的服务端错误/校验错误展示补 `role="alert"`（或并入既有容器），字段级错误按协议补 `id` 关联；没有校验状态的字段不新增校验逻辑，只补容器语义。跑三页 spec 确认既有断言不受影响（文案不变）。

- [ ] **Step 5: Run 确认通过并检查点**

Run: Select/Login/ForgotPassword 三份 spec + `npm.cmd run type-check`
Expected：全绿；无提交。

### Task 5: 基础组件状态（Toast assertive、Button 移动 min-h、scroll-padding）

**Files:**
- Modify: `lingmo-web/src/components/ui/ToastHost.vue`、`lingmo-web/src/components/ui/Button.vue`、`lingmo-web/src/styles/base.css`
- Test: `lingmo-web/src/components/ui/__tests__/ToastHost.spec.ts`（扩展）；`src/styles` 无组件测试，Button 以渲染断言补充于 ToastHost 同目录新建 `Button.spec.ts`

**Interfaces:**
- Produces：Toast 错误变体 `role="alert"`、其余 `role="status"`（Task 7/10/11 改内联错误时依赖：加载失败不再弹 toast，操作失败仍弹）；Button 小尺寸移动端高度契约；全局 `scroll-padding-top`；并定型「加载状态外层模式」（见 File Structure）。

- [ ] **Step 1: 写失败测试**

>ToastHost.spec.ts 追加:推送 `variant:'error'` 后断言条目 `role="alert"`;`success` 仍为 `role="status"`。Button.spec.ts 断言 `size="sm"` 渲染类含 `max-sm:min-h-9`、`size="icon-sm"` 含 `max-sm:size-9`。

- [ ] **Step 2: Run 确认失败**

Run: `npm.cmd run test:unit -- --run src/components/ui/__tests__/ToastHost.spec.ts src/components/ui/__tests__/Button.spec.ts`
Expected：FAIL（error 仍为 status；类缺失）。

- [ ] **Step 3: 实现**

- ToastHost 条目 `:role="item.variant === 'error' ? 'alert' : 'status'"`。
- Button variants：`sm` 追加 `max-sm:min-h-9`，`icon-sm` 追加 `max-sm:size-9`；`default/lg/icon` 不变。
- base.css：`html { scroll-padding-top: 64px; }`（顶栏高 56px + 8px 余量），注释说明与 AppShell 粘性顶栏对应。

- [ ] **Step 4: Run 确认通过**

Run: 同 Step 2 + `npm.cmd run type-check`
Expected：全绿。
- [ ] **Step 5: 检查点**

`git diff --stat` 仅三文件 + 两测试文件；无提交。

### Task 6: AppShell 收尾（W3）

**Files:**
- Modify: `lingmo-web/src/layouts/AppShell.vue`
- Test: `lingmo-web/src/layouts/__tests__/AppShell.spec.ts`（扩展）

**Interfaces:**
- Consumes：Task 5 的 `scroll-padding-top`（本任务只核实不重复设置）。
- Produces：壳层触达与选中态契约（无新接口，供核心页任务沿用）。

- [ ] **Step 1: 写失败测试（仅针对确有缺口的断言）**

先核查现状再定断言：头像按钮（现 `size-8`）在移动端补 `max-sm:min-h-9 max-sm:min-w-9`，测试断言其类含该组合；桌面/移动导航选中态现状为「底色 + 文字色 + 文字标签」，核查通过则不写新断言、只在完成报告记录。搜索输入（桌面/移动两处）核查 `aria-label` 已有（现状具备），不达标处补齐并加断言。

- [ ] **Step 2: 实现并跑测**

Run: `npm.cmd run test:unit -- --run src/layouts/__tests__/AppShell.spec.ts`
Expected：全绿；`git diff` 仅 AppShell 与其 spec；无提交。

### Task 7: Workbench 链路（W4 第 1 页）

**Files:**
- Modify: `lingmo-web/src/views/WorkbenchView.vue`（现含骨架网格 457 行起、服务横幅 425-434 行 `data-service-unavailable`、作品空态区、整书/新建/编辑/删除 Dialog）
- Test: `lingmo-web/src/views/__tests__/WorkbenchView.spec.ts`（扩展）

**Interfaces:**
- Consumes：Task 2 的 `data-loading-region` 外层模式、Task 3 的 `InkEmpty`（含 `title`）、Task 4 的表单协议、Task 5 的 Button 尺寸。
- Produces：页面级加载失败内联化范式（横幅保留型），Task 11 沿用同一形态。

- [ ] **Step 1: 写失败测试**

断言：`loading` 时作品区容器带 `aria-busy="true"` 且存在 `[data-loading-status]`；服务重试耗尽时横幅带 `role="alert"`（重试中为 `role="status"`）；作品列表加载失败不再产生 toast（以现有 toast 断言面为准，无则断言横幅出现且「立即重试」按钮在）；空作品态渲染 InkEmpty 且含新建动作。

- [ ] **Step 2: Run 确认失败**

Run: `npm.cmd run test:unit -- --run src/views/__tests__/WorkbenchView.spec.ts`
Expected：FAIL（缺 aria 状态/role 或仍弹 toast）。

- [ ] **Step 3: 实现**

- 骨架网格外层-section 加 `aria-busy` 与 sr-only status（模式见 File Structure）。
- 服务横幅：重试中 `role="status"`，`serviceRetryExhausted` 时 `role="alert"`；`data-service-unavailable` 与自动/手动重试逻辑、整书入口卡片不动。
- 作品空态改用 InkEmpty（title + text + action 槽放「新建作品」Button），保留既有空态文案语义。
- 新建/编辑/整书 Dialog 的字段错误按 Task 4 协议给控件加 `aria-describedby` 关联（仅已有错误文案存在的字段）。

- [ ] **Step 4: Run 确认通过**

Run: 同 Step 2 + `npm.cmd run type-check`
Expected：全绿；无提交。

### Task 8: Creator 完整档 I（初始加载与章节切换）

**Files:**
- Modify: `lingmo-web/src/views/CreatorView.vue`（模板状态分支；现状态源：`chapters.loading`（930/1101 行用途）、`chapters.saving`、本地 `saveState`/`publishing`/`deletingChapter`）
- Test: `lingmo-web/src/views/__tests__/CreatorView.spec.ts`（扩展）

**Interfaces:**
- Consumes：Task 3 的 `InkError`、`InkEmpty`；Task 5 外层模式。
- Produces：Creator 状态钩子契约——初始/切章骨架容器 `data-creator-skeleton`，加载失败为 InkError（根 `data-ink-error`），切章期间编辑器不卸载（断言面：编辑器容器节点在 loading 切换前后为同一元素或草稿文本不丢，以既有 spec 的挂载方式可观测者为准）。

- [ ] **Step 1: 写失败测试**

断言：初始 `chapters.loading` 为真时出现 `[data-creator-skeleton]` 与 `aria-busy` 容器、编辑器区不渲染正文骨架替换（即骨架仅占位章节列表/正文区其一，两者择一并在报告说明依据）；加载失败时出现 InkError 与重试按钮且重试再次调用既有加载函数（以 mock 计数为准）；切章 loading 期间已有草稿文本不丢失。

- [ ] **Step 2: Run 确认失败**

Run: `npm.cmd run test:unit -- --run src/views/__tests__/CreatorView.spec.ts`
Expected：FAIL（无骨架/错误分支或草稿断言不满足）。先记录失败基线，再进入 Step 3——若基线失败源于既有问题而非预期缺口，在完成报告标注，不在本任务顺带修复。

- [ ] **Step 3: 实现（仅模板状态分支，script 冻结）**

按 Step 1 断言补模板分支：loading 骨架（与章节列表/正文区同构）、failure 时 InkError + 重试（接线既有加载函数）、空章节列表 InkEmpty + 动作。数据流（`useChapters` 等 composables）、SSE 时序、Tiptap 配置与所有 `data-*` 既有钩子不动。

- [ ] **Step 4: Run 确认通过**

Run: 同 Step 2 全量 Creator spec + `npm.cmd run type-check`
Expected：全绿；`git diff` 中 CreatorView 的 script 段无逻辑变更（自查 diff 确认）；无提交。

### Task 9: Creator 完整档 II（保存/生成失败、空态、工具栏可达性）

**Files:**
- Modify: `lingmo-web/src/views/CreatorView.vue`（工具栏区、保存/发布区、Tiptap 工具栏）
- Test: `src/views/__tests__/CreatorView.spec.ts`（扩展）

**Interfaces:**
- Consumes：Task 8 的状态分支；Task 4 协议（若有字段级错误面）。
- Produces：工具栏契约——每个图标按钮有可访问名称、开关类按钮带 `aria-pressed`（现状已有 `aria-label` 者仅核实补 pressed）。

- [ ] **Step 1: 写失败测试**

断言：`saveState` 为 `error`/保存失败时有 `role="alert"` 的内联错误（或既有错误面补 role）且不丢当前草稿；生成失败出现 InkError 或既有错误面播报且可重试；工具栏图标按钮逐个断言 `aria-label` 非空、状态类按钮 `aria-pressed` 与视觉选中一致（以 Step 3 核查清单命中的具体按钮为准写断言，不预设全部按钮）。

- [ ] **Step 2: Run 确认失败 → Step 3: 实现**

实现范围同 Step 1 命中的缺口（操作失败继续走 toast 的部分只补其 `role` 分工已由 Task 5 处理，本任务只补内联面与工具栏语义）。跑测同 Task 8 Step 4；script 逻辑冻结口径同 Task 8。无提交。

### Task 10: Reader 完整档（切章骨架、失败重试、主题复测）

**Files:**
- Modify: `lingmo-web/src/views/ReaderView.vue`（现 `loading` ref 76 行、章节/页面加载失败 toast 在 226/334 行、章节空态已用 InkEmpty 在 548 行）
- Test: `lingmo-web/src/views/__tests__/ReaderView.spec.ts`（扩展）

**Interfaces:**
- Consumes：Task 1 三主题 token、Task 3 的 InkEmpty/InkError 与 `title` 扩展。
- Produces：切章骨架钩子 `data-reader-chapter-skeleton`；阅读设置面板保持挂载（断言面：设置状态在切章前后不变）。

- [ ] **Step 1: 写失败测试**

断言：切章 `loading` 时正文区出现 `[data-reader-chapter-skeleton]`、设置面板与章节导航仍在且设置值不变；章节加载失败时不再弹 toast、出现 InkError 且重试按钮再次触发既有章节加载；无章节空态仍为 InkEmpty（可补 title）。

- [ ] **Step 2: Run 确认失败 → Step 3: 实现**

实现：正文区（仅正文容器，不含设置/导航外壳）loading 时骨架替换；226/334 行两处加载失败 toast 改为 InkError 内联 + 重试接线既有加载流程（操作类失败 toast 保留）。阅读进度播报：进度文本容器补 `aria-live="off"` 之外不做多余播报，仅核实进度控件可访问名称，缺口才补。

- [ ] **Step 4: Run 确认通过**

Run: `npm.cmd run test:unit -- --run src/views/__tests__/ReaderView.spec.ts` + `npm.cmd run type-check`
Expected：全绿；sepia/night 两主题下目检元信息文字无明显发灰（手工记录）；无提交。

### Task 11: Discover + Bookshelf（W4 第 4 页）

**Files:**
- Modify: `lingmo-web/src/views/Discover.vue`（`loading` 21 行、加载失败 toast 113 行、骨架 221 行）、`lingmo-web/src/views/Bookshelf.vue`（`loading` 25 行、`loadBooks` 失败 toast 45 行、操作失败 toast 62 行保留、骨架 172 行）
- Test: `src/views/__tests__/Discover.spec.ts`、`src/views/__tests__/Bookshelf.spec.ts`（扩展）

**Interfaces:**
- Consumes：Task 3 的 InkEmpty/InkError、Task 5 外层模式、Task 7 的内联错误范式。
- Produces：两页加载状态外层契约（`aria-busy` + `[data-loading-status]`）与空搜索/空书架的 InkEmpty 用法。

- [ ] **Step 1: 写失败测试**

每页断言：loading 时骨架容器带 `aria-busy` 与 sr-only status；加载失败出现 InkError + 重试（重试调用既有加载函数）且无加载 toast；空结果（Discover 无匹配/Bookshelf 无书）渲染 InkEmpty 且有动作（清除关键词/去发现）按钮。Bookshelf 断言「移出书架失败」仍走 toast（分工不回退）。

- [ ] **Step 2: Run 确认失败 → Step 3: 实现**

按断言落地两页；Discover 排序裸 `<select>` 核查可访问名称（无则补 `aria-label`；若改用共享 Select 组件属结构变更，超出本任务，在报告标注另议）。Run 两页 spec + type-check 通过；无提交。

### Task 12: Dialog/Dropdown/Sheet 包装层核实与补齐

**Files:**
- Modify（按核查结果）: `lingmo-web/src/components/ui/Dialog.vue`、`Sheet.vue`、`DropdownMenu.vue`
- Test: 对应 wrapper 的既有/新增 spec（`src/components/ui/__tests__/` 下按不存在则新建 `Dialog.spec.ts`）

**Interfaces:**
- Produces：包装层焦点契约（初始聚焦、Esc 关闭、关闭后焦点归还触发元素、内容区描述关联），供全站调用点继承；证据分工按决议——单测锁打开/关闭/Esc，焦点陷阱与归还以手工浏览器清单验收。

- [ ] **Step 1: 逐 wrapper 核查并记录**

核查表：初始焦点落点、Esc、关闭归还、是否缺失 reka 描述关联（如 DialogContent 的 `aria-describedby` 警告面）。记录每项「达标/缺口」与依据（reka-ui 2 props 现状）。

- [ ] **Step 2: 写失败测试锁定可测缺口**

仅为 Step 1 判定为缺口且 jsdom 可信的项写测试（打开/关闭/Esc/初始焦点到首个可聚焦元素若可测）。

- [ ] **Step 3: 实现补齐并跑测**

补齐仅限包装层内部，不改各调用点。Run：wrapper specs + 受影响页面 spec（Workbench/Creator 的 Dialog 相关用例）+ `npm.cmd run type-check`。焦点陷阱/归还的手工浏览器清单结果记入完成报告（本任务的浏览器核查方法：本地 `npm.cmd run dev` 后用键盘走查任一 Dialog 的 Tab 循环与关闭归还）。

- [ ] **Step 4: 检查点**

无提交；核查表与手工结果随完成报告交付。

### Task 13: 全量门禁与手工核查清单（W6 收尾）

**Files:**
- 无代码变更（发现缺口回滚到所属任务修复，不在本任务顺带改）

**Interfaces:**
- Produces：验收证据包——门禁输出、对比度终表、grep 终审、手工核查记录；供用户确认合并时机。

- [ ] **Step 1: 全量门禁**

Run（`lingmo-web/`）: `npm.cmd run type-check && npm.cmd run test:unit -- --run && npm.cmd run build`
Expected：三连绿；失败项按所属任务归因修复后重跑。

- [ ] **Step 2: 静态终审**

Run: `git grep -n "text-mist" -- lingmo-web/src` 对照 Task 2 allowlist；`git diff --stat` 确认无后端文件、无新依赖（`package.json` 未改或仅测试文件新增）。
Expected：allowlist 外零信息性命中；无越界改动。

- [ ] **Step 3: 手工清单（dev server 浏览器执行，逐项记录通过/问题）**

1. 375px 宽度：工作台/发现/书架/阅读四页无横向溢出，底栏与顶栏不遮挡内容与焦点。
2. 仅键盘：`Tab` 走通登录 → 工作台 → 打开任一 Dialog（初始焦点/Esc/归还）→ Creator 工具栏关键按钮 → Reader 设置面板，焦点环全程可见。
3. reduced-motion：系统减弱动效开启后页面动画关闭、骨架 `animate-pulse` 按全局规则降级。
4. 主题：Reader 浅色/sepia/night 三主题元信息文字可读（对照 Task 1 对比度表抽查至少各 3 处）。
5. 失败路径：断网或停后端时 Workbench/Discover/Reader 的内联错误与重试可用且无重复 toast。

- [ ] **Step 4: 汇总交付**

完成报告含：各任务变更文件清单、对比度终表、门禁结果、手工清单结果、已知遗留（若有）。停在此处等待用户指示提交/合并，不自行 commit。
