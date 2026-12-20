<script setup lang="ts">
/**
 * 章节创作台稿纸：稿纸头 + 保存状态 + 冲突处理 + 可编辑正文（复用 DraftPaper/Tiptap）。
 *
 * - 候选稿/当前稿默认可编辑，输入只写入工作副本，不覆盖不可变 AI 候选；
 * - 外部内容变化（切章/重载）时才调用 setDoc，避免打断正在输入的光标；
 * - 暴露 locateParagraph 供审校问题定位到稿纸段落。
 */
import { computed, ref, watch } from 'vue'
import type { JSONContent } from '@tiptap/core'
import DraftPaper from '@/components/base/DraftPaper.vue'
import StudioCompare from './StudioCompare.vue'
import type { ChapterStudioVo } from '@/api/chapterStudio'

const props = defineProps<{
  studio: ChapterStudioVo
  draftText: string
  wordCount: number
  dirty: boolean
  saving: boolean
  savedAt: string | null
  saveError: string | null
  conflict: boolean
  /** 下一章（存在时展示开场衔接提示） */
  nextChapter?: { ordinal: number; title?: string | null } | null
  /** 手动稿件模式：展示手稿版本与纯字数，不出现候选/定稿对照 */
  manual?: boolean
}>()

const emit = defineEmits<{
  edit: [text: string, doc?: JSONContent | null]
  selection: [text: string]
  reloadServer: []
  keepLocal: []
}>()

const paperRef = ref<InstanceType<typeof DraftPaper> | null>(null)
let lastKey: string | null = null
let lastVersion: string | null = null
let lastEmitted: string | null = null

type PaperVersion = 'current' | 'candidate' | 'final' | 'compare'
const activeVersion = ref<PaperVersion>('current')

const hasFinal = computed(
  () => !!(props.studio.comparison?.hasFinal || props.studio.versions.finalDraftId),
)

const hasWorkingDiff = computed(
  () => (props.studio.comparison?.candidateText ?? '') !== props.draftText,
)

const versionTabs = computed(() => {
  const tabs: Array<{ value: 'candidate' | 'final' | 'compare'; label: string }> = []
  if (props.manual) return tabs
  if (hasFinal.value || hasWorkingDiff.value) {
    tabs.push({ value: 'candidate', label: `候选 v${props.studio.versions.candidateRevision ?? 1}` })
  }
  if (hasFinal.value) {
    tabs.push({ value: 'final', label: `定稿 v${props.studio.versions.finalRevision ?? 1}` })
  }
  if (hasFinal.value || hasWorkingDiff.value) {
    tabs.push({ value: 'compare', label: '对照' })
  }
  return tabs
})

const compareText = computed(() =>
  hasFinal.value ? (props.studio.comparison?.finalText ?? '') : props.draftText,
)

const compareLabel = computed(() =>
  hasFinal.value ? `定稿 v${props.studio.versions.finalRevision ?? 1}` : '当前稿',
)

const paperText = computed(() => {
  const comparison = props.studio.comparison
  if (activeVersion.value === 'candidate') return comparison?.candidateText ?? ''
  if (activeVersion.value === 'final') return comparison?.finalText ?? ''
  return props.draftText
})

const paperEditable = computed(
  () => activeVersion.value === 'current' && props.studio.capabilities.canEdit,
)

function syncEditor(text: string) {
  const paper = paperRef.value
  if (!paper) return
  if (paper.getPlainText() !== text) {
    paper.setDoc(text)
  }
}

watch(
  () => [props.studio.chapter.chapterKey, paperText.value, activeVersion.value, paperRef.value] as const,
  ([key, text, version, paper]) => {
    if (!paper) return
    if (key !== lastKey || version !== lastVersion) {
      lastKey = key
      lastVersion = version
      lastEmitted = null
    }
    if (text === lastEmitted) return
    syncEditor(text)
    lastEmitted = text
  },
  { immediate: true, flush: 'post' },
)

function handleChange() {
  const paper = paperRef.value
  if (!paper || !paperEditable.value) return
  const text = paper.getPlainText()
  lastEmitted = text
  emit('edit', text, paper.getDoc?.() ?? null)
}

function handleSelection(payload: { text: string }) {
  emit('selection', payload.text ?? '')
}

function locateParagraph(paragraph: number) {
  const root = paperRef.value?.$el as HTMLElement | undefined
  if (!root) return
  const nodes = root.querySelectorAll(
    '.draft-paper-prose p, .draft-paper-prose h2, .draft-paper-prose blockquote',
  )
  const target = nodes[Math.max(0, paragraph)] as HTMLElement | undefined
  if (!target) return
  target.scrollIntoView({ behavior: 'smooth', block: 'center' })
  target.classList.add('studio-locate-flash')
  setTimeout(() => target.classList.remove('studio-locate-flash'), 1600)
}

defineExpose({ locateParagraph })

const versionLabel = computed(() => {
  const versions = props.studio.versions
  if (props.manual) {
    const revision = props.studio.workingCopy.revision
    return revision ? `手稿 v${revision}` : '手稿'
  }
  if (!versions.hasCandidate && versions.finalDraftId) return `定稿 v${versions.finalRevision ?? 1}`
  if (!versions.hasCandidate) return '尚无候选'
  return `候选 v${versions.candidateRevision ?? 1}`
})

const canonClass = computed(() => {
  switch (props.studio.canon?.status) {
    case 'SYNCED':
      return 'border-success/30 bg-success-wash/40 text-success'
    case 'FAILED':
      return 'border-cinnabar-line bg-cinnabar-wash text-cinnabar'
    default:
      return 'border-mist-line bg-paper text-ink-tertiary'
  }
})

const savedLabel = computed(() => {
  if (!props.savedAt) return ''
  const date = new Date(props.savedAt)
  if (Number.isNaN(date.getTime())) return ''
  return date.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
})

/** 本章结尾（末段前 60 字），作为下一章开场衔接的起点提示。 */
const endingExcerpt = computed(() => {
  const paragraphs = (props.draftText ?? '')
    .split(/\n+/)
    .map((line) => line.trim())
    .filter((line) => line.length > 0)
  const last = paragraphs[paragraphs.length - 1] ?? ''
  return last.length > 60 ? last.slice(-60) : last
})
</script>

<template>
  <div class="flex h-full min-h-0 flex-col bg-paper-surface">
    <header class="shrink-0 border-b border-mist-line px-5 py-3">
      <div class="flex flex-wrap items-center gap-2">
        <span class="text-caption tracking-wide text-ink-tertiary">第 {{ studio.chapter.ordinal }} 章</span>
        <span class="rounded-full border border-mist-line px-2 py-0.5 text-caption text-ink-secondary">
          {{ versionLabel }}
        </span>
        <span
          v-if="studio.published?.published"
          class="rounded-full border border-success/30 bg-success-wash px-2 py-0.5 text-caption text-success"
          data-published-pill
        >
          已发布
        </span>
        <span class="ml-auto flex items-center gap-2 text-caption" data-save-status aria-live="polite">
          <span v-if="conflict" class="text-cinnabar">版本冲突</span>
          <span v-else-if="saving" class="text-ink-tertiary">保存中…</span>
          <span v-else-if="saveError" class="text-cinnabar">保存失败</span>
          <span v-else-if="dirty" class="text-ink-tertiary">有未保存修改</span>
          <span v-else-if="savedAt" class="text-ink-tertiary">已保存 {{ savedLabel }}</span>
        </span>
        <span v-if="manual" class="text-caption text-ink-tertiary" data-word-count>{{ wordCount }} 字</span>
        <span v-else class="text-caption text-ink-tertiary">{{ wordCount }} / {{ studio.chapter.targetWords }} 字</span>
      </div>
      <h1 class="mt-1 font-book text-xl font-bold tracking-wide text-ink">
        {{ studio.chapter.title || `第 ${studio.chapter.ordinal} 章` }}
      </h1>
      <p v-if="studio.chapter.objective" class="mt-1 text-caption leading-5 text-ink-tertiary">
        {{ studio.chapter.objective }}
      </p>
    </header>

    <div
      v-if="versionTabs.length"
      class="flex shrink-0 items-center gap-1 border-b border-mist-line bg-paper px-5 py-1.5"
      data-version-tabs
    >
      <button
        type="button"
        class="rounded px-2 py-0.5 text-caption transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :class="activeVersion === 'current' ? 'bg-ink-indigo/10 text-ink-indigo' : 'text-ink-secondary hover:bg-paper-surface'"
        :aria-pressed="activeVersion === 'current'"
        data-version-tab="current"
        @click="activeVersion = 'current'"
      >
        当前稿
      </button>
      <button
        v-for="tab in versionTabs"
        :key="tab.value"
        type="button"
        class="rounded px-2 py-0.5 text-caption transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :class="activeVersion === tab.value ? 'bg-ink-indigo/10 text-ink-indigo' : 'text-ink-secondary hover:bg-paper-surface'"
        :aria-pressed="activeVersion === tab.value"
        :data-version-tab="tab.value"
        @click="activeVersion = tab.value"
      >
        {{ tab.label }}
      </button>
      <span class="ml-auto text-caption text-ink-tertiary">
        {{ activeVersion === 'compare' ? '只读对照' : activeVersion === 'current' ? '可编辑' : '只读快照' }}
      </span>
    </div>

    <p
      v-if="studio.canon"
      class="flex items-center gap-1.5 border-b px-5 py-1.5 text-caption"
      :class="canonClass"
      data-canon-note
      :data-canon-status="studio.canon.status"
    >
      <span aria-hidden="true">{{ studio.canon.status === 'SYNCED' ? '✓' : studio.canon.status === 'FAILED' ? '!' : '…' }}</span>
      <span>{{ studio.canon.message }}</span>
    </p>

    <p
      v-if="nextChapter && endingExcerpt"
      class="flex flex-wrap items-center gap-1.5 border-b border-mist-line bg-paper px-5 py-1.5 text-caption text-ink-tertiary"
      data-next-chapter-hint
    >
      <span class="font-medium text-ink-secondary">下一章衔接</span>
      <span>
        第 {{ nextChapter.ordinal }} 章{{ nextChapter.title ? `「${nextChapter.title}」` : '' }} 可从本章结尾
        「{{ endingExcerpt }}」续写。
      </span>
    </p>

    <div
      v-if="conflict"
      role="alert"
      class="flex flex-wrap items-center gap-2 border-b border-cinnabar-line bg-cinnabar-wash px-5 py-2 text-xs text-cinnabar"
      data-conflict-banner
    >
      <span class="min-w-0 flex-1">工作副本已在其他位置更新，本地修改尚未保存。</span>
      <button
        type="button"
        class="rounded border border-cinnabar-line px-2 py-1 transition-colors hover:bg-paper"
        @click="emit('reloadServer')"
      >
        重新加载服务端版本
      </button>
      <button
        type="button"
        class="rounded bg-cinnabar px-2 py-1 text-white transition-opacity hover:opacity-90"
        @click="emit('keepLocal')"
      >
        保留本地并保存
      </button>
    </div>

    <p
      v-if="saveError"
      role="alert"
      class="border-b border-cinnabar-line bg-cinnabar-wash px-5 py-2 text-xs text-cinnabar"
    >
      {{ saveError }}
    </p>

    <div class="min-h-0 flex-1">
      <StudioCompare
        v-if="activeVersion === 'compare'"
        :candidate-text="studio.comparison?.candidateText"
        :final-text="compareText"
        :candidate-label="`候选 v${studio.versions.candidateRevision ?? 1}`"
        :final-label="compareLabel"
      />
      <DraftPaper v-else ref="paperRef" :notes="[]" :editable="paperEditable" @change="handleChange"
        @selection-change="handleSelection" />
    </div>
  </div>
</template>

<style>
.studio-locate-flash {
  background: rgba(180, 68, 59, 0.14);
  transition: background 0.4s ease;
}
</style>
