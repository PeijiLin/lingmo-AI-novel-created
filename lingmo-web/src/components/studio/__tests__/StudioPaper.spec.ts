import { mount } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { ChapterStudioVo } from '@/api/chapterStudio'

vi.mock('@/components/base/DraftPaper.vue', () => ({
  default: defineComponent({
    name: 'DraftPaperStub',
    props: { notes: { type: Array, default: () => [] }, editable: { type: Boolean, default: true } },
    emits: ['change'],
    setup(props, { expose }) {
      expose({ getPlainText: () => '', setDoc: () => {} })
      return () => h('div', { 'data-draft-paper': '', 'data-editable': String(props.editable) })
    },
  }),
}))

import StudioPaper from '../StudioPaper.vue'

function studio(overrides: Record<string, unknown> = {}): ChapterStudioVo {
  return {
    chapter: {
      ordinal: 4,
      chapterKey: 'k4',
      title: '渡船',
      objective: '',
      plotTurn: '',
      status: 'ADOPTED',
      targetWords: 3000,
      actualWords: 1200,
    },
    versions: {
      candidateId: null,
      candidateRevision: null,
      finalDraftId: 51,
      finalRevision: 3,
      hasCandidate: false,
    },
    workingCopy: {
      revision: 2,
      content: '定稿正文。',
      wordCount: 5,
      updatedAt: '2026-12-20T08:00:00Z',
      baseCandidateId: 11,
      dirty: false,
    },
    review: {
      status: 'READY',
      stale: false,
      overallScore: 8,
      approved: true,
      summary: '',
      dimensions: [],
      issueCount: 0,
      highCount: 0,
      reviewedRevision: 2,
    },
    issues: [],
    capabilities: {
      canEdit: false,
      canAdopt: false,
      canPublish: true,
      primaryAction: 'PUBLISH',
      blockedReasons: [],
    },
    decision: null,
    canon: {
      status: 'SYNCED',
      message: '已写入正典 · 章节摘要与知识库已同步',
      settlementId: 61,
      coreStatus: 'DONE',
      ragStatus: 'DONE',
      wikiStatus: 'DONE',
    },
    ...overrides,
  } as ChapterStudioVo
}

describe('StudioPaper · 定稿与正典状态', () => {
  it('已定稿时展示定稿版本、正典同步状态并只读稿纸', () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio(),
        draftText: '定稿正文。',
        wordCount: 5,
        dirty: false,
        saving: false,
        savedAt: null,
        saveError: null,
        conflict: false,
      },
    })

    const note = wrapper.find('[data-canon-note]')
    expect(note.exists()).toBe(true)
    expect(note.attributes('data-canon-status')).toBe('SYNCED')
    expect(note.text()).toContain('已写入正典')
    expect(wrapper.text()).toContain('定稿 v3')
    expect(wrapper.find('[data-draft-paper]').attributes('data-editable')).toBe('false')
  })

  it('正典同步失败时用醒目样式展示原因', () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio({
          canon: {
            status: 'FAILED',
            message: '正典写入失败：摘要提取超时',
            settlementId: 61,
            coreStatus: 'FAILED',
            ragStatus: 'PENDING',
            wikiStatus: 'PENDING',
          },
        }),
        draftText: '定稿正文。',
        wordCount: 5,
        dirty: false,
        saving: false,
        savedAt: null,
        saveError: null,
        conflict: false,
      },
    })

    const note = wrapper.find('[data-canon-note]')
    expect(note.attributes('data-canon-status')).toBe('FAILED')
    expect(note.classes().join(' ')).toContain('text-cinnabar')
    expect(note.text()).toContain('摘要提取超时')
  })
})
