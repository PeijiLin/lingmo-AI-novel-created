import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { BookPlanVo } from '@/api/wholeBook'
import PlanDraftEditor from '../PlanDraftEditor.vue'

function draft(overrides: Partial<BookPlanVo> = {}): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'DRAFT',
    intent: {
      synopsis: '雨夜小城的旧邮差',
      targetTotalWords: 30000,
      chapterCount: 2,
      targetChapterWords: 2500,
      lockedConstraints: ['寄信人身份第 8 章方可揭晓'],
    },
    content: {
      mainPlot: '一封迟到二十年的信',
      characterArcs: ['邮差的愧疚与救赎'],
      endingDirection: '信最终送达',
      chapters: [
        { chapterKey: 'k1', title: '雨夜', objective: '发现旧信', plotTurn: '决定送信', targetWords: 2500, storyTime: '第一夜' },
        { chapterKey: 'k2', title: '启程', objective: '离开小城', plotTurn: '收到警告', targetWords: 2500, storyTime: null },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    ...overrides,
  } as BookPlanVo
}

function mountEditor(plan: BookPlanVo = draft(), props: Record<string, unknown> = {}) {
  return mount(PlanDraftEditor, {
    props: { draftPlan: plan, bookName: '海底之谜', ...props },
    attachTo: document.body,
  })
}

describe('PlanDraftEditor · 三栏布局与续写章序', () => {
  it('续写规划：章卡序号、操作 aria-label 与左栏章目都使用绝对章序', () => {
    const wrapper = mountEditor(draft({
      continuation: { startOrdinal: 7, prefix: [], placeholders: [] },
    }))

    const cards = wrapper.findAll('[data-chapter-card]')
    expect(cards).toHaveLength(2)
    expect(cards[0].text()).toContain('第 7 章')
    expect(cards[1].text()).toContain('第 8 章')
    expect(cards[1].find('button[aria-label="上移第 8 章"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-draft-spine-chapter]').map((node) => node.attributes('data-draft-spine-chapter'))).toEqual(['7', '8'])
    expect(wrapper.find('[data-draft-spine]').text()).toContain('海底之谜')
    expect(wrapper.find('[data-draft-spine]').text()).toContain('第 2 版 · 草稿')
    wrapper.unmount()
  })

  it('分卷分组：当前卷显示细化本卷并带上 volumeKey，非当前卷不显示', async () => {
    const wrapper = mountEditor(draft({
      continuation: { startOrdinal: 7, prefix: [], placeholders: [] },
      content: {
        mainPlot: '主线',
        chapters: [
          { chapterKey: 'k1', title: '第一夜', objective: 'a', plotTurn: 'b', targetWords: 2000 },
          { chapterKey: 'k2', title: '第二夜', objective: 'a', plotTurn: 'b', targetWords: 2000 },
          { chapterKey: 'k3', title: '第三夜', objective: 'a', plotTurn: 'b', targetWords: 2000 },
          { chapterKey: 'k4', title: '第四夜', objective: 'a', plotTurn: 'b', targetWords: 2000 },
        ],
        volumes: [
          { volumeKey: 'v1', volumeNo: 1, startOrdinal: 7, endOrdinal: 8, status: 'SUMMARY' },
          { volumeKey: 'v2', volumeNo: 2, startOrdinal: 9, endOrdinal: 10, status: 'REFINED' },
        ],
      },
    }))

    const vol1 = wrapper.find('[data-draft-volume="1"]')
    const vol2 = wrapper.find('[data-draft-volume="2"]')
    expect(vol1.exists()).toBe(true)
    expect(vol2.exists()).toBe(true)
    expect(vol1.text()).toContain('第 7–8 章')
    expect(vol2.text()).toContain('已细化')
    expect(vol1.find('[data-refine-volume]').exists()).toBe(true)
    expect(vol2.find('[data-refine-volume]').exists()).toBe(false)

    await vol1.find('[data-refine-volume]').trigger('click')
    expect(wrapper.emitted('refine-volume')?.[0]).toEqual(['v1'])
    wrapper.unmount()
  })

  it('校验问题：列出问题并禁用确认；无问题时显示校验通过', () => {
    const bad = mountEditor(draft({ validationIssues: ['章节目标不能为空'] }))
    expect(bad.find('[data-plan-issues]').text()).toContain('章节目标不能为空')
    expect(bad.find('[data-confirm-plan]').attributes('disabled')).toBeDefined()
    expect(bad.find('[data-plan-ok]').exists()).toBe(false)
    bad.unmount()

    const ok = mountEditor(draft())
    expect(ok.find('[data-plan-issues]').exists()).toBe(false)
    expect(ok.find('[data-plan-ok]').text()).toContain('校验通过')
    expect(ok.find('[data-confirm-plan]').attributes('disabled')).toBeUndefined()
    ok.unmount()
  })

  it('版本历史与左栏章目跳转：触发 history 事件并滚动到章卡', async () => {
    const scrollIntoView = vi.fn()
    const original = Element.prototype.scrollIntoView
    Element.prototype.scrollIntoView = scrollIntoView
    const wrapper = mountEditor(draft())
    try {
      await wrapper.find('[data-plan-history]').trigger('click')
      expect(wrapper.emitted('history')).toHaveLength(1)

      await wrapper.find('[data-draft-spine-chapter="2"]').trigger('click')
      expect(scrollIntoView).toHaveBeenCalled()
    } finally {
      Element.prototype.scrollIntoView = original
      wrapper.unmount()
    }
  })

  it('锁定约束渲染，保存与确认提交原结构内容（chapterKey、数字字数、质量档）', async () => {
    const wrapper = mountEditor(draft())
    expect(wrapper.find('[data-locked-constraint="0"]').text()).toContain('寄信人身份第 8 章方可揭晓')

    await wrapper.find('[data-card-quality="0"]').setValue('PRECISE')
    await wrapper.find('[data-draft-main-plot]').setValue('新的主线')
    await wrapper.find('[data-append-card]').trigger('click')
    expect(wrapper.findAll('[data-chapter-card]')).toHaveLength(3)

    await wrapper.find('[data-save-draft]').trigger('click')
    const saved = wrapper.emitted('save')?.[0]?.[0] as {
      mainPlot: string
      chapters: Array<{ chapterKey: string | null; targetWords: number; qualityMode: string | null }>
    }
    expect(saved.mainPlot).toBe('新的主线')
    expect(saved.chapters).toHaveLength(3)
    expect(saved.chapters[0]).toMatchObject({ chapterKey: 'k1', targetWords: 2500, qualityMode: 'PRECISE' })
    expect(saved.chapters[2].chapterKey).toBeNull()

    await wrapper.find('[data-confirm-plan]').trigger('click')
    expect(wrapper.emitted('confirm')).toHaveLength(1)
    wrapper.unmount()
  })
})
