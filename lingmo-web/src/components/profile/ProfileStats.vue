<script setup lang="ts">
import { Coins, Feather, Library } from 'lucide-vue-next'
import { Card } from '@/components/ui'

defineProps<{
  worksCount: number
  readingCount: number
  balance: number
  firstBookId: number | null
}>()
</script>

<template>
  <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
    <RouterLink to="/workbench" class="rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40">
      <Card class="h-full transition-shadow duration-200 ease-[var(--ease-paper)] hover:shadow-card-hover">
        <div class="flex items-center gap-3">
          <span class="flex size-9 shrink-0 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo">
            <Feather class="size-4" />
          </span>
          <div class="min-w-0">
            <p class="font-book text-lg font-semibold leading-tight text-ink">{{ worksCount }}</p>
            <p class="mt-0.5 text-caption text-ink-tertiary">我的作品</p>
          </div>
        </div>
      </Card>
    </RouterLink>
    <RouterLink to="/bookshelf" class="rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40">
      <Card class="h-full transition-shadow duration-200 ease-[var(--ease-paper)] hover:shadow-card-hover">
        <div class="flex items-center gap-3">
          <span class="flex size-9 shrink-0 items-center justify-center rounded-md bg-cinnabar-wash text-cinnabar">
            <Library class="size-4" />
          </span>
          <div class="min-w-0">
            <p class="font-book text-lg font-semibold leading-tight text-ink">{{ readingCount }}</p>
            <p class="mt-0.5 text-caption text-ink-tertiary">在读之书</p>
          </div>
        </div>
      </Card>
    </RouterLink>
    <Card class="h-full">
      <div class="flex items-center gap-3">
        <span class="flex size-9 shrink-0 items-center justify-center rounded-md bg-paper text-ink-secondary">
          <Coins class="size-4" />
        </span>
        <div class="min-w-0">
          <p class="font-book text-lg font-semibold leading-tight text-ink">
            {{ balance.toLocaleString() }}
          </p>
          <p class="mt-0.5 text-caption text-ink-tertiary">账户余额</p>
          <p class="mt-0.5 text-caption leading-tight text-ink-tertiary">
            充值未开放 ·
            <RouterLink
              v-if="firstBookId"
              :to="`/governance/${firstBookId}`"
              class="underline decoration-mist underline-offset-2 transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            >查看成本账本</RouterLink>
            <span v-else>创作后可见 AI 消耗</span>
          </p>
        </div>
      </div>
    </Card>
  </div>
</template>
