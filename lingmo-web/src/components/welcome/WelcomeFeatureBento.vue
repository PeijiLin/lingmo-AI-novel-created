<script setup lang="ts">
/**
 * 落地页核心能力 Bento 墙与三步上手旅程（纸墨 2.0）。
 * 5 张非对称能力卡片（lg:grid-cols-6，2 大 + 3 小）+ 01/02/03 编号旅程带，
 * 全部附带 data-reveal 与错峰 --reveal-delay；零硬编码色值、零未授权朱砂主按钮。
 */
import type { Component } from 'vue'
import {
  AlertTriangle,
  ArrowRight,
  BookMarked,
  Check,
  Database,
  FilePenLine,
  LayoutDashboard,
  Sparkles,
  Workflow,
} from 'lucide-vue-next'
import { Badge } from '@/components/ui'
import { cn } from '@/utils/cn'

type BentoCardId = 'cockpit' | 'pipeline' | 'notes' | 'canon' | 'publish'

interface BentoCardMeta {
  id: BentoCardId
  title: string
  subtitle: string
  desc: string
  spanClass: string
  icon: Component
  badge: string
}

interface OnboardingStep {
  order: string
  title: string
  desc: string
}

const BENTO_CARDS: ReadonlyArray<BentoCardMeta> = [
  {
    id: 'cockpit',
    title: '整书全景驾驶舱',
    subtitle: '全局视角 · 分层推进',
    desc: '打通分卷规划、依赖台账与卷级审校，在一张矩阵里盯住全书进度与跨章冲突。',
    spanClass: 'md:col-span-1 lg:col-span-3',
    icon: LayoutDashboard,
    badge: 'L1 / L3 / L5',
  },
  {
    id: 'pipeline',
    title: '多智能体四档流水线',
    subtitle: '按需调度 · 成本透明',
    desc: '从灵感速记到并行双稿择优四档切换，流式落笔并留存阶段产物与重写记录。',
    spanClass: 'md:col-span-1 lg:col-span-3',
    icon: Workflow,
    badge: '4 档拓扑',
  },
  {
    id: 'notes',
    title: '非破坏性纸边朱批',
    subtitle: '控制权在作者',
    desc: '原句与建议并排对照，拒绝静默覆盖正文，点击采纳才真正落笔入稿。',
    spanClass: 'md:col-span-1 lg:col-span-2',
    icon: FilePenLine,
    badge: '逐句可控',
  },
  {
    id: 'canon',
    title: '世界观台账与 Wiki RAG',
    subtitle: '设定可溯源',
    desc: '别名实体定位配合向量检索回退，人物属性与伏笔台账实时校验前后出入。',
    spanClass: 'md:col-span-1 lg:col-span-2',
    icon: Database,
    badge: '可回溯',
  },
  {
    id: 'publish',
    title: '创作到连载一站闭环',
    subtitle: '成稿直达读者',
    desc: '定稿版本直接对接章节发布、发现页、排行榜与读者个人书架。',
    spanClass: 'md:col-span-2 lg:col-span-2',
    icon: BookMarked,
    badge: '端到端',
  },
]

const ONBOARDING_STEPS: ReadonlyArray<OnboardingStep> = [
  {
    order: '01',
    title: '定意图与分卷',
    desc: '建书并确立题材方向、卷纲目标与核心人物设定基准。',
  },
  {
    order: '02',
    title: '驾驶舱共笔与排障',
    desc: '按章切换四档流水线，借助纸边朱批与规则台账消除跨章冲突。',
  },
  {
    order: '03',
    title: '采纳成章并发布',
    desc: '审校通过后采纳定稿版本，一键发布至连载发现页与读者书架。',
  },
]
</script>

<template>
  <section
    data-feature-bento
    aria-labelledby="feature-bento-title"
    class="space-y-6"
  >
    <!-- 区域标题 -->
    <div class="flex flex-col gap-2 sm:flex-row sm:items-end sm:justify-between">
      <div>
        <p class="inline-flex items-center gap-1.5 text-caption font-medium text-ink-indigo">
          <Sparkles class="size-3.5 shrink-0" aria-hidden="true" />
          <span>核心能力矩阵</span>
        </p>
        <h2
          id="feature-bento-title"
          class="mt-1 font-book text-title font-semibold text-ink sm:text-h2"
        >
          为长篇连载打磨的五块基石
        </h2>
      </div>
      <p class="text-body-sm text-ink-secondary sm:text-right">
        不堆砌喧宾夺主的面板，只保留真正影响成稿质量与节奏的能力。
      </p>
    </div>

    <!-- 5 张非对称 Bento 能力卡（lg: 2 大 + 3 小） -->
    <div class="grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-6">
      <article
        v-for="(card, index) in BENTO_CARDS"
        :key="card.id"
        data-bento-card
        data-reveal
        :style="{ '--reveal-delay': `${index * 60}ms` }"
        :class="cn(
          'flex flex-col rounded-lg border border-mist-line bg-paper-surface p-5 shadow-card',
          'transition-all duration-200 hover:-translate-y-0.5 hover:border-ink-indigo/35 hover:shadow-card-hover',
          card.spanClass,
        )"
      >
        <div class="flex items-start justify-between gap-2">
          <span
            class="flex size-9 shrink-0 items-center justify-center rounded-md border border-mist-line bg-paper text-ink-indigo"
            aria-hidden="true"
          >
            <component :is="card.icon" class="size-4" />
          </span>
          <Badge variant="outline" size="sm">{{ card.badge }}</Badge>
        </div>

        <h3 class="mt-4 font-book text-title font-semibold text-ink">
          {{ card.title }}
        </h3>
        <p class="mt-0.5 text-caption font-medium text-ink-indigo">
          {{ card.subtitle }}
        </p>
        <p class="mt-2 text-body-sm leading-relaxed text-ink-secondary">
          {{ card.desc }}
        </p>

        <!-- 卡片底部示意微景观 -->
        <div
          v-if="card.id === 'cockpit'"
          class="mt-auto pt-4"
        >
          <div class="space-y-2.5 rounded-md border border-mist-line bg-paper p-3">
            <div class="grid grid-cols-3 gap-2">
              <div class="rounded-sm border border-mist-line bg-paper-surface px-2.5 py-2">
                <p class="text-caption text-ink-tertiary">卷纲</p>
                <p class="text-body-sm font-semibold tabular-nums text-ink">L1</p>
              </div>
              <div class="rounded-sm border border-mist-line bg-paper-surface px-2.5 py-2">
                <p class="text-caption text-ink-tertiary">依赖</p>
                <p class="text-body-sm font-semibold tabular-nums text-ink">L3</p>
              </div>
              <div class="rounded-sm border border-mist-line bg-paper-surface px-2.5 py-2">
                <p class="text-caption text-ink-tertiary">卷审</p>
                <p class="text-body-sm font-semibold tabular-nums text-ink">L5</p>
              </div>
            </div>
            <div class="flex flex-wrap items-center gap-1.5">
              <span class="inline-flex items-center gap-1 rounded-sm bg-success-wash px-1.5 py-0.5 text-caption font-medium text-success">
                <Check class="size-3" aria-hidden="true" />
                <span>已定稿</span>
              </span>
              <span class="inline-flex items-center gap-1 rounded-sm bg-ink-indigo/10 px-1.5 py-0.5 text-caption font-medium text-ink-indigo">
                <span class="size-1.5 rounded-full bg-ink-indigo" aria-hidden="true" />
                <span>执笔中</span>
              </span>
              <span class="inline-flex items-center gap-1 rounded-sm bg-warning-wash px-1.5 py-0.5 text-caption font-medium text-warning">
                <span>待复核</span>
              </span>
              <span class="inline-flex items-center gap-1 rounded-sm border border-cinnabar-line bg-cinnabar-wash px-1.5 py-0.5 text-caption font-medium text-cinnabar">
                <AlertTriangle class="size-3" aria-hidden="true" />
                <span>冲突拦截</span>
              </span>
            </div>
          </div>
        </div>

        <div
          v-else-if="card.id === 'pipeline'"
          class="mt-auto pt-4"
        >
          <div class="space-y-2.5 rounded-md border border-mist-line bg-paper p-3">
            <div class="flex flex-wrap items-center gap-1.5">
              <Badge variant="mist" size="sm">FAST</Badge>
              <Badge variant="outline" size="sm">STANDARD</Badge>
              <Badge variant="default" size="sm">REFINED</Badge>
              <Badge variant="warning" size="sm">PRECISE</Badge>
            </div>
            <div class="rounded-sm border border-mist-line bg-paper-surface px-3 py-2">
              <div class="flex items-center justify-between gap-2 text-caption">
                <span class="font-medium text-ink">流式输出预览</span>
                <span class="text-ink-tertiary">实时留档</span>
              </div>
              <p class="mt-1.5 flex items-center gap-1 text-caption text-ink-secondary">
                <span class="truncate">雨滴敲在旧邮局铜牌上，信封里的无落款船票微微卷边……</span>
                <span
                  class="motion-caret-blink inline-block h-3.5 w-0.5 shrink-0 bg-ink-indigo"
                  aria-hidden="true"
                />
              </p>
            </div>
          </div>
        </div>

        <div
          v-else-if="card.id === 'notes'"
          class="mt-auto pt-4"
        >
          <div class="space-y-1.5 rounded-md border border-mist-line bg-paper p-2.5 text-caption">
            <p class="truncate text-ink-tertiary line-through">他沉默地把信塞进口袋</p>
            <p class="rounded-sm border border-cinnabar-line bg-cinnabar-wash px-2 py-1 text-cinnabar">
              朱批建议：补一笔停顿细节，待作者采纳
            </p>
          </div>
        </div>

        <div
          v-else-if="card.id === 'canon'"
          class="mt-auto pt-4"
        >
          <div class="flex flex-wrap items-center gap-1.5 rounded-md border border-mist-line bg-paper p-2.5">
            <Badge variant="default" size="sm" class="tabular-nums">[wiki:12]</Badge>
            <Badge variant="outline" size="sm">别名定位</Badge>
            <Badge variant="success" size="sm">规则校验</Badge>
          </div>
        </div>

        <div
          v-else-if="card.id === 'publish'"
          class="mt-auto pt-4"
        >
          <div class="flex flex-wrap items-center gap-1.5 rounded-md border border-mist-line bg-paper p-2.5 text-caption font-medium text-ink-secondary">
            <span>草稿</span>
            <ArrowRight class="size-3 shrink-0 text-ink-tertiary" aria-hidden="true" />
            <span>审校</span>
            <ArrowRight class="size-3 shrink-0 text-ink-tertiary" aria-hidden="true" />
            <span class="text-ink-indigo">发布</span>
            <ArrowRight class="size-3 shrink-0 text-ink-tertiary" aria-hidden="true" />
            <span>书架</span>
          </div>
        </div>
      </article>
    </div>

    <!-- 01 / 02 / 03 三步上手旅程带 -->
    <div
      data-onboarding-steps
      aria-label="三步开启长篇共笔"
      class="grid grid-cols-1 gap-3 md:grid-cols-3 md:gap-4"
    >
      <div
        v-for="(step, index) in ONBOARDING_STEPS"
        :key="step.order"
        data-reveal
        :style="{ '--reveal-delay': `${(index + 5) * 50}ms` }"
        class="relative flex items-start gap-3 rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card"
      >
        <span class="shrink-0 font-book text-h2 font-semibold leading-none tabular-nums text-ink-indigo/80">
          {{ step.order }}
        </span>
        <div class="min-w-0 flex-1">
          <div class="flex items-center justify-between gap-2">
            <h3 class="text-body-sm font-semibold text-ink">{{ step.title }}</h3>
            <ArrowRight
              v-if="index < ONBOARDING_STEPS.length - 1"
              class="hidden size-4 shrink-0 text-ink-tertiary md:inline-block"
              aria-hidden="true"
            />
          </div>
          <p class="mt-1 text-caption leading-relaxed text-ink-secondary">
            {{ step.desc }}
          </p>
        </div>
      </div>
    </div>
  </section>
</template>
