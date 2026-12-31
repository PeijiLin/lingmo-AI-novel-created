<script setup lang="ts">
/**
 * 灵墨双态项目展示首页（纸墨 2.0 × Mira 编辑风）：
 * 登录与未登录用户均可访问 /，零认证接口请求。
 * 集成：双态吸顶顶栏 + 呼吸光晕错峰 Hero + 四幕交互式创作舞台 +
 * 四档多智能体架构流程图 + 五卡 Bento 墙与三步旅程 + 对比矩阵 + 收尾 CTA + 双态页脚。
 */
import { computed, onBeforeUnmount, onMounted, ref, type Component } from 'vue'
import {
  BookOpen,
  Check,
  Compass,
  Database,
  Feather,
  FilePenLine,
  Layers,
  Minus,
  Sparkles,
  Workflow,
} from 'lucide-vue-next'
import LiquidGlassNav, { type LiquidGlassNavItem } from '@/components/base/LiquidGlassNav.vue'
import ThemeSwitcher from '@/components/base/ThemeSwitcher.vue'
import { buttonVariants } from '@/components/ui'
import WelcomeArchitectureFlow from '@/components/welcome/WelcomeArchitectureFlow.vue'
import WelcomeFeatureBento from '@/components/welcome/WelcomeFeatureBento.vue'
import WelcomeShowcaseStage from '@/components/welcome/WelcomeShowcaseStage.vue'
import { useScrollReveal } from '@/composables/useScrollReveal'
import { PORTAL_NAV_ITEMS } from '@/constants/portalNav'
import { cn } from '@/utils/cn'
import { AUTH_EXPIRED_EVENT } from '@/utils/http'
import { isAuthenticated } from '@/utils/token'

interface ComparisonRow {
  dimension: string
  plainAi: string
  lingmo: string
}

interface TechHighlight {
  label: string
  icon: Component
}

const GUEST_SECTION_IDS = ['stage', 'architecture', 'capabilities'] as const

const pageRootRef = ref<HTMLElement | null>(null)
const loggedIn = ref(isAuthenticated())
const activeGuestKey = ref<string>(GUEST_SECTION_IDS[0])

useScrollReveal(pageRootRef)

/** 登录态五项主导航：与 AppShell 共享单一路由契约，首页常亮 */
const loggedInNavItems: ReadonlyArray<LiquidGlassNavItem> = PORTAL_NAV_ITEMS.map((item) => ({
  key: item.key,
  label: item.label,
  to: item.to,
  icon: item.icon,
  active: item.key === 'home',
}))

/** 访客态四项胶囊导航：三段页内锚点 + 逛逛书城 */
const guestBaseNavItems: ReadonlyArray<Omit<LiquidGlassNavItem, 'active'>> = [
  { key: 'stage', label: '创作舞台', href: '#stage', icon: Sparkles },
  { key: 'architecture', label: '技术架构', href: '#architecture', icon: Layers },
  { key: 'capabilities', label: '核心能力', href: '#capabilities', icon: Compass },
  { key: 'discover', label: '逛逛书城', to: '/discover', icon: BookOpen },
]

const guestNavItems = computed<LiquidGlassNavItem[]>(() =>
  guestBaseNavItems.map((item) => ({
    ...item,
    active: activeGuestKey.value === item.key,
  })),
)

function onSelectGuestNav(key: string) {
  if (GUEST_SECTION_IDS.includes(key as (typeof GUEST_SECTION_IDS)[number])) {
    activeGuestKey.value = key
  }
}

function updateActiveGuestSection() {
  if (loggedIn.value) return
  const triggerTop = 160
  let current: string = GUEST_SECTION_IDS[0]
  for (const id of GUEST_SECTION_IDS) {
    const el = document.getElementById(id)
    if (!el) continue
    const rect = el.getBoundingClientRect()
    // 无布局引擎（如 jsdom）时矩形全为 0，跳过以避免首帧误高亮末节
    if (rect.top === 0 && rect.bottom === 0 && rect.height === 0) continue
    if (rect.top <= triggerTop) current = id
  }
  activeGuestKey.value = current
}

const techHighlights: ReadonlyArray<TechHighlight> = [
  { label: 'Spring AI 多智能体', icon: Workflow },
  { label: 'pgvector RAG + Wiki 正典', icon: Database },
  { label: '非破坏性纸边朱批', icon: FilePenLine },
]

const comparisonRows: ReadonlyArray<ComparisonRow> = [
  {
    dimension: '长篇记忆与设定一致性',
    plainAi: '仅靠聊天窗口上下文，写到后文易忘设定与时间线',
    lingmo: '知识库、人物谱与世界观台账实时联动并回溯来源',
  },
  {
    dimension: '修改控制权',
    plainAi: '整段覆盖重写，改动点隐晦，难与原稿逐句核对',
    lingmo: '纸边朱批对照原句与建议，点「采纳」才落笔正文',
  },
  {
    dimension: '整书节奏与跨章冲突',
    plainAi: '缺少全书视角，跨章伏笔断裂需人工通读排查',
    lingmo: '整书驾驶舱全景巡检进度，定位冲突并支持换版重写',
  },
  {
    dimension: '流式实时协作',
    plainAi: '反复复制粘贴提示词与正文，割裂沉浸写作节奏',
    lingmo: '选段即唤润色指令，多智能体流式续写并保留稿件版本',
  },
  {
    dimension: '成书发布与读者书架',
    plainAi: '停留在对话框里，需另寻排版、连载与书架工具',
    lingmo: '稿件直通章节发布、读者发现页、排行榜与个人书架',
  },
]

function syncAuth() {
  loggedIn.value = isAuthenticated()
  if (!loggedIn.value) {
    updateActiveGuestSection()
  }
}

onMounted(() => {
  syncAuth()
  window.addEventListener(AUTH_EXPIRED_EVENT, syncAuth)
  window.addEventListener('storage', syncAuth)
  window.addEventListener('focus', syncAuth)
  window.addEventListener('scroll', updateActiveGuestSection, { passive: true })
})

onBeforeUnmount(() => {
  window.removeEventListener(AUTH_EXPIRED_EVENT, syncAuth)
  window.removeEventListener('storage', syncAuth)
  window.removeEventListener('focus', syncAuth)
  window.removeEventListener('scroll', updateActiveGuestSection)
})
</script>

<template>
  <div ref="pageRootRef" class="flex min-h-screen flex-col bg-paper text-ink">
    <!-- 双态液态玻璃吸顶顶栏（与 AppShell 严格像素对齐） -->
    <header class="sticky top-0 z-[var(--z-sticky)] h-16 liquid-glass-bar">
      <div class="mx-auto flex h-full w-full max-w-6xl items-center justify-between gap-2 px-4 sm:px-6 lg:grid lg:grid-cols-[1fr_auto_1fr]">
        <RouterLink
          to="/"
          aria-label="灵墨 首页"
          class="flex shrink-0 items-center gap-2 justify-self-start whitespace-nowrap rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          <span
            class="flex size-7 items-center justify-center rounded-sm bg-ink-indigo font-book text-body-sm font-bold text-paper-surface"
            aria-hidden="true"
          >
            墨
          </span>
          <span class="font-book text-body-lg font-semibold tracking-wide text-ink">灵墨</span>
        </RouterLink>

        <!-- 中部居中胶囊导航：访客态页内锚点 + 书城 / 登录态五项统一主导航 -->
        <div class="hidden justify-self-center md:flex">
          <LiquidGlassNav
            v-if="!loggedIn"
            :items="guestNavItems"
            aria-label="页面导航"
            @select="onSelectGuestNav"
          />
          <LiquidGlassNav
            v-else
            :items="loggedInNavItems"
            aria-label="主导航"
          />
        </div>

        <!-- 右侧操作：主题切换 + 登录态分流按钮（描边降级，确保首屏仅 1 个实心主按钮） -->
        <div class="flex shrink-0 items-center gap-1.5 justify-self-end sm:gap-2">
          <ThemeSwitcher />

          <template v-if="!loggedIn">
            <RouterLink
              to="/login"
              :class="cn(buttonVariants({ variant: 'ghost', size: 'sm' }), 'whitespace-nowrap rounded-full')"
            >
              登录
            </RouterLink>
            <RouterLink
              to="/register"
              :class="cn(buttonVariants({ variant: 'outline', size: 'sm' }), 'liquid-glass-control whitespace-nowrap rounded-full focus-visible:outline-solid focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ink-indigo/60')"
            >
              开始创作
            </RouterLink>
          </template>
          <RouterLink
            v-else
            to="/workbench"
            :class="cn(buttonVariants({ variant: 'outline', size: 'sm' }), 'liquid-glass-control whitespace-nowrap rounded-full focus-visible:outline-solid focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ink-indigo/60')"
          >
            <span class="sm:hidden">工作台</span>
            <span class="hidden sm:inline">进入创作台</span>
          </RouterLink>
        </div>
      </div>
    </header>

    <main class="flex-1">
      <!-- 宽幅编辑风 Hero（环境墨晕呼吸 + 错峰浮现 + 朱砂笔锋下划线） -->
      <section class="relative overflow-hidden">
        <div
          aria-hidden="true"
          class="hero-aura motion-aura-breathe pointer-events-none absolute inset-x-0 top-0 h-[380px] sm:h-[440px]"
        />

        <div class="relative z-10 mx-auto w-full max-w-6xl px-4 pb-10 pt-12 text-center sm:px-6 sm:pb-14 sm:pt-20">
          <p
            class="motion-hero-rise inline-flex items-center gap-2 rounded-full border border-mist-line bg-paper-surface px-3.5 py-1 text-caption font-medium text-ink-secondary shadow-card"
            style="--hero-delay: 0ms"
          >
            <span class="size-1.5 rounded-full bg-cinnabar" aria-hidden="true" />
            多智能体共笔 · 世界观台账 · 纸边朱批
          </p>

          <h1
            class="motion-hero-rise mx-auto mt-6 max-w-4xl font-book text-[32px] font-bold leading-[1.18] tracking-tight text-ink sm:text-[44px] lg:text-[52px]"
            style="--hero-delay: 60ms"
          >
            落一笔，成一章。
            <br class="hidden sm:block" />
            让多智能体陪你<span class="relative inline-block rounded-sm bg-cinnabar-wash px-1.5 pb-0.5 text-ink">把长篇写到底<span aria-hidden="true" class="motion-brush-sweep pointer-events-none absolute inset-x-0 bottom-0 h-0.5 rounded-full bg-cinnabar" style="animation-delay: 280ms" /></span>
          </h1>

          <p
            class="motion-hero-rise mx-auto mt-5 max-w-2xl text-body-lg leading-relaxed text-ink-secondary"
            style="--hero-delay: 120ms"
          >
            从一句简介、整书规划到逐章审校，改动以朱批落在稿边，跨章冲突与设定出入由台账实时守住。
          </p>

          <div
            class="motion-hero-rise mt-8 flex flex-col items-center justify-center gap-3 sm:flex-row sm:gap-4"
            style="--hero-delay: 180ms"
          >
            <template v-if="!loggedIn">
              <RouterLink
                to="/register"
                :class="cn(buttonVariants({ variant: 'default', size: 'lg' }))"
              >
                <Feather class="size-4" aria-hidden="true" />
                免费开始创作
              </RouterLink>
              <RouterLink
                to="/discover"
                :class="cn(buttonVariants({ variant: 'outline', size: 'lg' }))"
              >
                <Compass class="size-4" aria-hidden="true" />
                先逛逛作品
              </RouterLink>
            </template>
            <template v-else>
              <RouterLink
                to="/workbench"
                :class="cn(buttonVariants({ variant: 'default', size: 'lg' }))"
              >
                <Feather class="size-4" aria-hidden="true" />
                进入创作工作台
              </RouterLink>
              <RouterLink
                to="/discover"
                :class="cn(buttonVariants({ variant: 'outline', size: 'lg' }))"
              >
                <Compass class="size-4" aria-hidden="true" />
                去发现好书
              </RouterLink>
            </template>
          </div>

          <ul
            class="motion-hero-rise mt-7 flex flex-wrap items-center justify-center gap-2 sm:gap-3"
            style="--hero-delay: 240ms"
            aria-label="核心技术亮点"
          >
            <li
              v-for="item in techHighlights"
              :key="item.label"
              class="inline-flex items-center gap-1.5 rounded-full border border-mist-line bg-paper-surface/85 px-3 py-1 text-caption font-medium text-ink-secondary"
            >
              <component :is="item.icon" class="size-3.5 shrink-0 text-ink-indigo" aria-hidden="true" />
              <span>{{ item.label }}</span>
            </li>
          </ul>
        </div>
      </section>

      <!-- 四幕交互式创作舞台 -->
      <div class="mx-auto w-full max-w-6xl px-4 pb-16 sm:px-6 sm:pb-24">
        <WelcomeShowcaseStage id="stage" :logged-in="loggedIn" class="scroll-mt-20" />
      </div>

      <!-- 四档多智能体架构流程图 -->
      <div
        id="architecture"
        data-reveal
        class="mx-auto w-full max-w-6xl scroll-mt-20 px-4 pb-16 sm:px-6 sm:pb-24"
      >
        <WelcomeArchitectureFlow />
      </div>

      <!-- 五卡核心能力 Bento 墙与三步上手旅程 -->
      <div
        id="capabilities"
        class="mx-auto w-full max-w-6xl scroll-mt-20 px-4 pb-16 sm:px-6 sm:pb-24"
      >
        <WelcomeFeatureBento />
      </div>

      <!-- 双列对比矩阵 -->
      <section
        id="compare"
        data-comparison-matrix
        data-reveal
        class="mx-auto w-full max-w-6xl scroll-mt-20 px-4 pb-16 sm:px-6 sm:pb-24"
      >
        <div class="mx-auto max-w-2xl text-center">
          <h2 class="font-book text-h1 font-bold tracking-tight text-ink sm:text-display">
            为什么选灵墨
          </h2>
          <p class="mt-3 text-body-lg text-ink-secondary">
            告别一次次失忆的散碎对话，换一张能承接整本长篇的书案。
          </p>
        </div>

        <div class="mt-10 overflow-x-auto rounded-lg border border-mist-line bg-paper-surface shadow-card">
          <table class="w-full min-w-[600px] border-collapse text-left">
            <thead>
              <tr class="border-b border-mist-line bg-paper">
                <th class="w-[24%] px-5 py-4 text-body-sm font-semibold text-ink-secondary">
                  核心能力
                </th>
                <th class="w-[36%] px-5 py-4 text-body-sm font-semibold text-ink-secondary">
                  普通单次对话 AI
                </th>
                <th
                  data-matrix-highlight
                  class="w-[40%] border-x border-t-2 border-x-ink-indigo/30 border-t-ink-indigo bg-ink-indigo/8 px-5 py-4 text-body-sm font-semibold text-ink-indigo"
                >
                  <span class="inline-flex items-center gap-2">
                    <Sparkles class="size-4 shrink-0" aria-hidden="true" />
                    <span>灵墨共笔平台</span>
                    <span class="rounded-sm bg-ink-indigo px-1.5 py-0.5 text-caption font-medium text-paper-surface">
                      长篇推荐
                    </span>
                  </span>
                </th>
              </tr>
            </thead>
            <tbody class="divide-y divide-mist-line/80">
              <tr v-for="row in comparisonRows" :key="row.dimension">
                <th scope="row" class="px-5 py-4 text-body-sm font-semibold text-ink">
                  {{ row.dimension }}
                </th>
                <td class="px-5 py-4 text-body-sm text-ink-secondary">
                  <div class="flex items-start gap-2">
                    <Minus class="mt-1 size-4 shrink-0 text-ink-tertiary" aria-hidden="true" />
                    <span>{{ row.plainAi }}</span>
                  </div>
                </td>
                <td class="border-x border-ink-indigo/30 bg-ink-indigo/5 px-5 py-4 text-body-sm font-medium text-ink">
                  <div class="flex items-start gap-2">
                    <Check class="mt-1 size-4 shrink-0 text-success" aria-hidden="true" />
                    <span>{{ row.lingmo }}</span>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <!-- 收尾点阵 CTA 带 -->
      <section
        data-closing-cta
        data-reveal
        class="mx-auto w-full max-w-6xl px-4 pb-20 sm:px-6 sm:pb-28"
      >
        <div class="closing-dotted-grid rounded-lg border border-mist-line px-6 py-12 text-center shadow-card sm:px-10 sm:py-16">
          <p class="inline-flex items-center gap-1.5 rounded-full border border-mist-line bg-paper-surface px-3 py-1 text-caption font-medium text-ink-indigo">
            <Sparkles class="size-3.5 shrink-0" aria-hidden="true" />
            <span>{{ loggedIn ? '书案已备好' : '从第一章开始' }}</span>
          </p>

          <h2 class="mx-auto mt-4 max-w-2xl font-book text-h1 font-bold tracking-tight text-ink sm:text-display">
            {{ loggedIn ? '继续未完的长篇，回到你的书案' : '铺开一页稿纸，写下你的第一章' }}
          </h2>

          <p class="mx-auto mt-3 max-w-xl text-body-lg leading-relaxed text-ink-secondary">
            {{
              loggedIn
                ? '前往工作台查看分卷进度、审校卡点与最新共笔草稿，或去书架重温收藏连载。'
                : '无需复杂配置，注册后即可体验多智能体流水线、纸边朱批与世界观台账联动。'
            }}
          </p>

          <div class="mt-8 flex flex-col items-center justify-center gap-3 sm:flex-row sm:gap-4">
            <template v-if="!loggedIn">
              <RouterLink
                to="/register"
                :class="cn(buttonVariants({ variant: 'default', size: 'lg' }))"
              >
                <Feather class="size-4" aria-hidden="true" />
                免费开始创作
              </RouterLink>
              <RouterLink
                to="/discover"
                :class="cn(buttonVariants({ variant: 'outline', size: 'lg' }))"
              >
                <Compass class="size-4" aria-hidden="true" />
                先逛逛作品
              </RouterLink>
            </template>
            <template v-else>
              <RouterLink
                to="/workbench"
                :class="cn(buttonVariants({ variant: 'default', size: 'lg' }))"
              >
                <Feather class="size-4" aria-hidden="true" />
                进入创作工作台
              </RouterLink>
              <RouterLink
                to="/bookshelf"
                :class="cn(buttonVariants({ variant: 'outline', size: 'lg' }))"
              >
                <Compass class="size-4" aria-hidden="true" />
                查看我的书架
              </RouterLink>
            </template>
          </div>
        </div>
      </section>
    </main>

    <!-- 双态页脚 -->
    <footer class="border-t border-mist-line bg-paper-surface/70">
      <div class="mx-auto flex w-full max-w-6xl flex-col items-center justify-between gap-4 px-4 py-8 sm:flex-row sm:px-6">
        <div class="flex items-center gap-2.5 text-body-sm text-ink-secondary">
          <span
            class="flex size-6 items-center justify-center rounded-sm bg-ink-indigo font-book text-caption font-bold text-paper-surface"
            aria-hidden="true"
          >
            墨
          </span>
          <span class="font-book font-semibold text-ink">灵墨</span>
          <span class="text-ink-tertiary" aria-hidden="true">·</span>
          <span>纸墨为骨，长篇有迹</span>
        </div>

        <nav
          v-if="!loggedIn"
          class="flex flex-wrap items-center justify-center gap-x-5 gap-y-2 text-body-sm text-ink-secondary"
          aria-label="页脚导航"
        >
          <RouterLink to="/discover" class="transition-colors hover:text-ink">发现</RouterLink>
          <RouterLink to="/ranking" class="transition-colors hover:text-ink">排行</RouterLink>
          <RouterLink to="/login" class="transition-colors hover:text-ink">登录</RouterLink>
          <RouterLink to="/register" class="font-medium text-ink-indigo transition-colors hover:text-ink">注册</RouterLink>
        </nav>

        <nav
          v-else
          class="flex flex-wrap items-center justify-center gap-x-5 gap-y-2 text-body-sm text-ink-secondary"
          aria-label="页脚门户导航"
        >
          <RouterLink to="/workbench" class="font-medium text-ink-indigo transition-colors hover:text-ink">创作工作台</RouterLink>
          <RouterLink to="/bookshelf" class="transition-colors hover:text-ink">书架</RouterLink>
          <RouterLink to="/discover" class="transition-colors hover:text-ink">发现</RouterLink>
          <RouterLink to="/knowledgeBaseList" class="transition-colors hover:text-ink">知识库</RouterLink>
          <RouterLink to="/profile" class="transition-colors hover:text-ink">个人中心</RouterLink>
        </nav>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.hero-aura {
  background:
    radial-gradient(
      ellipse 62% 58% at 50% 8%,
      color-mix(in srgb, var(--ink-indigo) 12%, transparent),
      transparent 72%
    ),
    radial-gradient(
      ellipse 42% 38% at 74% 26%,
      color-mix(in srgb, var(--cinnabar) 7%, transparent),
      transparent 70%
    );
}

.closing-dotted-grid {
  background-color: var(--paper-surface);
  background-image: radial-gradient(circle, var(--mist-line) 1.15px, transparent 1.15px);
  background-size: 20px 20px;
}
</style>
