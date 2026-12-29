<script setup lang="ts">
/**
 * 换版重写原位弹窗：基于 @/components/ui Dialog 承载，展示影响范围与依赖证据，
 * 支持快捷理由芯片追加；reason 必填后方可确认重写，取消或提交成功后自动关闭。
 */
import { computed } from 'vue'
import { Button, Dialog, Textarea } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'

const QUICK_REASONS = ['修复连续性冲突', '加快冲突节奏', '强化人物动机', '修正时间线'] as const

const store = useWholeBook()
const { rewrite, runBusy } = store

const isOpen = computed(() => Boolean(rewrite.chapterKey))
const isRetrying = computed(() => runBusy.value === 'retrying')
const dialogTitle = computed(() => `换版重写第 ${rewrite.ordinal} 章`)
const canConfirm = computed(() => Boolean(rewrite.loaded && rewrite.reason.trim()) && !isRetrying.value)

function onOpenChange(open: boolean) {
  if (!open && !isRetrying.value) store.cancelRewrite()
}

function appendQuickReason(chip: string) {
  const current = rewrite.reason.trim()
  if (!current) {
    rewrite.reason = chip
    return
  }
  if (current.includes(chip)) return
  rewrite.reason = `${current}；${chip}`
}

function confirmRewriteClick() {
  if (!canConfirm.value) return
  void store.confirmRewrite()
}
</script>

<template>
  <Dialog
    :open="isOpen"
    :title="dialogTitle"
    description="填写重写方向与修改要求，确认后将基于新要求重新生成本章候选稿。"
    width="md"
    content-class="max-h-[85vh] overflow-y-auto"
    @update:open="onOpenChange"
  >
    <div class="space-y-3" data-rewrite-dialog>
      <p v-if="!rewrite.loaded" class="text-xs leading-5 text-ink-tertiary">
        正在评估重写影响范围…
      </p>
      <div
        v-else
        class="rounded-md border border-mist-line bg-paper px-3 py-2.5 text-xs leading-5 text-ink-secondary"
      >
        <p>重写将作废之后的 {{ rewrite.laterCount }} 个候选章节卡，后章基于新稿重新生成。</p>
        <ul
          v-if="rewrite.evidence.length"
          class="mt-1.5 space-y-0.5 text-caption leading-4 text-ink-secondary"
          data-rewrite-evidence
        >
          <li v-for="item in rewrite.evidence" :key="`${item.ordinal}-${item.reason}`">
            第 {{ item.ordinal }} 章：{{ item.reason }}
          </li>
        </ul>
        <p v-else-if="rewrite.conservative" class="mt-1 text-caption text-ink-tertiary">
          暂无依赖证据，按保守范围失效。
        </p>
      </div>

      <div class="space-y-1.5">
        <p class="text-caption font-medium text-ink-secondary">快捷理由（点击追加）</p>
        <div class="flex flex-wrap gap-1.5">
          <button
            v-for="chip in QUICK_REASONS"
            :key="chip"
            type="button"
            class="rounded-full border border-mist-line bg-paper px-2.5 py-1 text-caption text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:bg-paper-surface hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :data-rewrite-chip="chip"
            @click="appendQuickReason(chip)"
          >
            {{ chip }}
          </button>
        </div>
      </div>

      <div class="space-y-1.5">
        <label class="block text-caption font-medium text-ink-secondary" for="rewrite-reason-input">
          重写方向与反馈
        </label>
        <Textarea
          id="rewrite-reason-input"
          v-model="rewrite.reason"
          :rows="3"
          placeholder="重写方向与反馈（如：节奏太拖，直接从冲突爆发写起）"
          data-rewrite-reason
        />
      </div>
    </div>

    <template #footer>
      <Button
        variant="ghost"
        size="sm"
        :disabled="isRetrying"
        data-rewrite-cancel
        @click="store.cancelRewrite()"
      >
        取消
      </Button>
      <Button
        variant="default"
        size="sm"
        :disabled="!canConfirm"
        :loading="isRetrying"
        data-rewrite-confirm
        @click="confirmRewriteClick"
      >
        确认重写
      </Button>
    </template>
  </Dialog>
</template>
