<script setup lang="ts">
/**
 * 落地页（纸墨 2.0 × Mira 编辑风）：
 * 吸顶半透明顶栏 + 宽幅编辑风 Hero + 四幕点阵交互式创作舞台 + 双列对比矩阵 + 极简页脚。
 */
import { computed, onMounted, ref, type Component } from 'vue'
import { useRouter } from 'vue-router'
import { Check, Compass, Eye, Feather, Minus, Moon, Sparkles, Sun } from 'lucide-vue-next'
import { Button, DropdownItem, DropdownMenu } from '@/components/ui'
import WelcomeShowcaseStage from '@/components/welcome/WelcomeShowcaseStage.vue'
import { APP_THEMES, useAppTheme, type AppTheme } from '@/composables/useAppTheme'
import { isAuthenticated } from '@/utils/token'

interface ComparisonRow {
  dimension: string
  plainAi: string
  lingmo: string
}

const router = useRouter()
const { theme, setTheme } = useAppTheme()
const themeMenuOpen = ref(false)

const themeIcons: Record<AppTheme, Component> = {
  paper: Sun,
  sepia: Eye,
  night: Moon,
}

const activeThemeMeta = computed(
  () => APP_THEMES.find((item) => item.value === theme.value) ?? APP_THEMES[0]!,
)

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
    lingmo: '整书导演全景矩阵盯进度，定位冲突并支持换版重写',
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

onMounted(() => {
  if (isAuthenticated()) router.replace('/workbench')
})
</script>

<template>
  <div class="flex min-h-screen flex-col bg-paper text-ink">
    <!-- 吸顶半透明顶栏 -->
    <header class="sticky top-0 z-[var(--z-sticky)] h-14 border-b border-mist-line/70 bg-paper/90 backdrop-blur-sm">
      <div class="mx-auto flex h-full w-full max-w-6xl items-center justify-between gap-3 px-4 sm:px-6">
        <RouterLink
          to="/"
          aria-label="灵墨 首页"
          class="flex shrink-0 items-center gap-2 rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          <span
            class="flex size-7 items-center justify-center rounded-sm bg-ink-indigo font-book text-body-sm font-bold text-paper-surface"
            aria-hidden="true"
          >
            墨
          </span>
          <span class="font-book text-body-lg font-semibold tracking-wide text-ink">灵墨</span>
        </RouterLink>

        <nav class="hidden items-center gap-6 md:flex" aria-label="页面导航">
          <a
            href="#stage"
            class="rounded-sm text-body-sm font-medium text-ink-secondary transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          >
            创作舞台
          </a>
          <a
            href="#compare"
            class="rounded-sm text-body-sm font-medium text-ink-secondary transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          >
            为什么选灵墨
          </a>
          <RouterLink
            to="/discover"
            class="rounded-sm text-body-sm font-medium text-ink-secondary transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          >
            逛逛书城
          </RouterLink>
        </nav>

        <div class="flex shrink-0 items-center gap-1.5 sm:gap-2">
          <DropdownMenu v-model:open="themeMenuOpen">
            <template #trigger>
              <button
                type="button"
                data-theme-trigger
                aria-label="切换主题"
                :title="`切换主题 · 当前：${activeThemeMeta.label}`"
                class="inline-flex size-9 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper-surface hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              >
                <component :is="themeIcons[theme]" class="size-4" aria-hidden="true" />
              </button>
            </template>
            <DropdownItem
              v-for="item in APP_THEMES"
              :key="item.value"
              :data-theme-option="item.value"
              :aria-checked="theme === item.value"
              @select="setTheme(item.value)"
            >
              <component :is="themeIcons[item.value]" class="size-3.5 shrink-0 text-ink-secondary" aria-hidden="true" />
              <span class="flex-1">
                <span class="font-medium">{{ item.label }}</span>
                <span class="ml-1.5 text-caption text-ink-tertiary">{{ item.desc }}</span>
              </span>
              <Check v-if="theme === item.value" class="size-3.5 shrink-0 text-ink-indigo" aria-hidden="true" />
            </DropdownItem>
          </DropdownMenu>

          <RouterLink to="/login">
            <Button variant="ghost" size="sm">登录</Button>
          </RouterLink>
          <RouterLink to="/register">
            <Button size="sm">开始创作</Button>
          </RouterLink>
        </div>
      </div>
    </header>

    <main class="flex-1">
      <!-- 宽幅编辑风 Hero -->
      <section class="mx-auto w-full max-w-6xl px-4 pb-10 pt-12 text-center sm:px-6 sm:pb-14 sm:pt-20">
        <p class="inline-flex items-center gap-2 rounded-full border border-mist-line bg-paper-surface px-3.5 py-1 text-caption font-medium text-ink-secondary shadow-card">
          <span class="size-1.5 rounded-full bg-cinnabar" aria-hidden="true" />
          多智能体共笔 · 世界观台账 · 纸边朱批
        </p>

        <h1 class="mx-auto mt-6 max-w-4xl font-book text-[32px] font-bold leading-[1.18] tracking-tight text-ink sm:text-[44px] lg:text-[52px]">
          落一笔，成一章。
          <br class="hidden sm:block" />
          让多智能体陪你<span class="inline-block rounded-sm bg-cinnabar-wash px-1.5 pb-0.5 text-ink underline decoration-cinnabar decoration-2 underline-offset-[6px]">把长篇写到底</span>
        </h1>

        <p class="mx-auto mt-5 max-w-2xl text-body-lg leading-relaxed text-ink-secondary">
          从一句简介、整书规划到逐章审校，改动以朱批落在稿边，跨章冲突与设定出入由台账实时守住。
        </p>

        <div class="mt-8 flex flex-col items-center justify-center gap-3 sm:flex-row sm:gap-4">
          <RouterLink to="/register">
            <Button size="lg">
              <Feather class="size-4" aria-hidden="true" />
              免费开始创作
            </Button>
          </RouterLink>
          <RouterLink to="/discover">
            <Button variant="outline" size="lg">
              <Compass class="size-4" aria-hidden="true" />
              先逛逛作品
            </Button>
          </RouterLink>
        </div>
      </section>

      <!-- 四幕交互式创作舞台 -->
      <div class="mx-auto w-full max-w-6xl px-4 pb-16 sm:px-6 sm:pb-24">
        <WelcomeShowcaseStage id="stage" class="scroll-mt-20" />
      </div>

      <!-- 双列对比矩阵 -->
      <section id="compare" data-comparison-matrix class="mx-auto w-full max-w-6xl scroll-mt-20 px-4 pb-20 sm:px-6 sm:pb-28">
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
    </main>

    <!-- 极简页脚 -->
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

        <nav class="flex items-center gap-5 text-body-sm text-ink-secondary" aria-label="页脚导航">
          <RouterLink to="/discover" class="transition-colors hover:text-ink">发现</RouterLink>
          <RouterLink to="/ranking" class="transition-colors hover:text-ink">排行</RouterLink>
          <RouterLink to="/login" class="transition-colors hover:text-ink">登录</RouterLink>
          <RouterLink to="/register" class="font-medium text-ink-indigo transition-colors hover:text-ink">注册</RouterLink>
        </nav>
      </div>
    </footer>
  </div>
</template>
