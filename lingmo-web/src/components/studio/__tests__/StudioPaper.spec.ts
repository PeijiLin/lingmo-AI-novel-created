import { mount } from '@vue/test-utils'
import { defineComponent, h, nextTick, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { ChapterStudioVo } from '@/api/chapterStudio'

vi.mock('@/components/base/DraftPaper.vue', () => ({
  default: defineComponent({
    name: 'DraftPaperStub',
    props: { notes: { type: Array, default: () => [] }, editable: { type: Boolean, default: true } },
    emits: ['change', 'selection-change'],
    setup(props, { expose, emit }) {
      const text = ref('')
      const calls: string[] = []
      expose({
        getPlainText: () => text.value,
        getDoc: () => ({
          type: 'doc',
          content: text.value
            ? [{ type: 'paragraph', content: [{ type: 'text', text: text.value }] }]
            : [],
        }),
        setDoc: (doc: unknown) => {
          const value = typeof doc === 'string' ? doc : ''
          calls.push(value)
          text.value = value
        },
      })
      return () =>
        h('div', {
          'data-draft-paper': '',
          'data-editable': String(props.editable),
          'data-text': text.value,
          'data-set-doc-calls': String(calls.length),
        }, [
          h('button', {
            'data-emit-selection': '',
            onClick: () => emit('selection-change', { text: '选中的句子', from: 1, to: 6, empty: false }),
          }),
          h('button', {
            'data-emit-change': '',
            onClick: () => emit('change'),
          }),
        ])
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
      candidateId: 11,
      candidateRevision: 3,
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
    comparison: {
      candidateText: '候选第一段。\n候选第二段。',
      finalText: '定稿第一段。\n定稿第二段。',
      hasFinal: true,
    },
    ...overrides,
  } as ChapterStudioVo
}

const baseProps = {
  draftText: '定稿正文。',
  wordCount: 5,
  dirty: false,
  saving: false,
  savedAt: null,
  saveError: null,
  conflict: false,
}

describe('StudioPaper · 定稿与正典状态', () => {
  it('已定稿时展示定稿版本、正典同步状态并只读稿纸', () => {
    const wrapper = mount(StudioPaper, { props: { studio: studio(), ...baseProps } })

    const note = wrapper.find('[data-canon-note]')
    expect(note.exists()).toBe(true)
    expect(note.attributes('data-canon-status')).toBe('SYNCED')
    expect(note.text()).toContain('已写入正典')
    expect(wrapper.text()).toContain('定稿 v3')
    expect(wrapper.find('[data-draft-paper]').attributes('data-editable')).toBe('false')
  })

  it('已发布时展示已发布印记', () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio({ published: { published: true, chapterId: 77, contentRevision: 3 } }),
        ...baseProps,
      },
    })

    expect(wrapper.find('[data-published-pill]').text()).toBe('已发布')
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
        ...baseProps,
      },
    })

    const note = wrapper.find('[data-canon-note]')
    expect(note.attributes('data-canon-status')).toBe('FAILED')
    expect(note.classes().join(' ')).toContain('text-cinnabar')
    expect(note.text()).toContain('摘要提取超时')
  })

  it('版本页签在候选/定稿/对照之间切换，对照为只读 diff', async () => {
    const wrapper = mount(StudioPaper, { props: { studio: studio(), ...baseProps } })

    expect(wrapper.find('[data-version-tabs]').exists()).toBe(true)
    expect(wrapper.findAll('[data-version-tab]')).toHaveLength(4)

    await wrapper.find('[data-version-tab="candidate"]').trigger('click')
    expect(wrapper.find('[data-draft-paper]').attributes('data-editable')).toBe('false')
    expect(wrapper.find('[data-draft-paper]').attributes('data-text')).toBe('候选第一段。\n候选第二段。')

    await wrapper.find('[data-version-tab="final"]').trigger('click')
    expect(wrapper.find('[data-draft-paper]').attributes('data-text')).toBe('定稿第一段。\n定稿第二段。')

    await wrapper.find('[data-version-tab="compare"]').trigger('click')
    expect(wrapper.find('[data-draft-paper]').exists()).toBe(false)
    expect(wrapper.find('[data-studio-compare]').exists()).toBe(true)
    expect(wrapper.find('[data-compare-stats]').text()).toContain('新增')

    await wrapper.find('[data-version-tab="current"]').trigger('click')
    expect(wrapper.find('[data-draft-paper]').attributes('data-text')).toBe('定稿正文。')
  })

  it('没有定稿且正文未改动时不显示版本页签，当前稿仍可编辑', () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio({
          versions: { candidateId: 11, candidateRevision: 3, finalDraftId: null, finalRevision: null, hasCandidate: true },
          capabilities: {
            canEdit: true, canAdopt: true, canPublish: false, primaryAction: 'ADOPT', blockedReasons: [],
          },
          comparison: { candidateText: '定稿正文。', finalText: null, hasFinal: false },
          canon: null,
        }),
        ...baseProps,
      },
    })

    expect(wrapper.find('[data-version-tabs]').exists()).toBe(false)
    expect(wrapper.find('[data-draft-paper]').attributes('data-editable')).toBe('true')
  })

  it('未定稿但正文已改动时，对照页签比较候选与当前稿', async () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio({
          versions: { candidateId: 11, candidateRevision: 3, finalDraftId: null, finalRevision: null, hasCandidate: true },
          capabilities: {
            canEdit: true, canAdopt: false, canPublish: false, primaryAction: 'REVIEW_STALE', blockedReasons: [],
          },
          comparison: { candidateText: '候选第一段。', finalText: null, hasFinal: false },
          canon: null,
        }),
        ...baseProps,
        draftText: '作者改后的第一段。',
      },
    })

    expect(wrapper.find('[data-version-tab="final"]').exists()).toBe(false)
    expect(wrapper.find('[data-version-tab="compare"]').exists()).toBe(true)

    await wrapper.find('[data-version-tab="compare"]').trigger('click')
    expect(wrapper.find('[data-studio-compare]').exists()).toBe(true)
    expect(wrapper.find('[data-compare-banner]').text()).toContain('当前稿')
  })

  it('转发稿纸选区文本供作者标注使用', async () => {
    const wrapper = mount(StudioPaper, { props: { studio: studio(), ...baseProps } })

    await wrapper.find('[data-emit-selection]').trigger('click')

    expect(wrapper.emitted('selection')).toEqual([['选中的句子']])
  })

  it('存在下一章时展示开场衔接提示（本章结尾摘录）', () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio(),
        ...baseProps,
        draftText: '第一段。\n最后一句留在这里。',
        nextChapter: { ordinal: 5, title: '灯下故人' },
      },
    })

    const hint = wrapper.find('[data-next-chapter-hint]')
    expect(hint.exists()).toBe(true)
    expect(hint.text()).toContain('第 5 章「灯下故人」')
    expect(hint.text()).toContain('最后一句留在这里。')
  })

  it('没有下一章时不显示衔接提示', () => {
    const wrapper = mount(StudioPaper, { props: { studio: studio(), ...baseProps } })
    expect(wrapper.find('[data-next-chapter-hint]').exists()).toBe(false)
  })

  it('手动稿件模式显示手稿版本与纯字数，不显示候选/定稿版本页签', () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio({
          chapter: { ...studio().chapter, targetWords: 0 },
          comparison: null,
          canon: null,
          published: null,
        }),
        ...baseProps,
        manual: true,
      },
    })

    expect(wrapper.find('[data-version-tabs]').exists()).toBe(false)
    expect(wrapper.text()).toContain('手稿 v2')
    expect(wrapper.text()).toContain('5 字')
    expect(wrapper.text()).not.toContain('/ 0 字')
  })

  it('编辑时同时上报纯文本与 Tiptap 文档结构', async () => {
    const wrapper = mount(StudioPaper, {
      props: {
        studio: studio({
          capabilities: {
            canEdit: true, canAdopt: false, canPublish: true, primaryAction: 'PUBLISH', blockedReasons: [],
          },
          comparison: null,
          canon: null,
        }),
        ...baseProps,
      },
    })

    await nextTick()
    await wrapper.find('[data-emit-change]').trigger('click')

    expect(wrapper.emitted('edit')?.[0]?.[0]).toBe('定稿正文。')
    expect(wrapper.emitted('edit')?.[0]?.[1]).toEqual({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '定稿正文。' }] }],
    })
  })
})
