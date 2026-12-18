<script setup lang="ts">
/**
 * 新建章节弹窗：三要素手填 + AI 预览生成（S2）。
 * 状态机：idle → generating → review → creating/closed
 */
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { Copy, Download } from 'lucide-vue-next'
import { Button, Dialog, Input, Select, Textarea } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import { copyPlainText } from '@/utils/clipboard'
import { downloadTextFile } from '@/utils/download'
import StreamingInkText from './StreamingInkText.vue'
import PipelineScroll from './PipelineScroll.vue'
import type { ChapterDraftInput } from '@/api/chapters'
import type { CreationMode } from '@/api/types'
import { useChapterGeneration } from '@/composables/useChapterGeneration'
import { countWords, tiptapDocToPlainText, textToTiptapDoc } from '@/utils/tiptap'
import { sanitizeDraftText } from '@/utils/draftText'
import { mergeGeneratedDraft, type DraftFields } from '@/utils/chapterCreate'
import { parsePositiveInt } from '@/utils/validation'
import type { JSONContent } from '@tiptap/vue-3'

const props = withDefaults(
  defineProps<{
    open?: boolean
    bookId: number
    bookName?: string
    nextNumber?: number
    creating?: boolean
  }>(),
  { open: false, nextNumber: 1, creating: false },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  create: [payload: ChapterDraftInput]
}>()

const phase = ref<'idle' | 'generating' | 'review'>('idle')
const confirmClose = ref(false)
const form = reactive({ title: '', synopsis: '', body: '', idea: '', targetWordCount: '', pov: '' })
const aiSuggestion = reactive<DraftFields>({ title: '', synopsis: '', body: '' })
const mode = ref<CreationMode>('REFINED')
const modeOptions = [
  { label: '稳稿 STANDARD', value: 'STANDARD' },
  { label: '精修 REFINED（推荐）', value: 'REFINED' },
  { label: '极致 PRECISE', value: 'PRECISE' },
  { label: '快笔 FAST', value: 'FAST' },
]

const gen = useChapterGeneration()
const toast = useToast()
const bodyRef = ref<HTMLDivElement | null>(null)
const stickToBottom = ref(true)
const NEAR_BOTTOM_PX = 24
/** AI 生成的原始结构稿：正文编辑区未被改动时直接采用，避免「结构 → 纯文本 → 再解析」丢 mark */
const generatedContent = ref<JSONContent | null>(null)
const generatedBodyText = ref('')

const titleLength = computed(() => form.title.trim().length)
const synopsisLength = computed(() => form.synopsis.trim().length)
const bodyWordCount = computed(() => countWords(form.body))

/** 全文 = 章名 + 简介 + 正文，供复制/导出；空段自动省略 */
const fullDraftText = computed(() =>
  [form.title.trim(), form.synopsis.trim(), form.body.trim()].filter(Boolean).join('\n\n'),
)

async function copyWithFeedback(text: string, label: string) {
  const ok = await copyPlainText(text.trim())
  if (ok) toast.success(label)
  else toast.warning('复制失败', '请手动选中文本复制')
}

function copyBody() {
  void copyWithFeedback(form.body, '正文已复制')
}

function copyFullDraft() {
  void copyWithFeedback(fullDraftText.value, '章名、简介与正文已复制')
}

function saveTxt() {
  if (!fullDraftText.value) {
    toast.warning('没有可保存的内容')
    return
  }
  downloadTextFile(form.title.trim() || `第${props.nextNumber}章`, fullDraftText.value)
  toast.success('草稿已导出', '文件保存在浏览器下载目录')
}

function resetForm() {
  form.title = `第${props.nextNumber}章`
  form.synopsis = ''
  form.body = ''
  form.idea = ''
  form.targetWordCount = ''
  form.pov = ''
  Object.assign(aiSuggestion, { title: '', synopsis: '', body: '' })
  generatedContent.value = null
  generatedBodyText.value = ''
  mode.value = 'REFINED'
  phase.value = 'idle'
  confirmClose.value = false
  stickToBottom.value = true
}

watch(
  () => props.open,
  (open) => {
    if (open) resetForm()
    else if (gen.state.running) gen.abort()
  },
)

watch(
  () => gen.state.streamText,
  async (text, previous) => {
    if (!text || (previous && text.length < previous.length)) stickToBottom.value = true
    if (phase.value === 'generating' && stickToBottom.value) {
      await nextTick()
      const el = bodyRef.value
      if (el) el.scrollTop = el.scrollHeight
    }
  },
)

function onBodyScroll() {
  const el = bodyRef.value
  if (!el) return
  stickToBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight <= NEAR_BOTTOM_PX
}

function onOpenChange(value: boolean) {
  // 生成中或已有 AI 结果未落库：关闭前二次确认，避免静默丢掉可复制的产物
  if (!value && (phase.value === 'generating' || phase.value === 'review')) {
    confirmClose.value = true
    return
  }
  if (!value) resetForm()
  emit('update:open', value)
}

function forceClose() {
  gen.abort()
  resetForm()
  emit('update:open', false)
}

async function startGenerate() {
  if (gen.state.running || props.creating) return
  const count = parsePositiveInt(form.targetWordCount)
  if (form.targetWordCount.trim() && count === undefined) return
  phase.value = 'generating'
  confirmClose.value = false
  try {
    const draft = await gen.generate(
      {
        bookId: props.bookId,
        userInput: form.idea.trim(),
        // F4：请求 title 是书名；章名走 outline.chapterTitle
        title: props.bookName,
        creationType: '预览',
        mode: mode.value,
        maxRewriteRounds: mode.value === 'FAST' ? undefined : 2,
        targetWordCount: count,
        pov: form.pov.trim() || undefined,
      },
      `第${props.nextNumber}章`,
    )
    const generatedBody = tiptapDocToPlainText(draft.content as Parameters<typeof tiptapDocToPlainText>[0])
    generatedContent.value = (draft.content as JSONContent) ?? null
    generatedBodyText.value = generatedBody
    const merged = mergeGeneratedDraft(
      { title: form.title, synopsis: form.synopsis, body: form.body },
      { title: draft.title, synopsis: draft.synopsis, body: generatedBody },
    )
    form.title = merged.form.title
    form.synopsis = merged.form.synopsis
    form.body = merged.form.body
    Object.assign(aiSuggestion, merged.suggestions)
    phase.value = 'review'
  } catch {
    // 错误文案由 gen.state.error 展示；保留弹窗内容供用户手填/重试
    phase.value = 'idle'
  }
}

function stopGenerate() {
  gen.abort()
  phase.value = 'idle'
}

function extractSynopsis() {
  form.synopsis = firstParagraph(form.body).slice(0, 200)
}

function firstParagraph(text: string): string {
  return text.split(/\r?\n+/).map((p) => p.trim()).find((p) => p.length > 0) ?? ''
}

function submit() {
  if (props.creating) return
  // 不在提交时重置：创建失败（如网络/校验错误）时保留全部 AI 生成内容，便于重试或复制
  emit('create', {
    title: form.title.trim() || `第${props.nextNumber}章`,
    synopsis: form.synopsis.trim(),
    content:
      generatedContent.value && form.body.trim() === generatedBodyText.value.trim()
        ? generatedContent.value
        : textToTiptapDoc(form.body),
    wordCount: bodyWordCount.value,
  })
}
</script>

<template>
  <Dialog
    :open="open"
    title="新建章节"
    :description="`将创建第 ${nextNumber} 章，三项均可留空后补写。`"
    width="lg"
    content-class="max-h-[86vh] overflow-y-auto"
    @update:open="onOpenChange"
  >
    <div v-if="phase === 'generating'" class="space-y-3">
      <div class="flex items-center gap-3">
        <PipelineScroll
          compact
          class="min-w-0 flex-1"
          :mode="mode"
          :stages="gen.state.stages"
          :current-stage="gen.state.currentStage"
          :running="gen.state.running"
          :error="gen.state.error"
          :degraded="gen.state.degraded"
          :aborted="gen.state.aborted"
        />
        <span class="shrink-0 text-xs text-ink-tertiary">{{ countWords(gen.state.streamText) }} 字</span>
      </div>
      <div
        ref="bodyRef"
        class="max-h-72 overflow-y-auto rounded-md border border-mist-line bg-paper-surface px-3 py-2"
        aria-label="流式正文预览"
        @scroll="onBodyScroll"
      >
        <StreamingInkText :text="sanitizeDraftText(gen.state.streamText)" streaming />
        <p v-if="!gen.state.streamText" class="text-xs text-ink-tertiary">正在策划与落笔…</p>
      </div>
      <p class="text-xs text-ink-tertiary">可随时停止接收；服务端可能仍在收尾，本次消耗不可退。</p>
      <div class="flex justify-end gap-2">
        <Button variant="outline" @click="stopGenerate">停止</Button>
        <Button variant="ghost" @click="confirmClose = true">收起</Button>
      </div>
    </div>

    <div v-else class="space-y-4">
      <label class="block">
        <span class="mb-1 flex items-center justify-between text-xs text-ink-secondary">
          <span>章节名</span>
          <span class="flex items-center gap-2">
            <button
              v-if="phase === 'review' && aiSuggestion.title && aiSuggestion.title !== form.title"
              type="button"
              class="text-cinnabar hover:underline"
              @click="form.title = aiSuggestion.title"
            >用 AI 章名</button>
            <span :class="titleLength > 50 ? 'text-cinnabar' : 'text-ink-tertiary'">{{ titleLength }}/50</span>
          </span>
        </span>
        <Input v-model="form.title" placeholder="第1章" maxlength="50" />
      </label>

      <label class="block">
        <span class="mb-1 flex items-center justify-between text-xs text-ink-secondary">
          <span>简介</span>
          <span class="flex items-center gap-2">
            <button
              v-if="phase === 'review' && aiSuggestion.synopsis && aiSuggestion.synopsis !== form.synopsis"
              type="button"
              class="text-cinnabar hover:underline"
              @click="form.synopsis = aiSuggestion.synopsis"
            >用 AI 简介</button>
            <button
              v-if="phase === 'review' && !form.synopsis"
              type="button"
              class="text-cinnabar hover:underline"
              @click="extractSynopsis"
            >
              从正文提取
            </button>
            <span
              v-if="!(phase === 'review' && !form.synopsis)"
              :class="synopsisLength > 200 ? 'text-cinnabar' : 'text-ink-tertiary'"
            >{{ synopsisLength }}/200</span>
          </span>
        </span>
        <Textarea v-model="form.synopsis" :rows="3" maxlength="200" placeholder="一句话说明本章要发生什么…" />
      </label>

      <div class="block">
        <span class="mb-1 flex items-center justify-between text-xs text-ink-secondary">
          <span>正文</span>
          <span class="text-ink-tertiary">{{ bodyWordCount }} 字</span>
        </span>
        <Textarea v-model="form.body" :rows="8" placeholder="落笔即开篇；也可创建后在稿纸中继续写…" />
        <div class="mt-2 flex flex-wrap items-center gap-3 text-xs">
          <button type="button" class="flex items-center gap-1 text-ink-secondary hover:text-ink" @click="copyBody">
            <Copy class="size-3" />复制正文
          </button>
          <button type="button" class="flex items-center gap-1 text-ink-secondary hover:text-ink" @click="copyFullDraft">
            <Copy class="size-3" />复制全文
          </button>
          <button type="button" class="flex items-center gap-1 text-ink-secondary hover:text-ink" @click="saveTxt">
            <Download class="size-3" />保存为 .txt
          </button>
        </div>
        <details
          v-if="phase === 'review' && aiSuggestion.body && aiSuggestion.body !== form.body"
          class="mt-2 rounded-md border border-dashed border-mist-line px-3 py-2 text-xs text-ink-tertiary"
        >
          <summary class="cursor-pointer select-none text-ink-secondary">AI 建议正文（未替换你的正文）</summary>
          <p class="mt-2 line-clamp-4 whitespace-pre-wrap leading-5">{{ aiSuggestion.body }}</p>
          <div class="mt-2 flex gap-2">
            <Button variant="outline" size="sm" @click="form.body = aiSuggestion.body">
              替换为 AI 正文
            </Button>
            <Button variant="ghost" size="sm" @click="copyWithFeedback(aiSuggestion.body, 'AI 建议正文已复制')">
              复制 AI 正文
            </Button>
          </div>
        </details>
      </div>

      <p v-if="gen.state.error && phase === 'idle'" class="rounded-md bg-cinnabar/8 px-3 py-2 text-xs text-cinnabar">
        {{ gen.state.error }}
      </p>
      <p v-if="phase === 'review' && gen.state.outlineFallback" class="text-xs text-cinnabar">
        大纲不可用，已用默认章名与正文首段填充简介，可手动修改。
      </p>
      <p v-if="phase === 'review' && gen.state.degraded" class="text-xs text-ink-tertiary">本次生成发生预算或链路降级，内容仍可编辑后采用。</p>

      <details class="rounded-md border border-dashed border-mist-line px-3 py-2 text-xs text-ink-tertiary">
        <summary class="cursor-pointer select-none text-ink-secondary">AI 辅助生成</summary>
        <div class="mt-3 space-y-3">
          <Textarea v-model="form.idea" :rows="2" placeholder="创作想法（可留空，服务端会用默认意图）" />
          <label class="block">
            <span class="mb-1 block text-ink-secondary">模式</span>
            <Select v-model="mode" :options="modeOptions" />
          </label>
          <div class="grid grid-cols-2 gap-3">
            <Input v-model="form.targetWordCount" placeholder="目标字数（正整数）" />
            <Input v-model="form.pov" placeholder="叙事视角（可选）" />
          </div>
          <p class="leading-relaxed">生成约 1–3 分钟。三项均为辅助填充，采用前可逐项修改；放弃不写入章节。</p>
        </div>
      </details>
    </div>

    <div v-if="confirmClose" class="mt-3 rounded-md border border-cinnabar/30 bg-cinnabar/8 px-3 py-2 text-xs text-ink">
      <p v-if="phase === 'generating'">生成中，关闭将放弃本次结果（已消耗不可退）。</p>
      <p v-else>本次 AI 结果尚未写入章节，关闭后需重新生成；建议先复制或保存为 .txt。</p>
      <div class="mt-2 flex justify-end gap-2">
        <Button variant="ghost" size="sm" @click="confirmClose = false">{{ phase === 'generating' ? '继续生成' : '继续编辑' }}</Button>
        <Button variant="outline" size="sm" @click="forceClose">确认关闭</Button>
      </div>
    </div>

    <template #footer>
      <template v-if="phase === 'generating'">
        <Button variant="ghost" @click="onOpenChange(false)">收起（不关闭）</Button>
      </template>
      <template v-else-if="phase === 'review'">
        <Button variant="ghost" @click="resetForm">放弃</Button>
        <Button variant="outline" :disabled="props.creating" @click="startGenerate">重新生成</Button>
        <Button variant="cinnabar" :loading="props.creating" @click="submit">采用并创建</Button>
      </template>
      <template v-else>
        <Button variant="ghost" :disabled="props.creating" @click="emit('update:open', false)">取消</Button>
        <Button variant="outline" :disabled="props.creating || gen.state.running" @click="startGenerate">AI 生成</Button>
        <Button variant="default" :loading="props.creating" @click="submit">直接创建</Button>
      </template>
    </template>
  </Dialog>
</template>
