<script setup lang="ts">
/**
 * 稿纸编辑器（规范 3.1 / 5.4）
 * - Tiptap 封装：霞鹜文楷稿纸、克制工具栏、字数统计、选区上报
 * - 朱批锚定：ProseMirror decoration 标记锚定段落（不入文档数据），
 *   浮动层由 coordsAtPos 定位朱批卡于段落边际——审阅不污染稿纸，采纳时才真正落笔
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type Component } from 'vue'
import { EditorContent, useEditor, type JSONContent } from '@tiptap/vue-3'
import type { Editor } from '@tiptap/core'
import { Extension, Mark } from '@tiptap/core'
import StarterKit from '@tiptap/starter-kit'
import Placeholder from '@tiptap/extension-placeholder'
import { Plugin, PluginKey } from '@tiptap/pm/state'
import { Decoration, DecorationSet } from '@tiptap/pm/view'
import {
  Bold,
  Italic,
  Strikethrough,
  Heading2,
  Quote,
  Undo2,
  Redo2,
  Minus,
  Sparkles,
} from 'lucide-vue-next'
import { cn } from '@/utils/cn'
import { countWords, textToTiptapDoc, tiptapDocToPlainText } from '@/utils/tiptap'
import VermilionNote from './VermilionNote.vue'
import type { VermilionNote as VermilionNoteData } from '@/composables/useAiCreation'

/* ---------------- 朱批锚点 decoration 插件（不入文档数据） ---------------- */

interface AnchorItem {
  id: number
  pos: number
}

interface AnchorMeta {
  anchors: AnchorItem[]
}

const anchorKey = new PluginKey<DecorationSet>('vermilionAnchor')

const VermilionAnchor = Extension.create({
  name: 'vermilionAnchor',
  addProseMirrorPlugins() {
    return [
      new Plugin<DecorationSet>({
        key: anchorKey,
        state: {
          init: () => DecorationSet.empty,
          apply(tr, old) {
            const meta = tr.getMeta(anchorKey) as AnchorMeta | undefined
            if (meta) {
              const grouped = new Map<number, { end: number; ids: number[] }>()
              for (const anchor of meta.anchors) {
                const clamped = Math.min(Math.max(anchor.pos, 0), tr.doc.content.size)
                const $pos = tr.doc.resolve(clamped)
                for (let depth = $pos.depth; depth >= 0; depth -= 1) {
                  const node = $pos.node(depth)
                  if (node.type.name === 'paragraph' || node.type.name === 'heading') {
                    const start = $pos.before(depth)
                    const existing = grouped.get(start)
                    if (existing) {
                      if (!existing.ids.includes(anchor.id)) existing.ids.push(anchor.id)
                    } else {
                      grouped.set(start, { end: start + node.nodeSize, ids: [anchor.id] })
                    }
                    break
                  }
                }
              }
              const decos: Decoration[] = []
              for (const [start, info] of grouped) {
                decos.push(
                  Decoration.node(start, info.end, {
                    class: 'vermilion-anchor',
                    'data-note-id': String(info.ids[0]),
                  }),
                )
              }
              return DecorationSet.create(tr.doc, decos)
            }
            return old.map(tr.mapping, tr.doc)
          },
        },
        props: {
          decorations(state) {
            return anchorKey.getState(state) ?? DecorationSet.empty
          },
        },
      }),
    ]
  },
})

/* ---------------- 组件 ---------------- */

/* ---------------- P4 引文角标（[wiki:id] 解析产物） ---------------- */

const CiteMark = Mark.create({
  name: 'cite',
  inclusive: false,
  addAttributes() {
    return {
      pageId: {
        default: null,
        parseHTML: (element) => element.getAttribute('data-cite-page'),
        renderHTML: (attributes) => ({ 'data-cite-page': attributes.pageId ?? '' }),
      },
      state: {
        default: 'ok',
        parseHTML: (element) => element.getAttribute('data-cite-state') ?? 'ok',
        renderHTML: (attributes) => ({ 'data-cite-state': attributes.state ?? 'ok' }),
      },
    }
  },
  parseHTML() {
    return [{ tag: 'span[data-cite-page]' }]
  },
  renderHTML({ HTMLAttributes }) {
    const pageId = String(HTMLAttributes['data-cite-page'] ?? '')
    const invalid = HTMLAttributes['data-cite-state'] === 'invalid'
    return [
      'span',
      {
        ...HTMLAttributes,
        role: 'button',
        tabindex: '0',
        'aria-label': `引用设定：页面 ${pageId}`,
        class: invalid ? 'cite-mark cite-mark--invalid' : 'cite-mark',
      },
      0,
    ]
  },
})

const props = withDefaults(
  defineProps<{
    /** 朱批列表（段落锚定；仅在 marginNotes=true 时渲染浮动旁注层） */
    notes: VermilionNoteData[]
    /** 是否在稿纸右侧边际渲染浮动朱批层（默认关闭，朱批统一由右栏「朱批」页签承载） */
    marginNotes?: boolean
    /** 纸内章标题（样张：标题在纸卡顶部居中；空则不渲染） */
    chapterTitle?: string
    /** 是否已选中章节：标题可空，署名只要在章节里就显示 */
    hasChapter?: boolean
    /** 署名作者（样张：作者 · 草稿 / 已发布；缺省只显示状态词） */
    authorName?: string
    /** 当前章是否已发布（发布后即时更新副标题） */
    published?: boolean
  }>(),
  { marginNotes: false, published: false },
)

const byline = computed(() => {
  const status = props.published ? '已发布' : '草稿'
  return props.authorName ? `${props.authorName} · ${status}` : status
})

const emit = defineEmits<{
  'selection-change': [payload: { from: number; to: number; empty: boolean; text: string }]
  'word-count-change': [count: number]
  /** 用户改写正文（自动保存依据；程序化 setDoc 不触发） */
  change: []
  /** 点击引文角标：父级据此回指 wiki 页 */
  'cite-click': [pageId: string]
  /** 点击朱批锚定段落：通知父级切换到右栏「朱批」页签并高亮对应卡片 */
  'select-note': [noteId: number]
  /** 点击悬浮选区条「AI 润色这段」：联动右栏进入润色态并聚焦输入框 */
  'ai-polish-selection': [payload: { from: number; to: number; text: string }]
  adopt: [noteId: number]
  dismiss: [noteId: number]
}>()

const paperEl = ref<HTMLElement | null>(null)

/** 与章节列表/保存同一口径：标点不计入字数。 */
function countWordsOf(target: Editor | undefined): number {
  if (!target) return 0
  return countWords(tiptapDocToPlainText(target.getJSON()))
}

/**
 * Tiptap 3.11 的 EditorContent 在挂载时检查 `editor.view.dom.firstChild`，
 * 空文档（无段落节点）会被判定为无内容而跳过挂载，且之后不会重试——
 * 表现就是稿纸永远空白。因此所有文档入口都保证至少有一个空段落。
 */
function normalizeDoc(doc: unknown): JSONContent {
  if (doc && typeof doc === 'object') {
    const candidate = doc as JSONContent
    if (candidate.type === 'doc' && Array.isArray(candidate.content) && candidate.content.length > 0) {
      return candidate
    }
  }
  return { type: 'doc', content: [{ type: 'paragraph' }] }
}

const editor = useEditor({
  extensions: [
    StarterKit,
    Placeholder.configure({ placeholder: '从这里落笔，写下这一章…' }),
    VermilionAnchor,
    CiteMark,
  ],
  content: normalizeDoc(undefined),
  editorProps: {
    attributes: {
      class: 'draft-paper-prose focus:outline-none',
    },
    handleDOMEvents: {
      click: (view, event) => {
        const target = event.target as HTMLElement | null
        const el = target?.closest?.('[data-cite-page]') as HTMLElement | null
        const pageId = el?.getAttribute('data-cite-page')
        if (pageId) {
          emit('cite-click', pageId)
          return true
        }
        // 拖拽选区结束时的 mouseup 会紧接触发 click，非空选区不误跳朱批页签
        if (!view.state.selection.empty) return false
        const anchorEl = target?.closest?.('.vermilion-anchor[data-note-id]') as HTMLElement | null
        const rawNoteId = anchorEl?.getAttribute('data-note-id')
        if (rawNoteId) {
          const noteId = Number(rawNoteId)
          if (Number.isFinite(noteId)) emit('select-note', noteId)
        }
        return false
      },
      keydown: (_view, event) => {
        if (event.key !== 'Enter' && event.key !== ' ') return false
        const el = (event.target as HTMLElement | null)?.closest?.('[data-cite-page]') as HTMLElement | null
        const pageId = el?.getAttribute('data-cite-page')
        if (pageId) {
          emit('cite-click', pageId)
          event.preventDefault()
          return true
        }
        return false
      },
    },
  },
  onUpdate({ editor }) {
    wordCount.value = countWordsOf(editor)
    emit('word-count-change', wordCount.value)
    emit('change')
    scheduleRecompute()
  },
  onSelectionUpdate({ editor }) {
    const { from, to, empty } = editor.state.selection
    const text = editor.state.doc.textBetween(from, to, '\n')
    emit('selection-change', { from, to, empty, text })
    updateSelectionBar(editor, from, to, empty, text)
  },
})

// useEditor 返回 shallowRef，事务不会自动触发 Vue 响应式；
// 字数必须在 onUpdate / setDoc 中显式写入 ref，否则工具栏会一直显示 0 字。
const wordCount = ref(0)

/* ---------------- 对外方法 ---------------- */

function setDoc(doc: JSONContent | unknown) {
  selectionBar.value.visible = false
  selectionBar.value.text = ''
  if (!editor.value) return
  let parsed: unknown = doc
  if (typeof doc === 'string' && doc.trim()) {
    try {
      parsed = JSON.parse(doc)
    } catch {
      parsed = textToTiptapDoc(doc)
    }
  }
  const content = normalizeDoc(parsed)
  editor.value.commands.setContent(content, { emitUpdate: false })
  nextTick(() => {
    wordCount.value = countWordsOf(editor.value)
    emit('word-count-change', wordCount.value)
    syncAnchors()
    scheduleRecompute()
  })
}

function getDoc(): JSONContent | null {
  return editor.value?.getJSON() ?? null
}

function getPlainText(): string {
  if (!editor.value) return ''
  return tiptapDocToPlainText(editor.value.getJSON())
}

/** P2：从 Wiki 拖入角色卡时插入角色名；非本应用拖拽忽略 */
const NOVEL_CHARACTER_MIME = 'application/x-novel-character'
function onDrop(event: DragEvent) {
  const dt = event.dataTransfer
  if (!dt) return
  const name = dt.getData(NOVEL_CHARACTER_MIME)
  if (name) appendText(name)
}

function appendText(text: string) {
  if (!editor.value) return
  const doc = textToTiptapDoc(text)
  editor.value.chain().focus('end').insertContentAt(editor.value.state.doc.content.size, doc).run()
}

function replaceRange(from: number, to: number, text: string) {
  if (!editor.value) return
  const doc = textToTiptapDoc(text)
  editor.value.chain().focus().deleteRange({ from, to }).insertContentAt(from, doc).run()
}

/** 取稿纸指定区间的纯文本（润色朱批对照用） */
function textBetween(from: number, to: number): string {
  const view = editor.value?.view
  if (!view) return ''
  const end = view.state.doc.content.size
  const f = Math.min(Math.max(from, 0), end)
  const t = Math.min(Math.max(to, 0), end)
  return view.state.doc.textBetween(f, t, '\n')
}

function focus() {
  editor.value?.commands.focus()
}

/** 文档末尾 ProseMirror 位置（续写朱批锚点用） */
function getEndPos(): number {
  return editor.value?.state.doc.content.size ?? 0
}

/** 根据朱批 ID 反向定位到稿纸对应锚点段落 */
function scrollToNote(noteId: number) {
  const note = props.notes.find((n) => n.id === noteId)
  if (!note) return
  scrollToAnchor(note.anchorPos)
}

defineExpose({
  setDoc,
  getDoc,
  getPlainText,
  appendText,
  replaceRange,
  textBetween,
  scrollToAnchor,
  scrollToNote,
  focus,
  getEndPos,
  wordCount,
})

/* ---------------- 锚点定位（QA #02：朱批列表点击后跳到稿纸落点并闪一下） ---------------- */

const scrollEl = ref<HTMLElement | null>(null)

function scrollToAnchor(pos: number) {
  const view = editor.value?.view
  const el = scrollEl.value
  if (!view || !el) return
  const p = Math.min(Math.max(pos, 0), view.state.doc.content.size)
  const applyScroll = (top: number) => {
    if (typeof el.scrollTo === 'function') el.scrollTo({ top, behavior: 'smooth' })
    else el.scrollTop = top
  }
  try {
    const coords = view.coordsAtPos(p)
    const elRect = el.getBoundingClientRect()
    applyScroll(el.scrollTop + (coords.top - elRect.top) - 96)
  } catch {
    // 锚点越界（文档已变）：尽力滚到末尾
    applyScroll(el.scrollHeight)
  }
  flashAnchor(p)
}

/** 定位后朱砂闪两下，随后退回常规锚定样式（不污染 ProseMirror 状态） */
function flashAnchor(pos: number) {
  try {
    const view = editor.value?.view
    if (!view) return
    const { node } = view.domAtPos(pos)
    const block = (node instanceof HTMLElement ? node : node.parentElement)?.closest(
      'p, h2, blockquote',
    ) as HTMLElement | null
    if (block) {
      block.classList.add('anchor-flash')
      setTimeout(() => block.classList.remove('anchor-flash'), 1600)
    }
  } catch {
    /* 忽略：高亮是锦上添花 */
  }
}

/* ---------------- 浮动选区工具条（非空选区时出现） ---------------- */

const selectionBar = ref({
  visible: false,
  top: 8,
  left: 140,
  from: 0,
  to: 0,
  text: '',
})

function updateSelectionBarPosition(target: Editor, from: number, to: number) {
  const view = target.view
  const shell = paperEl.value
  if (!view || !shell) return
  try {
    const start = view.coordsAtPos(from)
    const end = view.coordsAtPos(to)
    const shellRect = shell.getBoundingClientRect()
    if (shellRect && (start.top !== 0 || start.left !== 0 || end.left !== 0)) {
      const centerX = (start.left + end.right) / 2 - shellRect.left
      const halfBar = Math.min(148, Math.max(0, (shellRect.width - 16) / 2))
      const maxLeft = Math.max(halfBar + 8, shellRect.width - halfBar - 8)
      selectionBar.value.top = Math.max(8, start.top - shellRect.top - 42)
      selectionBar.value.left = Math.min(Math.max(centerX, halfBar + 8), maxLeft)
    }
  } catch {
    // jsdom 或视图暂未完成布局时沿用安全默认位置
  }
}

function updateSelectionBar(target: Editor, from: number, to: number, empty: boolean, text: string) {
  if (empty || text.trim().length === 0) {
    selectionBar.value.visible = false
    selectionBar.value.text = ''
    return
  }
  selectionBar.value.from = from
  selectionBar.value.to = to
  selectionBar.value.text = text
  selectionBar.value.visible = true
  updateSelectionBarPosition(target, from, to)
}

function hideSelectionBar() {
  selectionBar.value.visible = false
}

function onPolishSelection() {
  if (!selectionBar.value.text.trim()) return
  const payload = {
    from: selectionBar.value.from,
    to: selectionBar.value.to,
    text: selectionBar.value.text,
  }
  selectionBar.value.visible = false
  emit('ai-polish-selection', payload)
}

function onPaperScroll() {
  scheduleRecompute()
  if (selectionBar.value.visible && editor.value) {
    updateSelectionBarPosition(editor.value, selectionBar.value.from, selectionBar.value.to)
  }
}

/* ---------------- 浮动朱批层定位 ---------------- */

interface NoteLayout {
  id: number
  top: number
}

const noteLayouts = ref<NoteLayout[]>([])
let recomputeTimer: ReturnType<typeof setTimeout> | null = null

function scheduleRecompute() {
  if (recomputeTimer) clearTimeout(recomputeTimer)
  recomputeTimer = setTimeout(recomputeNoteLayouts, 60)
}

function recomputeNoteLayouts() {
  const view = editor.value?.view
  if (!view || !paperEl.value || !hasMarginNotes.value) {
    noteLayouts.value = []
    return
  }
  const editorRect = view.dom.getBoundingClientRect()
  // 朱批浮层从稿纸列顶部起算，而锚点坐标相对编辑器；改用浮层顶部消除内边距偏移。
  const layerRect =
    paperEl.value.querySelector<HTMLElement>('[data-note-layer]')?.getBoundingClientRect() ??
    editorRect
  const layouts: NoteLayout[] = []
  for (const note of props.notes) {
    if (note.status !== 'streaming' && note.status !== 'ready') continue
    const pos = Math.min(Math.max(note.anchorPos, 0), view.state.doc.content.size)
    try {
      const coords = view.coordsAtPos(pos)
      layouts.push({ id: note.id, top: coords.top - layerRect.top })
    } catch {
      // 锚点失效（文档结构变化后越界）：跳过，不阻塞其他批注
    }
  }
  noteLayouts.value = layouts
}

function syncAnchors() {
  const view = editor.value?.view
  if (!view) return
  const anchors: AnchorItem[] = props.notes
    .filter((n) => n.status === 'streaming' || n.status === 'ready')
    .map((n) => ({ id: n.id, pos: Math.min(Math.max(n.anchorPos, 0), view.state.doc.content.size) }))
  view.dispatch(view.state.tr.setMeta(anchorKey, { anchors }))
}

watch(
  () => props.notes.map((n) => `${n.id}:${n.status}:${n.text.length}`).join('|'),
  () => {
    syncAnchors()
    scheduleRecompute()
  },
  { deep: false },
)

watch(
  () => props.marginNotes,
  () => {
    void nextTick(() => scheduleRecompute())
  },
)

let resizeObserver: ResizeObserver | null = null
let scrollHandler: (() => void) | null = null

onMounted(() => {
  resizeObserver = new ResizeObserver(() => scheduleRecompute())
  if (editor.value?.view?.dom) resizeObserver.observe(editor.value.view.dom)
  scrollHandler = () => onPaperScroll()
  window.addEventListener('scroll', scrollHandler, { passive: true })
  window.addEventListener('resize', scrollHandler, { passive: true })
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  if (scrollHandler) {
    window.removeEventListener('scroll', scrollHandler)
    window.removeEventListener('resize', scrollHandler)
  }
  if (recomputeTimer) clearTimeout(recomputeTimer)
  editor.value?.destroy()
})

// 已采纳/已放弃的朱批不该继续挂在稿纸边际：否则切章后会看到上一章的旧批注。
const visibleNotes = computed(() => props.notes.filter((n) => n.status === 'streaming' || n.status === 'ready'))
const hasMarginNotes = computed(() => props.marginNotes && visibleNotes.value.length > 0)

function layoutOf(id: number): NoteLayout | undefined {
  return noteLayouts.value.find((l) => l.id === id)
}

interface ToolButton {
  title: string
  icon: Component
  run: () => void
  active: boolean
  disabled: boolean
}

const microTools = computed<ToolButton[]>(() => {
  const e = editor.value
  if (!e) return []
  return [
    { title: '撤销', icon: Undo2, run: () => e.chain().focus().undo().run(), active: false, disabled: !e.can().undo() },
    { title: '重做', icon: Redo2, run: () => e.chain().focus().redo().run(), active: false, disabled: !e.can().redo() },
    { title: '章内小节', icon: Heading2, run: () => e.chain().focus().toggleHeading({ level: 2 }).run(), active: e.isActive('heading', { level: 2 }), disabled: false },
    { title: '分隔线', icon: Minus, run: () => e.chain().focus().setHorizontalRule().run(), active: false, disabled: false },
  ]
})

const selectionTools = computed<ToolButton[]>(() => {
  const e = editor.value
  if (!e) return []
  return [
    { title: '加粗', icon: Bold, run: () => e.chain().focus().toggleBold().run(), active: e.isActive('bold'), disabled: false },
    { title: '斜体', icon: Italic, run: () => e.chain().focus().toggleItalic().run(), active: e.isActive('italic'), disabled: false },
    { title: '删除线', icon: Strikethrough, run: () => e.chain().focus().toggleStrike().run(), active: e.isActive('strike'), disabled: false },
    { title: '引文', icon: Quote, run: () => e.chain().focus().toggleBlockquote().run(), active: e.isActive('blockquote'), disabled: false },
  ]
})
</script>

<template>
  <div
    ref="paperEl"
    class="paper-shell relative flex h-full min-h-0 w-full flex-col bg-paper-surface"
    @dragover.prevent
    @drop.prevent="onDrop"
    @keydown.escape="hideSelectionBar"
  >
    <!-- 悬浮选区工具条：仅非空选区时出现在选区上方 -->
    <div
      v-if="editor && selectionBar.visible"
      data-selection-toolbar
      role="toolbar"
      aria-label="选区快捷工具"
      class="absolute z-20 flex -translate-x-1/2 items-center gap-0.5 rounded-full border border-mist-line bg-paper-surface/95 px-1.5 py-1 shadow-overlay backdrop-blur-sm"
      :style="{ top: `${selectionBar.top}px`, left: `${selectionBar.left}px` }"
      @mousedown.prevent
    >
      <button
        v-for="btn in selectionTools"
        :key="btn.title"
        type="button"
        :title="btn.title"
        :aria-label="btn.title"
        :class="cn(
          'inline-flex size-7 items-center justify-center rounded-full text-ink-secondary transition-colors duration-150 ease-[var(--ease-paper)]',
          'hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
          btn.active && 'bg-ink-indigo/10 text-ink-indigo',
        )"
        @mousedown.prevent
        @click="btn.run"
      >
        <component :is="btn.icon" class="size-3.5" />
      </button>
      <span class="mx-1 h-4 w-px bg-mist-line" aria-hidden="true" />
      <button
        type="button"
        data-selection-ai-polish
        class="inline-flex h-7 items-center gap-1 whitespace-nowrap rounded-full bg-cinnabar-wash px-2.5 text-xs font-medium text-cinnabar transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-cinnabar/15 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/40"
        @mousedown.prevent
        @click="onPolishSelection"
      >
        <Sparkles class="size-3.5" aria-hidden="true" />
        AI 润色这段
      </button>
    </div>

    <!-- 稿纸主体 -->
    <div ref="scrollEl" class="relative min-h-0 flex-1 overflow-y-auto bg-paper" @scroll="onPaperScroll">
      <div
        class="paper-column relative mx-auto w-full max-w-6xl px-4 py-6 lg:px-10"
        :class="hasMarginNotes ? 'lg:pr-[19.5rem]' : ''"
      >
        <!-- 纸卡（样张：居中白纸、细边、轻阴影；标题与署名在纸内） -->
        <article
          data-paper-card
          class="mx-auto w-full max-w-[620px] rounded-lg border border-mist-line bg-paper-surface px-5 pt-4 pb-7 shadow-card sm:px-11 sm:pt-4 sm:pb-9"
        >
          <!-- 纸内右上紧凑微工具（替代旧常驻全宽 40px 工具栏） -->
          <div
            v-if="editor"
            data-paper-micro-tools
            class="mb-2 flex flex-wrap items-center justify-end gap-0.5"
          >
            <span class="pr-1 text-caption tabular-nums text-ink-tertiary">{{ wordCount }} 字</span>
            <span class="mx-1 h-3.5 w-px bg-mist-line" aria-hidden="true" />
            <button
              v-for="btn in microTools"
              :key="btn.title"
              type="button"
              :title="btn.title"
              :aria-label="btn.title"
              :disabled="btn.disabled"
              :class="cn(
                'inline-flex size-6 items-center justify-center rounded-sm text-ink-tertiary transition-colors duration-150 ease-[var(--ease-paper)]',
                'hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                btn.active && 'bg-ink-indigo/10 text-ink-indigo',
                btn.disabled && 'pointer-events-none opacity-40',
              )"
              @click="btn.run"
            >
              <component :is="btn.icon" class="size-3.5" />
            </button>
            <slot name="micro-tools" />
          </div>

          <h2
            v-if="chapterTitle"
            data-paper-title
            class="mb-1 break-words text-center font-book text-lg font-semibold leading-snug text-ink"
          >{{ chapterTitle }}</h2>
          <p
            v-if="chapterTitle || hasChapter"
            data-paper-byline
            class="mb-5 text-center text-caption tracking-[0.08em] text-ink-tertiary"
          >{{ byline }}</p>
          <EditorContent :editor="editor" class="paper-editor" />
        </article>

        <!-- 浮动朱批层：仅在有朱批时占用右侧边际（宽屏；窄屏收进右侧抽屉） -->
        <div
          v-if="hasMarginNotes"
          data-note-layer
          class="pointer-events-none absolute inset-y-0 right-6 z-10 hidden w-[16.5rem] lg:right-10 lg:block"
          aria-label="朱批旁注"
        >
          <div
            v-for="note in visibleNotes"
            :key="note.id"
            class="pointer-events-auto absolute right-0"
            :style="{ top: `${layoutOf(note.id) ? Math.max(0, layoutOf(note.id)!.top) : -9999}px` }"
          >
            <VermilionNote :note="note" @adopt="emit('adopt', $event)" @dismiss="emit('dismiss', $event)" />
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style>
/* 稿纸正文：楷体、书卷行距（全局类供 ProseMirror 内容使用，非 scoped） */
.draft-paper-prose {
  font-family: var(--font-kai);
  font-size: 14.5px;
  line-height: 2.05;
  color: var(--ink);
  caret-color: var(--cinnabar);
}

.draft-paper-prose p {
  margin: 0 0 11px;
  text-indent: 2em;
}

.draft-paper-prose p.is-editor-empty:first-child::before {
  content: attr(data-placeholder);
  color: var(--mist);
  float: left;
  height: 0;
  pointer-events: none;
}

.draft-paper-prose h2 {
  font-family: var(--font-book);
  font-size: 1.05em;
  font-weight: 600;
  margin: 1.2em 0 0.6em;
}

.draft-paper-prose blockquote {
  border-left: 2px solid var(--mist-line);
  color: var(--ink-secondary);
  margin: 0.8em 0;
  padding-left: 1em;
}

.draft-paper-prose hr {
  border: none;
  border-top: 1px solid var(--mist-line);
  margin: 1.6em auto;
  width: 30%;
}

/* P4 引文角标：行内小角标，可聚焦回指 wiki 页；invalid 为校验未通过态 */
.draft-paper-prose .cite-mark {
  display: inline-block;
  margin: 0 0.15em;
  padding: 0 0.4em;
  border: 1px solid var(--mist-line);
  border-radius: 999px;
  background: var(--paper);
  color: var(--ink-indigo);
  font-family: var(--font-caption, sans-serif);
  font-size: 0.72em;
  line-height: 1.5;
  vertical-align: super;
  cursor: pointer;
}

.draft-paper-prose .cite-mark:focus-visible {
  outline: 2px solid var(--ink-indigo);
  outline-offset: 1px;
}

.draft-paper-prose .cite-mark--invalid {
  border-color: var(--cinnabar-line);
  background: var(--cinnabar-wash);
  color: var(--cinnabar);
  text-decoration: line-through;
}

/* 朱批锚定段落：纸面淡朱晕 + 细朱线纵贯 */
.draft-paper-prose .vermilion-anchor {
  background: linear-gradient(to right, rgba(180, 68, 59, 0.04), transparent 24%);
  box-shadow: inset 2px 0 0 var(--cinnabar-line);
}

/* 锚点定位闪烁：两下朱砂晕开（QA #02） */
@keyframes anchor-flash-ink {
  0%, 100% { background: transparent; }
  25%, 60% { background: rgba(180, 68, 59, 0.14); }
}

.draft-paper-prose .anchor-flash {
  animation: anchor-flash-ink 1.6s ease;
}
</style>
