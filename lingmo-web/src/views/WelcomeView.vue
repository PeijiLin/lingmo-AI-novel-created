<script setup lang="ts">
/**
 * 落地页（纸墨 2.0）：单栏价值主张 + 三条用户收益 + 单一主按钮「开始创作」
 * + 文字链「先逛逛」，以 CSS 绘制的稿纸样张作为产品画面；不出现内部术语。
 */
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { Feather, PenLine, Sparkles, Library } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import { isAuthenticated } from '@/utils/token'

const router = useRouter()

const benefits = [
  {
    icon: PenLine,
    title: '落笔成章',
    description: '从一句简介到整本规划，AI 陪你拆章、续写、收束。',
  },
  {
    icon: Sparkles,
    title: '朱批旁注',
    description: '修改建议像稿边朱批，采纳才落笔，决定权始终在你。',
  },
  {
    icon: Library,
    title: '成书上架',
    description: '作品陈列于书架与发现页，被阅读，也被看见。',
  },
]

onMounted(() => {
  if (isAuthenticated()) router.replace('/workbench')
})
</script>

<template>
  <div class="relative flex min-h-screen flex-col items-center justify-center overflow-hidden bg-paper px-6 py-16">
    <!-- 纸面底纹：淡淡的稿线 -->
    <div class="pointer-events-none absolute inset-0 opacity-[0.05]" aria-hidden="true">
      <div v-for="i in 24" :key="i" class="mx-auto h-px w-full max-w-3xl bg-ink" :style="{ marginTop: `${i * 32}px` }" />
    </div>

    <main class="relative z-10 flex w-full max-w-2xl flex-col items-center text-center">
      <span class="flex size-14 items-center justify-center rounded-lg bg-ink-indigo font-book text-2xl font-bold text-paper-surface shadow-card" aria-hidden="true">墨</span>
      <h1 class="mt-6 font-book text-display font-semibold tracking-wide text-ink">灵墨</h1>
      <p class="mt-3 max-w-xl font-kai text-title leading-relaxed text-ink-secondary">
        落一笔，成一章。让 AI 做你的共笔，把心里的故事写成书。
      </p>

      <ul class="mt-8 grid w-full gap-3 text-left sm:grid-cols-3">
        <li
          v-for="benefit in benefits"
          :key="benefit.title"
          class="rounded-lg border border-mist-line bg-paper-surface px-4 py-4 shadow-card"
        >
          <component :is="benefit.icon" class="size-4 text-ink-indigo" aria-hidden="true" />
          <p class="mt-2 text-body font-medium text-ink">{{ benefit.title }}</p>
          <p class="mt-1 text-caption leading-relaxed text-ink-secondary">{{ benefit.description }}</p>
        </li>
      </ul>

      <!-- 稿纸样张：纯 CSS 绘制的创作台画面 -->
      <div class="mt-10 w-full max-w-xl" aria-hidden="true">
        <div class="relative overflow-hidden rounded-lg border border-mist-line bg-paper-surface px-5 py-4 text-left shadow-card sm:px-7 sm:py-5">
          <div class="flex items-center justify-between border-b border-mist-line pb-2">
            <span class="font-book text-body-sm font-semibold text-ink">第一章 · 雨夜来信</span>
            <span class="rounded-sm bg-success-wash px-1.5 py-0.5 text-caption text-success">已保存</span>
          </div>
          <div class="relative mt-3 space-y-2 pl-4 font-read text-caption leading-relaxed text-ink-secondary">
            <span class="absolute inset-y-0 left-0 w-px bg-cinnabar/30" />
            <p>雨敲在旧邮筒上，像有人在远处轻轻叩门。</p>
            <p class="text-ink">她拆开信封，里面只有一张没有落款的船票。</p>
            <p class="relative rounded-sm bg-cinnabar-wash px-2 py-1 text-cinnabar">
              <span class="absolute -left-4 top-1.5 size-1.5 rounded-full bg-cinnabar" />
              朱批：这里可以补一句邮戳上的日期，埋下时间线的伏笔。
            </p>
          </div>
        </div>
      </div>

      <div class="mt-8 flex flex-col items-center gap-3 sm:flex-row sm:gap-5">
        <RouterLink to="/register">
          <Button size="lg"><Feather class="size-4" />开始创作</Button>
        </RouterLink>
        <RouterLink
          to="/discover"
          class="rounded-sm text-body text-ink-indigo underline-offset-4 transition-colors hover:text-ink hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          先逛逛
        </RouterLink>
      </div>

      <p class="mt-8 text-caption text-ink-tertiary">
        已有账号？
        <RouterLink to="/login" class="text-ink-indigo underline-offset-4 hover:text-ink hover:underline">去登录</RouterLink>
      </p>
    </main>
  </div>
</template>
