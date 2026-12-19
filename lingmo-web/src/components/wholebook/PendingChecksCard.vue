<script setup lang="ts">
/**
 * 待裁定连续性问题汇总：跨章收集未通过判定，一次批量放行（误报裁定）。
 * 数据与动作来自页面级 useWholeBook store。
 */
import { Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'

const store = useWholeBook()
const { pendingChecks, scanning, scanned, batchBusy, confirmBatch } = store
</script>

<template>
  <section class="rounded-md border border-mist-line bg-paper-surface/60 p-2.5" aria-label="待裁定连续性问题" data-pending-checks>
    <div class="flex items-center justify-between gap-2">
      <span class="text-xs text-ink-secondary">待裁定连续性问题</span>
      <Button variant="ghost" size="sm" :loading="scanning" data-scan-issues @click="store.scanIssues()">
        汇总待裁定
      </Button>
    </div>
    <ul v-if="pendingChecks.length" class="mt-1 space-y-1">
      <li
        v-for="check in pendingChecks"
        :key="check.chapterKey + check.checkId"
        class="text-caption leading-5 text-cinnabar"
        :data-pending-check="check.checkId"
      >
        第 {{ check.chapterOrdinal }} 章 · {{ check.description || check.kind }}（{{ check.verdict }}）
        {{ check.reason ? `：${check.reason}` : '' }}
      </li>
      <li class="pt-1">
        <Button variant="ghost" size="sm" :loading="batchBusy" data-batch-adjudicate @click="store.adjudicateAll()">
          {{ confirmBatch ? `确认全部放行（${pendingChecks.length} 项）` : '全部按误报放行' }}
        </Button>
      </li>
    </ul>
    <p v-else-if="scanned" class="mt-1 text-caption text-ink-tertiary">没有待裁定项。</p>
  </section>
</template>
