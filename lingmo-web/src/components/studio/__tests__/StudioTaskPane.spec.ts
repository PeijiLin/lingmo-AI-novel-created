import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StudioTaskPane from '../StudioTaskPane.vue'
import type { ChapterStudioVo } from '@/api/chapterStudio'
import type { BookRunChapter } from '@/api/wholeBook'

function studio(overrides: Record<string, unknown> = {}): ChapterStudioVo {
  return {
    chapter: {
      ordinal: 4,
      chapterKey: 'k4',
      title: '渡船',
      objective: '让沈砚发现铜铃的来历',
      plotTurn: '更夫说出第七夜的规矩',
      status: 'READY',
      targetWords: 3000,
      qualityMode: 'REFINED',
      actualWords: 1200,
    },
    versions: { candidateId: 11, candidateRevision: 3, finalDraftId: null, finalRevision: null, hasCandidate: true },
    workingCopy: {
      revision: 2,
      content: '正文',
      wordCount: 2,
      updatedAt: null,
      baseCandidateId: 11,
      dirty: true,
    },
    review: {
      status: 'READY', stale: false, overallScore: 7, approved: true, summary: '',
      dimensions: [], issueCount: 0, highCount: 0, reviewedRevision: 2,
    },
    issues: [],
    capabilities: {
      canEdit: true,
      canAdopt: false,
      canPublish: false,
      primaryAction: 'RESOLVE_HIGH',
      blockedReasons: [{ code: 'HIGH_ISSUES', message: '还有 1 个高优先级审校问题未处理', issueId: 'continuity:c1' }],
    },
    decision: null,
    canon: null,
    ...overrides,
  } as ChapterStudioVo
}

const chapter: BookRunChapter = {
  chapterKey: 'k4',
  ordinal: 4,
  status: 'READY',
  attempt: 1,
  continuityReady: true,
  targetWords: 3000,
  actualWords: 1200,
}

describe('StudioTaskPane · 本章任务', () => {
  it('展示任务卡、关键节拍、连续性与版本绑定', () => {
    const wrapper = mount(StudioTaskPane, { props: { studio: studio(), chapter } })

    expect(wrapper.find('[data-task-title]').text()).toBe('渡船')
    expect(wrapper.find('[data-task-objective]').text()).toContain('铜铃的来历')
    expect(wrapper.find('[data-task-plot-turn]').text()).toContain('第七夜')
    expect(wrapper.find('[data-task-status]').text()).toBe('待采用')
    expect(wrapper.find('[data-continuity-ready]').attributes('data-continuity-ready')).toBe('true')
    expect(wrapper.find('[data-task-candidate]').text()).toBe('v3')
    expect(wrapper.find('[data-task-working-revision]').text()).toBe('r2')
    expect(wrapper.text()).toContain('还有 1 个高优先级审校问题未处理')
  })

  it('连续性未就绪时给出警示状态', () => {
    const wrapper = mount(StudioTaskPane, {
      props: { studio: studio(), chapter: { ...chapter, continuityReady: false } },
    })

    const ready = wrapper.find('[data-continuity-ready]')
    expect(ready.attributes('data-continuity-ready')).toBe('false')
    expect(ready.text()).toBe('未就绪')
    expect(ready.classes().join(' ')).toContain('text-warning')
  })

  it('引用来源以角标列出，点击展开可追溯的气泡，再点收起', async () => {
    const wrapper = mount(StudioTaskPane, {
      props: {
        studio: studio(),
        chapter,
        references: [
          {
            kind: 'WIKI',
            id: 5,
            seq: 2,
            pageId: 12,
            anchorId: 34,
            chapterOrdinal: null,
            sourceVersion: '3',
            text: '更夫只在溺死后第七夜敲铃。',
          },
        ],
      },
    })

    expect(wrapper.find('[data-reference-count]').text()).toBe('1')
    expect(wrapper.find('[data-reference-pop]').exists()).toBe(false)

    await wrapper.find('[data-reference-chip="WIKI:5"]').trigger('click')
    const pop = wrapper.find('[data-reference-pop]')
    expect(pop.exists()).toBe(true)
    expect(pop.text()).toContain('正典 #12')
    expect(pop.text()).toContain('版本 3')
    expect(wrapper.find('[data-reference-text]').text()).toContain('第七夜敲铃')
    expect(wrapper.find('[data-reference-chip="WIKI:5"]').attributes('aria-expanded')).toBe('true')

    await wrapper.find('[data-reference-chip="WIKI:5"]').trigger('click')
    expect(wrapper.find('[data-reference-pop]').exists()).toBe(false)
  })

  it('引用加载失败展示错误并保留重试入口', async () => {
    const wrapper = mount(StudioTaskPane, {
      props: { studio: studio(), chapter, referencesError: '引用加载失败' },
    })

    expect(wrapper.find('[data-reference-error]').text()).toBe('引用加载失败')
    await wrapper.find('[data-reference-refresh]').trigger('click')
    expect(wrapper.emitted('load-references')).toEqual([[]])
  })
})
