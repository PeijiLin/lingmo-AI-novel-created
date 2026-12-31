import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it } from 'vitest'
import WorkbenchBookCard from '../WorkbenchBookCard.vue'
import type { BookWorkbenchSummaryItem } from '@/api/books'
import type { BookInfoVo } from '@/api/types'

const RouterLinkStub = {
  props: ['to'],
  template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
}

const sampleBook: BookInfoVo = {
  id: 7,
  bookName: '雾港夜行',
  authorName: '林墨',
  workDirection: '男频',
  categoryName: '悬疑',
  bookDesc: '浓雾锁港的最后一班渡轮上，有人递出了一封没有邮票的信。',
  bookStatus: 1,
}

const sampleSummary: BookWorkbenchSummaryItem = {
  bookId: 7,
  chapterCount: 14,
  totalWordCount: 38200,
  latestChapter: {
    chapterId: 94,
    number: 14,
    title: '渡口借灯',
    wordCount: 2950,
    updatedTime: '2026-12-29T05:00:00Z',
  },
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
}

async function openMenu(wrapper: ReturnType<typeof mount>, bookName: string) {
  const trigger = wrapper.get(`[data-book-card-menu][aria-label="更多操作 ${bookName}"]`)
  await trigger.trigger('keydown', { key: 'Enter' })
  await flushPromises()
  return Array.from(document.body.querySelectorAll('[role="menuitem"]')) as HTMLElement[]
}

describe('WorkbenchBookCard', () => {
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('渲染横版书稿卡：封面、书名、元信息、简介、统计、双编码徽标、双段进度与直达链接', () => {
    const wrapper = mount(WorkbenchBookCard, {
      props: {
        book: sampleBook,
        workbenchSummary: sampleSummary,
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    expect(wrapper.find('[data-book-cover]').exists()).toBe(true)
    expect(wrapper.text()).toContain('雾港夜行')
    expect(wrapper.text()).toContain('男频')
    expect(wrapper.text()).toContain('悬疑')
    expect(wrapper.text()).toContain('已完结')
    expect(wrapper.text()).toContain('浓雾锁港的最后一班渡轮上')

    const footer = wrapper.get('[data-book-workbench-footer]')
    expect(footer.text()).toContain('共 14 章 · 38,200 字')

    const pill = footer.get('[data-book-run-pill]')
    expect(pill.attributes('href')).toBe('/creation/7')
    expect(pill.text()).toContain('✓ 待采用 3 章')

    const progress = footer.get('[data-book-run-progress]')
    expect(progress.text()).toContain('已生成 6/6 · 已采用 3/6')
    expect(progress.get('[data-progress-completed]').attributes('style')).toContain('width: 100%')
    expect(progress.get('[data-progress-adopted]').attributes('style')).toContain('width: 50%')
    expect(progress.get('[data-progress-completed]').classes()).toContain('bg-ink-indigo/30')
    expect(progress.get('[data-progress-adopted]').classes()).toContain('bg-success')

    const writeLink = footer.get('[data-book-quick-write]')
    expect(writeLink.element.tagName).toBe('A')
    expect(writeLink.attributes('href')).toBe('/creator/7?chapter=94')
    expect(writeLink.text()).toContain('写作')
    expect(writeLink.find('button').exists()).toBe(false)

    const wholeLink = footer.get('[data-book-quick-wholebook]')
    expect(wholeLink.element.tagName).toBe('A')
    expect(wholeLink.attributes('href')).toBe('/creation/7')
    expect(wholeLink.text()).toContain('整书驾驶舱')
    expect(wholeLink.find('button').exists()).toBe(false)

    wrapper.unmount()
  })

  it('无工作台摘要时不渲染 data-book-workbench-footer，但保留基础写作与整书入口', () => {
    const wrapper = mount(WorkbenchBookCard, {
      props: {
        book: { ...sampleBook, bookStatus: 0 },
        workbenchSummary: null,
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    expect(wrapper.find('[data-book-workbench-footer]').exists()).toBe(false)
    expect(wrapper.find('[data-book-run-progress]').exists()).toBe(false)
    expect(wrapper.get('[data-book-quick-write]').attributes('href')).toBe('/creator/7')
    expect(wrapper.get('[data-book-quick-wholebook]').attributes('href')).toBe('/creation/7')
    wrapper.unmount()
  })

  it('⋯ 下拉菜单完整触发编辑、导出、治理与删除四个事件', async () => {
    const wrapper = mount(WorkbenchBookCard, {
      attachTo: document.body,
      props: {
        book: sampleBook,
        workbenchSummary: sampleSummary,
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const actions: Array<[string, string]> = [
      ['编辑作品', 'edit'],
      ['导出全书', 'export'],
      ['成本与治理', 'govern'],
      ['删除作品', 'delete'],
    ]

    for (const [label, eventName] of actions) {
      const items = await openMenu(wrapper, sampleBook.bookName)
      const target = items.find((el) => el.textContent?.includes(label))
      expect(target).toBeTruthy()
      target!.click()
      await flushPromises()
      expect(wrapper.emitted(eventName)?.[0]).toEqual([sampleBook])
    }

    wrapper.unmount()
  })
})
