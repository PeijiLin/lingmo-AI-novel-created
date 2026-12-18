<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { queryRun } from '@/api/pipeline'
import { buildReplaySteps, type ReplayStep, type StageArtifact } from '@/utils/demoReplay'
import { formatClockTime } from '@/utils/datetime'
import { Button } from '@/components/ui'
import InkError from '@/components/base/InkError.vue'

const props = defineProps<{ runId: number | null }>()
const emit = defineEmits<{ exit: [] }>()

const steps = ref<ReplayStep[]>([])
const active = ref(0)
const playing = ref(false)
const loading = ref(false)
const error = ref<string | null>(null)
let timer: ReturnType<typeof setInterval> | null = null

async function load() {
  if (props.runId == null) { steps.value = []; error.value = '请输入有效的运行 ID'; return }
  loading.value = true
  error.value = null
  try {
    const run = await queryRun(props.runId)
    steps.value = buildReplaySteps(run.artifacts as unknown as StageArtifact[])
    active.value = 0
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
    steps.value = []
  } finally {
    loading.value = false
  }
}

watch(() => props.runId, load, { immediate: true })

function play() {
  if (timer) return
  playing.value = true
  timer = setInterval(() => {
    if (active.value >= steps.value.length - 1) { pause(); return }
    active.value += 1
  }, 1200)
}
function pause() {
  playing.value = false
  if (timer) { clearInterval(timer); timer = null }
}
function reset() { pause(); active.value = 0 }
function exit() { pause(); emit('exit') }

onBeforeUnmount(() => pause())
</script>

<template>
  <div class="flex h-full min-h-0 flex-col bg-paper-surface p-4">
    <div class="mb-3 flex items-center gap-2">
      <span class="font-book text-sm font-semibold text-ink">演示模式</span>
      <span class="text-caption text-ink-tertiary">运行 #{{ runId ?? '—' }}</span>
      <div class="ml-auto flex gap-2">
        <Button size="sm" variant="ghost" @click="reset">重置</Button>
        <Button size="sm" :variant="playing ? 'outline' : 'cinnabar'" @click="playing ? pause() : play()" :disabled="steps.length === 0">
          {{ playing ? '暂停' : '播放' }}
        </Button>
        <Button size="sm" variant="ghost" @click="exit">退出</Button>
      </div>
    </div>
    <p v-if="loading" class="text-xs text-ink-tertiary">加载中…</p>
    <InkError
      v-else-if="error"
      compact
      title="回放不可用"
      :description="error"
      :retryable="runId != null"
      @retry="load"
    />
    <p v-else-if="steps.length === 0" class="text-xs text-ink-tertiary">没有可回放的阶段。</p>
    <div v-else class="flex-1 overflow-y-auto space-y-3">
      <div
        v-for="(s, i) in steps"
        :key="s.key"
        data-replay-step
        class="rounded-md border p-3 transition-colors"
        :class="i === active ? 'border-cinnabar bg-cinnabar-wash' : i < active ? 'border-mist-line bg-paper' : 'border-mist-line/40 opacity-50'"
      >
        <div class="flex items-baseline gap-2 text-caption">
          <span class="font-semibold text-ink">{{ s.label }}</span>
          <span v-if="s.round != null" class="text-ink-tertiary">第 {{ s.round }} 轮</span>
          <span v-if="s.createdAt" class="ml-auto text-ink-tertiary">{{ formatClockTime(s.createdAt) }}</span>
        </div>
        <p v-if="s.text" class="mt-1 whitespace-pre-wrap text-sm text-ink">{{ s.text }}</p>
      </div>
    </div>
  </div>
</template>
