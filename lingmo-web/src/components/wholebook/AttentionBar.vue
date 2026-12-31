<script setup lang="ts">
/**
 * 注意力条（中栏顶部常驻，仅最高优先级 1 项 + 「还有 N 项」展开）：
 * 把原先堆在正文上方的 8 类状态卡合并为固定优先级队列：
 * 已取消 ＞ 试写确认 ＞ 作者问询 ＞ 规划提案 ＞ 卷末审查 ＞ 采用阻断 ＞ 采用冲突。
 * 无待办时不渲染，正文直接顶到章头。
 */
import { computed, ref, watch } from 'vue'
import { Button, Input } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { BookExecutionMode } from '@/api/wholeBook'

type AttentionKind = 'cancelled' | 'trial' | 'request' | 'proposal' | 'review' | 'blocked' | 'conflicts'

interface AttentionItem {
  key: AttentionKind
  label: string
  message: string
}

const emit = defineEmits<{
  (e: 'open-dialogue'): void
  (e: 'open-todo'): void
  (e: 'locate', ordinal: number): void
}>()

const store = useWholeBook()
const {
  run, runBusy, runActions, awaitingTrial, pendingRequest, pendingProposal,
  adoptionBlocked, blockingChapter, conflicts, review, reviewBusy,
} = store
const autonomousEnabled = computed(() => store.autonomousEnabled?.value ?? true)

const busy = (name: typeof runBusy.value) => runBusy.value === name

const blockingReason = computed(() => {
  const chapter = blockingChapter.value
  if (!chapter) return ''
  if (chapter.status === 'RUNNING') return '生成中，请等待完成'
  if (chapter.status === 'CHECKING_CONTINUITY') return '连续性检查中，请稍候'
  if (chapter.status === 'RETRY_WAIT') return '等待重试，请稍候'
  if (chapter.status === 'NEEDS_ATTENTION') return '需处理，可重试或换版重写'
  if (chapter.status === 'PENDING') return '排队中，请稍候'
  return chapter.failureReason || '状态异常'
})

const canReview = computed(() => runActions.value.includes('review'))

const items = computed<AttentionItem[]>(() => {
  const detail = run.value
  if (!detail) return []
  const list: AttentionItem[] = []

  if (detail.run.status === 'CANCELLED') {
    list.push({
      key: 'cancelled',
      label: '任务已取消',
      message: '已取消任务不可恢复，未交付章节已作废；已采用的正文保留。可在当前确认规划上重新启动。',
    })
  }
  if (awaitingTrial.value) {
    list.push({
      key: 'trial',
      label: '试写确认',
      message: '首章试写已生成：可先审阅当前章候选，确认后继续，或指定末章缩减任务。',
    })
  }
  if (pendingRequest.value) {
    const request = pendingRequest.value
    list.push({
      key: 'request',
      label: request.requestType === 'REWRITE_AUTHORIZATION' ? '重写授权 · 等你裁定' : '导演问询 · 等你答复',
      message: [request.intro, request.question].filter(Boolean).join(' '),
    })
  } else if (pendingProposal.value) {
    list.push({
      key: 'proposal',
      label: '规划变更提案 · 待你裁定',
      message: `理由：${pendingProposal.value.reason}`,
    })
  }
  if (canReview.value && review.value?.status !== 'DONE') {
    const status = review.value?.status
    list.push({
      key: 'review',
      label: '卷末审查',
      message: status === 'GENERATING'
        ? '审查进行中，完成后自动刷新…'
        : status === 'FAILED'
          ? `审查失败：${review.value?.failureReason ?? '未知原因'}`
          : '章节就绪后可发起卷末审查：检查跨章冲突、伏笔回收、时间线与计划偏差。',
    })
  }
  if (adoptionBlocked.value && blockingChapter.value) {
    const chapter = blockingChapter.value
    list.push({
      key: 'blocked',
      label: '暂无法采用后续章节',
      message: `第 ${chapter.ordinal} 章尚未就绪（${blockingReason.value}），采用须从首个未采用章开始连续选择。`,
    })
  }
  if (conflicts.value.length) {
    const first = conflicts.value[0]
    list.push({
      key: 'conflicts',
      label: `采用冲突（${conflicts.value.length}）`,
      message: `${first.ordinal ? `第 ${first.ordinal} 章：` : ''}${first.message}`,
    })
  }
  return list
})

const head = computed(() => items.value[0] ?? null)
const rest = computed(() => items.value.slice(1))
const expanded = ref(false)

/* ---------------- 试写确认 ---------------- */

const trialEnd = ref('')

function confirmScope() {
  void store.resumeRun(Number(trialEnd.value) || undefined)
}

/* ---------------- 已取消：重启模式 ---------------- */

const restartMode = ref<BookExecutionMode>('WORKFLOW')

watch(autonomousEnabled, (enabled) => {
  if (!enabled && restartMode.value === 'AUTONOMOUS') {
    restartMode.value = 'WORKFLOW'
  }
}, { immediate: true })

/* ---------------- 定位 ---------------- */

function locateBlocking() {
  const chapter = blockingChapter.value
  if (chapter) emit('locate', chapter.ordinal)
  emit('open-todo')
}
</script>

<template>
  <section
    v-if="head"
    class="shrink-0 border-b px-4 py-2"
    :class="head.key === 'cancelled' ? 'border-mist-line bg-paper-surface' : 'border-cinnabar-line/60 bg-cinnabar-wash/70'"
    role="status"
    aria-label="待处理事项"
    data-attention-bar
    :data-attention-kind="head.key"
  >
    <div
      class="flex flex-wrap items-center gap-x-2 gap-y-1.5"
      :data-run-cancelled="head.key === 'cancelled' ? '' : undefined"
      :data-trial-confirm="head.key === 'trial' ? '' : undefined"
      :data-run-pending="head.key === 'request' || head.key === 'proposal' ? '' : undefined"
      :data-adoption-blocked="head.key === 'blocked' ? '' : undefined"
    >
      <span
        v-if="head.key !== 'cancelled'"
        class="inline-flex size-5 shrink-0 items-center justify-center rounded-full bg-cinnabar text-caption font-bold text-white"
        aria-hidden="true"
      >!</span>
      <span class="shrink-0 text-xs font-semibold text-ink">{{ head.label }}</span>
      <span class="min-w-0 flex-1 basis-48 truncate text-caption text-ink-secondary" :title="head.message">
        {{ head.message }}
      </span>

      <!-- 试写确认：条内直接办理 -->
      <template v-if="head.key === 'trial'">
        <span class="flex items-center gap-1">
          <Input v-model="trialEnd" class="h-7 w-20" inputmode="numeric" placeholder="末章" data-trial-end />
          <Button
            variant="outline"
            size="sm"
            :disabled="!trialEnd"
            :loading="busy('resuming')"
            data-trial-confirm-scope
            @click="confirmScope"
          >
            缩减到该章
          </Button>
        </span>
        <Button
          variant="cinnabar"
          size="sm"
          :loading="busy('resuming')"
          data-trial-confirm-all
          @click="store.resumeRun()"
        >
          确认继续全范围
        </Button>
        <Button variant="ghost" size="sm" :loading="busy('pausing')" data-trial-pause @click="store.pauseRun()">
          暂停
        </Button>
      </template>

      <!-- 问询 / 提案：主按钮聚焦右栏待办 -->
      <Button
        v-else-if="head.key === 'request' || head.key === 'proposal'"
        variant="default"
        size="sm"
        data-open-dialogue
        @click="emit('open-dialogue')"
      >
        {{ head.key === 'request' ? '去答复' : '去裁定' }}
      </Button>

      <!-- 卷末审查 -->
      <Button
        v-else-if="head.key === 'review' && review?.status !== 'GENERATING'"
        variant="outline"
        size="sm"
        :loading="reviewBusy"
        data-attention-review
        @click="store.createReview()"
      >
        {{ review ? '重试审查' : '发起审查' }}
      </Button>

      <!-- 采用阻断 -->
      <Button
        v-else-if="head.key === 'blocked'"
        variant="outline"
        size="sm"
        data-attention-locate
        @click="locateBlocking"
      >
        去处理
      </Button>

      <!-- 已取消：选择模式重新启动 -->
      <template v-else-if="head.key === 'cancelled'">
        <label class="flex items-center gap-1 text-caption text-ink-secondary">
          <input v-model="restartMode" type="radio" value="WORKFLOW" data-restart-mode-workflow />
          工作流
        </label>
        <label
          class="flex items-center gap-1 text-caption text-ink-secondary"
          :class="!autonomousEnabled && 'cursor-not-allowed opacity-60'"
          :title="autonomousEnabled ? undefined : '当前环境未开启自主导演'"
        >
          <input
            v-model="restartMode"
            type="radio"
            value="AUTONOMOUS"
            :disabled="!autonomousEnabled"
            data-restart-mode-autonomous
          />
          自主导演
        </label>
        <Button
          variant="default"
          size="sm"
          :loading="busy('creating')"
          data-restart-run
          @click="store.restartRun(restartMode)"
        >
          重新启动
        </Button>
      </template>

      <button
        v-if="rest.length"
        type="button"
        class="inline-flex shrink-0 items-center gap-0.5 rounded-sm px-1.5 py-0.5 text-caption font-medium text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :aria-expanded="expanded"
        data-attention-more
        @click="expanded = !expanded"
      >
        还有 {{ rest.length }} 项 {{ expanded ? '▴' : '▾' }}
      </button>
    </div>

    <!-- 采用冲突明细（最高项为冲突时展开） -->
    <ul v-if="head.key === 'conflicts'" class="mt-1 space-y-0.5" data-adopt-conflicts>
      <li v-for="(conflict, index) in conflicts" :key="index" class="text-caption text-cinnabar">
        {{ conflict.ordinal ? `第 ${conflict.ordinal} 章：` : '' }}{{ conflict.message }}
      </li>
    </ul>

    <!-- 其余待办：展开逐项办理 -->
    <ul
      v-if="expanded && rest.length"
      class="mt-2 space-y-1.5 border-t border-dashed border-mist-line/80 pt-2"
      data-attention-rest
    >
      <li
        v-for="item in rest"
        :key="item.key"
        class="flex flex-wrap items-center gap-x-2 gap-y-1 text-caption text-ink-secondary"
        :data-attention-item="item.key"
      >
        <b class="shrink-0 font-semibold text-ink">{{ item.label }}</b>
        <span class="min-w-0 flex-1 basis-44 truncate" :title="item.message">{{ item.message }}</span>
        <Button
          v-if="item.key === 'request' || item.key === 'proposal'"
          variant="outline"
          size="sm"
          data-open-dialogue
          @click="emit('open-dialogue')"
        >
          去答复
        </Button>
        <Button
          v-else-if="item.key === 'review' && review?.status !== 'GENERATING'"
          variant="outline"
          size="sm"
          :loading="reviewBusy"
          @click="store.createReview()"
        >
          {{ review ? '重试审查' : '发起审查' }}
        </Button>
        <Button v-else-if="item.key === 'blocked'" variant="outline" size="sm" @click="locateBlocking">
          去处理
        </Button>
      </li>
    </ul>
  </section>
</template>