<script setup lang="ts">
/**
 * 章节创作台 · 采用/发布确认弹窗。
 *
 * 采用：汇总六维均分、未处理审校、正典写入与 HIGH 警告，确认后才调用采用。
 * 发布：展示稿件版本、字数、状态与全书进度，并提示发布不可逆。
 * Esc 或点击遮罩关闭；确认按钮在提交中禁用。
 */
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import type { ChapterStudioVo } from '@/api/chapterStudio'

const props = defineProps<{
  open: boolean
  mode: 'adopt' | 'publish'
  studio: ChapterStudioVo
  /** 全书进度（已采用 / 总章数），发布弹窗展示 */
  adoptedChapters?: number
  totalChapters?: number
  busy?: boolean
  /** 手动稿件模式：展示手稿版本与草稿/已发布口径 */
  manual?: boolean
}>()

const emit = defineEmits<{ close: []; confirm: [] }>()

const dialogEl = ref<HTMLElement | null>(null)
let restoreFocus: HTMLElement | null = null

const unresolved = computed(() => {
  const open = props.studio.issues.filter((issue) => !issue.resolved)
  return {
    high: open.filter((issue) => issue.severity === 'HIGH').length,
    medium: open.filter((issue) => issue.severity === 'MEDIUM').length,
    low: open.filter((issue) => issue.severity === 'LOW').length,
  }
})

const averageDimension = computed(() => {
  const dims = props.studio.review.dimensions
  if (!dims.length) return null
  const total = dims.reduce((sum, dim) => sum + dim.score, 0)
  return Math.round((total / dims.length) * 10) / 10
})

const candidateRevision = computed(() => props.studio.versions.candidateRevision ?? 1)
const finalRevision = computed(() => props.studio.versions.finalRevision ?? 1)
const title = computed(() =>
  props.mode === 'adopt'
    ? `采用候选 v${candidateRevision.value}？`
    : `发布第 ${props.studio.chapter.ordinal} 章？`,
)

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && props.open) {
    event.stopPropagation()
    emit('close')
  }
}

function bind(open: boolean) {
  if (typeof document === 'undefined') return
  if (open) document.addEventListener('keydown', onKeydown)
  else document.removeEventListener('keydown', onKeydown)
}

watch(() => props.open, bind, { immediate: true })

// 打开时把焦点移入弹窗，关闭后还给触发元素（键盘与读屏用户不丢上下文）。
watch(
  () => props.open,
  async (open) => {
    if (open) {
      restoreFocus = (document.activeElement as HTMLElement | null) ?? null
      await nextTick()
      dialogEl.value?.focus()
    } else {
      restoreFocus?.focus?.()
      restoreFocus = null
    }
  },
  { immediate: true },
)

onBeforeUnmount(() => bind(false))
</script>

<template>
  <div
    v-if="open"
    class="fixed inset-0 z-50 flex items-center justify-center bg-ink/30 p-4"
    :data-action-dialog="mode"
    @click.self="emit('close')"
  >
    <section
      ref="dialogEl"
      tabindex="-1"
      role="dialog"
      aria-modal="true"
      aria-labelledby="studioActionTitle"
      class="w-full max-w-md overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-xl focus:outline-none"
    >
      <header class="border-b border-mist-line px-5 py-3">
        <h2 id="studioActionTitle" class="font-book text-sm font-semibold text-ink">{{ title }}</h2>
      </header>

      <div class="space-y-2 px-5 py-4 text-caption">
        <template v-if="mode === 'adopt'">
          <div class="flex items-center justify-between">
            <span class="text-ink-tertiary">六维均分</span>
            <b class="text-ink-secondary" data-adopt-score>
              {{ averageDimension == null ? '—' : averageDimension }} / 5
            </b>
          </div>
          <div class="flex items-center justify-between">
            <span class="text-ink-tertiary">未处理审校</span>
            <b class="text-ink-secondary" data-adopt-issues>
              {{ unresolved.high }} HIGH · {{ unresolved.medium }} MEDIUM · {{ unresolved.low }} LOW
            </b>
          </div>
          <div class="flex items-center justify-between">
            <span class="text-ink-tertiary">正典写入</span>
            <b class="text-ink-secondary">采用后同步摘要与知识库</b>
          </div>
          <p
            v-if="unresolved.high > 0"
            class="rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-cinnabar"
            data-adopt-warning
          >
            还有 {{ unresolved.high }} 个 HIGH 审校未处理，先裁定冲突再采用。
          </p>
          <p class="text-ink-tertiary">采用后本章转为定稿（只读），下一步可直接发布。</p>
        </template>

        <template v-else>
          <div class="flex items-center justify-between">
            <span class="text-ink-tertiary">稿件版本</span>
            <b class="text-ink-secondary" data-publish-version>
              {{ manual ? `手稿 v${finalRevision}` : `定稿 v${finalRevision}` }}
            </b>
          </div>
          <div class="flex items-center justify-between">
            <span class="text-ink-tertiary">字数</span>
            <b class="text-ink-secondary" data-publish-words>{{ studio.workingCopy.wordCount }} 字</b>
          </div>
          <div class="flex items-center justify-between">
            <span class="text-ink-tertiary">状态</span>
            <b class="text-ink-secondary">
              {{
                manual
                  ? (studio.published?.published ? '已发布' : '草稿')
                  : (studio.chapter.status === 'ADOPTED' ? '已定稿' : studio.chapter.status)
              }}
            </b>
          </div>
          <div v-if="totalChapters" class="flex items-center justify-between">
            <span class="text-ink-tertiary">全书进度</span>
            <b class="text-ink-secondary" data-publish-progress>
              {{ adoptedChapters ?? 0 }} / {{ totalChapters }} 章{{ manual ? '已发布' : '已采用' }}
            </b>
          </div>
          <p class="rounded-md border border-warning/30 bg-warning-wash px-3 py-2 text-warning" data-publish-warning>
            {{ manual ? '发布后读者可见，并写入版本记录，不可撤销。' : '发布后读者可见，并写入本章正典与版本记录，不可撤销。' }}
          </p>
        </template>
      </div>

      <footer class="flex items-center justify-end gap-2 border-t border-mist-line px-5 py-3">
        <button
          type="button"
          class="rounded-md border border-mist-line px-3 py-1 text-caption text-ink-secondary transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          data-action-cancel
          @click="emit('close')"
        >
          取消
        </button>
        <button
          type="button"
          class="rounded-md bg-cinnabar px-3 py-1 text-caption font-semibold text-white transition-opacity hover:opacity-90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-50"
          data-action-confirm
          :disabled="busy || (mode === 'adopt' && unresolved.high > 0)"
          @click="emit('confirm')"
        >
          {{ busy ? '提交中…' : mode === 'adopt' ? '确认采用' : '确认发布' }}
        </button>
      </footer>
    </section>
  </div>
</template>
