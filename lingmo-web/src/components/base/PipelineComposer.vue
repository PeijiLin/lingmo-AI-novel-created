<script setup lang="ts">
/**
 * 创作台 Copilot 底部输入框（Mira 风格）：
 * - 顶部紧凑参数 chip 条（默认全折叠）：档位（四档模式 + 重写上限 + 流式/整章任务）、目标字数、叙事视角；
 * - 动作胶囊：续写 | 润色（选区时高亮显示已选字数）| 审校；
 * - HITL 激活时在输入框上方给出轻量上下文提示；
 * - 指令可留空直接一键运行，Enter 提交、Shift+Enter 换行、IME 合成态不误发。
 * 提交时绝不改写用户已选的 mode / maxRewriteRounds / action。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ArrowUp, ChevronDown, SlidersHorizontal, Square } from 'lucide-vue-next'
import { Button, Input, Select, Textarea } from '@/components/ui'
import type { CreationMode } from '@/api/types'
import type { AiAction, RunChannel } from '@/composables/useAiCreation'
import { cn } from '@/utils/cn'

const props = withDefaults(
  defineProps<{
    running: boolean
    hasSelection: boolean
    selectionLength?: number
    hitlActive?: boolean
  }>(),
  { selectionLength: 0, hitlActive: false },
)

const emit = defineEmits<{
  submit: []
  abort: []
}>()

const mode = defineModel<CreationMode>('mode', { required: true })
const maxRewriteRounds = defineModel<string>('maxRewriteRounds', { required: true })
const channel = defineModel<RunChannel>('channel', { required: true })
const action = defineModel<AiAction>('action', { required: true })
const targetWordCount = defineModel<string>('targetWordCount', { required: true })
const pov = defineModel<string>('pov', { required: true })
const directive = defineModel<string>('directive', { default: '' })

type PopoverKind = 'tier' | 'words' | 'pov' | null
const activePopover = ref<PopoverKind>(null)
const rootEl = ref<HTMLElement | null>(null)

interface ModeOption {
  value: CreationMode
  name: string
  tag: string
  desc: string
}

const modeOptions: ModeOption[] = [
  { value: 'FAST', name: '快笔', tag: 'FAST', desc: '单链路直写，最快出稿' },
  { value: 'STANDARD', name: '稳稿', tag: 'STANDARD', desc: '写作 + 审校回路，最多重写 N 轮' },
  { value: 'REFINED', name: '精修', tag: 'REFINED', desc: '立纲 → 落笔 → 审校 → 润色' },
  { value: 'PRECISE', name: '极致', tag: 'PRECISE', desc: '双稿并行择优，最慢最重' },
]

/** 审校强制 REFINED+：展示真实生效档位，不静默修改 mode model */
const effectiveMode = computed<CreationMode>(() => {
  if (action.value === '审校' && (mode.value === 'FAST' || mode.value === 'STANDARD')) return 'REFINED'
  return mode.value
})

const effectiveModeName = computed(
  () => modeOptions.find((opt) => opt.value === effectiveMode.value)?.name ?? '稳稿',
)

const tierChipLabel = computed(() => {
  const roundsPart = effectiveMode.value === 'FAST' ? '直写' : `${maxRewriteRounds.value}轮`
  const channelPart = channel.value === 'async' ? ' · 整章' : ''
  return `${effectiveModeName.value} · ${roundsPart}${channelPart}`
})

const wordsChipLabel = computed(() => {
  const v = targetWordCount.value.trim()
  return v ? `${v} 字` : '目标字数'
})

const povChipLabel = computed(() => {
  const v = pov.value.trim()
  return v || '视角'
})

const actionList: AiAction[] = ['续写', '润色', '审校']

function actionLabel(item: AiAction): string {
  if (item === '润色' && props.hasSelection) {
    return props.selectionLength > 0 ? `润色 · 已选 ${props.selectionLength} 字` : '润色 · 已选'
  }
  return item
}

const canSubmit = computed(() => {
  if (props.running) return false
  if (action.value === '润色' && !props.hasSelection) return false
  return true
})

const placeholderText = computed(() => {
  if (props.hitlActive) return '输入本轮审校修订指令（可留空按当前动作重跑）…'
  if (action.value === '润色') {
    return props.hasSelection
      ? '可选：补充润色要求（Enter 润色，Shift+Enter 换行）'
      : '请先在稿纸上选中要润色的文字'
  }
  if (action.value === '审校') return '可选：补充审校重点（Enter 审校，Shift+Enter 换行）'
  return '可选：告诉 AI 这一段怎么写（Enter 续写，Shift+Enter 换行）'
})

const submitLabel = computed(() => (channel.value === 'async' ? '提交任务' : `开始${action.value}`))

function togglePopover(kind: Exclude<PopoverKind, null>) {
  activePopover.value = activePopover.value === kind ? null : kind
}

function closePopover() {
  activePopover.value = null
}

function pickMode(value: CreationMode) {
  mode.value = value
}

function handleSubmit() {
  if (!canSubmit.value) return
  closePopover()
  emit('submit')
}

function onEscape(event: KeyboardEvent) {
  if (!activePopover.value) return
  event.preventDefault()
  event.stopPropagation()
  closePopover()
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && activePopover.value) {
    event.preventDefault()
    event.stopPropagation()
    closePopover()
    return
  }
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    handleSubmit()
  }
}

function onDocumentPointerDown(event: PointerEvent) {
  if (!activePopover.value || !rootEl.value) return
  const target = event.target as Node | null
  if (target && rootEl.value.contains(target)) return
  // Reka SelectPortal 渲染在 body 下，点击下拉选项时不关闭外层档位弹层
  if (target instanceof Element && target.closest('[data-reka-popper-content-wrapper], [role="listbox"]')) return
  closePopover()
}

function focusDirective() {
  rootEl.value?.querySelector<HTMLTextAreaElement>('[data-pipeline-directive]')?.focus()
}

defineExpose({ focusDirective })

onMounted(() => {
  document.addEventListener('pointerdown', onDocumentPointerDown)
})
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown)
})
</script>

<template>
  <div
    ref="rootEl"
    class="relative shrink-0 border-t border-mist-line bg-paper-surface px-3 pb-3 pt-2.5"
    data-pipeline-composer
    @keydown.escape="onEscape"
  >
    <!-- 档位参数浮层（默认关闭，向上展开不挤压对话滚动区） -->
    <div
      v-if="activePopover === 'tier'"
      class="absolute bottom-full left-3 right-3 z-30 mb-2 rounded-lg border border-mist-line bg-paper-surface p-3 shadow-overlay"
      role="dialog"
      aria-label="档位与通道参数"
      data-composer-tier-popover
      @keydown.escape.prevent.stop="closePopover"
    >
      <div class="flex items-center justify-between">
        <span class="font-book text-xs font-semibold text-ink">创作档位</span>
        <button
          type="button"
          class="text-caption text-ink-tertiary hover:text-ink"
          @click="closePopover"
        >
          收起
        </button>
      </div>
      <div class="mt-2 grid grid-cols-2 gap-1.5">
        <button
          v-for="opt in modeOptions"
          :key="opt.value"
          type="button"
          :data-mode-option="opt.value"
          :aria-pressed="effectiveMode === opt.value"
          :class="cn(
            'rounded-md border px-2.5 py-2 text-left transition-colors duration-150 ease-[var(--ease-paper)]',
            'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
            effectiveMode === opt.value
              ? 'border-ink-indigo/50 bg-ink-indigo/5 shadow-card'
              : 'border-mist-line bg-paper hover:border-ink-indigo/30',
          )"
          @click="pickMode(opt.value)"
        >
          <span class="flex items-center gap-1.5">
            <span :class="cn('font-book text-xs font-semibold', effectiveMode === opt.value ? 'text-ink-indigo' : 'text-ink')">
              {{ opt.name }}
            </span>
            <span class="text-caption text-ink-tertiary">{{ opt.tag }}</span>
          </span>
          <span class="mt-0.5 block text-caption leading-4 text-ink-secondary">{{ opt.desc }}</span>
        </button>
      </div>

      <div class="mt-2.5 flex items-center gap-2 border-t border-mist-line pt-2.5">
        <span class="shrink-0 text-xs text-ink-secondary">重写上限</span>
        <Select
          v-model="maxRewriteRounds"
          width-class="w-24"
          :options="[
            { label: '1 轮', value: '1' },
            { label: '2 轮', value: '2' },
            { label: '3 轮', value: '3' },
          ]"
          :disabled="effectiveMode === 'FAST'"
        />
        <div class="ml-auto flex items-center gap-2 text-xs text-ink-secondary">
          <label class="inline-flex cursor-pointer items-center gap-1">
            <input v-model="channel" type="radio" value="sync" class="accent-ink-indigo" name="composer-channel" />
            流式
          </label>
          <label class="inline-flex cursor-pointer items-center gap-1">
            <input v-model="channel" type="radio" value="async" class="accent-ink-indigo" name="composer-channel" />
            整章任务
          </label>
        </div>
      </div>
    </div>

    <!-- 目标字数浮层 -->
    <div
      v-if="activePopover === 'words'"
      class="absolute bottom-full left-3 right-3 z-30 mb-2 rounded-lg border border-mist-line bg-paper-surface p-3 shadow-overlay"
      role="dialog"
      aria-label="目标字数设置"
      data-composer-words-popover
      @keydown.escape.prevent.stop="closePopover"
    >
      <div class="mb-1.5 flex items-center justify-between">
        <label class="text-xs font-semibold text-ink" for="composer-words-field">目标字数</label>
        <button type="button" class="text-caption text-ink-tertiary hover:text-ink" @click="closePopover">完成</button>
      </div>
      <Input
        id="composer-words-field"
        v-model="targetWordCount"
        data-composer-words-input
        inputmode="numeric"
        placeholder="不限（正整数）"
        @keydown.enter.prevent="closePopover"
        @keydown.escape.prevent.stop="closePopover"
      />
    </div>

    <!-- 叙事视角浮层 -->
    <div
      v-if="activePopover === 'pov'"
      class="absolute bottom-full left-3 right-3 z-30 mb-2 rounded-lg border border-mist-line bg-paper-surface p-3 shadow-overlay"
      role="dialog"
      aria-label="叙事视角设置"
      data-composer-pov-popover
      @keydown.escape.prevent.stop="closePopover"
    >
      <div class="mb-1.5 flex items-center justify-between">
        <label class="text-xs font-semibold text-ink" for="composer-pov-field">叙事视角</label>
        <button type="button" class="text-caption text-ink-tertiary hover:text-ink" @click="closePopover">完成</button>
      </div>
      <Input
        id="composer-pov-field"
        v-model="pov"
        data-composer-pov-input
        maxlength="40"
        placeholder="如：第一人称 / 第三人称限知"
        @keydown.enter.prevent="closePopover"
        @keydown.escape.prevent.stop="closePopover"
      />
    </div>

    <!-- 紧凑参数 chip 条 -->
    <div class="flex flex-wrap items-center gap-1.5">
      <button
        type="button"
        data-composer-tier-chip
        :aria-expanded="activePopover === 'tier' ? 'true' : 'false'"
        aria-haspopup="dialog"
        :class="cn(
          'inline-flex h-7 items-center gap-1 rounded-full border px-2.5 text-xs transition-colors duration-150',
          'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
          activePopover === 'tier'
            ? 'border-ink-indigo/50 bg-ink-indigo/5 text-ink-indigo'
            : 'border-mist-line bg-paper text-ink-secondary hover:border-ink-indigo/30 hover:text-ink',
        )"
        @click="togglePopover('tier')"
      >
        <SlidersHorizontal class="size-3" aria-hidden="true" />
        <span>{{ tierChipLabel }}</span>
        <ChevronDown class="size-3 opacity-70" aria-hidden="true" />
      </button>

      <button
        type="button"
        data-composer-words-chip
        :aria-expanded="activePopover === 'words' ? 'true' : 'false'"
        aria-haspopup="dialog"
        :class="cn(
          'inline-flex h-7 items-center rounded-full border px-2.5 text-xs transition-colors duration-150',
          'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
          targetWordCount.trim() || activePopover === 'words'
            ? 'border-ink-indigo/40 bg-ink-indigo/5 text-ink-indigo'
            : 'border-mist-line bg-paper text-ink-secondary hover:border-ink-indigo/30 hover:text-ink',
        )"
        @click="togglePopover('words')"
      >
        {{ wordsChipLabel }}
      </button>

      <button
        type="button"
        data-composer-pov-chip
        :aria-expanded="activePopover === 'pov' ? 'true' : 'false'"
        aria-haspopup="dialog"
        :class="cn(
          'inline-flex h-7 max-w-[9rem] items-center truncate rounded-full border px-2.5 text-xs transition-colors duration-150',
          'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
          pov.trim() || activePopover === 'pov'
            ? 'border-ink-indigo/40 bg-ink-indigo/5 text-ink-indigo'
            : 'border-mist-line bg-paper text-ink-secondary hover:border-ink-indigo/30 hover:text-ink',
        )"
        @click="togglePopover('pov')"
      >
        {{ povChipLabel }}
      </button>
    </div>

    <!-- 动作胶囊行 -->
    <div class="mt-2 flex flex-wrap items-center gap-1.5" role="group" aria-label="创作动作">
      <button
        v-for="item in actionList"
        :key="item"
        type="button"
        :data-composer-action="item"
        :aria-pressed="action === item"
        :class="cn(
          'inline-flex h-7 items-center rounded-full border px-2.5 text-xs font-medium transition-colors duration-150',
          'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
          action === item
            ? item === '润色' && hasSelection
              ? 'border-cinnabar/40 bg-cinnabar-wash text-cinnabar'
              : 'border-ink-indigo/40 bg-ink-indigo/10 text-ink-indigo'
            : item === '润色' && hasSelection
              ? 'border-cinnabar/30 bg-cinnabar-wash/60 text-cinnabar hover:border-cinnabar/50'
              : 'border-mist-line bg-paper-surface text-ink-secondary hover:border-ink-indigo/30 hover:text-ink',
        )"
        @click="action = item"
      >
        {{ actionLabel(item) }}
      </button>
    </div>

    <!-- HITL 上下文提示胶囊 -->
    <p
      v-if="hitlActive"
      data-composer-hitl-hint
      class="mt-2 inline-flex items-center rounded-full border border-cinnabar-line/70 bg-cinnabar-wash px-2.5 py-0.5 text-caption text-cinnabar"
    >
      当前输入将作为本轮审校修订指令
    </p>

    <!-- 指令输入框 + 发送/停止 -->
    <div class="mt-2 rounded-lg border border-mist-line bg-paper p-1.5 transition-colors focus-within:border-ink-indigo/50 focus-within:ring-2 focus-within:ring-ink-indigo/15">
      <Textarea
        v-model="directive"
        data-pipeline-directive
        :rows="2"
        :disabled="running"
        :placeholder="placeholderText"
        aria-label="AI 创作指令"
        class="resize-none border-0 bg-transparent px-1.5 py-1 text-sm leading-5 shadow-none hover:border-0 focus:border-0 focus:ring-0"
        @keydown="onKeydown"
      />
      <div class="mt-1 flex items-center justify-between gap-2 px-1">
        <span class="text-caption text-ink-tertiary">Enter 发送 · Shift+Enter 换行</span>
        <Button
          v-if="!running"
          variant="default"
          size="sm"
          :disabled="!canSubmit"
          data-composer-submit
          @click="handleSubmit"
        >
          <ArrowUp class="size-3.5" aria-hidden="true" />
          {{ submitLabel }}
        </Button>
        <Button
          v-else
          variant="outline"
          size="sm"
          data-composer-abort
          @click="emit('abort')"
        >
          <Square class="size-3.5" aria-hidden="true" />
          停止生成
        </Button>
      </div>
    </div>
  </div>
</template>
