<script setup lang="ts">
/**
 * 落地页交互式创作舞台（纸墨 2.0 × Mira 编辑风点阵框）。
 * 全部以纯 CSS 与令牌绘制，零外部图片/字体 CDN；通过 @/components/ui Tabs 切换四幕真实功能缩影。
 */
import { computed, ref, type Component } from 'vue'
import {
  AlertTriangle,
  ArrowRight,
  BookOpen,
  Check,
  ChevronLeft,
  ChevronRight,
  CircleDot,
  Compass,
  FilePenLine,
  GitCompareArrows,
  Layers,
  MapPin,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  UserRound,
} from 'lucide-vue-next'
import { Badge, Tabs, TabsList, TabsPane, TabsTrigger } from '@/components/ui'
import { cn } from '@/utils/cn'

type StageSceneId = 'copilot' | 'notes' | 'wholebook' | 'canon'

interface StageSceneMeta {
  id: StageSceneId
  label: string
  summary: string
  icon: Component
}

type CellTone = 'success' | 'indigo' | 'warning' | 'cinnabar'

interface MatrixCell {
  symbol: string
  label: string
  tone: CellTone
}

interface WholebookRow {
  seq: number
  chapter: string
  plan: MatrixCell
  draft: MatrixCell
  review: MatrixCell
  continuity: MatrixCell
}

const scenes: ReadonlyArray<StageSceneMeta> = [
  {
    id: 'copilot',
    label: '单章共笔',
    summary: '选段唤起 AI 润色，右侧指令栏实时控稿',
    icon: FilePenLine,
  },
  {
    id: 'notes',
    label: '纸边朱批',
    summary: '改稿建议化作原句对照朱批，采纳才落笔',
    icon: Sparkles,
  },
  {
    id: 'wholebook',
    label: '整书导演',
    summary: '全景矩阵追踪各章进度与跨章冲突处置',
    icon: Layers,
  },
  {
    id: 'canon',
    label: '知识库与人物谱',
    summary: '人物卡与时间线台账联动拦截设定出入',
    icon: BookOpen,
  },
]

const copilotSteps = [
  { name: '规划', symbol: '✓', status: '已定稿', tone: 'success' as CellTone },
  { name: '执笔', symbol: '●', status: '流式写入', tone: 'indigo' as CellTone },
  { name: '审校', symbol: '○', status: '待命', tone: 'warning' as CellTone },
]

const wholebookRows: ReadonlyArray<WholebookRow> = [
  {
    seq: 1,
    chapter: '第 1 章 · 雨夜来信',
    plan: { symbol: '✓', label: '已定', tone: 'success' },
    draft: { symbol: '✓', label: '已完', tone: 'success' },
    review: { symbol: '✓', label: '通过', tone: 'success' },
    continuity: { symbol: '✓', label: '一致', tone: 'success' },
  },
  {
    seq: 2,
    chapter: '第 4 章 · 渡口无灯',
    plan: { symbol: '✓', label: '已定', tone: 'success' },
    draft: { symbol: '✓', label: '已完', tone: 'success' },
    review: { symbol: '△', label: '复核', tone: 'warning' },
    continuity: { symbol: '✕', label: '冲突', tone: 'cinnabar' },
  },
  {
    seq: 3,
    chapter: '第 9 章 · 青浦旧档',
    plan: { symbol: '✓', label: '已定', tone: 'success' },
    draft: { symbol: '●', label: '撰写中', tone: 'indigo' },
    review: { symbol: '△', label: '待审', tone: 'warning' },
    continuity: { symbol: '✓', label: '一致', tone: 'success' },
  },
  {
    seq: 4,
    chapter: '第 12 章 · 逆流邮戳',
    plan: { symbol: '✓', label: '已定', tone: 'success' },
    draft: { symbol: '✓', label: '已完', tone: 'success' },
    review: { symbol: '✓', label: '通过', tone: 'success' },
    continuity: { symbol: '✕', label: '冲突', tone: 'cinnabar' },
  },
]

const toneClassMap: Record<CellTone, string> = {
  success: 'bg-success-wash text-success',
  indigo: 'bg-ink-indigo/10 text-ink-indigo',
  warning: 'bg-warning-wash text-warning',
  cinnabar: 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar',
}

const activeScene = ref<StageSceneId>('copilot')

const activeIndex = computed(() => {
  const index = scenes.findIndex((item) => item.id === activeScene.value)
  return index >= 0 ? index : 0
})

const activeMeta = computed(() => scenes[activeIndex.value] ?? scenes[0]!)

function stepScene(delta: number) {
  const nextIndex = (activeIndex.value + delta + scenes.length) % scenes.length
  activeScene.value = scenes[nextIndex]!.id
}
</script>

<template>
  <section
    :data-active-scene="activeScene"
    aria-label="灵墨创作舞台演示"
    class="overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-card"
  >
    <Tabs v-model="activeScene">
      <!-- 顶栏：场景标签与示例徽标 -->
      <div class="flex flex-col gap-3 border-b border-mist-line bg-paper px-4 py-3 sm:flex-row sm:items-center sm:justify-between sm:px-5">
        <div class="flex min-w-0 items-center gap-3 overflow-x-auto pb-0.5 sm:pb-0">
          <div class="hidden shrink-0 items-center gap-1.5 sm:flex" aria-hidden="true">
            <span class="size-2.5 rounded-full bg-mist-line" />
            <span class="size-2.5 rounded-full bg-mist-line" />
            <span class="size-2.5 rounded-full bg-mist-line" />
          </div>
          <TabsList class="shrink-0 bg-paper-surface">
            <TabsTrigger
              v-for="scene in scenes"
              :key="scene.id"
              :value="scene.id"
              class="h-8 gap-1.5 whitespace-nowrap px-3 text-caption sm:px-3.5 sm:text-body-sm"
            >
              <component :is="scene.icon" class="size-3.5 shrink-0" aria-hidden="true" />
              {{ scene.label }}
            </TabsTrigger>
          </TabsList>
        </div>

        <div class="flex shrink-0 items-center gap-2 text-caption text-ink-tertiary">
          <span class="inline-flex items-center gap-1 rounded-sm border border-mist-line bg-paper-surface px-2 py-0.5 font-medium text-ink-secondary">
            <Sparkles class="size-3 text-ink-indigo" aria-hidden="true" />
            界面示例
          </span>
          <span class="hidden tabular-nums lg:inline">
            第 {{ activeIndex + 1 }} / {{ scenes.length }} 幕
          </span>
        </div>
      </div>

      <!-- 点阵画布区 -->
      <div class="stage-dotted-grid relative min-h-[340px] p-4 sm:p-6 lg:p-8">
        <!-- 场景 1：单章共笔 -->
        <TabsPane value="copilot" class="mt-0">
          <div class="grid gap-4 lg:grid-cols-[minmax(0,1.45fr)_minmax(260px,0.85fr)]">
            <article class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card sm:p-6">
              <div class="flex flex-wrap items-center justify-between gap-2 border-b border-mist-line pb-3">
                <div>
                  <p class="font-book text-title font-semibold text-ink">第 3 章 · 渡口无灯</p>
                  <p class="mt-0.5 text-caption text-ink-tertiary">约 1,840 字 · 实时流式共笔中</p>
                </div>
                <Badge variant="success" class="px-2 py-1 text-caption">
                  <Check class="size-3" aria-hidden="true" />
                  已自动保存
                </Badge>
              </div>

              <div class="mt-4 space-y-3.5 font-read text-body leading-[1.85] text-ink-secondary">
                <p>江雾贴着青石码头缓缓漫上来，缆绳被潮水浸透，发出一阵沉闷的轻响。林晚舟把领口拉紧了些，指腹还残留着那张旧船票毛糙的边缘。</p>

                <div class="relative rounded-md border border-ink-indigo/25 bg-ink-indigo/5 px-3.5 py-2.5 text-ink">
                  <!-- 悬浮选段工具条样张 -->
                  <div
                    role="group"
                    class="mb-2 inline-flex flex-wrap items-center gap-1 rounded-md border border-mist-line bg-paper-surface px-1.5 py-1 shadow-overlay"
                    aria-label="选段操作栏示例"
                  >
                    <span class="inline-flex items-center gap-1 rounded-sm bg-ink-indigo px-2 py-0.5 text-caption font-medium text-paper-surface">
                      <Sparkles class="size-3" aria-hidden="true" />
                      AI 润色这段
                    </span>
                    <span class="rounded-sm px-2 py-0.5 text-caption text-ink-secondary">补写环境</span>
                    <span class="rounded-sm px-2 py-0.5 text-caption text-ink-secondary">收紧对白</span>
                  </div>
                  <p>对面灯塔熄了整整半刻钟，直到船夫压低声音问：“姑娘，这张票不是今夜的。”</p>
                </div>

                <p class="text-ink-tertiary">她没有立刻答话，只是将票角轻轻翻了过去。</p>
              </div>
            </article>

            <aside class="flex flex-col gap-3 rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card">
              <div class="flex items-center justify-between gap-2">
                <span class="font-book text-body-sm font-semibold text-ink">共笔助手</span>
                <span class="inline-flex items-center gap-1 rounded-sm bg-ink-indigo/10 px-2 py-0.5 text-caption font-medium text-ink-indigo">
                  <CircleDot class="size-3" aria-hidden="true" />
                  精修模式
                </span>
              </div>

              <div class="grid grid-cols-3 gap-1.5">
                <div
                  v-for="step in copilotSteps"
                  :key="step.name"
                  :class="cn('rounded-sm px-2 py-1.5 text-center text-caption font-medium', toneClassMap[step.tone])"
                >
                  <span aria-hidden="true">{{ step.symbol }}</span>
                  <span class="ml-1">{{ step.name }}</span>
                  <p class="mt-0.5 text-caption opacity-90">{{ step.status }}</p>
                </div>
              </div>

              <div class="rounded-md border border-mist-line bg-paper p-3">
                <p class="text-caption font-medium text-ink-secondary">作者指令</p>
                <p class="mt-1.5 text-body-sm leading-relaxed text-ink">
                  “把江雾的寒意写进她的指尖，船夫的提醒再克制一点，不要直接点破邮戳日期。”
                </p>
              </div>

              <div class="mt-auto flex items-center justify-between border-t border-mist-line pt-3">
                <span class="inline-flex items-center gap-1 text-caption text-ink-tertiary">
                  <ShieldCheck class="size-3.5 text-success" aria-hidden="true" />
                  遵循人物小传
                </span>
                <span class="inline-flex items-center gap-1 rounded-sm bg-ink-indigo px-2.5 py-1 text-caption font-medium text-paper-surface">
                  应用并续写
                </span>
              </div>
            </aside>
          </div>
        </TabsPane>

        <!-- 场景 2：纸边朱批 -->
        <TabsPane value="notes" class="mt-0">
          <div class="grid gap-4 lg:grid-cols-[minmax(0,1.2fr)_minmax(280px,1fr)]">
            <article class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card sm:p-6">
              <div class="flex items-center justify-between border-b border-mist-line pb-3">
                <span class="font-book text-title font-semibold text-ink">第 1 章 · 雨夜来信</span>
                <span class="inline-flex items-center gap-1 rounded-sm border border-cinnabar-line bg-cinnabar-wash px-2 py-0.5 text-caption font-medium text-cinnabar">
                  ● 待定 1 条朱批
                </span>
              </div>

              <div class="relative mt-4 space-y-3 pl-4 font-read text-body leading-[1.85] text-ink-secondary">
                <span class="absolute inset-y-1 left-0 w-0.5 rounded-full bg-cinnabar-line" aria-hidden="true" />
                <p>雨敲在旧邮筒上，像有人隔着十年岁月轻轻叩门。</p>
                <p class="relative rounded-md border-l-2 border-cinnabar bg-cinnabar-wash px-3 py-2 text-ink">
                  <span class="absolute -left-[21px] top-3.5 size-2 rounded-full bg-cinnabar" aria-hidden="true" />
                  她拆开信封，里面只有一张没有落款的船票。
                </p>
                <p>灯影落在湿漉漉的信笺上，背面印着一道模糊的折痕。</p>
              </div>
            </article>

            <aside class="flex flex-col gap-3 rounded-lg border border-cinnabar-line bg-paper-surface p-4 shadow-card sm:p-5">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <span class="inline-flex items-center gap-1.5 rounded-sm border border-cinnabar-line bg-cinnabar-wash px-2 py-0.5 text-caption font-medium text-cinnabar">
                  <GitCompareArrows class="size-3.5" aria-hidden="true" />
                  纸边朱批 · 伏笔建议
                </span>
                <span class="text-caption text-ink-tertiary">第 2 段</span>
              </div>

              <div class="space-y-2.5">
                <div class="rounded-md border border-mist-line bg-paper p-3">
                  <p class="inline-flex items-center gap-1 text-caption font-medium text-ink-tertiary">
                    <span aria-hidden="true">−</span>
                    原句
                  </p>
                  <p class="mt-1 font-read text-body-sm text-ink-secondary line-through decoration-cinnabar-line">
                    她拆开信封，里面只有一张没有落款的船票。
                  </p>
                </div>

                <div class="rounded-md border border-success/30 bg-success-wash p-3">
                  <p class="inline-flex items-center gap-1 text-caption font-medium text-success">
                    <Check class="size-3" aria-hidden="true" />
                    建议改写
                  </p>
                  <p class="mt-1 font-read text-body-sm text-ink">
                    她拆开信封，里面只有一张没有落款的船票，边角盖着半枚早已褪色的青浦邮戳。
                  </p>
                </div>
              </div>

              <p class="text-caption leading-relaxed text-ink-secondary">
                批注：补出半枚邮戳，与第 9 章「青浦旧档」呼应，采纳前绝不改动正文。
              </p>

              <div class="mt-auto flex items-center justify-end gap-2 border-t border-mist-line pt-3">
                <span class="inline-flex h-8 items-center rounded-md border border-mist-line bg-paper-surface px-3 text-caption font-medium text-ink-secondary">
                  放弃
                </span>
                <span class="inline-flex h-8 items-center gap-1 rounded-md bg-cinnabar px-3 text-caption font-medium text-paper-surface shadow-card">
                  <Check class="size-3.5" aria-hidden="true" />
                  采纳
                </span>
              </div>
            </aside>
          </div>
        </TabsPane>

        <!-- 场景 3：整书导演 -->
        <TabsPane value="wholebook" class="mt-0">
          <div class="grid gap-4 lg:grid-cols-[minmax(0,1.55fr)_minmax(250px,0.85fr)]">
            <div class="overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-card">
              <div class="flex flex-wrap items-center justify-between gap-2 border-b border-mist-line px-4 py-3">
                <div>
                  <p class="font-book text-body font-semibold text-ink">整书全景进度矩阵</p>
                  <p class="text-caption text-ink-tertiary">卷一「雾锁渡口」 · 4 节重点章节巡检</p>
                </div>
                <span class="inline-flex items-center gap-1 rounded-sm border border-cinnabar-line bg-cinnabar-wash px-2 py-0.5 text-caption font-medium text-cinnabar">
                  <AlertTriangle class="size-3" aria-hidden="true" />
                  发现 1 处跨章冲突
                </span>
              </div>

              <div class="overflow-x-auto">
                <table class="w-full min-w-[500px] border-collapse text-left text-caption">
                  <thead class="bg-paper text-ink-secondary">
                    <tr class="border-b border-mist-line">
                      <th class="w-16 px-3 py-2.5 text-center font-medium">序号</th>
                      <th class="px-3 py-2.5 font-medium">章节</th>
                      <th class="px-2.5 py-2.5 font-medium">规划</th>
                      <th class="px-2.5 py-2.5 font-medium">执笔</th>
                      <th class="px-2.5 py-2.5 font-medium">审校</th>
                      <th class="px-3 py-2.5 font-medium">连续性</th>
                    </tr>
                  </thead>
                  <tbody class="divide-y divide-mist-line/70">
                    <tr v-for="row in wholebookRows" :key="row.seq" class="bg-paper-surface">
                      <td class="px-3 py-3 text-center font-medium tabular-nums text-ink-tertiary">
                        {{ row.seq }}
                      </td>
                      <td class="px-3 py-3 font-medium text-ink">
                        {{ row.chapter }}
                      </td>
                      <td class="px-2.5 py-3">
                        <span :class="cn('inline-flex items-center gap-1 rounded-sm px-2 py-0.5 font-medium whitespace-nowrap', toneClassMap[row.plan.tone])">
                          <span aria-hidden="true">{{ row.plan.symbol }}</span>{{ row.plan.label }}
                        </span>
                      </td>
                      <td class="px-2.5 py-3">
                        <span :class="cn('inline-flex items-center gap-1 rounded-sm px-2 py-0.5 font-medium whitespace-nowrap', toneClassMap[row.draft.tone])">
                          <span aria-hidden="true">{{ row.draft.symbol }}</span>{{ row.draft.label }}
                        </span>
                      </td>
                      <td class="px-2.5 py-3">
                        <span :class="cn('inline-flex items-center gap-1 rounded-sm px-2 py-0.5 font-medium whitespace-nowrap', toneClassMap[row.review.tone])">
                          <span aria-hidden="true">{{ row.review.symbol }}</span>{{ row.review.label }}
                        </span>
                      </td>
                      <td class="px-3 py-3">
                        <span :class="cn('inline-flex items-center gap-1 rounded-sm px-2 py-0.5 font-medium whitespace-nowrap', toneClassMap[row.continuity.tone])">
                          <span aria-hidden="true">{{ row.continuity.symbol }}</span>{{ row.continuity.label }}
                        </span>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </div>

            <aside class="flex flex-col gap-3 rounded-lg border border-cinnabar-line bg-paper-surface p-4 shadow-card">
              <div class="flex items-center gap-2">
                <span class="flex size-7 shrink-0 items-center justify-center rounded-md bg-cinnabar-wash text-cinnabar">
                  <AlertTriangle class="size-4" aria-hidden="true" />
                </span>
                <div>
                  <p class="text-body-sm font-semibold text-ink">冲突处置卡</p>
                  <p class="text-caption text-ink-tertiary">第 4 章 ↔ 第 12 章</p>
                </div>
              </div>

              <div class="rounded-md border border-mist-line bg-paper p-3 text-body-sm leading-relaxed text-ink-secondary">
                第 12 章写到邮戳日期为「十月初二」，早于第 4 章船期「十月初四」两天，时间线无法自洽。
              </div>

              <div class="mt-auto grid gap-2 pt-1">
                <span class="inline-flex h-8 items-center justify-center gap-1.5 rounded-md border border-mist-line bg-paper-surface px-3 text-caption font-medium text-ink">
                  <MapPin class="size-3.5 text-ink-indigo" aria-hidden="true" />
                  定位正文
                </span>
                <span class="inline-flex h-8 items-center justify-center gap-1.5 rounded-md border border-mist-line bg-paper-surface px-3 text-caption font-medium text-ink-secondary">
                  <ShieldCheck class="size-3.5 text-success" aria-hidden="true" />
                  裁定误报
                </span>
                <span class="inline-flex h-8 items-center justify-center gap-1.5 rounded-md bg-ink-indigo px-3 text-caption font-medium text-paper-surface">
                  <RefreshCw class="size-3.5" aria-hidden="true" />
                  换版重写
                </span>
              </div>
            </aside>
          </div>
        </TabsPane>

        <!-- 场景 4：知识库与人物谱 -->
        <TabsPane value="canon" class="mt-0">
          <div class="grid gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)]">
            <article class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card sm:p-5">
              <div class="flex items-start gap-3 border-b border-mist-line pb-3">
                <span class="flex size-10 shrink-0 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo">
                  <UserRound class="size-5" aria-hidden="true" />
                </span>
                <div class="min-w-0 flex-1">
                  <div class="flex flex-wrap items-center gap-2">
                    <p class="font-book text-title font-semibold text-ink">林晚舟</p>
                    <Badge variant="default" class="text-caption">主角 · 档案员</Badge>
                  </div>
                  <p class="mt-0.5 text-caption text-ink-tertiary">别名：晚舟 / 林小姐</p>
                </div>
              </div>

              <dl class="mt-4 grid grid-cols-2 gap-3 text-caption">
                <div class="rounded-md bg-paper p-2.5">
                  <dt class="text-ink-tertiary">年龄设定</dt>
                  <dd class="mt-0.5 text-body-sm font-medium tabular-nums text-ink">26 岁</dd>
                </div>
                <div class="rounded-md bg-paper p-2.5">
                  <dt class="text-ink-tertiary">初登场</dt>
                  <dd class="mt-0.5 text-body-sm font-medium text-ink">第 1 章 · 雨夜来信</dd>
                </div>
                <div class="col-span-2 rounded-md bg-paper p-2.5">
                  <dt class="text-ink-tertiary">随身物件</dt>
                  <dd class="mt-0.5 text-body-sm font-medium text-ink">无落款旧船票（边角半枚青浦邮戳）</dd>
                </div>
              </dl>
            </article>

            <aside class="flex flex-col gap-3 rounded-lg border border-warning/35 bg-paper-surface p-4 shadow-card sm:p-5">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <span class="inline-flex items-center gap-1.5 rounded-sm bg-warning-wash px-2 py-0.5 text-caption font-medium text-warning">
                  <AlertTriangle class="size-3.5" aria-hidden="true" />
                  设定一致性校验
                </span>
                <span class="text-caption text-ink-tertiary">来源 [wiki:12]</span>
              </div>

              <div class="space-y-2.5">
                <div class="rounded-md border border-success/30 bg-success-wash p-3">
                  <p class="inline-flex items-center gap-1 text-caption font-medium text-success">
                    <Check class="size-3.5" aria-hidden="true" />
                    知识库基准 · 已入账
                  </p>
                  <p class="mt-1 text-body-sm text-ink">
                    第 1 章确认：信封中为「无落款船票」，邮戳来自青浦旧局。
                  </p>
                </div>

                <div class="rounded-md border border-cinnabar-line bg-cinnabar-wash p-3">
                  <p class="inline-flex items-center gap-1 text-caption font-medium text-cinnabar">
                    <AlertTriangle class="size-3.5" aria-hidden="true" />
                    草稿预警 · 发现出入
                  </p>
                  <p class="mt-1 text-body-sm text-ink">
                    第 9 章草稿出现「印着父亲亲笔签名的船票」，与基准设定矛盾。
                  </p>
                </div>
              </div>

              <p class="mt-auto inline-flex items-center gap-1.5 border-t border-mist-line pt-3 text-caption text-ink-secondary">
                <Compass class="size-3.5 shrink-0 text-ink-indigo" aria-hidden="true" />
                所有审校结论均绑定台账原文，可一键回溯修改。
              </p>
            </aside>
          </div>
        </TabsPane>
      </div>

      <!-- 底栏：循环切换箭头 + 当前幕简介 + 直达注册 CTA -->
      <div class="flex flex-col gap-3 border-t border-mist-line bg-paper px-4 py-3 sm:flex-row sm:items-center sm:justify-between sm:px-5">
        <div class="flex items-center gap-3">
          <div class="flex shrink-0 items-center gap-2">
            <button
              type="button"
              data-stage-prev
              aria-label="上一场景"
              class="inline-flex size-10 items-center justify-center rounded-full border border-mist-line bg-paper-surface text-ink-secondary shadow-card transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              @click="stepScene(-1)"
            >
              <ChevronLeft class="size-4" aria-hidden="true" />
            </button>
            <button
              type="button"
              data-stage-next
              aria-label="下一场景"
              class="inline-flex size-10 items-center justify-center rounded-full border border-mist-line bg-paper-surface text-ink-secondary shadow-card transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              @click="stepScene(1)"
            >
              <ChevronRight class="size-4" aria-hidden="true" />
            </button>
          </div>
          <p class="min-w-0 text-body-sm text-ink-secondary">
            <span class="font-medium text-ink">{{ activeMeta.label }}</span>
            <span class="mx-1.5 text-ink-tertiary" aria-hidden="true">·</span>
            <span>{{ activeMeta.summary }}</span>
          </p>
        </div>

        <RouterLink
          to="/register"
          class="inline-flex shrink-0 items-center gap-1.5 rounded-sm text-body-sm font-medium text-ink-indigo underline-offset-4 transition-colors hover:text-ink hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          进入创作台亲手试一试
          <ArrowRight class="size-4" aria-hidden="true" />
        </RouterLink>
      </div>
    </Tabs>
  </section>
</template>

<style scoped>
.stage-dotted-grid {
  background-color: var(--paper-surface);
  background-image: radial-gradient(circle, var(--mist-line) 1.2px, transparent 1.2px);
  background-size: 20px 20px;
}
</style>
