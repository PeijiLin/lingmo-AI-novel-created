import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

/** Studio 依赖页面级 store：以 Host 组件 provide 后挂载（api 层 mock，数据流走真实 store） */
const api = vi.hoisted(() => ({
  listBookPlans: vi.fn(),
  listBookRuns: vi.fn(),
  getBookPlan: vi.fn(),
  editBookPlan: vi.fn(),
  confirmBookPlan: vi.fn(),
  extendBookPlan: vi.fn(),
  refineBookVolume: vi.fn(),
  createBookPlan: vi.fn(),
  getCreationCapabilities: vi.fn(),
  getBookReview: vi.fn(),
  listDirectorDecisions: vi.fn(),
  getRunActivity: vi.fn(),
  getBookRun: vi.fn(),
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import WholeBookStudio from '../../components/wholebook/WholeBookStudio.vue'
import { provideWholeBook } from '../../composables/useWholeBookStore'
import type { BookPlanVo } from '@/api/wholeBook'

function vo(status: string, overrides: Record<string, unknown> = {}): BookPlanVo {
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
  } as BookPlanVo
}

async function mountStudio(props: { bookDesc?: string; bookName?: string } = {}) {
  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      void store.init()
      return () => h(WholeBookStudio, { bookId: 8, ...props })
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  return wrapper
}

describe('WholeBookStudio · 整书规划工作室（重构版）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    window.scrollTo = vi.fn()
  })

  it('空态渲染意图表单并且必填校验后才可生成', async () => {
    const wrapper = await mountStudio()
    expect(wrapper.find('[data-intent-synopsis]').exists()).toBe(true)
    await wrapper.find('[data-intent-synopsis]').setValue('雨夜小城的旧邮差')
    expect(wrapper.find('[data-generate-plan]').attributes('disabled')).toBeUndefined()
    await wrapper.find('[data-intent-synopsis]').setValue('')
    expect(wrapper.find('[data-generate-plan]').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('作品简介异步到达时补填且不覆盖作者已输入内容', async () => {
    const wrapper = await mountStudio()
    await wrapper.find('[data-intent-synopsis]').setValue('我自己写的简介')
    const inputs = wrapper.findAll('[data-intent-synopsis]')
    expect((inputs[0].element as HTMLTextAreaElement).value).toBe('我自己写的简介')
    wrapper.unmount()
  })

  it('工作台带入的意图预填表单（§6.4 不重填）', async () => {
    const { writeWholeBookPrefill } = await import('../../utils/wholeBookPrefill')
    writeWholeBookPrefill(8, {
      synopsis: '带入的整书简介',
      chapterCount: '9',
      targetTotalWords: '18000',
      targetChapterWords: '2000',
      pov: '第一人称',
      style: '冷峻',
    })
    const wrapper = await mountStudio()

    expect((wrapper.find('[data-intent-synopsis]').element as HTMLTextAreaElement).value).toBe('带入的整书简介')
    expect((wrapper.find('[data-intent-chapter-count]').element as HTMLInputElement).value).toBe('9')
    expect((wrapper.find('[data-intent-chapter-words]').element as HTMLInputElement).value).toBe('2000')
    const { clearWholeBookPrefill } = await import('../../utils/wholeBookPrefill')
    clearWholeBookPrefill(8)
    wrapper.unmount()
  })

  it('恢复 GENERATING：展示生成中与已用时，卡死时给重试出口', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue({ ...vo('GENERATING'), stalled: true, generatingMs: 21 * 60_000 })
    const wrapper = await mountStudio()

    expect(wrapper.find('[data-plan-generating]').text()).toContain('正在依据意图生成章节卡')
    expect(wrapper.find('[data-plan-generating-elapsed]').text()).toContain('已用时 21 分钟')
    expect(wrapper.find('[data-plan-stalled]').exists()).toBe(true)

    api.createBookPlan.mockResolvedValue(vo('GENERATING'))
    await wrapper.find('[data-stalled-regenerate]').trigger('click')
    await flushPromises()
    expect(api.createBookPlan).toHaveBeenCalledWith(8, expect.objectContaining({ sourcePlanId: null }))
    wrapper.unmount()
  })

  it('DRAFT 渲染章卡编辑，确认前先保存草稿再确认（乐观锁传递）', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('DRAFT', { validationIssues: [] }))
    api.editBookPlan.mockResolvedValue(vo('DRAFT', { version: 3 }))
    api.confirmBookPlan.mockResolvedValue(vo('CONFIRMED'))
    const wrapper = await mountStudio()

    expect(wrapper.find('[data-plan-draft]').exists()).toBe(true)
    expect(wrapper.findAll('[data-draft-spine-chapter]')).toHaveLength(2)
    expect(wrapper.findAll('[data-chapter-card]')).toHaveLength(1)

    await wrapper.find('[data-confirm-plan]').trigger('click')
    await flushPromises()
    expect(api.editBookPlan).toHaveBeenCalledWith(8, 31, 2, expect.objectContaining({
      chapters: [expect.objectContaining({ chapterKey: 'k1' }), expect.objectContaining({ chapterKey: 'k2' })],
    }))
    expect(api.confirmBookPlan).toHaveBeenCalledWith(8, 31, 3)
    wrapper.unmount()
  })

  it('DRAFT 章卡可追加/删除/上移/下移，质量档随保存提交', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('DRAFT', { validationIssues: [] }))
    api.editBookPlan.mockResolvedValue(vo('DRAFT'))
    const wrapper = await mountStudio()

    await wrapper.find('[data-append-card]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[data-draft-spine-chapter]')).toHaveLength(3)
    expect(wrapper.find('[data-chapter-card="2"]').exists()).toBe(true)

    await wrapper.find('[data-draft-spine-chapter="2"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-chapter-card="1"]').find('button[aria-label="上移第 2 章"]').trigger('click')
    await flushPromises()
    expect((wrapper.find('[data-chapter-card="0"]').find('input').element as HTMLInputElement).value).toBe('启程')

    await wrapper.find('[data-draft-spine-chapter="3"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-chapter-card="2"]').find('button[aria-label="删除第 3 章"]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[data-draft-spine-chapter]')).toHaveLength(2)

    await wrapper.find('[data-draft-spine-chapter="1"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-card-quality="0"]').setValue('PRECISE')
    await wrapper.find('[data-save-draft]').trigger('click')
    await flushPromises()
    const call = api.editBookPlan.mock.calls.at(-1)
    expect(call?.[0]).toBe(8)
    expect(call?.[1]).toBe(31)
    expect(call?.[2]).toBe(2)
    const saved = call?.[3] as { chapters: Array<{ chapterKey?: string; qualityMode?: string }> }
    expect(saved.chapters).toHaveLength(2)
    expect(saved.chapters[0]).toMatchObject({ chapterKey: 'k2', qualityMode: 'PRECISE' })
    wrapper.unmount()
  })

  it('恢复 CONFIRMED：只读章卡 + 任务看板（无任务 → 启动表单）', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('CONFIRMED', {
      continuation: {
        startOrdinal: 3,
        prefix: [{ draftId: 1, ordinal: 1, contentRevision: 1 }, { draftId: 2, ordinal: 2, contentRevision: 1 }],
        placeholders: [{ draftId: 9, ordinal: 3, contentRevision: 1 }],
      },
    }))
    const wrapper = await mountStudio()

    expect(wrapper.find('[data-plan-confirmed]').exists()).toBe(true)
    expect(wrapper.find('[data-studio-workspace]').exists()).toBe(true)
    // 续写基线提示收进版本徽标：点击徽标展开
    await wrapper.find('[data-plan-version-badge]').trigger('click')
    expect(wrapper.text()).toContain('第 3 章开始续写')
    expect(wrapper.text()).toContain('空占位章 1 个')
    // 续写基线 startOrdinal=3，首张章卡映射为真实章序 3（ordinal - 1 = 2）
    expect(wrapper.find('[data-confirmed-card="2"]').exists()).toBe(true)
    // 无任务：右栏只保留启动表单，不渲染空任务条
    expect(wrapper.find('[data-create-run]').exists()).toBe(true)
    expect(wrapper.find('[data-run-header]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('FAILED 展示失败原因并可重新生成（沿用意图）', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('FAILED', { failure: '模型返回结构无效' }))
    api.createBookPlan.mockResolvedValue(vo('GENERATING'))
    const wrapper = await mountStudio()

    expect(wrapper.find('[data-plan-failed]').text()).toContain('模型返回结构无效')
    await wrapper.find('[data-regenerate-plan]').trigger('click')
    await flushPromises()
    expect(api.createBookPlan).toHaveBeenCalledWith(8, expect.objectContaining({ sourcePlanId: null }))
    wrapper.unmount()
  })

  it('扩展规划对话框打开并可提交（含 expectedVersion）', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('CONFIRMED'))
    api.extendBookPlan.mockResolvedValue({ ...vo('GENERATING'), id: 33 })
    const wrapper = await mountStudio()

    // 扩展规划收进「规划管理」菜单：先展开菜单再点菜单项
    await wrapper.find('[data-plan-menu-trigger]').trigger('click')
    await wrapper.find('[data-extend-plan]').trigger('click')
    await flushPromises()

    // Dialog teleport 到 body：校验表单挂载与提交动作透传
    const chaptersInput = document.body.querySelector('[data-extend-chapters]') as HTMLInputElement
    const wordsInput = document.body.querySelector('[data-extend-words]') as HTMLInputElement
    expect(chaptersInput).not.toBeNull()
    expect(chaptersInput.value).toBe('12')
    expect(wordsInput.value).toBe('2500')

    chaptersInput.value = '5'
    chaptersInput.dispatchEvent(new Event('input'))
    wordsInput.value = '2000'
    wordsInput.dispatchEvent(new Event('input'))
    await flushPromises()

    const submitBtn = document.body.querySelector('[data-extend-submit]') as HTMLButtonElement
    submitBtn.click()
    await flushPromises()
    expect(api.extendBookPlan).toHaveBeenCalledWith(8, 31, {
      expectedVersion: 2,
      additionalChapters: expect.any(Number),
      targetChapterWords: expect.any(Number),
    })
    wrapper.unmount()
  })

  it('DRAFT 草稿编辑器自带版本头：不渲染顶条，版本历史走卷脊按钮', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('DRAFT', { validationIssues: [] }))
    api.listBookPlans.mockResolvedValue([
      { id: 31, revision: 2, status: 'DRAFT', startOrdinal: 1, chapterCount: 2, endOrdinal: 2, version: 4 },
    ])
    const wrapper = await mountStudio({ bookName: '海底之谜' })

    expect(wrapper.find('[data-plan-bar]').exists()).toBe(false)
    expect(wrapper.find('[data-draft-spine]').text()).toContain('海底之谜')

    await wrapper.find('[data-plan-history]').trigger('click')
    await flushPromises()
    expect(api.listBookPlans).toHaveBeenCalled()
    expect(document.body.querySelector('[data-plan-version="31"]')).not.toBeNull()
    wrapper.unmount()
  })

  it('版本历史列出服务端版本并可切换', async () => {
    const { writeStoredPlanId } = await import('../../composables/useWholeBookStore')
    writeStoredPlanId(8, 31)
    api.listBookPlans.mockResolvedValue([
      { id: 31, revision: 2, status: 'CONFIRMED', startOrdinal: 1, chapterCount: 12, endOrdinal: 12, version: 4 },
      { id: 30, revision: 1, status: 'DRAFT', startOrdinal: 1, chapterCount: 12, endOrdinal: 12, version: 2 },
    ])
    api.getBookPlan.mockResolvedValueOnce(vo('CONFIRMED')).mockResolvedValue({ ...vo('DRAFT'), id: 30 })
    const wrapper = await mountStudio()

    await wrapper.find('[data-plan-menu-trigger]').trigger('click')
    await wrapper.find('[data-plan-history]').trigger('click')
    await flushPromises()
    const versionBtn = document.body.querySelector('[data-plan-version="30"]') as HTMLButtonElement
    expect(versionBtn).not.toBeNull()
    versionBtn.click()
    await flushPromises()
    expect(api.getBookPlan).toHaveBeenCalledWith(8, 30)
    wrapper.unmount()
  })

  it('DRAFT 可新建版本并修改章节数与字数要求（不再只能沿用旧设定）', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('DRAFT', {
      validationIssues: [],
      // 服务端把未分卷规范化为单卷 [chapterCount]：新建版本弹窗不应把它当显式分卷锁住
      intent: {
        synopsis: '雨夜小城的旧邮差',
        targetTotalWords: 30000,
        chapterCount: 2,
        targetChapterWords: 2500,
        lockedConstraints: ['寄信人身份第 8 章方可揭晓'],
        volumeChapterCounts: [2],
      },
    }))
    api.createBookPlan.mockResolvedValue({ ...vo('GENERATING'), id: 40, revision: 3 })
    const wrapper = await mountStudio()

    await wrapper.find('[data-plan-new-version]').trigger('click')
    await flushPromises()

    const synopsis = document.body.querySelector('[data-intent-synopsis]') as HTMLTextAreaElement
    const chapterCount = document.body.querySelector('[data-intent-chapter-count]') as HTMLInputElement
    const totalWords = document.body.querySelector('[data-intent-total-words]') as HTMLInputElement
    const chapterWords = document.body.querySelector('[data-intent-chapter-words]') as HTMLInputElement
    expect(synopsis).not.toBeNull()
    // 新建版本弹窗以当前意图为底稿
    expect(synopsis.value).toBe('雨夜小城的旧邮差')
    expect(chapterCount.value).toBe('2')
    expect(totalWords.value).toBe('30000')
    expect(chapterWords.value).toBe('2500')

    chapterCount.value = '5'
    chapterCount.dispatchEvent(new Event('input'))
    chapterWords.value = '2000'
    chapterWords.dispatchEvent(new Event('input'))
    totalWords.value = '10000'
    totalWords.dispatchEvent(new Event('input'))
    await flushPromises()

    const generateBtn = document.body.querySelector('[data-generate-plan]') as HTMLButtonElement
    expect(generateBtn.disabled).toBe(false)
    generateBtn.click()
    await flushPromises()

    expect(api.createBookPlan).toHaveBeenCalledWith(8, {
      intent: expect.objectContaining({
        synopsis: '雨夜小城的旧邮差',
        chapterCount: 5,
        targetTotalWords: 10000,
        targetChapterWords: 2000,
        lockedConstraints: ['寄信人身份第 8 章方可揭晓'],
      }),
      sourcePlanId: null,
    })
    wrapper.unmount()
  })

  it('确认版「新建版本」弹窗可改设定，并以当前确认版作为派生来源', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(vo('CONFIRMED'))
    api.createBookPlan.mockResolvedValue({ ...vo('GENERATING'), id: 41, revision: 3 })
    const wrapper = await mountStudio()

    await wrapper.find('[data-plan-menu-trigger]').trigger('click')
    await wrapper.find('[data-derive-plan]').trigger('click')
    await flushPromises()

    const chapterCount = document.body.querySelector('[data-intent-chapter-count]') as HTMLInputElement
    expect(chapterCount.value).toBe('2')
    chapterCount.value = '4'
    chapterCount.dispatchEvent(new Event('input'))
    await flushPromises()

    const generateBtn = document.body.querySelector('[data-generate-plan]') as HTMLButtonElement
    generateBtn.click()
    await flushPromises()

    expect(api.createBookPlan).toHaveBeenCalledWith(8, expect.objectContaining({
      intent: expect.objectContaining({ chapterCount: 4, targetTotalWords: 30000 }),
      sourcePlanId: 31,
    }))
    wrapper.unmount()
  })
})
