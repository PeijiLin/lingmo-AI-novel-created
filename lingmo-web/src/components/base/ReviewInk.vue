<script setup lang="ts">
/** 六维墨评：横条按 0-5 分洇墨，低于阈值的维度点朱砂；只展示，不做跨稿绝对分比较。 */
import { computed } from 'vue'
import { REVIEW_DIMENSIONS, type ReviewDigest } from '@/api/types'

const props = withDefaults(defineProps<{ digest?: ReviewDigest | null }>(), { digest: null })

const lowSet = computed(() => new Set(props.digest?.lowDimensions ?? []))
const scoreOf = (code: string) => props.digest?.scores?.[code] ?? 0
const widthOf = (code: string) => `${(scoreOf(code) / 5) * 100}%`
</script>

<template>
  <div data-review-ink class="rounded-md border border-mist-line bg-paper-surface px-3 py-2.5">
    <div class="flex items-baseline gap-2">
      <h4 class="font-book text-xs font-semibold text-ink">墨评 · 六维</h4>
      <span v-if="digest?.overallScore != null" class="text-caption text-ink-secondary">
        总评 {{ digest.overallScore }} / 10
      </span>
      <span v-if="digest?.readOnScore != null" class="text-caption text-ink-tertiary">
        续读 {{ digest.readOnScore }}
      </span>
      <span v-if="digest?.scores && Object.keys(digest.scores).length" class="ml-auto text-caption text-ink-tertiary">六维 0 — 5</span>
    </div>

    <template v-if="digest?.scores && Object.keys(digest.scores).length">
      <ul class="mt-2 space-y-1.5">
        <li
          v-for="dimension in REVIEW_DIMENSIONS"
          :key="dimension.code"
          data-dimension
          :data-dimension-code="dimension.code"
          :data-score="scoreOf(dimension.code)"
          :data-low="lowSet.has(dimension.code) ? 'true' : undefined"
          class="grid grid-cols-[4.5rem_1fr_1.25rem] items-center gap-2"
        >
          <span class="truncate text-caption text-ink-secondary">{{ dimension.label }}</span>
          <span class="relative h-1.5 overflow-hidden rounded-full bg-mist-line/60">
            <span
              class="absolute inset-y-0 left-0 rounded-full transition-[width] duration-300 ease-[var(--ease-ink)]"
              :class="lowSet.has(dimension.code) ? 'bg-cinnabar/70' : 'bg-ink-indigo/70'"
              :style="{ width: widthOf(dimension.code) }"
            />
          </span>
          <span
            v-if="lowSet.has(dimension.code)"
            data-low
            class="font-book text-caption text-cinnabar"
            :title="`${dimension.label}低于阈值`"
          >朱</span>
          <span v-else class="text-right text-caption text-ink-tertiary">{{ scoreOf(dimension.code) }}</span>
        </li>
      </ul>
      <p v-if="digest?.summary" class="mt-2 text-caption leading-4 text-ink-secondary">
        {{ digest.summary }}
      </p>
      <ul v-if="digest?.issues?.length" class="mt-1.5 space-y-1">
        <li
          v-for="(issue, i) in digest.issues.slice(0, 4)"
          :key="i"
          class="flex gap-1.5 text-caption leading-4 text-ink-secondary"
        >
          <span class="shrink-0 font-medium text-cinnabar">{{ issue.severity ?? '注意' }}</span>
          <span class="line-clamp-2">{{ issue.problem ?? issue.type ?? '待复核' }}</span>
        </li>
      </ul>
    </template>
    <p v-else-if="digest?.overallScore != null" class="mt-2 text-caption text-ink-tertiary">
      本次审校降级：仅返回总评，六维明细暂缺。
    </p>
    <p v-else class="mt-2 text-caption text-ink-tertiary">等待审校，六维分数会在朱批落定时洇出。</p>
  </div>
</template>
