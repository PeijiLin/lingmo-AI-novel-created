# 前端 UI 现代化与交互减步设计（路线 B：纸墨 2.0）

- 日期：2026-12-16
- 分支：`feat/front-optimization`
- 状态：草案，待用户审批；审批前不写产品代码
- 依据：ui-ux-pro-max 准则（只采纳版式与交互原则，弃用其配色/字体推荐）、三路只读代码审计、dev server 实拍（落地页、登录页 390px、排行页 930px）
- 关联文档（各自独立排期、独立验收，见 §4.3）：
  - `feat/ui-ux-optimization` 分支 `docs/superpowers/specs/2026-12-15-frontend-ui-ux-optimization-design.md`（方案 A：对比度 + 三态 + 无障碍）
  - `docs/superpowers/specs/2026-12-16-creation-process-visualization-design.md`（创作过程可视化）

## 1. 意图与为什么

用户目标五条：现代简洁有高级感；布局与信息层级突出核心内容；全站设计语言统一；减少不必要的操作步骤；在业务功能完整的前提下优化组件结构。

`lingmo-web/` 的「纸墨书卷」底座是健康的（tokens 双轨、`components/ui` 组件库、lucide、reka-ui、motion 降级、组件内几乎无硬编码色值）。问题不在「没有设计系统」，而在**规则不全、没被执行**：小字与低对比灰字泛滥、朱砂主按钮到处用、同类元素多套手写、壳层在中等宽度拥挤、几条核心流程有重复步骤。本轮保留品牌，补全规则并强制执行，重排壳层与核心页，合并重复流程。

## 2. 现状证据（已核实）

### 2.1 视觉

| 问题 | 证据 |
|---|---|
| 小字泛滥 | `text-[10px]` 110 处、`text-[9px]` 10 处、`text-[11px]` 65 处（全仓 `.vue`） |
| 低对比灰字承担信息 | `text-mist` 188 处；`--mist #97a0a8` 对纸 2.46:1、对白 2.65:1（AA 需 4.5:1） |
| 朱砂主按钮滥用 | `variant="cinnabar"` 65 处 / 26 文件；工作台同屏两个朱砂入口 `WorkbenchView.vue:418-450`，空态再一个；落地页三 CTA 并排 `WelcomeView.vue:49-58` |
| 落地页单薄 | 实拍：首屏无产品画面，特性卡写内部术语「FAST / STANDARD / REFINED / PRECISE」，按钮文案「返回登录」 |
| 书卡 | 封面 `aspect-[3/4]` 占卡片主体 `BookScrollCard.vue:76`；`<img>` 无 `@error` 回退 `BookScrollCard.vue:84`，坏图露 alt |
| 字体依赖第三方 CDN | `index.html` 阻塞加载 `fonts.loli.net` 与 `registry.npmmirror.com`；后者 `style.css` 一次拉 6 套（常规/轻/粗 × 正文/等宽），实际只用常规体；CDN 失败时 Windows 标题回落宋体 |
| 圆角/阴影无规则 | 圆角 6 种写法（`rounded-md` 88、`rounded` 48、`rounded-sm` 47、`rounded-lg` 45、`rounded-full` 29…）；tokens 注释写「禁用胶囊」但胶囊 29 处 |

### 2.2 布局与层级

| 问题 | 证据 |
|---|---|
| 门户顶栏拥挤 | `AppShell.vue:150` 起 `sm` 即显 5 导航 + 搜索 + 「开始创作」+ 铃铛 + 头像；930px 实拍搜索框被压到只剩图标与 ⌘K |
| 错误被渲染成空 | 930px 排行实拍：toast「榜单加载失败（HTTP 500）」同时正文显示「暂无上榜作品」 |
| 创作台入口过载 | `CreatorView.vue:902-981` 顶栏约 8 个操作；`<xl` 右栏进 Sheet、`<md` 左栏进 Sheet（`CreationShell.vue:46-53`） |
| 阅读器无法沉浸 | `ReaderView.vue:370` 包在门户 `AppShell`，顶栏/底栏/页脚常驻，主题只覆盖 `.reader-surface` |
| 管理页一屏过长 | `ProfileView.vue:395-611` 五组卡片纵向堆叠，无分组锚点 |

### 2.3 设计语言不一致

| 问题 | 证据 |
|---|---|
| 无统一页头 | 各页手写 h1 + 副标题 + 刷新（`Discover.vue:147-155`、`RankingView.vue:103-151`、`Bookshelf.vue:115-125`、`ProfileView.vue:375`、`GovernanceView.vue:155`） |
| 空态/错误态手写 | 空态 ≥10 处手写，`InkEmpty` 仅 3 处使用（`ReaderView.vue:548`、`RelationGraph.vue:80`、`WikiGraph.vue:205`）；错误态手写 ≥5 处（`GraphPanel.vue:283`、`MyModelConfigCard.vue:234-246`、`GovernanceView.vue:193`…） |
| 确认弹窗手写 | `WorkbenchView.vue:684`、`ProfileView.vue:736`、`CreatorView.vue:1100`、`WikiPanel.vue:564` |
| 分段切换手写 | `PipelinePanel.vue:254`、`BookCreationView.vue:152`、`StoryBiblePanel.vue:194`、`RankingView.vue:109`；`ui/Tabs` 在这些处闲置 |
| 原生控件绕过组件库 | 裸 `<button>` 78 处、原生 `input/select/textarea` 39 处；如 `WorkbenchView.vue:627`、`PipelinePanel.vue:234`、`WholeBookRunPanel.vue:818`、`MyModelConfigCard.vue:308` |
| tokens 缺项 | 无字号阶梯、无语义色（成功/警告/危险）、无 z-index 阶梯、阴影仅 2 档；Dialog/Sheet 硬编码 z 40/50，移动底栏 `z-40` |

### 2.4 交互步骤

| 场景 | 现状 | 证据 |
|---|---|---|
| 新建作品 | 「新建作品」「创建整书」双入口；新建时勾「一并规划整书」跳工作室后意图仍需重填 | `WorkbenchView.vue:626-630` → `WholeBookPanel.vue:410-489` |
| 新建章节 | 「+」→ `ChapterCreateDialog` → 「直接创建」；弹窗内 AI 生成与右栏流水线能力重叠 | `CreatorView.vue:471-477`、`ChapterCreateDialog.vue` |
| 书架续读 | 书卡进详情，需再点「开始阅读」；「继续阅读」区直达但书卡不直达 | `Bookshelf.vue:190`、`:159-163` |
| 整书卡点 | 运行在「任务」Tab，卡点处理在「导演」Tab | `BookCreationView.vue:152-188`、`DirectorConsole.vue` |
| 知识库删除（反向问题） | 删除角色卡/素材无确认无撤销 | `KnowledgeBaseView.vue:192`、`:230` |

### 2.5 组件结构

| 文件 | 行数 |
|---|---|
| `components/base/WholeBookRunPanel.vue` | 1412 |
| `views/CreatorView.vue` | 1264 |
| `views/ProfileView.vue` | 856 |
| `components/base/WholeBookPanel.vue` | 817 |

### 2.6 对比度候选值（相对亮度公式实测）

| 前景 | 纸 `#f7f6f2` | 白 `#ffffff` | 用途 |
|---|---|---|---|
| `#6b7178` | 4.56 | 4.93 | 新 `--ink-tertiary`（浅色面） |
| `#6f6350` on sepia `#f7f0e2` | 5.18 | — | sepia 主题 tertiary（现 mist 3.32） |
| `#a09c93` on night `#20201e` | 5.96 | — | night 主题 tertiary（现 mist 4.55） |
| `#3d6b4f` | 5.69 | 6.15 | 新 `--success` |
| `#8a5a12` | 5.47 | 5.91 | 新 `--warning` |
| `#b4443b` | 5.07 | 5.48 | 朱砂（危险 / 印章级强调，现值不变） |
| 白 on `#2e4054` | — | 10.62 | 墨蓝实心主按钮文字 |

## 3. 目标 / 非目标 / 反目标

### 目标

1. **设计语言 2.0**：字号阶梯、三级文字色、语义色、圆角/阴影/z-index 规则写进 tokens，并用静态扫描测试强制执行。
2. **一屏一个主操作**：实心主按钮改墨蓝（`Button` `default` 变体），朱砂收缩为白名单内的印章级强调。
3. **壳层重排**：门户顶栏在 640–1279px 不拥挤；阅读器有独立沉浸壳；创作台顶栏只留核心操作。
4. **统一公共组件**：页头、空态、错误态、确认、分段、表单控件全部经共享组件，消灭手写变体。
5. **核心流程减步**：§6.4 表内每条路径达成目标点击数。
6. **巨型文件拆分**：四个大文件按职责拆为子组件，单文件约 ≤500 行，行为不变。
7. **字体自托管**：标题/阅读/编辑三套字体走本地按需分片，移除第三方 CDN。

### 非目标

- 不改后端 API 与业务逻辑；不新增路由（只调整入口位置）。
- 不做全站深色模式；不换组件库；不换编辑器（见可视化设计 §12 已否决）。
- 不重写 composables 数据流、SSE 时序、Tiptap 配置。
- 不实现方案 A 与可视化设计各自范围内的内容（见 §4.3 边界）。

### 反目标（出现即判失败）

- 为好看引入第二强调色，或让朱砂扩散回常规动作。
- 用骨架/动画掩盖真实等待；伪造进度。
- 删改既有测试断言迎合新样式。
- 合并流程时删掉既有能力（例如整书入口、AI 生成新章能力必须保留可达）。

## 4. 约束

### 4.1 仓库规则

- 前端门禁（`lingmo-web/` 下）：`npm.cmd run type-check && npm.cmd run test:unit -- --run && npm.cmd run build`。
- 只在用户明确说「提交」时 `git commit`。
- 样式只经 tokens 引用；组件内不新增硬编码 hex（阅读区主题覆盖块除外）。
- 下拉接口返回沿用 `{ label, value }` 约定（新增下拉组件消费方不改形状）。

### 4.2 新增依赖（本轮唯一允许的生产依赖）

- `@fontsource/noto-serif-sc`（5.3.2，OFL-1.1；400.css 含 101 个 `unicode-range` 分片，`font-display: swap`）。
- `lxgw-wenkai-webfont`（1.7.0；只引 `lxgwwenkai-regular.css`，97 个分片，`swap`）。
- 不托管 Noto Sans SC：界面黑体回落系统字体（Windows 微软雅黑 / macOS 苹方），省掉一整套 CJK 下载。

### 4.3 与关联文档的边界（用户决策：各自独立排期、独立验收）

方案 A 与本方案在以下项重叠。规则：**先落地者为准，后落地方复用其产物并删去自己的同名任务；命名统一，避免两套并存。**

| 重叠项 | 统一命名 / 产物 | 方案 A 对应 |
|---|---|---|
| 三级文字色与 `text-mist` 迁移 | `--ink-tertiary` + `text-ink-tertiary`，allowlist 机制 | Task 1/2 |
| 空态 / 错误态组件 | 扩展 `components/base/InkEmpty.vue`；新增 `components/base/InkError.vue` | Task 3 |
| 表单错误关联、Select 转发 | 调用方自持模式（沿 `ProfileView` 先例），由本方案 `FormField` 封装 | Task 4 |
| Toast 错误 `role="alert"`、移动端按钮最小高度、`scroll-padding-top` | 同 | Task 5 |
| AppShell 无障碍收尾 | 本方案 P2 重排顶栏时一并满足 | Task 6 |
| 核心页三态 | 本方案 P3/P4 逐页落地时一并满足 | Task 7–11 |

与可视化设计的文件交叉：`WholeBookRunPanel.vue`（活动流）、`PipelinePanel.vue`、`ReviewInk.vue`。规则：本方案 P4 拆分 `WholeBookRunPanel` 时把活动流独立为 `RunActivityFeed.vue` 并保持其输入不变，供可视化的 `InkTrace` 后续替换；本方案不改 `ReviewInk`/`PipelinePanel` 的数据接口，只做样式与分段控件替换。后落地的一方负责 rebase 冲突。

## 5. 方案比较（已决策）

| 路线 | 内容 | 取舍 | 结论 |
|---|---|---|---|
| A 只做方案 A | 对比度 + 三态 + 无障碍 | 最稳；高级感、布局、步骤基本不变 | 不选（独立排期保留） |
| **B 纸墨 2.0** | 保留品牌，补规则并强制执行，重排壳层与核心页，合并重复流程 | 五个目标全覆盖；不改后端 | **选定（用户 2026-12-16）** |
| C 全新视觉 | 中性 SaaS 风 + 全站深色模式 | 变化最大；丢品牌辨识度，测试大面积失效，周期翻倍 | 不选 |

## 6. 设计

### 6.1 设计语言 2.0（`styles/tokens.css`）

**三条原则**

1. 一屏一个实心主按钮；其余为描边或幽灵。
2. 墨为骨，朱砂为印：朱砂只出现在白名单场景。
3. 层级靠字号与留白，不靠颜色与边框叠加。

**字号阶梯**（新增 `--text-*` 与 `@theme` 映射，配套行高）

| token | 字号 / 行高 | 用途 |
|---|---|---|
| `caption` | 12 / 1.5 | 元信息、时间、计数（信息性文字下限） |
| `body-sm` | 13 / 1.6 | 次要说明、表格 |
| `body` | 14 / 1.6 | 界面正文（`base.css` 现值） |
| `body-lg` | 16 / 1.7 | 卡片标题、表单标签强调 |
| `title` | 18 / 1.4 | 区块标题 |
| `h2` | 22 / 1.35 | 页面次标题 |
| `h1` | 28 / 1.3 | 页面标题 |
| `display` | 36 / 1.2 | 落地页主标题 |

禁用 `text-[9px]`、`text-[10px]`；`text-[11px]` 仅允许计数徽标与快捷键。阅读正文字号仍由阅读设置控制（16–22，`readerSettings.ts`），不受阶梯约束。

**文字三级色**：`--ink`（正文）/ `--ink-secondary`（次级）/ `--ink-tertiary`（元信息，新增，值见 §2.6，sepia 与 night 覆盖块同步补值）。`--mist` 降级为只用于边框、分割线、纯装饰与禁用态。

**语义色**：新增 `--success #3d6b4f`、`--warning #8a5a12`；信息用 `--ink-indigo`；危险用 `--cinnabar`。四者使用时必须配图标或文字，不以颜色单独传义。各自补 `*-wash` 浅底（同族降饱和，不算新强调色）。

**主按钮与朱砂白名单**（用户决策：墨蓝为主）

- `Button` `default`（墨蓝实心）成为全站主按钮。
- `variant="cinnabar"` 仅允许以下场景，其余 65 处迁回 `default` 或 `outline`：发布章节、采纳朱批 / 采用 AI 稿、整书「确认规划」、危险确认弹窗中的确认按钮。白名单写进防退化测试。
- `Button.vue` 注释同步改为上述口径。

**圆角**：按钮/输入/下拉用 `md`；卡片/弹窗/抽屉用 `lg`；徽标与头像允许 `full`；`sm` 仅用于 `kbd` 与行内小标签。tokens 注释「禁用胶囊」改为「仅徽标与头像可胶囊」。

**阴影三级**：`flat`（仅 `border-mist-line`）/ `raised`（现 `shadow-card`，hover 用 `shadow-card-hover`）/ `overlay`（新增，弹窗与下拉）。卡片在边框与阴影之间二选一。

**z-index 阶梯**：`sticky 30` / `bottom-nav 40` / `dropdown 50` / `overlay 60`（Dialog、Sheet）/ `toast 70`。替换 Dialog/Sheet 的硬编码 40/50。

**图标**：lucide 统一 `14 / 16 / 20` 三档，描边 1.75；图标按钮必须有 `aria-label`。

**间距节奏**：沿 4px 网格；页面区块间距固定三档 24 / 32 / 48；门户容器 `max-w-6xl` 不变。

**字体**（用户决策：自托管）

| 族 | 来源 | 用途 |
|---|---|---|
| `--font-book` / `--font-read` | `@fontsource/noto-serif-sc` 400、600 | 书名、章题、阅读正文 |
| `--font-kai` | `lxgw-wenkai-webfont` 仅 `lxgwwenkai-regular.css` | 创作编辑器 |
| `--font-sans` | 系统字体（微软雅黑 / 苹方 / Noto Sans SC 本机已装时） | 界面 |

在 `main.ts` 以 CSS import 引入，删除 `index.html` 中三条 CDN `<link>`；回退栈保留宋体但排在思源宋体之后。

### 6.2 组件层

只新增「项目里已有 ≥2 处手写重复」的组件。

| 组件 | 位置 | 收编对象 |
|---|---|---|
| `PageHeader` | `components/ui/` | 各页手写 h1 + 副标题 + 操作区；插槽：`title`、`description`、`actions`（最多 1 主 1 次） |
| `InkEmpty`（扩展） | `components/base/` | ≥10 处手写空态；补 `title`/`description` 层级与 action 插槽 |
| `InkError`（新增） | `components/base/` | ≥5 处手写错误态；`role="alert"` + 重试动作；与空态严格区分 |
| `ConfirmDialog` + `useConfirm()` | `components/ui/` + `composables/` | 4 处手写确认弹窗；`useConfirm` 返回 `Promise<boolean>` |
| `SegmentedControl` | `components/ui/` | 4 处手写分段；基于 reka-ui `ToggleGroup`，选项形状 `{ label, value }` |
| `Checkbox` / `Switch` / `RadioGroup` | `components/ui/` | 原生控件；基于 reka-ui 同名原语 |
| `Tooltip` | `components/ui/` | 图标按钮说明、术语提示；基于 reka-ui |
| `Avatar` | `components/ui/` | `AppShell.vue:263`、`ProfileView.vue:398-410` |
| `BookCover` | `components/base/` | 书卡、详情、书架封面；`@error` 回退为纸面书名封 |
| `FormField` | `components/ui/` | 标签 + 说明 + 错误文案，自动生成 `id` 并关联 `aria-describedby` / `aria-invalid` |

改造既有：`Input`/`Textarea`/`Select` 补 invalid 态样式与 aria 透传；`Badge` 补 `size` 与语义色变体；`Dialog`/`Sheet` 改用 z-index token；`ToastHost` 错误变体 `role="alert"`。

**防退化**：新增 `src/__tests__/designGuard.spec.ts`，读取 `src/**/*.vue` 源文本做三条可机械判定的断言：无 `text-[9px]`/`text-[10px]`；`text-mist` 只出现在 allowlist 列出的「文件:用途」中；`variant="cinnabar"` 只出现在白名单文件中。手写分段 / 空态 / 错误态的归零不进自动守卫，走 §8 的 grep 加走查验收。规则改动必须同步改 allowlist。

### 6.3 壳层与页面布局

**门户 `AppShell`**

- 导航收为 4 项：创作、书架、发现、知识库。排行并入发现页顶部 `SegmentedControl`（「发现 / 排行」），`/ranking` 路由保留可直达，命令面板保留「排行」。
- 去掉顶栏「开始创作」按钮（与导航「创作」同目标）。
- `<lg`：搜索框收为图标按钮，点击展开顶栏下方的搜索行（复用现有移动端展开搜索行 `AppShell.vue:300-315`，把其断点从 `sm:hidden` 放宽到 `lg:hidden`）；`≥lg` 保留输入框。命令面板只匹配命令（`utils/commandPalette.ts`），不承担书籍搜索。
- 移动底栏 5 项：创作、书架、发现、知识库、我的（`/profile`）；顶栏保留铃铛与头像。
- 满足方案 A W3：`scroll-padding-top` 补偿粘性顶栏。

**阅读沉浸壳 `ReaderShell`（新增 `layouts/ReaderShell.vue`）**

- 阅读页不再套 `AppShell`。顶部细栏：返回书籍、书名 · 章名、目录、阅读设置。
- 下滑自动隐藏细栏，上滑或点击正文中部区域唤出；`prefers-reduced-motion` 下只切显隐不做位移动画。
- sepia/night 主题作用于整个视口（壳层容器挂 `data-theme`）。
- `≥lg` 目录常驻左侧可折叠；`<lg` 沿用 Sheet。
- 键盘左右翻章、已有进度上报逻辑不动。

**创作台 `CreationShell` / `CreatorView` 顶栏**

- 顶栏只留：返回、书名、保存状态、专注模式、发布（唯一主按钮，朱砂白名单）；其余收进「更多」`DropdownMenu`。
- `1024–1279px`：右侧流水线由 Sheet 改为可折叠窄栏（默认折叠为图标条）；`<1024` 维持 Sheet。

**统一页头**：所有门户与管理页用 `PageHeader`；手动「刷新」改为 `actions` 内幽灵图标按钮，不再与主按钮并列成组。

**逐页要点**

| 页面 | 改造要点 |
|---|---|
| 落地页 `WelcomeView` | 单栏：大标题（`display`）+ 一句价值主张 + ≤3 条用户收益（去内部术语）+ 一个主按钮「开始创作」+ 文字链「先逛逛」；加一张创作台稿纸样张（静态图或 CSS 绘制）作为产品画面 |
| 登录/注册/找回 | 保持现结构；密码显隐改图标按钮；表单接 `FormField` |
| 发现 + 排行 | 共用页头与筛选条；排行保留横排列表形态但用统一列表行样式；加载失败走 `InkError` 不再显示空态 |
| 书卡 `BookScrollCard` | 封面改 `BookCover`，比例收为约 `aspect-[4/5]`，信息区加大到 2 行标题 + 1 行元信息（`caption`） |
| 书籍详情 | 首屏只突出一个主按钮：有进度时「继续阅读第 N 章」，否则「开始阅读」；「加入书架」降为描边 |
| 书架 | 书卡主体直达上次阅读位置；详情为卡片次要操作 |
| 工作台 | 一个「新建作品」主按钮；整书 banner 降为说明卡片（无实心按钮） |
| 个人主页 | 左侧分组锚点（资料 / 统计 / 账号安全 / 作者档案 / 模型配置），`≥lg` 粘性，`<lg` 顶部横向锚点条 |
| 治理 / 知识库 / Wiki / 图谱 | 套 `PageHeader`、`InkEmpty`、`InkError`、`SegmentedControl`；不做深度重排 |

### 6.4 交互减步

| 场景 | 现在 | 优化后 | 实现 |
|---|---|---|---|
| 新建作品 | 两个入口二选一；整书「一并规划」后重填意图 | 一个入口；弹窗内选「自己写」/「AI 整书」，已填书名、简介、章数、每章字数直接带入规划 | 合并 `WorkbenchView` 两个 Dialog；整书分支提交时调用既有 `createBookPlan`，`WholeBookPanel` 意图表单以带入值预填 |
| 新建章节 | 「+」→ 弹窗 →「直接创建」（2 次点击 + 1 弹窗） | 「+」直接建空白章并进入编辑（1 次）；旁边下拉「AI 生成新章」打开原弹窗 | 章树「+」改 split button；`ChapterCreateDialog` 保留，只换入口 |
| 书架续读 | 书卡 → 详情 →「开始阅读」（2 次） | 书卡直达上次阅读章（1 次） | `Bookshelf` 书卡链接目标改为 `/reader/:id?chapterId=`，无进度时回退详情 |
| 整书卡点 | 任务 Tab 看到 → 切导演 Tab 处理 | 任务面板内显示待处理卡点并就地答复 | 把 `DirectorConsole.vue:145-215`（问询答复 / 重写授权 / 规划变更三块，含 `data-pending-*`、`data-author-*`、`data-proposal-*` 钩子）抽为 `components/creation/DirectorPendingCard.vue`，数据仍取自 `useBookDirector`（含期望版本校验）；导演 Tab 与运行面板共用该组件 |
| 阅读目录 | 每次开 Sheet | `≥lg` 常驻 | 见 `ReaderShell` |
| 知识库删除 | 一点即删 | 删除后 toast「已删除 · 撤销」，5 秒内可撤；页面卸载或 `pagehide` 时立即提交 | 前端延迟提交队列；列表先乐观移除 |
| 加载失败 | 显示「暂无数据」 | 显示「加载失败 + 重试」 | 各页区分 `error` 与 `empty` 状态，接 `InkError` |

### 6.5 组件拆分

原则：只搬模板与纯展示逻辑，script 中的数据流、SSE、Tiptap 配置冻结；props/emit 为边界；保留全部 `data-*` 测试钩子与可访问名称；每拆一个子组件即跑该页 spec。

| 文件 | 拆出 |
|---|---|
| `WholeBookRunPanel.vue` | `RunStartForm`（启动表单）、`RunProgressCard`（进度 + 卡点 + 试写）、`RunVolumeReview`（卷审）、`RunActivityFeed`（活动流，接口冻结供可视化替换）、`RunChapterList`（章列表 + 采用）、`RunModeDialog`（取消 / 重启 / 切换模式，三份执行模式选择合一） |
| `CreatorView.vue` | `CreatorTopBar`、`PublishDialog`、`CreatorOverlays`（朱批 / 审校 / 替换全章弹层群）；保存与发布逻辑抽 `composables/useChapterPublish.ts` |
| `WholeBookPanel.vue` | `PlanIntentForm`、`PlanDraftEditor`、`PlanConfirmedView`；字数估算与 `WorkbenchView` 共用 `utils/wholeBookWords.ts` |
| `ProfileView.vue` | `ProfileIdentity`、`ProfileStats`、`ProfileSecurity`、`ProfileAuthor`（模型配置已是 `MyModelConfigCard`） |

### 6.6 动效

- 复用 `motion.css` 既有 tokens；新增仅两处：骨架到内容的交叉淡入（`--dur-quick`）、`ReaderShell` 细栏显隐（`--dur-page`）。均登记进 `html[data-motion='off']` 与 reduced-motion 降级。
- hover 只改颜色 / 阴影 / 不透明度，不改布局尺寸。

## 7. 分期

| 期 | 内容 | 可见变化 | 粗估 |
|---|---|---|---|
| P1 地基 | tokens 2.0、字体自托管、§6.2 组件层、`designGuard` 测试、朱砂白名单迁移 | 字更清楚，灰字可读，红按钮大幅减少 | 4–5 人日 |
| P2 壳层 | `AppShell` 重排、`ReaderShell`、`CreationShell` 顶栏减负、`PageHeader` 全站接入 | 顶栏不挤，阅读沉浸 | 3–4 人日 |
| P3 门户页 | 落地、登录注册找回、发现 + 排行、详情、书架、作者页 | 首页有产品感，书卡统一，书架直达续读 | 4–5 人日 |
| P4 创作链路 | 新建入口合并、一键建章、卡点就地处理、§6.5 四个大文件拆分 | 写作与整书步骤减少 | 6–8 人日 |
| P5 管理页 | 个人主页锚点、治理、知识库撤销删除、Wiki / 图谱套用公共组件 | 设置页不再一长串 | 3 人日 |
| P6 验收 | 门禁三连、四宽度、键盘、reduced-motion、前后截图对比 | — | 1–2 人日 |

合计约 21–27 人日。顺序依据：P1 是全部页面的依赖；P2 先于 P3/P4，因为页面依附壳层；P4 拆分完成后再进行可视化设计的实施最省冲突（独立排期下的建议，不强制）。

## 8. 验收标准

1. `designGuard.spec.ts` 通过：allowlist 外无 `text-[9px]`/`text-[10px]`、无信息性 `text-mist`；`variant="cinnabar"` 只在白名单场景。
2. 对比度表交付：所有信息性文字 token 在纸 / 白 / sepia / night 四面 ≥4.5:1。
3. 每屏最多一个实心主按钮（逐页走查记录）。
4. 手写空态、错误态、确认弹窗、分段切换在页面中归零（grep + 走查）；任何加载失败都不渲染空态。
5. 930px 宽顶栏无重叠；390px 无横向滚动；375 / 768 / 1024 / 1440 四宽度截图归档。
6. §6.4 表内每条路径达成目标点击数，且原有能力仍可达（整书入口、AI 生成新章、详情页）。
7. 四个大文件拆分后单文件约 ≤500 行；既有 spec 不删断言。
8. `index.html` 无第三方字体 CDN；断网刷新标题仍为思源宋体。
9. 门禁三连全绿；无后端改动；无新路由；生产依赖仅新增 §4.2 两个字体包。

## 9. 风险与缓解

| 风险 | 缓解 |
|---|---|
| 既有 spec 锁定文案 / 结构 | 保持可访问名称与 `data-*` 钩子；确需改的 spec 单独标注；朱砂类名无测试锁定（已核实），换主色回归面小 |
| 拆分 `CreatorView` / 整书面板改坏 SSE 与编辑主流程 | script 冻结，只搬模板；每拆一块跑该页 spec 后再继续 |
| 合并新建入口改变用户习惯 | 旧路由与命令面板命令全部保留；弹窗内默认选项为「自己写」 |
| 撤销式删除丢失删除动作 | 组件卸载与 `pagehide` 时立即 flush 队列；flush 失败走 toast.error 并恢复列表项 |
| `ReaderShell` 与 `AppShell` 双壳导致通知 / 命令面板不可达 | 命令面板挂在 `App.vue` 全局不受影响；阅读页不显示铃铛（阅读时降噪），退出阅读回门户可见 |
| 自托管字体增加构建产物 | 分片按需加载，首屏只下载出现的字形；只托管 400/600 两个字重与文楷常规体 |
| 与方案 A / 可视化设计并行导致冲突 | §4.3 命名与边界规则；后落地方负责 rebase |

## 10. 留给实施者的裁量

- 落地页产品画面：优先 CSS 绘制的稿纸样张（零资源依赖）；如用截图须为 WebP 且声明宽高。
- `SegmentedControl` 与 `Tabs` 的分工：切换「视图内容」用 `Tabs`，切换「筛选条件」用 `SegmentedControl`。
- 书卡封面比例 `4/5` 为建议值，以发现页四列网格下标题不截断为准微调。
- 「更多」菜单内的操作排序：按使用频率，危险操作置底并分隔。

## 11. 决策记录（2026-12-16，用户确认）

1. 路线：选 B「纸墨 2.0」。
2. 主按钮：墨蓝实心为主，朱砂只留印章级强调（白名单见 §6.1）。
3. 排期：方案 A、可视化设计、本方案三份各自独立排期与验收；重叠项按 §4.3 「先落地者为准」处理。
4. 字体：自托管按需分片（`@fontsource/noto-serif-sc` + `lxgw-wenkai-webfont` 常规体），界面黑体走系统字体。
