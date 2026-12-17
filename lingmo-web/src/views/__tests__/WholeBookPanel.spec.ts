import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'

/** useBookPlan 由组件调用：此处以可控回放替换（状态由用例逐步切换） */
const planState = vi.hoisted(() => ({
  plan: null as Record<string, unknown> | null,
  loadError: null as string | null,
  restore: vi.fn(),
  generate: vi.fn(),
  saveEdits: vi.fn(),
  refineVolume: vi.fn(),
  extend: vi.fn(),
  loadPlans: vi.fn(),
  switchPlan: vi.fn(),
  summaries: [] as Record<string, unknown>[],
  confirm: vi.fn(),
}))

vi.mock('@/composables/useBookPlan', () => ({
  useBookPlan: () => ({
    plan: ref(planState.plan),
    loading: ref(false),
    submitting: ref(false),
    savingDraft: ref(false),
    confirming: ref(false),
    extending: ref(false),
    summaries: ref(planState.summaries),
    listLoading: ref(false),
    loadError: ref(planState.loadError),
    restore: planState.restore,
    generate: planState.generate,
    saveEdits: planState.saveEdits,
    refineVolume: planState.refineVolume,
    extend: planState.extend,
    loadPlans: planState.loadPlans,
    switchPlan: planState.switchPlan,
    confirm: planState.confirm,
  }),
}))

import WholeBookPanel from '../../components/base/WholeBookPanel.vue'
import { clearWholeBookPrefill, writeWholeBookPrefill } from '../../utils/wholeBookPrefill'

function vo(status: string, overrides: Record<string, unknown> = {}) {
  return {
    id: 31,
    bookId: 8,
    revision: 1,
    version: 2,
    status,
    intent: {
      synopsis: '雨夜小城的旧邮差',
      targetTotalWords: 30000,
      chapterCount: 2,
      targetChapterWords: 2500,
      lockedConstraints: ['寄信人身份第 8 章方可揭晓'],
    },
    content: {
      mainPlot: '一封迟到二十年的信',
      characterArcs: ['邮差的愧疚与救赎'],
      endingDirection: '信最终送达',
      chapters: [
        { chapterKey: 'k1', title: '雨夜', objective: '发现旧信', plotTurn: '决定送信', targetWords: 2500, storyTime: '第一夜' },
        { chapterKey: 'k2', title: '启程', objective: '离开小城', plotTurn: '收到警告', targetWords: 2500, storyTime: null },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    ...overrides,
  }
}

async function mountPanel() {
  const wrapper = mount(WholeBookPanel, {
    props: { bookId: 8, bookName: '雾港来信', bookDesc: '旧邮差的最后一封信' },
  })
  await flushPromises()
  return wrapper
}

describe('WholeBookPanel 整书规划面板 · M12', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    planState.plan = null
    planState.loadError = null
    planState.restore.mockResolvedValue(false)
    planState.generate.mockImplementation(async () => {})
    planState.saveEdits.mockImplementation(async () => {})
    planState.confirm.mockImplementation(async () => {})
  })

  it('加载失败展示 InkError 而非意图表单空态，重试再次调用 restore', async () => {
    planState.loadError = '规划接口暂不可用'
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-ink-error]').exists()).toBe(true)
    expect(wrapper.text()).toContain('整书规划加载失败')
    expect(wrapper.find('[data-intent-synopsis]').exists()).toBe(false)

    await wrapper.find('[data-ink-error] button').trigger('click')
    await flushPromises()
    expect(planState.restore).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('空态渲染意图表单，简介预填并校验必填后才可生成', async () => {
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-intent-synopsis]').exists()).toBe(true)
    expect(wrapper.find('[data-intent-chapter-count]').exists()).toBe(true)

    const generate = wrapper.find('[data-generate-plan]')
    expect(generate.attributes('disabled')).toBeUndefined()

    // 清空简介 → 按钮禁用
    await wrapper.find('[data-intent-synopsis]').setValue('')
    expect(generate.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('作品简介异步到达时补填简介，且不覆盖作者已输入的内容', async () => {
    // 回归：BookCreationView 里 getBookInfo 与面板并行，挂载时 bookDesc 还没到
    const wrapper = mount(WholeBookPanel, { props: { bookId: 8 } })
    await flushPromises()
    expect((wrapper.find('[data-intent-synopsis]').element as HTMLTextAreaElement).value).toBe('')

    await wrapper.setProps({ bookDesc: '旧邮差的最后一封信' })
    expect((wrapper.find('[data-intent-synopsis]').element as HTMLTextAreaElement).value).toBe('旧邮差的最后一封信')

    // 作者改写后，迟到的作品简介不再覆盖
    await wrapper.find('[data-intent-synopsis]').setValue('我自己写的简介')
    await wrapper.setProps({ bookDesc: '另一段作品简介' })
    expect((wrapper.find('[data-intent-synopsis]').element as HTMLTextAreaElement).value).toBe('我自己写的简介')
    wrapper.unmount()
  })

  it('点击生成把意图透传给 composable', async () => {
    const wrapper = await mountPanel()
    await wrapper.find('[data-intent-synopsis]').setValue('雨夜小城的旧邮差')
    await wrapper.find('[data-generate-plan]').trigger('click')

    await flushPromises()
    expect(planState.generate).toHaveBeenCalledWith(
      expect.objectContaining({ synopsis: '雨夜小城的旧邮差', chapterCount: 12, targetTotalWords: 30000 }),
    )
    wrapper.unmount()
  })

  it('GENERATING 展示生成中提示与上次失败原因', async () => {
    planState.plan = { ...vo('GENERATING', { status: 'GENERATING' }), failureReason: '限流，服务端退避中' }
    const wrapper = await mountPanel()

    const section = wrapper.find('[data-plan-generating]')
    expect(section.exists()).toBe(true)
    expect(section.text()).toContain('正在依据意图生成章节卡')
    expect(wrapper.text()).toContain('限流，服务端退避中')
    // 正常生成中：不出现卡死出口
    expect(wrapper.find('[data-plan-stalled]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('DEF-17：GENERATING 卡死时展示已用时、异常提示与重新生成出口', async () => {
    planState.plan = { ...vo('GENERATING', { status: 'GENERATING' }), stalled: true, generatingMs: 21 * 60_000 }
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-plan-generating-elapsed]').text()).toContain('已用时 21 分钟')
    expect(wrapper.find('[data-plan-stalled]').exists()).toBe(true)
    const retry = wrapper.find('[data-stalled-regenerate]')
    expect(retry.exists()).toBe(true)

    await retry.trigger('click')
    await flushPromises()
    expect(planState.generate).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('DRAFT 状态渲染章卡编辑与锁定约束，校验未过时禁用确认', async () => {
    planState.plan = { ...vo('DRAFT', { validationIssues: ['规划章数应为 2 章'] }) }
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-plan-draft]').exists()).toBe(true)
    expect(wrapper.findAll('[data-chapter-card]')).toHaveLength(2)
    expect(wrapper.find('[data-locked-constraint="0"]').text()).toContain('寄信人身份第 8 章方可揭晓')

    const issues = wrapper.find('[data-plan-issues]')
    expect(issues.exists()).toBe(true)
    expect(issues.text()).toContain('规划章数应为 2 章')
    expect(wrapper.find('[data-confirm-plan]').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('DRAFT 章卡支持追加、删除与上下移', async () => {
    planState.plan = { ...vo('DRAFT', { validationIssues: [] }) }
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-confirm-plan]').attributes('disabled')).toBeUndefined()

    await wrapper.find('[data-append-card]').trigger('click')
    expect(wrapper.findAll('[data-chapter-card]')).toHaveLength(3)

    await wrapper.find('[data-chapter-card="1"]').find('button[aria-label="上移第 2 章"]').trigger('click')
    const titles = wrapper.findAll('[data-chapter-card]').map((card) => card.find('input').element.value)
    expect(titles[0]).toBe('启程')

    await wrapper.find('[data-chapter-card="2"]').find('button[aria-label="删除第 3 章"]').trigger('click')
    expect(wrapper.findAll('[data-chapter-card]')).toHaveLength(2)
    wrapper.unmount()
  })

  it('确认前先保存草稿编辑再确认，并广播 confirmed', async () => {
    planState.plan = { ...vo('DRAFT', { validationIssues: [] }) }
    const wrapper = await mountPanel()

    await wrapper.find('[data-save-draft]').trigger('click')
    await flushPromises()
    expect(planState.saveEdits).toHaveBeenCalledTimes(1)
    expect(planState.saveEdits).toHaveBeenCalledWith(
      expect.objectContaining({
        mainPlot: '一封迟到二十年的信',
        chapters: [expect.objectContaining({ chapterKey: 'k1' }), expect.objectContaining({ chapterKey: 'k2' })],
      }),
    )

    await wrapper.find('[data-confirm-plan]').trigger('click')
    await flushPromises()
    expect(planState.saveEdits).toHaveBeenCalledTimes(2)
    expect(planState.confirm).toHaveBeenCalledTimes(1)
    expect(wrapper.emitted('confirmed')).toHaveLength(1)
    wrapper.unmount()
  })

  it('章节卡可提档质量档并随保存提交', async () => {
    const plan = vo('DRAFT', { validationIssues: [] }) as { content: { chapters: Array<Record<string, unknown>> } }
    plan.content.chapters[0] = { ...plan.content.chapters[0], qualityMode: 'REFINED' }
    planState.plan = plan
    const wrapper = await mountPanel()

    const select = wrapper.find('[data-card-quality="0"]')
    expect((select.element as HTMLSelectElement).value).toBe('REFINED')
    await select.setValue('PRECISE')
    await wrapper.find('[data-save-draft]').trigger('click')
    await flushPromises()

    expect(planState.saveEdits).toHaveBeenCalledWith(
      expect.objectContaining({
        chapters: [expect.objectContaining({ chapterKey: 'k1', qualityMode: 'PRECISE' }), expect.objectContaining({ chapterKey: 'k2', qualityMode: null })],
      }),
    )
    wrapper.unmount()
  })

  it('分卷行可定位章节卡，细化草稿展示待确认提示', async () => {
    const plan = vo('DRAFT', { validationIssues: [] }) as {
      sourcePlanId?: number
      content: { volumes?: unknown[] }
    }
    plan.sourcePlanId = 21
    plan.content.volumes = [
      { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, status: 'REFINED' },
    ]
    planState.plan = plan
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-volume-locate="1"]').exists()).toBe(true)
    expect(wrapper.find('[data-refined-hint]').exists()).toBe(true)
    await wrapper.find('[data-volume-locate="1"]').trigger('click')
    wrapper.unmount()
  })

  it('保存冲突时向上广播 error，不触发确认', async () => {
    planState.plan = { ...vo('DRAFT', { validationIssues: [] }) }
    planState.saveEdits.mockRejectedValue(Object.assign(new Error('规划版本已变更'), { code: 40900 }))
    const wrapper = await mountPanel()

    await wrapper.find('[data-confirm-plan]').trigger('click')
    await flushPromises()
    expect(wrapper.emitted('error')).toHaveLength(1)
    expect(planState.confirm).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('CONFIRMED 展示只读章卡与续写提示，可从本版派生', async () => {
    planState.plan = {
      ...vo('CONFIRMED', {
        continuation: {
          startOrdinal: 3,
          prefix: [
            { draftId: 1, ordinal: 1, contentRevision: 1 },
            { draftId: 2, ordinal: 2, contentRevision: 1 },
          ],
          placeholders: [{ draftId: 9, ordinal: 3, contentRevision: 1 }],
        },
      }),
    }
    const wrapper = await mountPanel()

    const section = wrapper.find('[data-plan-confirmed]')
    expect(section.exists()).toBe(true)
    expect(section.text()).toContain('第 3 章开始续写')
    expect(section.text()).toContain('空占位章 1 个')
    expect(wrapper.find('[data-chapter-card]').exists()).toBe(false)

    await wrapper.find('[data-derive-plan]').trigger('click')
    await flushPromises()
    expect(planState.generate).toHaveBeenCalledWith(
      expect.objectContaining({ synopsis: '雨夜小城的旧邮差' }),
      31,
    )
    wrapper.unmount()
  })

  it('CONFIRMED 可打开扩展规划对话框并透传新增章数与每章字数', async () => {
    planState.plan = { ...vo('CONFIRMED') }
    planState.extend.mockResolvedValue(undefined)
    const wrapper = await mountPanel()

    await wrapper.find('[data-extend-plan]').trigger('click')
    // Dialog 内容 teleport 到 body：以组件内状态断言已打开
    const vm = wrapper.vm as unknown as {
      extendOpen: boolean
      extendForm: Record<string, string>
      handleExtend: () => Promise<void>
    }
    expect(vm.extendOpen).toBe(true)
    expect(vm.extendForm.additionalChapters).toBe('12')
    expect(vm.extendForm.targetChapterWords).toBe('2500')

    await vm.handleExtend()
    await flushPromises()

    expect(planState.extend).toHaveBeenCalledWith(12, 2500)
    wrapper.unmount()
  })

  it('版本历史从服务端列表加载并可切换到其他版本', async () => {
    planState.plan = { ...vo('CONFIRMED', { id: 31, revision: 2 }) }
    planState.summaries = [
      { id: 31, revision: 2, status: 'CONFIRMED', startOrdinal: 1, chapterCount: 12, endOrdinal: 12, version: 4 },
      { id: 30, revision: 1, status: 'DRAFT', startOrdinal: 1, chapterCount: 12, endOrdinal: 12, version: 2 },
    ]
    planState.loadPlans.mockResolvedValue(planState.summaries)
    planState.switchPlan.mockResolvedValue(undefined)
    const wrapper = await mountPanel()

    await wrapper.find('[data-plan-history]').trigger('click')
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      historyOpen: boolean
      selectPlan: (planId: number) => Promise<void>
    }
    expect(vm.historyOpen).toBe(true)
    expect(planState.loadPlans).toHaveBeenCalledWith(20)

    await vm.selectPlan(30)
    await flushPromises()

    expect(planState.switchPlan).toHaveBeenCalledWith(30)
    expect(vm.historyOpen).toBe(false)
    wrapper.unmount()
  })

  it('FAILED 展示失败原因并允许重新生成', async () => {
    planState.plan = { ...vo('FAILED', { status: 'FAILED', failure: '模型返回结构无效' }) }
    const wrapper = await mountPanel()

    const section = wrapper.find('[data-plan-failed]')
    expect(section.exists()).toBe(true)
    expect(section.text()).toContain('模型返回结构无效')

    await wrapper.find('[data-regenerate-plan]').trigger('click')
    await flushPromises()
    expect(planState.generate).toHaveBeenCalledWith(
      expect.objectContaining({ synopsis: '雨夜小城的旧邮差' }),
      null,
    )
    wrapper.unmount()
  })

  it('工作台带入的意图预填表单（§6.4 不重填）', async () => {
    writeWholeBookPrefill(8, {
      synopsis: '带入的整书简介',
      chapterCount: '9',
      targetTotalWords: '18000',
      targetChapterWords: '2000',
      pov: '第一人称',
      style: '冷峻',
    })
    const wrapper = mount(WholeBookPanel, { props: { bookId: 8 } })
    await flushPromises()

    expect((wrapper.find('[data-intent-synopsis]').element as HTMLTextAreaElement).value).toBe('带入的整书简介')
    expect((wrapper.find('[data-intent-chapter-count]').element as HTMLInputElement).value).toBe('9')
    expect((wrapper.find('[data-intent-total-words]').element as HTMLInputElement).value).toBe('18000')
    expect((wrapper.find('[data-intent-chapter-words]').element as HTMLInputElement).value).toBe('2000')
    expect((wrapper.find('[data-intent-pov]').element as HTMLInputElement).value).toBe('第一人称')
    expect((wrapper.find('[data-intent-style]').element as HTMLInputElement).value).toBe('冷峻')

    clearWholeBookPrefill(8)
    wrapper.unmount()
  })

  it('分卷章数透传，合计不符时禁用生成', async () => {
    const wrapper = await mountPanel()
    await wrapper.find('[data-intent-synopsis]').setValue('雨夜小城的旧邮差')
    await wrapper.find('[data-intent-volumes]').setValue('6,6')
    await wrapper.find('[data-generate-plan]').trigger('click')
    await flushPromises()

    expect(planState.generate).toHaveBeenCalledWith(
      expect.objectContaining({ volumeChapterCounts: [6, 6] }),
    )

    await wrapper.find('[data-intent-volumes]').setValue('6')
    expect(wrapper.find('[data-generate-plan]').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('当前卷可触发细化，非当前卷不显示入口', async () => {
    planState.plan = vo('DRAFT', {
      content: {
        mainPlot: '一条主线',
        characterArcs: [],
        endingDirection: '结局',
        chapters: [
          { chapterKey: 'k1', title: '第一章', objective: '目标', plotTurn: '转折', targetWords: 2500 },
          { chapterKey: 'k2', title: '第二章', objective: '目标', plotTurn: '转折', targetWords: 2500 },
        ],
        volumes: [
          { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 1, status: 'SUMMARY' },
          { volumeKey: 'v2', volumeNo: 2, startOrdinal: 2, endOrdinal: 2, status: 'SUMMARY' },
        ],
      },
    })
    const wrapper = await mountPanel()

    const buttons = wrapper.findAll('[data-refine-volume]')
    expect(buttons).toHaveLength(1)
    await buttons[0].trigger('click')

    expect(planState.refineVolume).toHaveBeenCalledWith('v1')
    wrapper.unmount()
  })

  it('草稿展示服务端分卷概要', async () => {
    planState.plan = vo('DRAFT', {
      content: {
        mainPlot: '一条主线',
        characterArcs: [],
        endingDirection: '结局',
        chapters: [
          { chapterKey: 'k1', title: '第一章', objective: '目标', plotTurn: '转折', targetWords: 2500 },
          { chapterKey: 'k2', title: '第二章', objective: '目标', plotTurn: '转折', targetWords: 2500 },
        ],
        volumes: [
          { volumeNo: 1, startOrdinal: 1, endOrdinal: 1, status: 'SUMMARY' },
          { volumeNo: 2, startOrdinal: 2, endOrdinal: 2, status: 'SUMMARY' },
        ],
      },
    })
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-plan-volumes]').text()).toContain('第 2 卷')
    expect(wrapper.find('[data-plan-volumes]').text()).toContain('2–2 章')
    wrapper.unmount()
  })
})
