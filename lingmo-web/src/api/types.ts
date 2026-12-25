/**
 * 类型化客户端 · 公共类型（对齐后端 VO/DTO 实况）
 */

/** 后端统一信封（utils/http.ts 已解包，业务层拿到的就是 T） */
export interface BaseResponse<T> {
  code: number
  msg?: string
  data?: T
}

/** MyBatis-Plus 分页结构 */
export interface Page<T> {
  records: T[]
  total: number
  size: number
  current: number
  pages?: number
}

/* ---------------- 用户与认证 ---------------- */

export interface LoginResult {
  access_token: string
  refresh_token: string
  userId: number
}

/* ---------------- 书籍（展示侧 book_info） ---------------- */

export interface BookInfoVo {
  id?: number
  workDirection?: string
  categoryId?: number
  categoryName?: string
  picUrl?: string
  bookName: string
  authorId?: number
  authorName?: string
  /** 当前登录用户是否本书作者（后端按登录态计算，作者专属入口的可见性依据） */
  owned?: boolean
  bookDesc?: string
  score?: number
  bookStatus?: number
  visitCount?: number
  /** T9 窗口阅读量（日/周榜回填，缺失时回退展示 visitCount） */
  periodVisits?: number
  wordCount?: number
  commentCount?: number
  lastChapterId?: number
  lastChapterName?: string
  lastChapterUpdateTime?: string
  isVip?: number
  createTime?: string
  tags?: string[]
}

export interface BookCategoryVo {
  id?: number
  categoryName?: string
  workDirection?: string
}

export interface BookPageRequest {
  pageNum?: number
  pageSize?: number
  categoryId?: number
  workDirection?: string
  /** B5 标签筛选（精确匹配单个标签） */
  tag?: string
  /** T8 排序模式：LATEST 最新 / HOTTEST 最热 / WORD_COUNT 字数最多（后端白名单归一） */
  sortMode?: string
}

export interface ChapterPageRequest {
  pageNum?: number
  pageSize?: number
  sort?: boolean
  bookInfoId?: number
}

export interface BookChapterVo {
  id?: number
  bookId?: number
  chapterNum?: number
  chapterName?: string
  wordCount?: number
  isVip?: number
  createTime?: string
}

export interface BookContentVo {
  id?: number
  chapterId?: number
  content?: string
  createTime?: string
}

/* ---------------- 创作侧（create_book 章节稿） ---------------- */

/** 章节稿（content 为 Tiptap JSON 文档，或其 JSON 字符串） */
export interface ChapterDraft {
  contentRevision?: number
  id?: number
  bookId?: number
  title?: string
  number?: number
  wordCount?: number
  content?: unknown
  authorId?: number
  /** 章节简介（映射到后端 create_book.notes） */
  synopsis?: string
  /** 已发布章节（A4）：非空表示该草稿已有发布侧版本，禁删且章号不可重排 */
  publishedTime?: string
  createTime?: string
  updateTime?: string
}

export interface ChapterDraftPageRequest {
  pageNum?: number
  pageSize?: number
  bookId?: number
}

/* ---------------- 知识库 ---------------- */

export interface KnowledgeBaseVo {
  id?: number
  bookId?: number
  userId?: number
  name?: string
  description?: string
  createAt?: string
  updateAt?: string
}

export interface KnowledgeBaseDto {
  id?: number
  bookId?: number
  userId?: number
  name?: string
  description?: string
}

/** 知识库素材来源（novel_kb_source） */
export interface KbSourceVo {
  id?: number
  bookId?: number
  userId?: number
  name?: string
  description?: string
  /** UPLOAD / MANUAL / URL */
  sourceKind?: string
  fileName?: string
  filePath?: string
  checksum?: string
  /** PARSING / READY / FAILED */
  status?: string
  createdAt?: string
  updatedAt?: string
}

export interface CharacterRelationship {
  id?: number
  bookId?: number
  /** 关系起点角色（character_cards.id） */
  fromCharacterId?: number
  /** 关系终点角色（character_cards.id） */
  toCharacterId?: number
  /** 关系类型：师徒 / 宿敌 / 亲属 … */
  relationshipType?: string
  description?: string
  /** 生效起始章号（book_chapter.chapter_num 域；空 = 开边界） */
  chapterFrom?: number
  /** 失效章号（空 = 当前有效；与 chapterFrom 均空 = 长期有效） */
  chapterTo?: number
  /** 关系强度/张力 0-9 */
  intensity?: number
  /** 旧字段兼容（历史角色卡 JSON） */
  characterId?: number
  relatedCharacterId?: number
  relationType?: string
}

export interface CharacterCardVo {
  /**
   * 雪花 id。运行时后端以十进制字符串返回（避免超过 JS 安全整数后丢精度），
   * 因此调用接口时请原样透传，不要做数值运算；图谱等按数值聚合的场景需显式归一化。
   */
  id?: number
  bookId?: number
  name?: string
  description?: string
  personality?: string
  background?: string
  appearance?: string
  age?: number
  gender?: string
  occupation?: string
  abilities?: string
  weaknesses?: string
  goals?: string
  relationships?: CharacterRelationship[]
  createdAt?: string
  updatedAt?: string
}

/* ---------------- 书架 ---------------- */

export interface BookShelfAddRequest {
  bookId?: number
  userId?: number
}

/* ---------------- 书籍评论（C2） ---------------- */

export interface BookCommentVo {
  id?: number
  userId?: number
  authorName?: string
  bookId?: number
  chapterId?: number | null
  content?: string
  /** 评分 1-5（仅整书评论） */
  score?: number | null
  createTime?: string | number
  mine?: boolean
}

export interface BookCommentAddRequest {
  content: string
  chapterId?: number | null
  score?: number | null
}

/** 作者公开主页（C3）：笔名/方向 + 已发布作品；T11 增统计条字段与本人判定 */
export interface AuthorPublicVo {
  authorId?: number
  userId?: number
  penName?: string
  workDirection?: string
  totalWordCount?: number
  totalVisits?: number
  followerCount?: number
  books?: BookInfoVo[]
}

/** 作者关注状态（T11） */
export interface AuthorFollowStatusVo {
  following: boolean
  followerCount: number
}

/* ---------------- 阅读进度/批注上云（C4） ---------------- */

/** 云端阅读进度：时间均为 epoch 毫秒，finishedAt 未读完时为 null */
export interface ReadProgressVo {
  bookId?: number
  chapterId?: number
  scrollY?: number
  finishedAt?: number | null
  updatedAt?: number
}

export interface ReadProgressPutRequest {
  chapterId: number
  scrollY: number
  finished?: boolean
}

/** 「继续阅读」云端条目：进度行回填书名/封面/章节名（T4） */
export interface ContinueReadingVo {
  bookId: number
  bookName?: string | null
  picUrl?: string | null
  authorName?: string | null
  chapterId?: number | null
  chapterName?: string | null
  chapterNum?: number | null
  finishedAt?: number | null
  updatedAt?: number | null
}

/** 规则目录条目（T14，服务端 RuleChecker 注册表同源下发） */
export interface RuleCatalogVo {
  id: string
  description?: string
  severity?: string
  stages?: string[]
}

/** 站内通知（T7）：link 为站内前端路由 */
export interface NotificationVo {
  id: number
  userId?: number
  type?: string
  title: string
  content?: string | null
  link?: string | null
  isRead?: number
  readAt?: string | null
  createTime?: string | null
}

/** 云端批注：clientId 为本地批注 uuid（幂等键） */
export interface CloudAnnotationVo {
  clientId: string
  bookId?: number
  chapterId?: number
  quote?: string
  note?: string
  createdAt?: number
}

export interface CloudAnnotationUpsertRequest {
  clientId: string
  chapterId: number
  quote: string
  note: string
}

/* ---------------- 个人主页 ---------------- */

/** 用户资料（/user/me，不含密码） */
export interface UserProfileVo {
  id?: number
  username?: string
  nickName?: string
  userPhoto?: string
  /** 0-男 1-女，未设置为 null */
  userSex?: number | null
  accountBalance?: number | null
  createTime?: string | number
}

export interface UserProfileUpdateRequest {
  /** 传 null/undefined 表示不变更 */
  nickName?: string | null
  userSex?: number | null
}

/** 登录态改密请求（A6：PUT /user/password） */
export interface UserChangePasswordRequest {
  oldPassword: string
  newPassword: string
  checkPassword: string
}

/** 作者档案（/author/me，未开档时后端返回 null） */
export interface AuthorProfileVo {
  id?: number
  penName?: string
  /** 创作方向（男频 / 女频 / 自定义文本），未设置为 null */
  workDirection?: string | null
  email?: string | null
  telPhone?: string | null
  chatAccount?: string | null
  inviteCode?: string | null
  createTime?: string | number
}

export interface AuthorProfileUpdateRequest {
  /** 笔名必填（1-20 字） */
  penName: string
  workDirection?: string | null
  email?: string | null
  telPhone?: string | null
  chatAccount?: string | null
}

/** 用户自配大模型（按创作档位一行；Key 只回掩码） */
export interface UserModelConfigVo {
  tier: CreationMode
  configured?: boolean
  baseUrl?: string
  apiKeyMasked?: string
  model?: string
  enabled?: boolean
  version?: number
}

/** 保存请求：apiKey 留空表示保持已存不变 */
export interface UserModelConfigUpsertRequest {
  baseUrl?: string
  apiKey?: string
  model?: string
  enabled?: boolean
}

/** 测试连接请求：字段可为未保存草稿，留空从已存档位配置补齐 */
export interface UserModelConfigTestRequest {
  tier?: CreationMode
  baseUrl?: string
  apiKey?: string
  model?: string
}

export interface UserModelTestResult {
  ok: boolean
  latencyMs?: number
  /** AUTH/MODEL/BASE_URL/TIMEOUT/OTHER，成功时为空 */
  errorKind?: string
  message?: string
}

/** 自配能力状态（DEF-03 前端预检） */
export interface UserModelFeatureStatus {
  selfConfigEnabled: boolean
  allowLoopback: boolean
}

/* ---------------- AI 创作流水线 ---------------- */

/** 四档创作模式（后端 CreationMode） */
export type CreationMode = 'FAST' | 'STANDARD' | 'REFINED' | 'PRECISE'

export interface AiChatRequest {
  bookId: number
  userInput: string
  chapterId?: number
  creationType?: string
  title?: string
  worldSetting?: string
  style?: string
  /** 创作模式，不传即 FAST（兼容旧端点） */
  mode?: CreationMode
  /** Critic 重写轮数上限（默认 2，硬上限 3），仅 STANDARD/REFINED/PRECISE 生效 */
  maxRewriteRounds?: number
  /** 本章目标字数；不传则后端 RC-11 字数规则静默 */
  targetWordCount?: number
  /** 叙事视角约束；不传则后端 RC-12 POV 规则静默 */
  pov?: string
  /** 作者对本次修订的明确判断；独立于正文 userInput，仅本次请求生效 */
  authorDirective?: string
  /** 章节预览（仅同步管道支持）：dryRun，不写大纲/伏笔/审计/人审；异步忽略 */
  preview?: boolean
}

/** Planner 产出的章节大纲（预览弹窗的章名/简介来源） */
export interface ChapterOutline {
  chapterTitle?: string
  synopsis?: string
  scenes?: unknown[]
  characterIds?: number[]
  plotOps?: unknown[]
}

/** SSE stage 事件 code（后端 StageCode） */
export type StageCode = 'PLANNING' | 'WRITING' | 'CRITIC' | 'POLISHING' | 'COMPLETED' | 'FAILED'
/** SSE stage 事件 status */
export type StageStatus = 'STARTED' | 'REVISION' | 'REVIEW' | 'COMPLETED' | 'FAILED'

/** 六维墨评摘要（SSE stage.review / run 详情 artifacts[].review） */
/** 单章审校问题（severity HIGH/MEDIUM/LOW；三段式依据/问题/建议均可缺省） */
export interface ReviewIssue {
  severity?: string
  type?: string
  evidence?: string
  problem?: string
  suggestion?: string
}

export interface ReviewDigest {
  approved?: boolean
  overallScore?: number
  readOnScore?: number
  summary?: string
  scores?: Record<string, number>
  lowDimensions?: string[]
  issues?: ReviewIssue[]
}

export const REVIEW_DIMENSIONS = [
  { code: 'PLOT_ADVANCE', label: '情节推进' },
  { code: 'CHARACTER', label: '人物' },
  { code: 'CONFLICT', label: '冲突' },
  { code: 'PACING', label: '节奏' },
  { code: 'PROSE', label: '文笔' },
  { code: 'ENDING_HOOK', label: '章末钩子' },
] as const

export interface StageUsage {
  stages: number
  totalTokens: number
  elapsedMs: number
}

/** SSE stage 事件载荷（Gson 序列化省略 null，故非判别字段均可选） */
export interface StageEvent {
  code: StageCode
  status: StageStatus
  index?: number
  total?: number
  round?: number
  degraded?: boolean
  usage?: StageUsage
  error?: string
  /** POLISHING STARTED 携带：当前为草稿态，随后 REVISION 会整稿替换 */
  draft?: boolean
  /** COMPLETED 携带：本次运行 taskId，用于拉取预览大纲 */
  taskId?: number
  /** REVIEW 携带：六维墨评摘要 */
  review?: ReviewDigest
}

/** 异步创作任务（creation_task） */
export interface CreationTask {
  id?: number
  bookId?: number
  chapterId?: number
  mode?: CreationMode | string
  status?: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED'
  currentStage?: string
  degraded?: boolean
  totalTokens?: number
  elapsedMs?: number
  error?: string
  /** 模式快照 featureSnapshot 或异步任务参数，业务层按需解析 */
  params?: unknown
  createdAt?: string
  updatedAt?: string
}

/** GET /pipeline/run/{runId} 的产物概览（不含正文） */
export interface RunArtifactSummary {
  stage: string
  round: number
  tokens: number
  createdAt: string
  review?: ReviewDigest
}
export interface RunSummary {
  task: CreationTask
  succeededNodes: string[]
  artifacts: RunArtifactSummary[]
}

/* ---------------- Wiki 正典页与图谱 ---------------- */

export type WikiEntityType = 'CHARACTER' | 'LOCATION' | 'FACTION' | 'ITEM' | 'WORLD_RULE'
export type WikiPageStatus = 'DRAFT' | 'CANON' | 'DEPRECATED'

export interface WikiPage {
  id?: number
  bookId?: number
  entityType?: WikiEntityType | string
  entityId?: number
  entityKey?: string
  title?: string
  canonical?: string
  attrs?: Record<string, unknown> | string
  status?: WikiPageStatus | string
  version?: number
  createdAt?: string
  updatedAt?: string
}

export interface WikiPageDetail {
  page: WikiPage
  aliases: string[]
}

export interface WikiAnchor {
  id?: number
  bookId?: number
  pageId?: number
  field?: string
  sourceType?: string
  sourceId?: number
  chapterNum?: number
  quote?: string
  confidence?: number
  createdAt?: string
}

export interface AliasSkip {
  alias: string
  pageId: number
}

export interface WorldEventVo {
  id?: number
  chapterNum?: number | null
  sceneNo?: number | null
  dayIndex?: number | null
  timeKind?: string
  narrativeMode?: string
  eventDesc?: string
  location?: string
  participants?: number[]
  /** 参与者展示名（后端按角色卡映射；缺失时回退显示 ID） */
  participantNames?: string[]
  causedBy?: number | null
}

export interface AliasReplaceResult {
  applied: string[]
  skipped: AliasSkip[]
}

export interface WikiGraphNode {
  id?: number
  pageId?: number
  title?: string
  entityType?: string
  status?: string
}

export interface WikiGraphEdge {
  from?: number
  to?: number
  relationType?: string
  description?: string
  chapterNum?: number
  confidence?: number
  source?: 'WIKI' | 'RELATIONSHIP'
}

export interface WikiGraphData {
  nodes: WikiGraphNode[]
  edges: WikiGraphEdge[]
}

export interface WikiBootstrapResult {
  characterPages?: number
  worldRulePages?: number
  settingChunks?: number
}

/* ---------------- 质量治理（成本 / 人审 / 规则豁免） ---------------- */

/** 成本汇总行：模式 × 节点 × 模型聚合 */
export interface CostRow {
  mode: string
  node: string
  model: string
  runs: number
  totalTokens: number
  cost: number
  priced: boolean
}

export type ReviewType = 'conflict' | 'assertion' | 'safety' | 'unmet'

/** 四类人审决策请求体；accept=true 为确认/通过，false 为驳回 */
export interface ReviewDecision {
  accept: boolean
  note?: string
}

export interface NovelWikiConflict {
  id?: number
  bookId?: number
  chapterId?: number
  characterId?: number
  conflictKind?: string
  oldValue?: string
  newValue?: string
  status?: string
  note?: string
  createdAt?: string
  resolvedAt?: string
}

export interface NovelPendingAssertion {
  id?: number
  bookId?: number
  chapterId?: number
  characterId?: number
  assertionType?: string
  payload?: string
  status?: string
  confirmations?: number
  expiresChapter?: number
  createdAt?: string
  resolvedAt?: string
}

export interface NovelSafetyLog {
  id?: number
  bookId?: number
  layer?: 'PRE' | 'STREAM' | 'POST'
  category?: string
  action?: string
  detail?: string
  createdAt?: string
}

export interface ReviewOverview {
  counts: Record<ReviewType, number>
  conflict: NovelWikiConflict[]
  assertion: NovelPendingAssertion[]
  safety: NovelSafetyLog[]
  unmet: CreationTask[]
}

export interface NovelRuleExemption {
  id?: number
  bookId?: number
  ruleId?: string
  reason?: string
  /** chapterFrom/chapterTo 为空表示整本豁免，填值表示叙诡保护区 */
  chapterFrom?: number | null
  chapterTo?: number | null
  reviewAt?: string | null
  createdAt?: string
}

export interface ExemptRequest {
  bookId: number
  ruleId: string
  reason?: string
  chapterFrom?: number
  chapterTo?: number
  reviewAt?: string
}
