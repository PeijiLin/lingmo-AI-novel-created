import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { defineComponent, h, ref } from 'vue'
import type { BookRunChapter } from '@/api/wholeBook'
import type { LiveChapterDraft } from '@/composables/useWholeBookStream'
import type { PlanSpineChapter } from '@/utils/planProgress'
import CockpitChapterCard from '../CockpitChapterCard.vue'
import {
  injectStudioShell,
  provideStudioShell,
  type StudioShellContext,
  type StudioWorkspaceMode,
} from '../studioShell'

function makeRunChapter(overrides: Partial<BookRunChapter> = {}): BookRunChapter {
  return {
    chapterKey: 'k2',
    ordinal: 2,
    status: 'READY',
    attempt: 1,
    candidateId: 21,
    continuityReady: true,
    targetWords: 800,
    actualWords: 969,
    ...overrides,
  }
}

function makeSpineChapter(overrides: Partial<PlanSpineChapter> = {}): PlanSpineChapter {
  return {
    ordinal: 2,
    title: '薄冰',
    state: 'ready',
    operationalState: 'ready',
    symbol: '●',
    text: '待采用',
    tone: 'success',
    selectable: true,
    inRunRange: true,
    ariaLabel: '第 2 章 薄冰，待采用',
    planCard: {
      chapterKey: 'k2',
      title: '薄冰',
      objective: '冰下寻铃',
      plotTurn: '缠着红线',
      targetWords: 800,
    },
    runChapter: makeRunChapter(),
    ...overrides,
  }
}

describe('CockpitChapterCard · 驾驶舱单章卡片', () => {
  it('渲染两位序号、标题、双通道状态、字数进度、规划摘要与行内操作并派发事件', async () => {
    const runChapter = makeRunChapter()
    const chapter = makeSpineChapter({ runChapter })

    const wrapper = mount(CockpitChapterCard, {
      props: { index: 0, chapter },
    })

    expect(wrapper.text()).toContain('01')
    expect(wrapper.text()).toContain('薄冰')
    expect(wrapper.text()).toContain('● 待采用')
    expect(wrapper.text()).toContain('969 / 800 字')
    expect(wrapper.text()).toContain('冰下寻铃')

    const inspectBtn = wrapper.find('[data-card-inspect="2"]')
    const adoptBtn = wrapper.find('[data-card-adopt="2"]')
    const rewriteBtn = wrapper.find('[data-card-rewrite="2"]')
    expect(inspectBtn.text()).toBe('审阅正文')
    expect(adoptBtn.text()).toBe('采用')
    expect(rewriteBtn.text()).toBe('重写')

    // 严禁使用朱砂实心按钮
    for (const btn of wrapper.findAll('button')) {
      expect(btn.classes()).not.toContain('bg-cinnabar')
    }
    expect(adoptBtn.classes()).toContain('border-mist-line')
    expect(rewriteBtn.classes()).toContain('text-ink-secondary')

    await adoptBtn.trigger('click')
    expect(wrapper.emitted('adopt')).toEqual([[runChapter]])
    expect(wrapper.emitted('inspect')).toBeUndefined()

    await rewriteBtn.trigger('click')
    expect(wrapper.emitted('rewrite')).toEqual([[runChapter]])
    expect(wrapper.emitted('inspect')).toBeUndefined()

    await inspectBtn.trigger('click')
    expect(wrapper.emitted('inspect')).toEqual([[2]])

    await wrapper.find('[data-cockpit-card="2"]').trigger('click')
    expect(wrapper.emitted('inspect')).toEqual([[2], [2]])

    wrapper.unmount()
  })

  it('RUNNING 且有 liveDraft 时展示实时字数、去标记流式片段、执笔阶段与脉冲光标', () => {
    const runChapter = makeRunChapter({
      status: 'RUNNING',
      continuityReady: false,
      candidateId: null,
      actualWords: 0,
      currentStage: 'WRITING',
    })
    const chapter = makeSpineChapter({
      state: 'running',
      operationalState: 'running',
      symbol: '◐',
      text: '进行中',
      tone: 'indigo',
      runChapter,
    })
    const liveDraft: LiveChapterDraft = {
      chapterKey: 'k2',
      ordinal: 2,
      stage: 'WRITING',
      status: 'STREAMING',
      text: '风雪夜归人，怀里揣着[wiki:copper_bell]冰凉的铁盒。',
      words: 420,
    }

    const wrapper = mount(CockpitChapterCard, {
      props: { index: 1, chapter, liveDraft },
    })

    expect(wrapper.text()).toContain('02')
    expect(wrapper.text()).toContain('420 / 800 字')
    expect(wrapper.text()).toContain('风雪夜归人，怀里揣着冰凉的铁盒。')
    expect(wrapper.text()).not.toContain('[wiki:copper_bell]')

    const writingStep = wrapper.find('[data-card-stage="writing"]')
    expect(writingStep.exists()).toBe(true)
    expect(writingStep.attributes('data-stage-state')).toBe('active')
    expect(writingStep.text()).toContain('执笔')

    expect(wrapper.find('[data-card-live-caret]').exists()).toBe(true)

    wrapper.unmount()
  })

  it('NEEDS_ATTENTION 或存在阻断/高优问题时展示冲突微徽章并触发 handle-conflict', async () => {
    const runChapter = makeRunChapter({
      status: 'NEEDS_ATTENTION',
      continuityReady: false,
      pendingContinuityCount: 2,
      highReviewIssueCount: 1,
    })
    const chapter = makeSpineChapter({
      state: 'blocked',
      operationalState: 'blocked',
      symbol: '!',
      text: '卡点',
      tone: 'warning',
      runChapter,
    })

    const wrapper = mount(CockpitChapterCard, {
      props: { index: 2, chapter },
    })

    expect(wrapper.text()).toContain('! 2 项阻断')
    expect(wrapper.text()).toContain('! 1 条高优')
    expect(wrapper.find('[data-cockpit-card="2"]').classes()).toContain('bg-cinnabar-wash/35')

    const conflictBtn = wrapper.find('[data-card-conflict="2"]')
    expect(conflictBtn.exists()).toBe(true)
    expect(conflictBtn.classes()).toContain('border-cinnabar-line')
    expect(conflictBtn.classes()).toContain('text-cinnabar')
    expect(conflictBtn.classes()).not.toContain('bg-cinnabar')
    await conflictBtn.trigger('click')
    expect(wrapper.emitted('handle-conflict')).toEqual([[2]])
    expect(wrapper.emitted('inspect')).toBeUndefined()

    wrapper.unmount()
  })

  it('CHECKING_CONTINUITY 优先于旧阶段；标题剥离 wiki 标记；选中态展示 ring；范围外隐藏微徽章', () => {
    const checking = makeSpineChapter({
      title: '旧灯[wiki:99]',
      state: 'running',
      operationalState: 'running',
      runChapter: makeRunChapter({ status: 'CHECKING_CONTINUITY', currentStage: 'WRITING', continuityReady: false }),
    })
    const wrapper = mount(CockpitChapterCard, {
      props: {
        index: 0,
        chapter: checking,
        selected: true,
        liveDraft: { chapterKey: 'k2', ordinal: 2, stage: 'CRITIC', status: 'STREAMING', text: '正文', words: 300 },
      },
    })
    expect(wrapper.find('h3').text()).toBe('旧灯')
    expect(wrapper.find('[data-cockpit-card="2"]').classes()).toContain('ring-1')
    expect(wrapper.find('[data-card-stage="continuity"]').attributes('data-stage-state')).toBe('active')
    expect(wrapper.find('[data-card-stage="writing"]').attributes('data-stage-state')).toBe('done')
    wrapper.unmount()

    const outOfRange = makeSpineChapter({
      selectable: false,
      inRunRange: false,
      state: 'outOfRange',
      operationalState: null,
      runChapter: makeRunChapter({ pendingContinuityCount: 2, highReviewIssueCount: 3 }),
    })
    const outWrapper = mount(CockpitChapterCard, { props: { index: 1, chapter: outOfRange } })
    expect(outWrapper.find('[data-card-continuity-badge]').exists()).toBe(false)
    expect(outWrapper.find('[data-card-review-badge]').exists()).toBe(false)
    outWrapper.unmount()
  })

  it('范围外不可选章渲染静音态卡片、隐藏操作按钮并忽略点击', async () => {
    const chapter = makeSpineChapter({
      ordinal: 5,
      title: '渡口回声',
      state: 'outOfRange',
      operationalState: null,
      symbol: '—',
      text: '不在本次范围',
      tone: 'muted',
      selectable: false,
      inRunRange: false,
      runChapter: null,
    })

    const wrapper = mount(CockpitChapterCard, {
      props: { index: 4, chapter },
    })

    expect(wrapper.text()).toContain('05')
    expect(wrapper.text()).toContain('不在本次任务范围')
    expect(wrapper.findAll('button')).toHaveLength(0)

    await wrapper.find('[data-cockpit-card="5"]').trigger('click')
    expect(wrapper.emitted('inspect')).toBeUndefined()

    wrapper.unmount()
  })

  it('studioShell 上下文脱离工作台返回 null，provide 后子组件可注入并切换模式', () => {
    let outside: StudioShellContext | null = null
    const Outside = defineComponent({
      setup() {
        outside = injectStudioShell()
        return () => h('div')
      },
    })
    const outWrapper = mount(Outside)
    expect(outside).toBeNull()
    outWrapper.unmount()

    let inside: StudioShellContext | null = null
    const Child = defineComponent({
      setup() {
        inside = injectStudioShell()
        return () => h('div')
      },
    })
    const Host = defineComponent({
      setup() {
        const workspaceMode = ref<StudioWorkspaceMode>('cockpit')
        const todoOpenTick = ref(0)
        provideStudioShell({
          workspaceMode,
          openCockpit: () => { workspaceMode.value = 'cockpit' },
          openReader: () => { workspaceMode.value = 'reader' },
          openBible: () => {},
          openDirector: () => {},
          todoOpenTick,
          requestTodoOpen: () => { todoOpenTick.value += 1 },
        })
        return () => h(Child)
      },
    })
    const hostWrapper = mount(Host)
    expect(inside).not.toBeNull()
    expect(inside!.workspaceMode.value).toBe('cockpit')
    inside!.openReader()
    expect(inside!.workspaceMode.value).toBe('reader')
    inside!.openCockpit()
    expect(inside!.workspaceMode.value).toBe('cockpit')
    inside!.requestTodoOpen()
    expect(inside!.todoOpenTick.value).toBe(1)
    hostWrapper.unmount()
  })
})
