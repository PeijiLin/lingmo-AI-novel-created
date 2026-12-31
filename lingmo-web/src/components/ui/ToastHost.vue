<script setup lang="ts">
import { Check, AlertCircle, AlertTriangle, Info, X } from 'lucide-vue-next'
import { useToast } from '@/composables/useToast'
import { cn } from '@/utils/cn'

const { toasts, dismiss } = useToast()

const variantIcon = {
  default: Info,
  success: Check,
  error: AlertCircle,
  warning: AlertTriangle,
} as const

const variantClass = {
  default: 'text-ink-secondary',
  success: 'text-ink-indigo',
  error: 'text-cinnabar',
  warning: 'text-cinnabar',
} as const
</script>

<template>
  <Teleport to="body">
    <div class="pointer-events-none fixed top-[72px] left-1/2 z-[var(--z-toast)] flex w-full max-w-sm -translate-x-1/2 flex-col gap-2 px-4">
      <TransitionGroup
        enter-active-class="transition-all duration-200 ease-[var(--ease-paper)]"
        enter-from-class="-translate-y-2 opacity-0"
        leave-active-class="transition-all duration-150 ease-[var(--ease-paper)]"
        leave-to-class="opacity-0"
      >
        <div
          v-for="item in toasts"
          :key="item.id"
          :role="item.variant === 'error' ? 'alert' : 'status'"
          :data-toast-variant="item.variant"
          :class="cn(
            'pointer-events-auto flex items-start gap-2.5 rounded-md border border-mist-line bg-paper-surface px-3.5 py-2.5 shadow-overlay',
          )"
        >
          <component
            v-if="item.variant === 'default'"
            :is="variantIcon[item.variant]"
            :class="cn('mt-0.5 size-4 shrink-0', variantClass[item.variant])"
          />
          <span v-else-if="item.variant === 'success'" data-seal class="toast-seal motion-seal" aria-hidden="true">印</span>
          <span v-else-if="item.variant === 'error'" data-ink-dot class="toast-ink-dot" aria-hidden="true" />
          <span v-else data-dry-brush class="toast-dry-brush" aria-hidden="true" />
          <div class="min-w-0 flex-1">
            <p class="text-sm leading-snug font-medium text-ink">{{ item.title }}</p>
            <p v-if="item.description" class="mt-0.5 text-xs leading-relaxed text-ink-secondary">{{ item.description }}</p>
          </div>
          <button
            v-if="item.action"
            type="button"
            data-toast-action
            class="shrink-0 rounded-sm px-2 py-1 text-caption font-medium text-ink-indigo transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            @click="dismiss(item.id); item.action.onClick()"
          >
            {{ item.action.label }}
          </button>
          <button
            type="button"
            class="shrink-0 rounded-sm p-0.5 text-ink-tertiary transition-colors hover:text-ink"
            aria-label="关闭提示"
            @click="dismiss(item.id)"
          >
            <X class="size-3.5" />
          </button>
        </div>
      </TransitionGroup>
    </div>
  </Teleport>
</template>

<style scoped>
/* 成功=小印章，失败=墨点，警告=干笔；不用彩色图标 */
.toast-seal {
  display: inline-flex;
  width: 18px;
  height: 18px;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
  margin-top: 1px;
  border: 1px solid var(--cinnabar);
  border-radius: 2px;
  color: var(--cinnabar);
  font-family: var(--font-book);
  font-size: 10px;
  font-weight: 700;
  transform: rotate(-8deg);
}

.toast-ink-dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  flex-shrink: 0;
  margin: 5px 4px 0;
  border-radius: 9999px;
  background: var(--ink-indigo);
  box-shadow: 0 0 0 3px rgba(46, 64, 84, 0.08);
}

.toast-dry-brush {
  display: inline-block;
  width: 14px;
  height: 12px;
  flex-shrink: 0;
  margin-top: 4px;
  border-top: 2px dashed var(--cinnabar);
  border-bottom: 1px solid var(--cinnabar-line);
  transform: rotate(-18deg);
}
</style>
