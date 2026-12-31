import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import WorkbenchHero from '../WorkbenchHero.vue'
import { formatDateTime } from '@/utils/datetime'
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
  it('渲染点阵案头舞台、书名、简介摘要、最新章节、双段进度条与直达链接，且不嵌套链接与按钮', () => {
    const wrapper = mount(WorkbenchHero, {
      props: {
        book: {
          id: 7,
          bookName: '雾港夜行',
          authorName: '林墨',
          bookDesc: '浓雾锁港的最后一班渡轮上，邮差拾起一封无人认领的旧信。',
        },
        summary: makeSummary(),
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const stage = wrapper.get('section')
    expect(stage.classes()).toContain('stage-dotted-grid')

    const continueCard = wrapper.get('[data-workbench-continue]')
    expect(continueCard.text()).toContain('继续上次创作')
    expect(continueCard.text()).toContain('雾港夜行')
    expect(continueCard.text()).toContain('浓雾锁港的最后一班渡轮上')
    expect(continueCard.text()).toContain('第 12 章 · 终章前夜 · 2,800 字')
    expect(continueCard.text()).toContain('共 12 章')

    const pill = continueCard.get('[data-workbench-run-pill]')
    expect(pill.attributes('href')).toBe('/creation/7')
    expect(pill.text()).toContain('✓ 待采用 4 章')
    expect(pill.classes()).toContain('bg-success-wash')
    expect(pill.classes()).toContain('text-success')

    const progress = continueCard.get('[data-hero-run-progress]')
    expect(progress.text()).toContain('已生成 6/6 · 已采用 2/6')
    expect(progress.get('[data-progress-completed]').attributes('style')).toContain('width: 100%')
    expect(progress.get('[data-progress-adopted]').attributes('style')).toContain('width: 33%')
    expect(progress.get('[data-progress-completed]').classes()).toContain('bg-ink-indigo/30')
    expect(progress.get('[data-progress-adopted]').classes()).toContain('bg-success')

    const writeLink = continueCard.get('[data-continue-write]')
    expect(writeLink.element.tagName).toBe('A')
    expect(writeLink.attributes('href')).toBe('/creator/7?chapter=99')
    expect(writeLink.text()).toContain('继续执笔')
    expect(writeLink.find('button').exists()).toBe(false)

    const wholeLink = continueCard.get('[data-continue-wholebook]')
    expect(wholeLink.element.tagName).toBe('A')
    expect(wholeLink.attributes('href')).toBe('/creation/7')
    expect(wholeLink.text()).toContain('进入整书驾驶舱')
    expect(wholeLink.find('button').exists()).toBe(false)

    expect(wrapper.find('[data-workbench-pending-strip]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('传入 pendingBooks 时渲染跨书待处理提示条并直达对应整书驾驶舱', () => {
    const wrapper = mount(WorkbenchHero, {
      props: {
        book: { id: 7, bookName: '雾港夜行' },
        summary: makeSummary({ activeRun: null }),
        pendingBooks: [
          {
            book: { id: 12, bookName: '青灯录' },
            summary: makeSummary({
              bookId: 12,
              activeRun: {
                runId: 40,
                status: 'READY',
                waitingReason: null,
                startOrdinal: 1,
                endOrdinal: 5,
                totalChapters: 5,
                completedChapters: 5,
                adoptedChapters: 3,
                blockedChapters: 2,
              },
            }),
          },
          {
            book: { id: 15, bookName: '旧城回声' },
            summary: makeSummary({
              bookId: 15,
              activeRun: {
                runId: 41,
                status: 'READY',
                waitingReason: null,
                startOrdinal: 1,
                endOrdinal: 4,
                totalChapters: 4,
                completedChapters: 4,
                adoptedChapters: 1,
                blockedChapters: 0,
              },
            }),
          },
        ],
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const strip = wrapper.get('[data-workbench-pending-strip]')
    expect(strip.classes()).toContain('bg-warning-wash/80')
    const links = strip.findAll('a')
    expect(links).toHaveLength(2)
    expect(links[0].attributes('href')).toBe('/creation/12')
    expect(links[0].text()).toContain('青灯录')
    expect(links[0].text()).toContain('2 处卡点')
    expect(links[0].get('[data-pending-pill]').classes()).toContain('bg-warning-wash')
    expect(links[0].get('[data-pending-pill]').classes()).toContain('text-warning')
    expect(links[1].attributes('href')).toBe('/creation/15')
    expect(links[1].text()).toContain('旧城回声')
    expect(links[1].text()).toContain('待采用 3 章')
    expect(links[1].get('[data-pending-pill]').classes()).toContain('bg-success-wash')
    expect(links[1].get('[data-pending-pill]').classes()).toContain('text-success')
    wrapper.unmount()

    const successOnly = mount(WorkbenchHero, {
      props: {
        book: { id: 7, bookName: '雾港夜行' },
        summary: makeSummary({ activeRun: null }),
        pendingBooks: [
          {
            book: { id: 15, bookName: '旧城回声' },
            summary: makeSummary({
              bookId: 15,
              activeRun: {
                runId: 41,
                status: 'READY',
                waitingReason: null,
                startOrdinal: 1,
                endOrdinal: 4,
                totalChapters: 4,
                completedChapters: 4,
                adoptedChapters: 1,
                blockedChapters: 0,
              },
            }),
          },
        ],
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const successStrip = successOnly.get('[data-workbench-pending-strip]')
    expect(successStrip.classes()).toContain('bg-success-wash/75')
    expect(successStrip.classes()).toContain('border-success/25')
    expect(successStrip.get('[data-pending-pill]').classes()).toContain('text-success')
    successOnly.unmount()
  })

  it('summary 为 null 或 latestChapter 为 null 时优雅回退为尚未落笔且隐藏进度条', () => {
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
      expect(continueCard.find('[data-hero-run-progress]').exists()).toBe(false)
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

  it('存在不同整书运行态时展示对应双编码语义徽标与双段进度', () => {
    const baseRun = {
      runId: 30,
      waitingReason: null,
      startOrdinal: 1,
      endOrdinal: 8,
      totalChapters: 8,
      completedChapters: 3,
      adoptedChapters: 1,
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
      const progress = wrapper.get('[data-hero-run-progress]')
      expect(progress.text()).toContain('已生成 3/8 · 已采用 1/8')
      expect(progress.get('[data-progress-completed]').attributes('style')).toContain('width: 38%')
      expect(progress.get('[data-progress-adopted]').attributes('style')).toContain('width: 13%')
      wrapper.unmount()
    }
  })

  it('totalChapters 为 0 时隐藏双段进度条，避免除零异常', () => {
    const wrapper = mount(WorkbenchHero, {
      props: {
        book: { id: 7, bookName: '雾港夜行' },
        summary: makeSummary({
          activeRun: {
            runId: 31,
            status: 'RUNNING',
            waitingReason: null,
            startOrdinal: 1,
            endOrdinal: 0,
            totalChapters: 0,
            completedChapters: 0,
            adoptedChapters: 0,
            blockedChapters: 0,
          },
        }),
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    expect(wrapper.find('[data-hero-run-progress]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('summary 缺失或无 latestChapter.updatedTime 时回退展示 book.lastChapterUpdateTime', () => {
    const fallbackTime = '2026-12-28T08:30:00Z'
    const wrapper = mount(WorkbenchHero, {
      props: {
        book: {
          id: 18,
          bookName: '旧渡口',
          lastChapterUpdateTime: fallbackTime,
        },
        summary: null,
      },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    expect(wrapper.get('[data-workbench-continue]').text()).toContain(
      `更新于 ${formatDateTime(fallbackTime)}`,
    )
    wrapper.unmount()
  })
})
