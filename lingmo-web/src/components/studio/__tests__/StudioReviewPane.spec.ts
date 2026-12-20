import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StudioReviewPane from '../StudioReviewPane.vue'
import type { ChapterStudioVo, StudioDecision } from '@/api/chapterStudio'

function decision(overrides: Partial<StudioDecision> = {}): StudioDecision {
  return {
    issueId: 'continuity:c1',
    checkId: 'c1',
    kicker: '待你裁定 · 连续性',
    title: '设定冲突：十月薄冰',
    description: '候选写「春三月的水，不冷」',
    evidence: '春三月的水，不冷。',
    reason: '季节倒退',
    resolved: false,
    resolvedPlan: null,
    resolvedNote: null,
    options: [
      { plan: 'A', name: '改冲突句', sub: '推荐 · 删改 1 句', description: '删去冲突句', risk: 'low', meta: '改动 1 处' },
      { plan: 'B', name: '补一句缓冲', sub: '+1 句', description: '补一句缓冲说明', risk: 'medium', meta: '新增 1 句' },
      { plan: 'C', name: '标不可靠叙述', sub: '不改正文', description: '稿纸保持不变', risk: 'low', meta: '不改正文' },
    ],
    ...overrides,
  }
}

function studio(overrides: Record<string, unknown> = {}): ChapterStudioVo {
  return {
    chapter: {
      ordinal: 4,
      chapterKey: 'k4',
      title: '渡船',
      status: 'READY',
      targetWords: 3000,
      actualWords: 12,
    },
    versions: {
      candidateId: 11,
      candidateRevision: 3,
      finalDraftId: null,
      finalRevision: null,
      hasCandidate: true,
    },
    workingCopy: {
      revision: 0,
      content: '春三月的水，不冷。',
      wordCount: 9,
      updatedAt: null,
      baseCandidateId: null,
      dirty: false,
    },
    review: {
      status: 'READY',
      stale: false,
      overallScore: 7,
      approved: true,
      summary: '总体可用',
      dimensions: [{ code: 'PLOT_ADVANCE', label: '情节推进', score: 4, max: 5 }],
      issueCount: 1,
      highCount: 1,
      reviewedRevision: null,
    },
    issues: [
      {
        id: 'continuity:c1',
        source: 'CONTINUITY',
        severity: 'HIGH',
        type: 'LOCKED',
        evidence: '春三月的水，不冷。',
        problem: '季节倒退',
        suggestion: '删去冲突句',
        anchor: { paragraph: 1, start: 0, end: 9, verified: true },
        resolved: false,
        resolution: null,
      },
    ],
    capabilities: {
      canEdit: true,
      canAdopt: false,
      canPublish: false,
      primaryAction: 'RESOLVE_HIGH',
      blockedReasons: [{ code: 'HIGH_ISSUES', message: '还有 1 个高优先级审校问题未处理', issueId: 'continuity:c1' }],
    },
    decision: decision(),
    ...overrides,
  } as ChapterStudioVo
}

describe('StudioReviewPane · 手动稿件模式', () => {
  it('手动稿件模式提示未审校并引导去 AI 流水线，隐藏作者标注', async () => {
    const wrapper = mount(StudioReviewPane, {
      props: { studio: studio({ issues: [], decision: null }), manual: true },
    })

    const hint = wrapper.find('[data-manual-review-hint]')
    expect(hint.exists()).toBe(true)
    expect(hint.text()).toContain('当前为手动稿件')
    expect(wrapper.find('[data-annotation-section]').exists()).toBe(false)

    await wrapper.find('[data-open-pipeline]').trigger('click')
    expect(wrapper.emitted('open-pipeline')).toEqual([[]])
  })

  it('默认模式不显示手动稿件提示，保留作者标注', () => {
    const wrapper = mount(StudioReviewPane, { props: { studio: studio() } })
    expect(wrapper.find('[data-manual-review-hint]').exists()).toBe(false)
    expect(wrapper.find('[data-annotation-section]').exists()).toBe(true)
  })
})

describe('StudioReviewPane · 连续性裁定卡', () => {
  it('选择方案后展示细节并允许确认，点击确认派发 decide', async () => {
    const wrapper = mount(StudioReviewPane, { props: { studio: studio() } })

    expect(wrapper.find('[data-decision-card]').exists()).toBe(true)
    expect(wrapper.find('[data-decision-kicker]').text()).toBe('待你裁定 · 连续性')
    expect(wrapper.find('[data-confirm-decision]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-decision-detail-empty]').exists()).toBe(true)

    await wrapper.find('[data-decision-plan="B"]').trigger('click')

    expect(wrapper.find('[data-decision-plan="B"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.find('[data-decision-detail-desc]').text()).toBe('补一句缓冲说明')
    expect(wrapper.find('[data-confirm-decision]').attributes('disabled')).toBeUndefined()
    expect(wrapper.find('[data-confirm-decision]').text()).toContain('采用 B 案')

    await wrapper.find('[data-confirm-decision]').trigger('click')
    expect(wrapper.emitted('decide')).toEqual([['B']])
  })

  it('已裁定后显示结果、禁用方案与确认按钮，并把问题标为已处理', () => {
    const resolvedIssue = {
      ...studio().issues[0],
      resolved: true,
      resolution: '已处理 · 按 A 案 · 作者裁定',
    }
    const wrapper = mount(StudioReviewPane, {
      props: {
        studio: studio({
          decision: decision({
            kicker: '已裁定 · 连续性',
            resolved: true,
            resolvedPlan: 'A',
            resolvedNote: '删去冲突句',
          }),
          issues: [resolvedIssue],
        }),
      },
    })

    expect(wrapper.find('[data-decision-card]').attributes('data-decision-resolved')).toBe('true')
    expect(wrapper.find('[data-decision-kicker]').text()).toBe('已裁定 · 连续性')
    expect(wrapper.find('[data-decision-resolved-note]').text()).toContain('已按 A 案处理')
    expect(wrapper.find('[data-decision-plan="A"]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-confirm-decision]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-confirm-decision]').text()).toBe('已裁定')

    const issue = wrapper.find('[data-issue-id="continuity:c1"]')
    expect(issue.attributes('data-issue-resolved')).toBe('true')
    expect(issue.find('[data-issue-head="continuity:c1"]').text()).toContain('已处理')
    expect(wrapper.find('[data-issue-resolution="continuity:c1"]').text()).toContain('已处理 · 按 A 案')
  })

  it('未裁定 HIGH 连续性问题提供去裁定入口，定位按钮派发 locate', async () => {
    const wrapper = mount(StudioReviewPane, { props: { studio: studio() } })

    expect(wrapper.find('[data-focus-decision]').exists()).toBe(true)
    await wrapper.find('[data-locate="continuity:c1"]').trigger('click')
    expect(wrapper.emitted('locate')?.[0]?.[0]).toMatchObject({ id: 'continuity:c1' })
  })

  it('审校过期时提供重新审校按钮，审校中禁用', async () => {
    const base = studio()
    const stale = studio({
      review: { ...base.review, status: 'STALE', stale: true },
    })
    const wrapper = mount(StudioReviewPane, { props: { studio: stale } })

    const button = wrapper.find('[data-re-review]')
    expect(button.exists()).toBe(true)
    expect(button.text()).toBe('重新审校')
    await button.trigger('click')
    expect(wrapper.emitted('re-review')).toEqual([[]])

    await wrapper.setProps({ reReviewing: true })
    expect(wrapper.find('[data-re-review]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-re-review]').text()).toBe('审校中…')
  })

  it('审校新鲜时不显示重新审校按钮', () => {
    const wrapper = mount(StudioReviewPane, { props: { studio: studio() } })
    expect(wrapper.find('[data-re-review]').exists()).toBe(false)
  })

  it('写入标注并列出已有标注，定位与删除派发事件', async () => {
    const wrapper = mount(StudioReviewPane, {
      props: {
        studio: studio(),
        selectedText: '第二段',
        annotations: [{ id: 5, paragraph: 1, quote: '第二段', note: '节奏太慢', createdAt: null }],
      },
    })

    expect(wrapper.find('[data-annotation-selection]').text()).toContain('第二段')
    expect(wrapper.find('[data-annotation-count]').text()).toBe('1')
    expect(wrapper.find('[data-annotation-save]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-annotation-input]').setValue('这里要改')
    await wrapper.find('form').trigger('submit')
    expect(wrapper.emitted('annotate')).toEqual([['这里要改']])
    expect((wrapper.find('[data-annotation-input]').element as HTMLTextAreaElement).value).toBe('')

    await wrapper.find('[data-locate-annotation="5"]').trigger('click')
    expect(wrapper.emitted('locate-annotation')?.[0]?.[0]).toMatchObject({ id: 5 })

    await wrapper.find('[data-delete-annotation="5"]').trigger('click')
    expect(wrapper.emitted('delete-annotation')).toEqual([[5]])
  })
})
