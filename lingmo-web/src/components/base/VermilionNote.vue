<script setup lang="ts">
/**
 * 朱批旁注卡（规范 3.1 签名元素）
 * AI 的续写 / 润色 / 审校结果以稿纸边际的朱砂批注浮现：
 * 朱砂红底卡、墨色文字、细朱线连接锚点、可折叠。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ChevronDown, Loader2, Check, X, PenLine, GitCompareArrows, Locate } from 'lucide-vue-next'
import type { VermilionNote } from '@/composables/useAiCreation'
import { useMotionPreference } from '@/composables/useMotionPreference'
import { sanitizeDraftText } from '@/utils/draftText'
import StreamingInkText from './StreamingInkText.vue'
import NoteDiffPreview from './NoteDiffPreview.vue'

/** 采纳前对照信息（QA #02：采用前先看「将改什么」） */
export interface NoteDiffInfo {
  currentLabel: string
  currentText: string
  newLabel: string
  newText: string
}

const props = withDefaults(
  defineProps<{
    note: VermilionNote
    /** 提供时展示「对照」入口：当前内容 vs AI 建议（惰性求值——点开对照时才计算，避免流式期间每次重渲染都全量取稿） */
    diff?: NoteDiffInfo | null
    /** 对照信息惰性求值器（与 diff 二选一：需对照入口但不想每次渲染都计算时用） */
    diffFor?: (note: VermilionNote) => NoteDiffInfo | null
    /** 朱批列表场景：提供「定位到稿纸锚点」入口（稿纸边际卡不需要） */
    showLocate?: boolean
  }>(),
  { diff: null, showLocate: false },
)

const emit = defineEmits<{
  adopt: [id: number]
  dismiss: [id: number]
  locate: [id: number]
}>()

const collapsed = ref(false)
const motion = useMotionPreference()
const motionEnabled = computed(() => motion.enabled.value)
const exiting = ref(false)
let exitTimer: ReturnType<typeof setTimeout> | null = null

/** 放弃时先播裁纸动画，再通知父级移除，动画不会被提前卸载。 */
function handleDismiss() {
  if (exiting.value) return
  exiting.value = true
  const id = props.note.id
  exitTimer = setTimeout(() => emit('dismiss', id), motionEnabled.value ? 200 : 0)
}

onBeforeUnmount(() => {
  if (exitTimer !== null) clearTimeout(exitTimer)
})

const kindLabel = computed(() => {
  if (props.note.kind === '审校') return '审校 · REVISION'
  return props.note.kind
})

const streaming = computed(() => props.note.status === 'streaming')
/** 展示口径：预览里不闪半截注释与 Markdown 标记；note.text 原文保留给采纳路径解析。 */
const displayText = computed(() => sanitizeDraftText(props.note.text))
/** 润色草稿态：终稿尚未替换前不允许采纳 */
const draft = computed(() => !!props.note.draft)

const diffOpen = ref(false)

/** 惰性对照信息：computed 依赖 diffOpen，未点开对照时不触发求值器（流式高频重渲染零开销） */
const activeDiff = computed<NoteDiffInfo | null>(() => {
  if (props.diffFor && diffOpen.value && !streaming.value && !draft.value) {
    return props.diffFor(props.note)
  }
  return props.diff ?? null
})

/** 采纳方式的明确提示：不是所有朱批都是「替换」 */
const applyHint = computed(() => {
  if (props.note.kind === '续写') return '采纳后追加到本章末尾'
  if (props.note.kind === '润色') return '采纳后替换原选区（选区失效时附于章末）'
  return '采纳后全章替换（稿纸 Ctrl+Z 可撤销）'
})

/* ---------------- 流式正文自动贴底 ---------------- */

const bodyRef = ref<HTMLElement | null>(null)
/** 用户上滚阅读旧内容时暂停贴底；滚回近底部或 REVISION 换新稿时恢复 */
const stickToBottom = ref(true)
const NEAR_BOTTOM_PX = 24

function nearBottom(el: HTMLElement) {
  return el.scrollHeight - el.scrollTop - el.clientHeight <= NEAR_BOTTOM_PX
}

function onBodyScroll() {
  const el = bodyRef.value
  if (el) stickToBottom.value = nearBottom(el)
}

function scrollToBottom() {
  const el = bodyRef.value
  if (el) el.scrollTop = el.scrollHeight
}

watch(
  () => [props.note.text.length, props.note.status] as const,
  ([len, status], old) => {
    const prevLen = old?.[0] ?? 0
    const prevStatus = old?.[1] ?? ''
    if (status === 'streaming' && prevStatus !== 'streaming') stickToBottom.value = true
    // REVISION 会先把正文清空再灌入：视为新一轮，重新贴底
    if (len < prevLen) stickToBottom.value = true
    if (status === 'streaming' && stickToBottom.value) nextTick(scrollToBottom)
  },
  { flush: 'post' },
)

onMounted(() => {
  if (streaming.value) nextTick(scrollToBottom)
})
</script>

<template>
  <div
    class="vermilion-note group relative w-[16.5rem] rounded-md border border-cinnabar/25 bg-cinnabar-wash px-3.5 py-3 shadow-card"
    :class="[
      note.status === 'dismissed' ? 'opacity-45' : '',
      motionEnabled && !exiting ? 'motion-note-enter' : '',
      exiting ? 'motion-cut' : '',
    ]"
  >
    <!-- 细朱线连接锚点（向左侧稿纸段落延伸） -->
    <span
      class="connector absolute top-6 -left-4 h-px w-4 bg-cinnabar-line"
      :class="motionEnabled ? 'motion-connector' : ''"
      aria-hidden="true"
    />

    <header class="flex items-center gap-2">
      <span class="inline-flex items-center gap-1 rounded-sm bg-cinnabar/10 px-1.5 py-0.5 text-caption font-medium text-cinnabar">
        <PenLine class="size-3" />
        {{ kindLabel }}
      </span>
      <span class="min-w-0 flex-1 truncate text-caption text-ink-secondary">{{ note.label }}</span>
      <button
        type="button"
        class="rounded-sm p-0.5 text-ink-tertiary transition-colors hover:text-ink"
        :aria-label="collapsed ? '展开批注' : '折叠批注'"
        @click="collapsed = !collapsed"
      >
        <ChevronDown class="size-3.5 transition-transform duration-200 ease-[var(--ease-paper)]" :class="collapsed ? '-rotate-90' : ''" />
      </button>
    </header>

    <div v-show="!collapsed" class="mt-2">
      <p
        ref="bodyRef"
        class="max-h-56 overflow-y-auto font-kai text-[13px] leading-6 whitespace-pre-wrap text-ink"
        @scroll="onBodyScroll"
      >
        <StreamingInkText
          v-if="displayText"
          :text="displayText"
          :disabled="!motionEnabled || displayText.length > 3000"
          :streaming="streaming"
        />
        <template v-else>落笔中…</template>
      </p>
      <p v-if="streaming" class="mt-1 flex items-center gap-1 text-caption text-cinnabar">
        <Loader2 class="size-3 animate-spin" />
        <span v-if="motionEnabled" class="motion-ink-drop size-1.5 rounded-full bg-cinnabar" aria-hidden="true" />
        {{ draft ? '草稿落笔中 · 待终稿替换' : '朱批落笔中' }}
      </p>
      <p v-else-if="draft" class="mt-1 flex items-center gap-1 text-caption text-cinnabar">
        <Loader2 class="size-3" />
        草稿 · 待终稿替换
      </p>

      <!-- 对照（QA #02）：采纳前看「将改什么」 -->
      <NoteDiffPreview
        v-if="diffOpen && props.diff && !streaming && !draft"
        v-bind="props.diff"
      />
    </div>

    <footer v-if="!collapsed && !streaming" class="mt-2.5 flex items-center justify-between gap-2">
      <span
        v-if="note.status === 'adopted'"
        role="status"
        aria-label="已采纳"
        title="已采纳"
        class="inline-flex size-7 shrink-0 items-center justify-center rounded-sm border-2 border-cinnabar bg-cinnabar font-book text-[12px] font-semibold leading-none text-paper-surface shadow-card"
        :class="motionEnabled ? 'motion-seal' : ''"
      >
        定
      </span>
      <span v-else-if="note.status === 'dismissed'" class="text-caption text-ink-tertiary">已放弃</span>
      <template v-else>
        <p v-if="!draft" class="text-caption text-ink-tertiary">{{ applyHint }}</p>
        <div class="mt-1 flex items-center gap-2">
        <button
          v-if="!draft && (props.diff || props.diffFor)"
          type="button"
          class="inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs text-ink-secondary transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-paper hover:text-ink"
          :aria-label="diffOpen ? '收起对照' : '查看对照'"
          @click="diffOpen = !diffOpen"
        >
          <GitCompareArrows class="size-3.5" />
          对照
        </button>
        <button
          v-if="showLocate"
          type="button"
          class="inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs text-ink-secondary transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-paper hover:text-ink"
          aria-label="定位到稿纸锚点"
          @click="emit('locate', note.id)"
        >
          <Locate class="size-3.5" />
          定位
        </button>
        <button
          v-if="!draft"
          type="button"
          class="inline-flex h-7 items-center gap-1 rounded-md bg-cinnabar px-2.5 text-xs font-medium text-paper-surface transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-cinnabar/90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/40"
          @click="emit('adopt', note.id)"
        >
          <Check class="size-3.5" />
          采纳
        </button>
        <button
          type="button"
          class="inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs text-ink-secondary transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-paper hover:text-ink"
          @click="handleDismiss"
        >
          <X class="size-3.5" />
          放弃
        </button>
        </div>
      </template>
    </footer>
  </div>
</template>
