import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it } from 'vitest'
import BookScrollCard from '../BookScrollCard.vue'
import type { BookWorkbenchSummaryItem } from '@/api/books'

const RouterLinkStub = {
  props: ['to'],
  template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
}

async function openCardMenu(wrapper: ReturnType<typeof mount>) {
  const trigger = wrapper.get('[data-book-card-menu]')
  await trigger.trigger('keydown', { key: 'Enter' })
  await flushPromises()
  return Array.from(document.body.querySelectorAll('[role="menuitem"]')) as HTMLElement[]
}

function findMenuItem(items: HTMLElement[], label: string): HTMLElement {
  const item = items.find((el) => el.textContent?.includes(label))
  if (!item) {
    throw new Error(`未找到菜单项「${label}」，当前菜单项：${items.map((el) => el.textContent?.trim()).join(', ')}`)
  }
  return item
}

function makeSummary(overrides: Partial<BookWorkbenchSummaryItem> = {}): BookWorkbenchSummaryItem {
  return {
    bookId: 7,
    chapterCount: 12,
    totalWordCount: 34560,
    latestChapter: {
      chapterId: 99,
      number: 12,
      title: '终章前夜',
      wordCount: 2800,
      updatedTime: '2026-12-29T06:00:00Z',
    },
    activeRun: null,
    ...overrides,
  }
}

describe('BookScrollCard · 读完奖励与 ⋯ 操作菜单', () => {
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('默认不展示读完印、书签丝带、操作菜单与工作台摘要', () => {
    const wrapper = mount(BookScrollCard, {
      attachTo: document.body,
      props: { book: { id: 1, bookName: '墨卷' } },
    })
    expect(wrapper.find('[data-finish-seal]').exists()).toBe(false)
    expect(wrapper.find('[data-bookmark-ribbon]').exists()).toBe(false)
    expect(wrapper.find('[data-book-card-menu]').exists()).toBe(false)
    expect(wrapper.find('[data-book-workbench-footer]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('editable/deletable/exportable/governable 收拢为单个 ⋯ 菜单触发器，分隔普通与危险操作并逐项发出事件', async () => {
    const book = { id: 7, bookName: '墨卷' }
    const wrapper = mount(BookScrollCard, {
      attachTo: document.body,
      props: { book, editable: true, deletable: true, exportable: true, governable: true },
    })

    // 不再渲染 4 个独立的悬浮图标按钮
    expect(wrapper.findAll('[data-book-card-menu]')).toHaveLength(1)
    expect(wrapper.get('[data-book-card-menu]').attributes('aria-label')).toBe('更多操作 墨卷')
    expect(wrapper.find('[aria-label="编辑作品 墨卷"]').exists()).toBe(false)
    expect(wrapper.find('[aria-label="导出全书 墨卷"]').exists()).toBe(false)
    expect(wrapper.find('[aria-label="成本与治理 墨卷"]').exists()).toBe(false)
    expect(wrapper.find('[aria-label="删除作品 墨卷"]').exists()).toBe(false)

    const items = await openCardMenu(wrapper)
    expect(items.map((el) => el.textContent?.trim())).toEqual(['编辑作品', '导出全书', '成本与治理', '删除作品'])
    expect(document.body.querySelector('[role="separator"]')).not.toBeNull()
    expect(findMenuItem(items, '删除作品').className).toContain('text-cinnabar')

    findMenuItem(items, '编辑作品').click()
    await flushPromises()
    expect(wrapper.emitted('edit')).toEqual([[book]])

    findMenuItem(await openCardMenu(wrapper), '导出全书').click()
    await flushPromises()
    expect(wrapper.emitted('export')).toEqual([[book]])

    findMenuItem(await openCardMenu(wrapper), '成本与治理').click()
    await flushPromises()
    expect(wrapper.emitted('govern')).toEqual([[book]])

    findMenuItem(await openCardMenu(wrapper), '删除作品').click()
    await flushPromises()
    expect(wrapper.emitted('delete')).toEqual([[book]])
    expect(wrapper.emitted('open')).toBeUndefined()
    wrapper.unmount()
  })

  it('removable（书架场景）菜单中仅含移出书架（无多余分隔线），点击立即发出 remove 且不触发 open', async () => {
    const book = { id: 1, bookName: '墨卷' }
    const wrapper = mount(BookScrollCard, {
      attachTo: document.body,
      props: { book, removable: true },
    })

    const items = await openCardMenu(wrapper)
    expect(items.map((el) => el.textContent?.trim())).toEqual(['移出书架'])
    expect(document.body.querySelector('[role="separator"]')).toBeNull()
    expect(findMenuItem(items, '移出书架').className).toContain('text-cinnabar')

    findMenuItem(items, '移出书架').click()
    await flushPromises()

    expect(wrapper.emitted('remove')).toEqual([[book]])
    expect(wrapper.emitted('open')).toBeUndefined()
    wrapper.unmount()
  })

  it('linkTo 时主体是锚点链接且 ⋯ 菜单触发器不在锚点内（可复制链接/新标签打开）', async () => {
    const book = { id: 7, bookName: '墨卷' }
    const wrapper = mount(BookScrollCard, {
      attachTo: document.body,
      props: { book, linkTo: '/book/7', governable: true },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const anchor = wrapper.find('a[href="/book/7"]')
    expect(anchor.exists()).toBe(true)
    const menuTrigger = wrapper.get('[data-book-card-menu]')
    expect(menuTrigger.element.closest('a')).toBeNull()

    const items = await openCardMenu(wrapper)
    expect(document.body.querySelector('[role="separator"]')).toBeNull()
    findMenuItem(items, '成本与治理').click()
    await flushPromises()
    expect(wrapper.emitted('govern')).toEqual([[book]])
    wrapper.unmount()
  })

  it('读完后书封盖章并露出书签丝带', () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 1, bookName: '墨卷' }, finished: true },
    })
    expect(wrapper.find('[data-finish-seal]').text()).toBe('读完')
    expect(wrapper.find('[data-bookmark-ribbon]').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('BookScrollCard · 工作台摘要底栏', () => {
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('READY 且有未采用章节时显示成功态待采用徽标、字数统计与直达最新草稿的快捷链接', () => {
    const wrapper = mount(BookScrollCard, {
      props: {
        book: { id: 7, bookName: '雾港夜行' },
        linkTo: '/creator/7',
        workbenchSummary: makeSummary({
          activeRun: {
            runId: 21,
            status: 'READY',
            waitingReason: null,
            startOrdinal: 1,
            endOrdinal: 6,
            totalChapters: 6,
            completedChapters: 6,
            adoptedChapters: 2,
            blockedChapters: 0,
          },
        }),
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const footer = wrapper.get('[data-book-workbench-footer]')
    expect(footer.text()).toContain('共 12 章 · 34,560 字')

    const pill = footer.get('[data-book-run-pill]')
    expect(pill.attributes('href')).toBe('/creation/7')
    expect(pill.text()).toContain('✓ 待采用 4 章')
    expect(pill.classes()).toContain('bg-success-wash')
    expect(pill.classes()).toContain('text-success')

    const writeLink = footer.get('[data-book-quick-write]')
    expect(writeLink.attributes('href')).toBe('/creator/7?chapter=99')
    expect(writeLink.text()).toContain('写作')
    expect(writeLink.element.parentElement?.closest('a')).toBeNull()

    const wholeLink = footer.get('[data-book-quick-wholebook]')
    expect(wholeLink.attributes('href')).toBe('/creation/7')
    expect(wholeLink.text()).toContain('整书')
    wrapper.unmount()
  })

  it('存在卡点章节时优先展示警告态卡点徽标', () => {
    const wrapper = mount(BookScrollCard, {
      props: {
        book: { id: 7, bookName: '雾港夜行' },
        workbenchSummary: makeSummary({
          latestChapter: null,
          activeRun: {
            runId: 22,
            status: 'READY',
            waitingReason: null,
            startOrdinal: 1,
            endOrdinal: 6,
            totalChapters: 6,
            completedChapters: 4,
            adoptedChapters: 1,
            blockedChapters: 2,
          },
        }),
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const pill = wrapper.get('[data-book-run-pill]')
    expect(pill.text()).toContain('! 2 处卡点')
    expect(pill.classes()).toContain('bg-warning-wash')
    expect(pill.classes()).toContain('text-warning')
    expect(wrapper.get('[data-book-quick-write]').attributes('href')).toBe('/creator/7')
    wrapper.unmount()
  })

  it('WAITING_CONFIRMATION / PAUSED / 运行中分别显示对应符号与语义色徽标', () => {
    const baseRun = {
      runId: 30,
      waitingReason: null,
      startOrdinal: 1,
      endOrdinal: 8,
      totalChapters: 8,
      completedChapters: 3,
      adoptedChapters: 0,
      blockedChapters: 0,
    }
    const cases = [
      { status: 'WAITING_CONFIRMATION', text: '● 待确认', cls: 'text-warning' },
      { status: 'PAUSED', text: '❚❚ 已暂停 3/8', cls: 'text-ink-indigo' },
      { status: 'PAUSING', text: '❚❚ 已暂停 3/8', cls: 'text-ink-indigo' },
      { status: 'RUNNING', text: '● 整书 3/8', cls: 'text-ink-indigo' },
    ]
    for (const c of cases) {
      const wrapper = mount(BookScrollCard, {
        props: {
          book: { id: 7, bookName: '雾港夜行' },
          workbenchSummary: makeSummary({ activeRun: { ...baseRun, status: c.status } }),
        },
        global: { stubs: { RouterLink: RouterLinkStub } },
      })
      const pill = wrapper.get('[data-book-run-pill]')
      expect(pill.text()).toContain(c.text)
      expect(pill.classes()).toContain(c.cls)
      wrapper.unmount()
    }
  })
})
