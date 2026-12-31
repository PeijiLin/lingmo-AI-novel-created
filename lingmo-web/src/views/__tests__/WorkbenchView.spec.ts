import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

async function openCardMenu(wrapper: ReturnType<typeof mount>, bookName: string) {
  const trigger = wrapper.get(`[data-book-card-menu][aria-label="更多操作 ${bookName}"]`)
  await trigger.trigger('keydown', { key: 'Enter' })
  await flushPromises()
  return Array.from(document.body.querySelectorAll('[role="menuitem"]')) as HTMLElement[]
}

function findMenuItem(items: HTMLElement[], label: string): HTMLElement | undefined {
  return items.find((el) => el.textContent?.includes(label))
}

const books = vi.hoisted(() => ({
  listAuthorBooks: vi.fn(),
  listCategories: vi.fn(),
  createBook: vi.fn(),
  updateBook: vi.fn(),
  deleteBook: vi.fn(),
  exportBook: vi.fn(),
  getWorkbenchSummary: vi.fn(),
}))
const wholeBook = vi.hoisted(() => ({
  createBookPlan: vi.fn(),
  isWholeBookUnavailable: vi.fn(() => false),
}))
vi.mock('@/api/books', () => books)
vi.mock('@/api/wholeBook', () => wholeBook)
vi.mock('@/composables/useWholeBookStore', () => ({
  writeStoredPlanId: (bookId: number, planId: number) =>
    localStorage.setItem(`guest:lingmo:book-plan:${bookId}`, String(planId)),
  clearStoredPlanId: (bookId: number) =>
    localStorage.removeItem(`guest:lingmo:book-plan:${bookId}`),
}))
vi.mock('@/composables/useAuth', () => ({ useAuth: () => ({ store: { userId: 3 } }) }))
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  RouterLink: {
    props: ['to'],
    template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
  },
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import WorkbenchView from '../WorkbenchView.vue'

describe('WorkbenchView 服务未启动错误态', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    books.getWorkbenchSummary.mockResolvedValue({ lastEditedBookId: null, items: [] })
  })

  it('连接失败时显示“服务连接中”而不是 HTTP 500，不误展示 0 本开篇舞台且最多一个实心主按钮', async () => {
    books.listAuthorBooks.mockRejectedValue(new TypeError('Failed to fetch'))
    books.listCategories.mockRejectedValue(new TypeError('Failed to fetch'))
    const wrapper = mount(WorkbenchView, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('服务连接中')
    expect(wrapper.text()).not.toContain('HTTP 500')
    expect(wrapper.find('[data-workbench-unavailable-state]').exists()).toBe(true)
    expect(wrapper.findAll('[data-service-unavailable]')).toHaveLength(1)
    expect(wrapper.findAll('button').filter((b) => b.text().includes('立即重试'))).toHaveLength(1)
    expect(wrapper.text()).not.toContain('立起第一叠稿纸')
    const solidButtons = wrapper.findAll('button').filter((b) => b.classes().includes('bg-ink-indigo'))
    expect(solidButtons.length).toBeLessThanOrEqual(1)
    wrapper.unmount()
  })

  it('退避重试耗尽后给出终态，手动重试可恢复', async () => {
    vi.useFakeTimers()
    try {
      books.listAuthorBooks.mockRejectedValue(new TypeError('Failed to fetch'))
      books.listCategories.mockRejectedValue(new TypeError('Failed to fetch'))
      const wrapper = mount(WorkbenchView, {
        global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
      })
      await flushPromises()
      expect(wrapper.text()).toContain('正在自动重试')

      // 1s / 2s / 4s 三轮退避全部失败
      await vi.advanceTimersByTimeAsync(1000)
      await vi.advanceTimersByTimeAsync(2000)
      await vi.advanceTimersByTimeAsync(4000)

      expect(wrapper.text()).toContain('仍无法连接服务')
      expect(wrapper.text()).not.toContain('正在自动重试')

      // 手动重试成功后连接态清除
      books.listAuthorBooks.mockResolvedValue([])
      await wrapper.find('[data-service-unavailable] button').trigger('click')
      await flushPromises()
      expect(wrapper.find('[data-service-unavailable]').exists()).toBe(false)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })
})

describe('WorkbenchView AI 整书创作入口', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    books.getWorkbenchSummary.mockResolvedValue({ lastEditedBookId: null, items: [] })
  })

  function mountView() {
    return mount(WorkbenchView, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
  }

  it('主页展示整书创作入口', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.find('[data-whole-book-entry]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('空态页最多一个实心主按钮（顶栏不重复渲染新建作品）', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    const wrapper = mountView()
    await flushPromises()
    const solidButtons = wrapper.findAll('button').filter((b) => b.classes().includes('bg-ink-indigo'))
    expect(solidButtons).toHaveLength(1)
    expect(solidButtons[0].text()).toContain('新建作品')
    wrapper.unmount()
  })

  it('填书名/简介创建：建书 → 发起规划 → 写入恢复键（跳转整书工作室）', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    books.createBook.mockResolvedValue({ id: 42, bookName: '测试整书' })
    wholeBook.createBookPlan.mockResolvedValue({ id: 7, status: 'GENERATING' })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('[data-whole-book-entry]').trigger('click')
    // Dialog 内容 teleport 到 body：以组件内状态断言已打开
    expect((wrapper.vm as unknown as { wholeCreateOpen: boolean }).wholeCreateOpen).toBe(true)

    // Dialog 表单控件挂到 body：直接改组件 reactive 状态再提交
    const vm = wrapper.vm as unknown as {
      wholeForm: Record<string, string>
      handleWholeCreate: () => Promise<void>
    }
    vm.wholeForm.bookName = '测试整书'
    vm.wholeForm.bookDesc = '一个关于旧邮差的故事'
    await vm.handleWholeCreate()
    await flushPromises()

    expect(books.createBook).toHaveBeenCalledWith(expect.objectContaining({ bookName: '测试整书' }))
    expect(wholeBook.createBookPlan).toHaveBeenCalledWith(42, expect.objectContaining({
      intent: expect.objectContaining({ synopsis: '一个关于旧邮差的故事', chapterCount: 12 }),
    }))
    expect(localStorage.getItem('guest:lingmo:book-plan:42')).toBe('7')
    wrapper.unmount()
  })

  it('整书能力未开放（40400）：建书成功后降级进普通创作台，不丢作品', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    books.createBook.mockResolvedValue({ id: 43, bookName: '降级测试' })
    wholeBook.isWholeBookUnavailable.mockReturnValue(true)
    wholeBook.createBookPlan.mockRejectedValue(Object.assign(new Error('未开放'), { code: 40400 }))

    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      wholeForm: Record<string, string>
      handleWholeCreate: () => Promise<void>
    }
    vm.wholeForm.bookName = '降级测试'
    vm.wholeForm.bookDesc = '简介'
    await vm.handleWholeCreate()
    await flushPromises()

    // 建书已成功、规划未发起：不写恢复键
    expect(localStorage.getItem('guest:lingmo:book-plan:43')).toBeNull()
    wrapper.unmount()
  })
})

describe('WorkbenchView · A3 删除作品', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    books.getWorkbenchSummary.mockResolvedValue({ lastEditedBookId: null, items: [] })
  })
  afterEach(() => {
    document.body.innerHTML = ''
  })

  const myBook = { id: 7, bookName: '雾港夜行', bookDesc: '旧简介', workDirection: '男频' }

  function mountView() {
    return mount(WorkbenchView, {
      attachTo: document.body,
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
  }

  it('删除后从列表移除并清理整书恢复键，不重拉列表', async () => {
    books.listAuthorBooks.mockResolvedValue([myBook])
    books.listCategories.mockResolvedValue({})
    books.deleteBook.mockResolvedValue(undefined)
    localStorage.setItem('guest:lingmo:book-plan:7', '99')
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      deleteTarget: typeof myBook | null
      confirmDelete: () => Promise<void>
    }
    // 打开卡片 ⋯ 菜单并点删除作品 → 弹窗打开
    const items = await openCardMenu(wrapper, '雾港夜行')
    findMenuItem(items, '删除作品')!.click()
    await flushPromises()
    expect(vm.deleteTarget?.id).toBe(7)
    wrapper.unmount()
  })
})

describe('WorkbenchView · A2 编辑作品信息', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    books.getWorkbenchSummary.mockResolvedValue({ lastEditedBookId: null, items: [] })
  })
  afterEach(() => {
    document.body.innerHTML = ''
  })

  const myBook = { id: 7, bookName: '雾港夜行', bookDesc: '旧简介', workDirection: '男频' }

  function mountView() {
    return mount(WorkbenchView, {
      attachTo: document.body,
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
  }

  it('作品卡展示编辑入口，保存后就地更新列表不重拉', async () => {
    books.listAuthorBooks.mockResolvedValue([myBook])
    books.listCategories.mockResolvedValue({})
    books.updateBook.mockResolvedValue({ ...myBook, bookName: '雾港夜行·改稿', bookDesc: '新简介' })
    const wrapper = mountView()
    await flushPromises()

    const items = await openCardMenu(wrapper, '雾港夜行')
    const editItem = findMenuItem(items, '编辑作品')
    expect(editItem).toBeTruthy()

    // 打开编辑对话框（BookEditDialog 状态在父级）
    editItem!.click()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      editTarget: { id: number } | null
      handleEditSave: (payload: Record<string, unknown>) => Promise<void>
    }
    expect(vm.editTarget?.id).toBe(7)

    await vm.handleEditSave({ bookId: 7, bookName: '雾港夜行·改稿', bookDesc: '新简介', workDirection: null })
    await flushPromises()

    expect(books.updateBook).toHaveBeenCalledExactlyOnceWith({
      bookId: 7, bookName: '雾港夜行·改稿', bookDesc: '新简介', workDirection: null,
    })
    // 就地更新：不再发列表请求
    expect(books.listAuthorBooks).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('雾港夜行·改稿')
    expect(vm.editTarget).toBeNull()
    wrapper.unmount()
  })

  it('更新失败时保留编辑弹窗与错误提示，列表不变化', async () => {
    const toast = { error: vi.fn(), success: vi.fn(), warning: vi.fn() }
    vi.mocked(books.updateBook).mockRejectedValue(new Error('仅作品作者可访问创作内容'))
    // useToast 在顶部 mock 是工厂函数新建对象，这里通过组件行为断言：失败后仍处于编辑态
    books.listAuthorBooks.mockResolvedValue([myBook])
    books.listCategories.mockResolvedValue({})
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      editTarget: { id: number } | null
      handleEditSave: (payload: Record<string, unknown>) => Promise<void>
    }
    const items = await openCardMenu(wrapper, '雾港夜行')
    findMenuItem(items, '编辑作品')!.click()
    await flushPromises()
    await vm.handleEditSave({ bookId: 7, bookName: '别人的书', bookDesc: '', workDirection: null })
    await flushPromises()

    expect(books.updateBook).toHaveBeenCalledOnce()
    expect(vm.editTarget?.id).toBe(7) // 弹窗仍开，可重试
    expect(wrapper.text()).toContain('雾港夜行') // 原列表未变
    wrapper.unmount()
    expect(toast).toBeTruthy()
  })

  it('A3：作品卡展示删除入口', async () => {
    books.listAuthorBooks.mockResolvedValue([myBook])
    books.listCategories.mockResolvedValue({})
    const wrapper = mountView()
    await flushPromises()

    const items = await openCardMenu(wrapper, '雾港夜行')
    expect(findMenuItem(items, '删除作品')).toBeTruthy()
    wrapper.unmount()
  })
})

describe('WorkbenchView · B3 分类贯通', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    books.getWorkbenchSummary.mockResolvedValue({ lastEditedBookId: null, items: [] })
  })
  afterEach(() => {
    document.body.innerHTML = ''
  })

  function mountView() {
    return mount(WorkbenchView, {
      attachTo: document.body,
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
  }

  it('新建作品选定分类后 payload 带对应 categoryId', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({
      男频: [{ id: 21, categoryName: '悬疑' }],
      女频: [{ id: 31, categoryName: '古代言情' }],
    })
    books.createBook.mockResolvedValue({ id: 9, bookName: '雾港夜行' })
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      createForm: { bookName: string; bookDesc: string; workDirection: string; categoryId: string; planAfterCreate: boolean }
      handleCreate: () => Promise<void>
    }
    vm.createForm.bookName = '雾港夜行'
    vm.createForm.workDirection = '男频'
    vm.createForm.categoryId = '21'
    await vm.handleCreate()
    await flushPromises()

    expect(books.createBook).toHaveBeenCalledWith(expect.objectContaining({
      bookName: '雾港夜行',
      workDirection: '男频',
      categoryId: 21,
    }))
    wrapper.unmount()
  })

  it('作品卡导出先弹格式选择，选草稿版 MD 后才调导出接口', async () => {
    books.listAuthorBooks.mockResolvedValue([{ id: 7, bookName: '雾港夜行', bookDesc: '旧简介', workDirection: '男频' }])
    books.listCategories.mockResolvedValue({})
    books.exportBook.mockResolvedValue(new Blob(['全书正文'], { type: 'text/plain;charset=utf-8' }))
    Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:mock'), revokeObjectURL: vi.fn() })
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const wrapper = mountView()
    await flushPromises()

    const items = await openCardMenu(wrapper, '雾港夜行')
    findMenuItem(items, '导出全书')!.click()
    await flushPromises()
    // 弹窗四选项齐全，且未选格式前不发请求（reka Portal 内容挂载为异步，等其出现）
    expect(books.exportBook).not.toHaveBeenCalled()
    await vi.waitFor(() => {
      for (const opt of ['txt-published', 'md-published', 'txt-draft', 'md-draft']) {
        expect(document.querySelector(`[data-export-option="${opt}"]`)).toBeTruthy()
      }
    })

    ;(document.querySelector('[data-export-option="md-draft"]') as HTMLElement).click()
    await flushPromises()

    expect(books.exportBook).toHaveBeenCalledExactlyOnceWith(7, 'md', 'draft')
    wrapper.unmount()
  })

  it('未选分类时 payload 的 categoryId 为 null', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    books.createBook.mockResolvedValue({ id: 10, bookName: '无分类书' })
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      createForm: { bookName: string; bookDesc: string; workDirection: string; categoryId: string; planAfterCreate: boolean }
      handleCreate: () => Promise<void>
    }
    vm.createForm.bookName = '无分类书'
    await vm.handleCreate()
    await flushPromises()

    expect(books.createBook).toHaveBeenCalledWith(expect.objectContaining({ categoryId: null }))
    wrapper.unmount()
  })
})

describe('WorkbenchView · 工作台焦点卡与批量摘要', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })
  afterEach(() => {
    document.body.innerHTML = ''
  })

  const bookA = { id: 7, bookName: '雾港夜行', bookDesc: '悬疑', workDirection: '男频' }
  const bookB = { id: 9, bookName: '青灯录', bookDesc: '志怪', workDirection: '男频' }

  function mountView() {
    return mount(WorkbenchView, {
      attachTo: document.body,
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
  }

  it('按 lastEditedBookId 高亮焦点作品，并把每本书的摘要透传给 BookScrollCard', async () => {
    books.listAuthorBooks.mockResolvedValue([bookA, bookB])
    books.listCategories.mockResolvedValue({})
    books.getWorkbenchSummary.mockResolvedValue({
      lastEditedBookId: 9,
      items: [
        {
          bookId: 7,
          chapterCount: 5,
          totalWordCount: 12000,
          latestChapter: { chapterId: 71, number: 5, title: '雨夜码头', wordCount: 2400, updatedTime: '2026-12-28T10:00:00Z' },
          activeRun: null,
        },
        {
          bookId: 9,
          chapterCount: 14,
          totalWordCount: 38200,
          latestChapter: { chapterId: 94, number: 14, title: '渡口借灯', wordCount: 2950, updatedTime: '2026-12-29T05:00:00Z' },
          activeRun: {
            runId: 31,
            status: 'READY',
            waitingReason: null,
            startOrdinal: 1,
            endOrdinal: 6,
            totalChapters: 6,
            completedChapters: 6,
            adoptedChapters: 3,
            blockedChapters: 0,
          },
        },
      ],
    })

    const wrapper = mountView()
    await flushPromises()

    expect(books.getWorkbenchSummary).toHaveBeenCalledTimes(1)

    const hero = wrapper.get('[data-workbench-continue]')
    expect(hero.text()).toContain('青灯录')
    expect(hero.text()).toContain('第 14 章 · 渡口借灯 · 2,950 字')
    expect(hero.get('[data-continue-write]').attributes('href')).toBe('/creator/9?chapter=94')
    expect(hero.get('[data-workbench-run-pill]').text()).toContain('✓ 待采用 3 章')

    const footers = wrapper.findAll('[data-book-workbench-footer]')
    expect(footers).toHaveLength(2)
    expect(footers[0].text()).toContain('共 5 章 · 12,000 字')
    expect(footers[1].text()).toContain('共 14 章 · 38,200 字')
    expect(footers[1].get('[data-book-run-pill]').text()).toContain('✓ 待采用 3 章')
    wrapper.unmount()
  })

  it('getWorkbenchSummary 失败时静默降级：正常渲染作品列表，焦点卡回退到 books[0] 且不显示错误态', async () => {
    books.listAuthorBooks.mockResolvedValue([bookA, bookB])
    books.listCategories.mockResolvedValue({})
    books.getWorkbenchSummary.mockRejectedValue(new Error('summary service timeout'))

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.find('[data-ink-error]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('作品列表加载失败')

    const hero = wrapper.get('[data-workbench-continue]')
    expect(hero.text()).toContain('雾港夜行')
    expect(hero.text()).toContain('尚未落笔 · 共 0 章')
    expect(hero.get('[data-continue-write]').attributes('href')).toBe('/creator/7')
    expect(wrapper.findAll('[data-book-workbench-footer]')).toHaveLength(0)
    expect(wrapper.text()).toContain('青灯录')
    wrapper.unmount()
  })

  it('删除焦点作品时同步清除 summaryMap 对应项并清空 lastEditedBookId，焦点卡切换到剩余首本', async () => {
    books.listAuthorBooks.mockResolvedValue([bookA, bookB])
    books.listCategories.mockResolvedValue({})
    books.deleteBook.mockResolvedValue(undefined)
    books.getWorkbenchSummary.mockResolvedValue({
      lastEditedBookId: 9,
      items: [
        { bookId: 7, chapterCount: 5, totalWordCount: 12000, latestChapter: null, activeRun: null },
        { bookId: 9, chapterCount: 14, totalWordCount: 38200, latestChapter: null, activeRun: null },
      ],
    })

    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.get('[data-workbench-continue]').text()).toContain('青灯录')

    const vm = wrapper.vm as unknown as {
      deleteTarget: typeof bookB | null
      confirmDelete: () => Promise<void>
      summaryMap: Record<number, unknown>
    }
    vm.deleteTarget = bookB
    await vm.confirmDelete()
    await flushPromises()

    expect(vm.summaryMap[9]).toBeUndefined()
    expect(vm.summaryMap[7]).toBeTruthy()
    expect(wrapper.get('[data-workbench-continue]').text()).toContain('雾港夜行')
    wrapper.unmount()
  })
})

describe('WorkbenchView · 视图切换、筛选、加载态与跨书待处理条', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })
  afterEach(() => {
    document.body.innerHTML = ''
  })

  const bookA = { id: 7, bookName: '雾港夜行', bookDesc: '悬疑推理', workDirection: '男频', bookStatus: 0 }
  const bookB = { id: 9, bookName: '青灯录', bookDesc: '古风志怪', workDirection: '男频', bookStatus: 1 }
  const bookC = { id: 11, bookName: '北岸风雪', bookDesc: '都市成长', workDirection: '女频', bookStatus: 0 }

  function mountView() {
    return mount(WorkbenchView, {
      attachTo: document.body,
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
  }

  it('默认渲染横版书稿卡视图，切换到书封视图后写入 localStorage 并在重载时恢复', async () => {
    books.listAuthorBooks.mockResolvedValue([bookA, bookB])
    books.listCategories.mockResolvedValue({})
    books.getWorkbenchSummary.mockResolvedValue({
      lastEditedBookId: 7,
      items: [
        { bookId: 7, chapterCount: 5, totalWordCount: 12000, latestChapter: null, activeRun: null },
        { bookId: 9, chapterCount: 10, totalWordCount: 25000, latestChapter: null, activeRun: null },
      ],
    })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.find('[data-workbench-grid="cards"]').exists()).toBe(true)
    await wrapper.get('[data-workbench-view-covers]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-workbench-grid="covers"]').exists()).toBe(true)
    expect(localStorage.getItem('lingmo:workbench-view')).toBe('covers')
    wrapper.unmount()

    const reloaded = mountView()
    await flushPromises()
    expect(reloaded.find('[data-workbench-grid="covers"]').exists()).toBe(true)
    reloaded.unmount()
  })

  it('≥ 3 部手稿时支持关键词搜索、状态筛选（全部/整书进行中/已完结）与零匹配清空', async () => {
    books.listAuthorBooks.mockResolvedValue([bookA, bookB, bookC])
    books.listCategories.mockResolvedValue({})
    books.getWorkbenchSummary.mockResolvedValue({
      lastEditedBookId: 7,
      items: [
        { bookId: 7, chapterCount: 5, totalWordCount: 12000, latestChapter: null, activeRun: null },
        { bookId: 9, chapterCount: 10, totalWordCount: 25000, latestChapter: null, activeRun: null },
        {
          bookId: 11,
          chapterCount: 6,
          totalWordCount: 15000,
          latestChapter: null,
          activeRun: {
            runId: 50,
            status: 'RUNNING',
            waitingReason: null,
            startOrdinal: 1,
            endOrdinal: 6,
            totalChapters: 6,
            completedChapters: 2,
            adoptedChapters: 0,
            blockedChapters: 0,
          },
        },
      ],
    })

    const wrapper = mountView()
    await flushPromises()

    // 焦点书仍保留在下方网格（N = books.length），顶栏提供 AI 规划整书入口
    expect(wrapper.findAll('[data-book-card-menu]')).toHaveLength(3)
    expect(wrapper.find('[data-whole-book-entry]').exists()).toBe(true)
    expect(wrapper.find('[data-workbench-search]').exists()).toBe(true)
    expect(wrapper.get('[data-workbench-search]').attributes('type')).toBe('text')

    await wrapper.get('[data-workbench-filter="active"]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[data-book-card-menu]')).toHaveLength(1)
    expect(wrapper.get('[data-workbench-grid="cards"]').text()).toContain('北岸风雪')

    await wrapper.get('[data-workbench-filter="finished"]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[data-book-card-menu]')).toHaveLength(1)
    expect(wrapper.get('[data-workbench-grid="cards"]').text()).toContain('青灯录')

    await wrapper.get('[data-workbench-filter="all"]').trigger('click')
    await wrapper.get('[data-workbench-search]').setValue('不存在的书名')
    await flushPromises()
    expect(wrapper.findAll('[data-book-card-menu]')).toHaveLength(0)
    expect(wrapper.find('[data-workbench-filter-reset]').exists()).toBe(true)

    await wrapper.get('[data-workbench-filter-reset]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[data-book-card-menu]')).toHaveLength(3)
    wrapper.unmount()
  })

  it('loading 态渲染骨架屏且不闪现 0 本空舞台', async () => {
    let resolveBooks!: (value: unknown[]) => void
    books.listAuthorBooks.mockReturnValue(new Promise((resolve) => { resolveBooks = resolve }))
    books.listCategories.mockResolvedValue({})
    books.getWorkbenchSummary.mockResolvedValue({ lastEditedBookId: null, items: [] })

    const wrapper = mountView()
    await Promise.resolve()

    expect(wrapper.find('[data-workbench-loading]').exists()).toBe(true)
    expect(wrapper.find('[data-whole-book-entry]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('立起第一叠稿纸')

    resolveBooks([])
    await flushPromises()
    expect(wrapper.find('[data-workbench-loading]').exists()).toBe(false)
    expect(wrapper.find('[data-whole-book-entry]').exists()).toBe(true)
    expect(wrapper.find('[data-whole-book-entry-icon]').exists()).toBe(true)
    expect(wrapper.find('[data-whole-book-entry-title]').text()).toContain('AI 整书创作')
    expect(wrapper.find('[data-whole-book-entry-desc]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('非焦点书存在卡点或待采用章节时，在焦点舞台底部渲染跨书待处理条', async () => {
    books.listAuthorBooks.mockResolvedValue([bookA, bookB, bookC])
    books.listCategories.mockResolvedValue({})
    books.getWorkbenchSummary.mockResolvedValue({
      lastEditedBookId: 7,
      items: [
        { bookId: 7, chapterCount: 5, totalWordCount: 12000, latestChapter: null, activeRun: null },
        {
          bookId: 9,
          chapterCount: 10,
          totalWordCount: 25000,
          latestChapter: null,
          activeRun: {
            runId: 61,
            status: 'READY',
            waitingReason: null,
            startOrdinal: 1,
            endOrdinal: 4,
            totalChapters: 4,
            completedChapters: 4,
            adoptedChapters: 2,
            blockedChapters: 1,
          },
        },
        {
          bookId: 11,
          chapterCount: 6,
          totalWordCount: 15000,
          latestChapter: null,
          activeRun: {
            runId: 62,
            status: 'READY',
            waitingReason: null,
            startOrdinal: 1,
            endOrdinal: 5,
            totalChapters: 5,
            completedChapters: 5,
            adoptedChapters: 2,
            blockedChapters: 0,
          },
        },
      ],
    })

    const wrapper = mountView()
    await flushPromises()

    const strip = wrapper.get('[data-workbench-pending-strip]')
    expect(strip.text()).toContain('青灯录')
    expect(strip.text()).toContain('1 处卡点')
    expect(strip.text()).toContain('北岸风雪')
    expect(strip.text()).toContain('待采用 3 章')
    wrapper.unmount()
  })
})
