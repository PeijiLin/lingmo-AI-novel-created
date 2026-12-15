# 前端 UI 与交互优化设计（方案 A：基础层 + 核心链路）

- 日期：2026-12-15
- 分支：`feat/ui-ux-optimization`（自 `feat/ai-agent-hardening` HEAD `f7ae66c` 拆出）
- 状态：草案，待用户审批；审批前不写产品代码
- 依据：ui-ux-pro-max 本地准则（Vue stack + ux domain 检索结果）与仓库现状代码审计

## 1. 意图与为什么

`lingmo-web/` 已有成体系的「纸墨书卷」视觉语言，但交互状态一致性与无障碍存在实测短板。本轮不换品牌、不换组件库，在既有设计系统上补齐基础层（tokens 对比度、基础组件状态、壳层）并统一核心链路页面的加载/空/错反馈，让用户在创作、阅读、发现三类核心场景中得到的反馈一致、可达、可预期。

## 2. 现状证据（审计结论，非推测）

### 2.1 技术与设计系统底座

- Vue 3.5 + Vite 7 + TypeScript，Tailwind CSS 4（CSS-first `@theme`，无 tailwind.config），reka-ui 2 自研 `components/ui/`（Button/Card/Input/Textarea/Select/Dialog/DropdownMenu/Tabs/Sheet/Skeleton/ToastHost/Badge 等），图标 lucide-vue-next，状态 Pinia，编辑器 Tiptap。
- `src/styles/tokens.css`：双轨暴露（`:root` 原名变量 + `@theme` 工具类）。纸 `#f7f6f2`、纸面白 `#ffffff`、墨 `#232830`、次级墨 `#5a6068`、品牌靛蓝 `#2e4054`、唯一强调朱砂 `#b4443b`、辅助雾 `#97a0a8`、线 `#e5e2dc`；4px 间距网格；小圆角（4/8/12）；纸面投影；动效时长/缓动 tokens；阅读区 sepia/night 两套主题覆盖。纪律：强调色仅朱砂一处。
- `src/styles/motion.css`：纸墨动作库（ink-reveal、page-enter、seal-stamp 等），`html[data-motion='off']` 与 `prefers-reduced-motion` 双降级；`base.css` 已有全局 `:focus-visible` 焦点环、选区、纸感滚动条。
- 门户壳 `AppShell.vue`：粘性顶栏、桌面主导航、移动端底部主导航（含 `safe-area-inset-bottom`）、顶栏搜索 + ⌘K 命令面板、通知铃铛下拉、用户菜单。

### 2.2 实测短板 1：辅助色对比度不足且被滥用于小字

以相对亮度公式实测（前景 on 背景）：

| 组合 | 对比度 | 结论 |
|---|---|---|
| `--mist #97a0a8` on 纸 `#f7f6f2` | 2.46:1 | 不达 AA（小字需 4.5:1） |
| `--mist #97a0a8` on 白 `#ffffff` | 2.65:1 | 不达 AA |
| `--ink-secondary #5a6068` on 纸/白 | 5.87 / 6.35:1 | 达标 |
| `--cinnabar #b4443b` on 纸/白 | 5.07 / 5.48:1 | 达标 |
| `--ink-indigo #2e4054` on 白 | 10.62:1 | 达标 |
| `--ink #232830` on 纸 | 13.70:1 | 达标 |

全仓 grep：`text-mist` 被广泛用于 10–11px 元信息文字（更新时间、计数、占位说明等，如 Bookshelf、Governance、Login、Profile）。即「装饰色承担信息文字」，是系统性问题而非单点。

### 2.3 实测短板 2：状态反馈的无障碍播报覆盖稀疏

- 全仓 `role="alert"` 仅 ProfileView 3 处；`aria-live` 无直接使用；`aria-busy` 仅 StreamingInkText 1 处。
- ToastHost 每条 toast 标 `role="status"`（polite），错误变体未用 assertive，与 ui-ux-pro-max 准则「错误必须 `role=alert`/`aria-live` 播报、不得仅以红色边框示错」（High）不符。
- 表单字段错误与字段的关联（`aria-describedby`/`aria-invalid`）未成系统规范；LoginView/注册/改密等页面待逐页核实。

### 2.4 实测短板 3：加载骨架覆盖不均

- 已有 `Skeleton.vue`（`animate-pulse` + `aria-hidden`），门户列表页已用：Workbench、Discover、Bookshelf、Ranking、KnowledgeBase(List)、BookDetail、AuthorPublic、Profile。
- 两个最重交互页无 Skeleton 命中：`CreatorView.vue`（1179 行，编辑器）、`ReaderView.vue`（681 行）。其加载反馈形态需逐项核实后统一（骨架/进度/流式 busy 状态）。
- 页面体量排序：CreatorView 1179 > ProfileView 846 > WorkbenchView 686 > ReaderView 681 > KnowledgeBaseView 512 > BookDetailView 364 > GovernanceView 322，其余多 ≤239 行。共 19 个路由页面。

### 2.5 已具备、可复用（不要重建）

- Button：5 变体 × 5 尺寸，`loading`（Loader2 spin + disabled）、`disabled:opacity-50`、focus ring 齐备。
- Toast 系统（useToast + ToastHost，含成功「小印」语义化图标）。
- Skeleton 组件、Card、Dialog（reka-ui 底座，焦点管理待核实）、DropdownMenu/Tabs/Sheet、分页/命令面板等 utils 与 composables。
- 既有单测体系：views/components/ui/utils 大量 Vitest spec 锁定行为；优化须以「公开行为」断言，不锁实现细节。

## 3. 目标 / 非目标 / 反目标

### 目标

1. 信息性文字对比度全部达 WCAG AA：正常文本 ≥4.5:1、大文本 ≥3:1；覆盖纸面、白面及阅读区 sepia/night 三组表面。
2. 核心链路页面（Workbench → Creator → Reader → Discover/Bookshelf）的加载、空、错三态一致且有动作出口：加载有骨架/进度且布局不跳（无 CLS 式闪烁），空状态有说明 + 下一步动作，错误有 `role=alert` 播报 + 重试入口。
3. 基础组件状态统一：表单错误与字段关联播报；按钮 loading/disabled/focus 全链路一致；Dialog/Dropdown 焦点行为经核实达标；Toast 错误 assertive、其余 polite。
4. 键盘可达：核心操作流仅键盘可完成，焦点不被粘性顶栏/移动底栏完全遮挡（`scroll-padding` 等手段）。
5. 动效克制延续：复用现有 motion tokens 与降级机制，不新增通用弹跳动画；任何新增动效须在 reduced-motion 下关闭。

### 非目标

- 不做品牌重塑：不替换纸墨配色体系、不引入 ui-ux-pro-max 默认配色（其生成紫色方案与既有品牌冲突，已验证弃用，仅借鉴其交互/无障碍准则）。
- 不新增全局深色模式（现仅阅读区有 night 主题；全局 dark mode 另行立项）。
- 不新增路由、不改信息架构；不改后端 API 与业务逻辑（仅呈现层与状态反馈层）。
- 不替换组件库、不新增生产依赖（确需新增时须单独立项说明）。
- 非核心页面（Profile/Governance/KnowledgeBase/Wiki/Graph/Auth 系列）本轮只做基础层带来的自动收益与对比度扫尾，不做逐页深度重构。

### 反目标（出现即判失败）

- 为「好看」引入朱砂之外的第二强调色，或把强调色扩散到非关键动作。
- 用动画/骨架掩盖真实等待：无真实进度时不伪造百分比；近乎瞬时的操作不闪烁 spinner。
- 以改样式方式绕过既有测试断言，或删改测试迎合新样式。
- 在 CreatorView 这类在途重逻辑页面做与状态反馈无关的大规模模板重排。

## 4. 约束

- 仓库规则（AGENTS.md）：前端门禁为 `npm.cmd run type-check && npm.cmd run test:unit -- --run && npm.cmd run build`（`lingmo-web/` 下）；只在用户明确说「提交」时才 `git commit`。
- 样式纪律：颜色/间距/圆角/动效只经 `tokens.css` 的双轨 tokens 引用，组件内不得新增硬编码 hex（阅读区主题覆盖块除外，沿现状）。
- 唯一强调：交互高亮仍只用朱砂；品牌主色靛蓝承担链接/常规交互（现状规范不变）。
- 65% 既有测试锁定文案与结构：呈现改动须保持语义文案与可访问名称稳定；确需改文案时同步更新对应 spec 并在变更说明中标注。
- CreatorView/ReaderView 与后端流式（SSE）状态耦合：完整档下允许为新增页面级状态分支调整模板结构（见 W4），但 script 层冻结——composables 数据流、SSE 时序、Tiptap 配置不动。

## 5. 方案比较（已决策项）

| 方案 | 内容 | 取舍 | 结论 |
|---|---|---|---|
| A 基础层 + 核心链路 | 先修 tokens 与基础组件、壳层，再逐页统一 Workbench/Creator/Reader/Discover/Bookshelf 四态反馈 | 收益全站、回归面可控、每步可独立验证；Creator 仍是硬骨头但被隔离在单页步骤内 | **选定**（用户 2026-12-15 确认） |
| B 全站 19 页审计大改 | 每页深度重构 | 最彻底；周期长、回归面最大、易与在途功能冲突 | 不选 |
| C 单页试点 CreatorView | 先啃最重页面再推广 | 验证强；基础层短板（对比度等）迟迟不修，见效慢 | 不选 |

## 6. 工作流设计（方案 A 落地结构）

实施按工作流分步执行，每步完成后跑对应单测，最终跑全量门禁。步骤顺序即依赖顺序：

### W1 Tokens 与对比度（基础层第 1 步）

- 新增语义级「元信息文字」tokens（如 `--ink-tertiary` 及 `@theme` 映射），保证对纸面、白面各 ≥4.5:1；`--mist` 降级为仅装饰/边框/大字场景。信息性使用定义（builder-check Q1 决议）：一切需要被读到的可见文字——含 `placeholder:text-mist`、9–11px 信息标签、计数/时间/说明文字——必须迁移到达标 token；豁免仅限边框与分割线、纯装饰文案（如登录页标语）、图标颜色（图标按 W4 逐页核查达 3:1 非文本对比）、disabled 态文字；豁免项登记 allowlist，grep 验收以 allowlist 外的信息性 `text-mist` 零命中为准。迁移范围为全站机械扫尾（页面深度重构仍仅限核心链路，非核心页只吃 token 迁移）。
- 阅读区 sepia/night 覆盖块同步补齐新 token 并复测三组表面对比度（night 面上大概率需单独取值）。
- 10px 及以下字号仅允许装饰性内容；信息性元文字下限 11px（过渡期以 token 迁移为主，字号调整只在明显不可读处）。
- 交付证据：计算表（各文本 token × 纸/白/sepia/night 对比度），附在设计文档对应提交说明或 PR 描述中。

### W2 基础组件状态统一

- Button：触达尺寸不改全局 variant（builder-check Q7 决议）：共享 Button 的 `sm`/`icon`/`icon-sm` 尺寸在移动断点以响应式 `min-h` 抬至 ≥36px，桌面密集工具栏形态不变；裸 `<button>` 只抽查 AppShell、Creator 工具栏、Reader 导航三处核心工具区并修正，不做全仓裸按钮审计。loading 时保持布局宽度稳定、文案不跳动。
- Input/Textarea/Select：统一错误态协议——`aria-invalid` + `aria-describedby` 指向字段级错误文案（复用既有 `formValidation`/`validation` utils），错误不只靠边框颜色。实现走调用方自持模式（builder-check Q3 决议，沿 ProfileView 既有先例：调用方渲染错误元素并以 `id` 关联，ARIA 属性经单根元素透传至原生控件），不新增 Input/Textarea 的 error props。范围：核心页表单 + 其 Dialog，及 Auth 三页（Login/Register/ForgotPassword）已有的错误展示接线；不为 Auth 新增校验逻辑。Select 的 reka trigger 是否透传 aria 在计划阶段核实，不透传时在 `components/ui/Select.vue` 包装层补显式转发。
- Skeleton + 状态容器：Skeleton 本身保持纯呈现（`aria-hidden`），`aria-busy="true"` 与 visually-hidden 的 `role="status"` 加载说明由页面/区块级外层容器提供，避免读屏空白；骨架形状须与真实内容布局同构（沿 Workbench 列表页范式）。外层模式在 W2 定型，W4 各页复用，不把状态逻辑塞进 Skeleton 组件。
- ToastHost：error 变体改 `role="alert"`、其余维持 `role="status"`；关闭按钮触达区与可访问名称复核（现状已具 `aria-label`，仅核实）。Toast 与内联错误的职责分工（builder-check Q5 决议）：页面级加载失败走内联 ErrorState（`role="alert"` + 重试），不再同时弹 toast，消除同一失败的双重 assertive 播报；用户主动操作的失败（保存/生成/删除等动作失败）继续走 toast.error。允许在页面内新增本地 error 状态 ref 并接线已有加载函数完成重试，属呈现层状态接线，不改 composable 的数据来源。
- Dialog/DropdownMenu/Sheet：基于 reka-ui 核实初始焦点、焦点陷阱、Esc 关闭、关闭后焦点归还触发元素。范围限定共享 wrapper 本身 + 核心页调用点抽查（builder-check Q6 决议），不审计非核心页数十处调用点。证据法：单测锁定打开/关闭/Esc 行为；焦点陷阱与焦点归还在 jsdom 下不可信，以手工浏览器核查清单验收并记录结果。
- 共享页面状态组件：扩展既有 `components/base/InkEmpty.vue`（已有 `text` + action slot，已用于 Reader/RelationGraph/WikiGraph），不另建平行 EmptyState；视需要补标题/说明层级并修复其内部 `text-mist`（归入 W1 迁移）。错误态新增同族 `InkError`/ErrorState 小组件与之并列，收敛「说明 + 重试动作」结构，不抽象业务文案。Workbench 既有服务不可达横幅（自动/手动重试、`data-service-unavailable` 钩子）保留其行为与钩子，仅对齐语义属性，不强制套用新组件。

### W3 AppShell 壳层

- 粘性顶栏高度以 `scroll-padding-top` 补偿，保证键盘焦点不被顶栏完全遮挡（WCAG 2.2 Focus Not Obscured AA 最低要求）。
- 移动底栏触达区、选中态（除颜色外辅以形态/粗细区分，避免仅靠颜色传达选中，现状已有文字标签，复核即可）、顶栏搜索与移动搜索的 aria 一致性。

### W4 核心链路逐页（顺序：Workbench → Creator → Reader → Discover/Bookshelf）

每页统一检查单（逐项核实后落地，缺哪项补哪项，不做无关重排）：

1. Loading：与布局同构的 Skeleton 或明确进度（流式场景用 `aria-busy` + 状态文案），避免空白页与布局跳动。
2. Empty：明确空因说明 + 一个下一步动作（如「新建作品」「清除筛选」），禁止纯空白。
3. Error：`role="alert"` 播报 + 可执行的重试/返回动作；提交失败保留用户已输入内容。
4. 操作按钮：异步动作使用 Button `loading`，防重复提交；禁用须配 `disabled` 语义而非仅样式。
5. 键盘与焦点：核心流键盘可达、焦点可见、顺序与视觉一致；图标按钮有可访问名称，装饰图标 `aria-hidden`。
6. 列表性能：长列表保持稳定 `:key`（现状规范）；仅当实测有重渲问题时才引入 `v-memo`（Vue stack 准则），不预先优化。

- CreatorView 按完整档单列子步骤（用户 2026-12-15 选定，风险最高）：状态面覆盖初始加载、章节切换、保存中、AI 生成失败、空章节列表五类，各自具备骨架/进度、`aria-busy` 播报、内联错误 + 重试或空态 + 动作出口；允许为新增状态分支调整页面级模板结构，但不动编辑与流式逻辑（composables 数据流、SSE 时序、Tiptap 扩展配置冻结）；Tiptap 工具栏图标按钮逐个核实 `aria-label` 与 pressed 状态。子步骤顺序：初始加载面 → 切章面 → 保存/生成失败面 → 空态，逐步跑该页 spec 后再进入下一步。
- ReaderView 按完整档：章节切换以与正文布局同构的骨架替换正文区（阅读设置、章节导航等外壳保持不闪），切换失败走内联 ErrorState + 重试；sepia/night 对比度复测归入 W1；阅读设置面板控件语义、已读进度播报核实。

### W5 动效与性能收尾

- 新增动效一律复用 `motion.css` tokens 并登记进 `html[data-motion='off']`/reduced-motion 降级清单；hover 不改变布局尺寸（颜色/不透明度/阴影优先）。
- 路由过渡已存在（`routeTransition` util），仅核实 reduced-motion 行为，不重做。

### W6 验证

- 单测：新增/调整的共享组件与页面状态写行为测试（props/emit/渲染输出断言，沿既有 spec 风格）；每页改动后先跑该页 spec，再跑全量。
- 门禁（收尾必跑）：`npm.cmd run type-check && npm.cmd run test:unit -- --run && npm.cmd run build`。
- 手工核查清单：375px 宽度布局、仅键盘走通登录后核心流（工作台→创作→阅读→发现）、系统 reduced-motion 开启时动画关闭、sepia/night 阅读对比度、读屏播报抽查（加载/错误路径）。

## 7. 验收标准

1. 对比度证据表交付：全部信息性文本 tokens 对纸/白 ≥4.5:1；阅读区三主题文本 ≥4.5:1（大文本 ≥3:1 并标注）。全仓 `text-mist` 信息性文字用途清零（按 W1 定义判定，allowlist 外 grep 零命中）。
2. 核心四链路页面（Workbench/Creator/Reader/Discover+Bookshelf）每页具备 loading/empty/error 三态且各有出口动作；错误路径均有 alert 播报；表单错误均与字段关联。
3. Dialog/Dropdown/Sheet 共享 wrapper 的打开/关闭/Esc 有单测锁定；焦点陷阱、归还与初始聚焦以手工浏览器核查清单验收并留记录。
4. 前端门禁三连绿（type-check / unit / build）；无后端接口改动；无新增生产依赖；无新路由。
5. 375px 与键盘走查清单完成并记录结果。

## 8. 风险与缓解

| 风险 | 缓解 |
|---|---|
| CreatorView 1179 行、与 SSE 流式耦合，完整档模板重排改坏生成/编辑主流程 | 允许的仅限新增状态分支的模板结构，script 冻结；按初始加载→切章→保存/生成失败→空态四子步骤推进，每步先跑 Creator 相关 spec 全绿再进入下一步；保留既有 `data-*` 测试钩子与可访问名称 |
| token 变更引发全站视觉漂移、截图类断言失败 | `--mist` 本身不变值，只新增语义 token 并迁移信息用途；变更逐文件进行，视觉走查对比 |
| night/sepia 覆盖块漏补新 token 导致阅读区对比度倒退 | W1 交付证据表强制含三主题复测；尾巴扫描 grep `text-mist` 含 reader-surface 作用域 |
| 既有 spec 锁定文案/类名导致大面积红测 | 改动优先保持语义文案与可访问名称；确需改名时同改 spec 并单独标注，不删除断言迎合 |
| 范围蔓延到非核心页面 | 非核心页仅 token 自动收益 + 对比度扫尾，深度重构明确排除在本轮外 |

## 9. 留给实施者的裁量（已说明默认取向）

- 元信息 token 的确切色值：由实施者按 ≥4.5:1 计算后定值（纸墨色系内选偏冷灰，不得引入新色相）；默认建议浅色面取 `--ink-secondary` 与 `--mist` 之间的值并实测留证。
- Web 端触达尺寸：桌面 Web 不强制 App 的 44px 标准；移动端主操作区以 ≥36px 高判定（遵循 WCAG 2.5.8 的 24px 下限并留余量），实现方式已在 W2 定为移动断点响应式 `min-h`，不改 Button 全局 variant。
- 共享状态组件落位：`components/base/`（沿现有 VermilionNote/StreamingInkText 等业务基础组件惯例），命名与既有风格一致。
- 每页骨架形状：以该页真实布局为准，参照 Workbench 列表页现有范式，不强求全站同一种骨架。

## 10. 明确不在本轮做的事

- 全局深色模式、品牌改版、字体更换（现字体栈含 Noto/LXGW 本地回退，保持）。
- 后端任何改动；E2E 测试框架引入（现 Vitest + jsdom 为准，浏览器冒烟按需手工）。
- ProfileView/GovernanceView/KnowledgeBase/Wiki/Graph/Auth 系列页面的深度交互重构（仅吃 token 与组件层红利）。

## 11. Builder-check 决议记录（2026-12-15）

设计成文后由独立 reviewer 以实施者视角检查，7 项阻塞问题已全部决议并回写正文：

1. `text-mist` 信息性定义、豁免与 allowlist、全站机械迁移范围 —— 见 W1（设计裁量）。
2. 扩展既有 `InkEmpty` 而非新建组件，Workbench 横幅行为与钩子保留 —— 见 W2（项目先例）。
3. 表单错误走 Profile 先例的调用方自持模式，范围含核心页与其 Dialog 及 Auth 已有校验，Select 透传待核实 —— 见 W2（项目先例 + 裁量）。
4. Creator/Reader 取完整档：页面级骨架/错误分支齐备，Creator 覆盖初始/切章/保存/生成失败/空列表五面，script 冻结 —— 见 W4（用户选定）。
5. 加载失败内联播报不再双发 toast，操作失败继续 toast —— 见 W2（设计裁量）。
6. Dialog 只验共享 wrapper，焦点陷阱/归还以手工浏览器清单验收 —— 见 W2 与验收 3（设计裁量）。
7. 触达尺寸不改 Button 全局 variant，移动端响应式 `min-h` + 核心工具区抽查 —— 见 W2（设计裁量）。
