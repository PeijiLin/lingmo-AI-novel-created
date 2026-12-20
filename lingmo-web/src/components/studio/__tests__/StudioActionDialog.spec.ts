import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StudioActionDialog from '../StudioActionDialog.vue'
import type { ChapterStudioVo } from '@/api/chapterStudio'

function studio(overrides: Record<string, unknown> = {}): ChapterStudioVo {
  return {
    chapter: {
      ordinal: 4,
      chapterKey: 'k4',
      title: '渡船',
      objective: '',
      plotTurn: '',
      status: 'READY',
      targetWords: 3000,
      actualWords: 1200,
    },
    versions: { candidateId: 11, candidateRevision: 3, finalDraftId: null, finalRevision: null, hasCandidate: true },
    workingCopy: {
      revision: 2,
      content: '正文',
      wordCount: 1200,
      updatedAt: null,
      baseCandidateId: 11,
      dirty: true,
    },
    review: {
      status: 'READY',
      stale: false,
      overallScore: 7,
      approved: true,
      summary: '',
      dimensions: [
        { code: 'PLOT_ADVANCE', label: '情节推进', score: 4, max: 5 },
        { code: 'PROSE', label: '文笔', score: 3, max: 5 },
      ],
      issueCount: 2,
      highCount: 1,
      reviewedRevision: 2,
    },
    issues: [
      {
        id: 'continuity:c1',
        source: 'CONTINUITY',
        severity: 'HIGH',
        resolved: false,
      },
      {
        id: 'critic:0',
        source: 'CRITIC',
        severity: 'MEDIUM',
        resolved: false,
      },
      {
        id: 'critic:1',
        source: 'CRITIC',
        severity: 'LOW',
        resolved: true,
      },
    ],
    capabilities: {
      canEdit: true,
      canAdopt: false,
      canPublish: false,
      primaryAction: 'RESOLVE_HIGH',
      blockedReasons: [],
    },
    decision: null,
    canon: null,
    comparison: null,
    annotations: [],
    ...overrides,
  } as ChapterStudioVo
}

describe('StudioActionDialog · 采用/发布确认', () => {
  it('采用弹窗汇总均分、未处理审校与正典写入；存在 HIGH 时禁止确认', async () => {
    const wrapper = mount(StudioActionDialog, {
      props: { open: true, mode: 'adopt', studio: studio() },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-action-dialog="adopt"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('采用候选 v3？')
    expect(wrapper.find('[data-adopt-score]').text()).toBe('3.5 / 5')
    expect(wrapper.find('[data-adopt-issues]').text()).toBe('1 HIGH · 1 MEDIUM · 0 LOW')
    expect(wrapper.find('[data-adopt-warning]').text()).toContain('还有 1 个 HIGH')
    expect(wrapper.find('[data-action-confirm]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-action-cancel]').trigger('click')
    expect(wrapper.emitted('close')).toHaveLength(1)
    wrapper.unmount()
  })

  it('没有 HIGH 时可采用，确认派发 confirm 并展示提交中', async () => {
    const wrapper = mount(StudioActionDialog, {
      props: {
        open: true,
        mode: 'adopt',
        studio: studio({ issues: [], review: { ...studio().review, highCount: 0 } }),
      },
    })

    expect(wrapper.find('[data-action-confirm]').attributes('disabled')).toBeUndefined()
    await wrapper.find('[data-action-confirm]').trigger('click')
    expect(wrapper.emitted('confirm')).toHaveLength(1)

    await wrapper.setProps({ busy: true })
    expect(wrapper.find('[data-action-confirm]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-action-confirm]').text()).toBe('提交中…')
  })

  it('发布弹窗展示版本、字数、进度与不可逆提示，Esc 关闭', async () => {
    const wrapper = mount(StudioActionDialog, {
      props: {
        open: true,
        mode: 'publish',
        studio: studio({
          chapter: { ...studio().chapter, status: 'ADOPTED' },
          versions: { candidateId: 11, candidateRevision: 3, finalDraftId: 51, finalRevision: 4, hasCandidate: false },
        }),
        adoptedChapters: 4,
        totalChapters: 10,
      },
      attachTo: document.body,
    })

    expect(wrapper.text()).toContain('发布第 4 章？')
    expect(wrapper.find('[data-publish-version]').text()).toBe('定稿 v4')
    expect(wrapper.find('[data-publish-words]').text()).toBe('1200 字')
    expect(wrapper.find('[data-publish-progress]').text()).toBe('4 / 10 章已采用')
    expect(wrapper.find('[data-publish-warning]').text()).toContain('不可撤销')

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    expect(wrapper.emitted('close')).toHaveLength(1)
    wrapper.unmount()
  })

  it('手动稿件发布弹窗展示手稿版本、草稿状态与已发布进度', () => {
    const wrapper = mount(StudioActionDialog, {
      props: {
        open: true,
        mode: 'publish',
        manual: true,
        studio: studio({
          chapter: { ...studio().chapter, status: 'DRAFT' },
          versions: { candidateId: null, candidateRevision: null, finalDraftId: 51, finalRevision: 4, hasCandidate: false },
          published: { published: false, chapterId: 51, contentRevision: 4 },
        }),
        adoptedChapters: 1,
        totalChapters: 3,
      },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-publish-version]').text()).toBe('手稿 v4')
    expect(wrapper.text()).toContain('草稿')
    expect(wrapper.find('[data-publish-progress]').text()).toBe('1 / 3 章已发布')
    expect(wrapper.find('[data-publish-warning]').text()).toContain('不可撤销')
    expect(wrapper.find('[data-publish-warning]').text()).not.toContain('正典')
    wrapper.unmount()
  })

  it('打开时焦点移入弹窗，关闭后还给触发元素', async () => {
    const trigger = document.createElement('button')
    document.body.appendChild(trigger)
    trigger.focus()

    const wrapper = mount(StudioActionDialog, {
      props: { open: false, mode: 'publish', studio: studio() },
      attachTo: document.body,
    })

    await wrapper.setProps({ open: true })
    await wrapper.vm.$nextTick()
    expect(document.activeElement?.getAttribute('role')).toBe('dialog')

    await wrapper.setProps({ open: false })
    expect(document.activeElement).toBe(trigger)
    wrapper.unmount()
    trigger.remove()
  })
})
