<script setup lang="ts">
/**
 * 换版重写面板：展示影响范围与依赖证据，reason 必填后确认重写。
 * 状态与请求全部来自页面级 useWholeBook store。
 */
import { computed } from 'vue'
import { Button, Textarea } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'

const store = useWholeBook()
const { rewrite, runBusy } = store
const isRetrying = computed(() => runBusy.value === 'retrying')

function confirmRewriteClick() {
  void store.confirmRewrite()
}
</script>

<template>
  <div
    v-if="rewrite.chapterKey"
    class="rounded-lg border border-cinnabar-line bg-cinnabar-wash/50 p-3"
    data-rewrite-dialog
  >
    <h4 class="text-xs font-semibold text-ink">换版重写第 {{ rewrite.ordinal }} 章</h4>
    <p v-if="rewrite.loaded" class="mt-1 text-xs leading-5 text-ink-secondary">
      重写将作废之后的 {{ rewrite.laterCount }} 个候选章节卡，后章基于新稿重新生成。
    </p>
    <ul v-if="rewrite.evidence.length" class="mt-1 space-y-0.5 text-caption leading-4 text-ink-secondary" data-rewrite-evidence>
      <li v-for="item in rewrite.evidence" :key="`${item.ordinal}-${item.reason}`">
        第 {{ item.ordinal }} 章：{{ item.reason }}
      </li>
    </ul>
    <p v-else-if="rewrite.loaded && rewrite.conservative" class="mt-1 text-caption text-ink-tertiary">
      暂无依赖证据，按保守范围失效。
    </p>
    <Textarea
      v-model="rewrite.reason"
      class="mt-2"
      :rows="2"
      placeholder="重写方向与反馈（如：节奏太拖，直接从冲突爆发写起）"
      data-rewrite-reason
    />
    <div class="mt-2 flex justify-end gap-2">
      <Button variant="ghost" size="sm" @click="store.cancelRewrite()">取消</Button>
      <Button
        variant="outline"
        size="sm"
        :disabled="!rewrite.reason.trim()"
        :loading="isRetrying"
        data-rewrite-confirm
        @click="confirmRewriteClick"
      >
        确认重写
      </Button>
    </div>
  </div>
</template>
