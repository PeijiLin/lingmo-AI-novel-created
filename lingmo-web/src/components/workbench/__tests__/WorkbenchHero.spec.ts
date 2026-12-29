import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import WorkbenchHero from '../WorkbenchHero.vue'
import type { BookWorkbenchSummaryItem } from '@/api/books'

const RouterLinkStub = {
  props: ['to'],
  template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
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
    ...overrides,
  }
}

describe('WorkbenchHero', () => {
  it('展示最新章节、字数、整书状态徽标与直达链接，且不嵌套 RouterLink 与 Button', () => {
    const wrapper = mount(WorkbenchHero, {
      props: {
        book: { id: 7, bookName: '雾港夜行', authorName: '林墨' },
        summary: makeSummary(),
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const continueCard = wrapper.get('[data-workbench-continue]')
    expect(continueCard.text()).toContain('继续上次创作')
    expect(continueCard.text()).toContain('雾港夜行')
    expect(continueCard.text()).toContain('第 12 章 · 终章前夜 · 2,800 字')
    expect(continueCard.text()).toContain('共 12 章')

    const pill = continueCard.get('[data-workbench-run-pill]')
    expect(pill.attributes('href')).toBe('/creation/7')
    expect(pill.text()).toContain('✓ 待采用 4 章')
    expect(pill.classes()).toContain('bg-success-wash')
    expect(pill.classes()).toContain('text-success')

    const writeLink = continueCard.get('[data-continue-write]')
    expect(writeLink.element.tagName).toBe('A')
    expect(writeLink.attributes('href')).toBe('/creator/7?chapter=99')
    expect(writeLink.text()).toContain('继续执笔')
    expect(writeLink.find('button').exists()).toBe(false)

    const wholeLink = continueCard.get('[data-continue-wholebook]')
    expect(wholeLink.element.tagName).toBe('A')
    expect(wholeLink.attributes('href')).toBe('/creation/7')
    expect(wholeLink.text()).toContain('整书工作室')
    expect(wholeLink.find('button').exists()).toBe(false)

    expect(wrapper.find('[data-whole-book-entry-icon]').exists()).toBe(true)
    expect(wrapper.find('[data-whole-book-entry-title]').text()).toContain('AI 整书创作')
    expect(wrapper.find('[data-whole-book-entry-desc]').exists()).toBe(true)
    expect(wrapper.text()).toContain('分卷规划')
    expect(wrapper.text()).toContain('流式执笔')
    expect(wrapper.text()).toContain('冲突可控')

    wrapper.unmount()
  })

  it('点击右侧 AI 整书入口发出 open-whole-create', async () => {
    const wrapper = mount(WorkbenchHero, {
      props: {
        book: { id: 7, bookName: '雾港夜行' },
        summary: makeSummary(),
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const entryBtn = wrapper.get('[data-whole-book-entry]')
    expect(entryBtn.text()).toContain('用 AI 规划整书')
    await entryBtn.trigger('click')
    expect(wrapper.emitted('open-whole-create')).toHaveLength(1)
    wrapper.unmount()
  })

  it('summary 为 null 或 latestChapter 为 null 时优雅回退为尚未落笔且不附带 chapter 查询参数', () => {
    for (const summary of [null, makeSummary({ latestChapter: null, chapterCount: 3, activeRun: null })]) {
      const wrapper = mount(WorkbenchHero, {
        props: {
          book: { id: 12, bookName: '新卷初启' },
          summary,
        },
        global: { stubs: { RouterLink: RouterLinkStub } },
      })

      const expectedCount = summary?.chapterCount ?? 0
      const continueCard = wrapper.get('[data-workbench-continue]')
      expect(continueCard.text()).toContain(`尚未落笔 · 共 ${expectedCount} 章`)
      expect(continueCard.find('[data-workbench-run-pill]').exists()).toBe(false)
      expect(continueCard.get('[data-continue-write]').attributes('href')).toBe('/creator/12')
      expect(continueCard.get('[data-continue-wholebook]').attributes('href')).toBe('/creation/12')
      wrapper.unmount()
    }
  })

  it('最新章节标题为空时显示未命名章节', () => {
    const wrapper = mount(WorkbenchHero, {
      props: {
        book: { id: 7, bookName: '雾港夜行' },
        summary: makeSummary({
          latestChapter: {
            chapterId: 101,
            number: 2,
            title: null,
            wordCount: 512,
            updatedTime: null,
          },
          activeRun: null,
        }),
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    expect(wrapper.get('[data-workbench-continue]').text()).toContain('第 2 章 · 未命名章节 · 512 字')
    wrapper.unmount()
  })

  it('存在不同整书运行态时展示对应双编码语义徽标', () => {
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
      { activeRun: { ...baseRun, blockedChapters: 2, status: 'READY' }, text: '! 2 处卡点', cls: 'text-warning' },
      { activeRun: { ...baseRun, status: 'WAITING_CONFIRMATION' }, text: '● 待确认', cls: 'text-warning' },
      { activeRun: { ...baseRun, status: 'PAUSED' }, text: '❚❚ 已暂停 3/8', cls: 'text-ink-indigo' },
      { activeRun: { ...baseRun, status: 'PAUSING' }, text: '❚❚ 已暂停 3/8', cls: 'text-ink-indigo' },
      { activeRun: { ...baseRun, status: 'RUNNING' }, text: '● 整书 3/8', cls: 'text-ink-indigo' },
    ]
    for (const c of cases) {
      const wrapper = mount(WorkbenchHero, {
        props: {
          book: { id: 7, bookName: '雾港夜行' },
          summary: makeSummary({ activeRun: c.activeRun }),
        },
        global: { stubs: { RouterLink: RouterLinkStub } },
      })
      const pill = wrapper.get('[data-workbench-run-pill]')
      expect(pill.text()).toContain(c.text)
      expect(pill.classes()).toContain(c.cls)
      wrapper.unmount()
    }
  })
})
