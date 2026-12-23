import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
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

describe('PlanDraftEditor · 三栏单章编辑', () => {
  it('单章展示：默认只渲染一张章卡，左栏/下一章切换选中章并高亮', async () => {
    const wrapper = mountEditor(draft())
    expect(wrapper.findAll('[data-chapter-card]')).toHaveLength(1)
    expect(wrapper.find('[data-chapter-card="0"]').text()).toContain('第 1 章')
    expect(wrapper.find('[data-draft-spine-chapter="1"]').attributes('aria-current')).toBe('true')
    expect(wrapper.find('[data-prev-chapter]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-next-chapter]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-chapter-card="1"]').exists()).toBe(true)
    expect(wrapper.find('[data-chapter-card="1"]').text()).toContain('第 2 章')
    expect(wrapper.find('[data-draft-spine-chapter="2"]').attributes('aria-current')).toBe('true')
    expect(wrapper.find('[data-next-chapter]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-draft-spine-chapter="1"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-chapter-card="0"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('续写规划：章卡序号、操作 aria-label 与左栏章目都使用绝对章序', async () => {
    const wrapper = mountEditor(draft({
      continuation: { startOrdinal: 7, prefix: [], placeholders: [] },
    }))

    expect(wrapper.find('[data-chapter-card="0"]').text()).toContain('第 7 章')
    expect(wrapper.findAll('[data-draft-spine-chapter]').map((node) => node.attributes('data-draft-spine-chapter'))).toEqual(['7', '8'])
    expect(wrapper.find('[data-draft-spine]').text()).toContain('海底之谜')
    expect(wrapper.find('[data-draft-spine]').text()).toContain('第 2 版 · 草稿')

    await wrapper.find('[data-next-chapter]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-chapter-card="1"]').text()).toContain('第 8 章')
    expect(wrapper.find('button[aria-label="上移第 8 章"]').exists()).toBe(true)
    expect(wrapper.find('[data-draft-spine-chapter="8"]').attributes('aria-current')).toBe('true')
    wrapper.unmount()
  })

  it('分卷头跟随选中章：当前卷显示细化本卷并带上 volumeKey，非当前卷不显示', async () => {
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
    expect(vol1.exists()).toBe(true)
    expect(vol1.text()).toContain('第 7–8 章')
    expect(vol1.find('[data-refine-volume]').exists()).toBe(true)
    expect(wrapper.find('[data-draft-volume="2"]').exists()).toBe(false)

    await wrapper.find('[data-draft-spine-chapter="9"]').trigger('click')
    await flushPromises()
    const vol2 = wrapper.find('[data-draft-volume="2"]')
    expect(vol2.exists()).toBe(true)
    expect(vol2.text()).toContain('已细化')
    expect(vol2.find('[data-refine-volume]').exists()).toBe(false)

    await wrapper.find('[data-draft-spine-chapter="7"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-draft-volume="1"] [data-refine-volume]').trigger('click')
    expect(wrapper.emitted('refine-volume')?.[0]).toEqual(['v1'])
    wrapper.unmount()
  })

  it('故事骨架默认收起为摘要，展开后可编辑，收起后摘要同步', async () => {
    const wrapper = mountEditor(draft())
    const toggle = wrapper.find('[data-skeleton-toggle]')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(wrapper.find('[data-skeleton-summary]').isVisible()).toBe(true)
    expect(wrapper.find('[data-skeleton-fields]').isVisible()).toBe(false)
    expect(wrapper.find('[data-skeleton-summary]').text()).toContain('一封迟到二十年的信')
    expect(wrapper.find('[data-skeleton-summary]').text()).toContain('邮差的愧疚与救赎')
    expect(wrapper.find('[data-skeleton-summary]').text()).toContain('信最终送达')

    await toggle.trigger('click')
    expect(toggle.attributes('aria-expanded')).toBe('true')
    expect(toggle.text()).toContain('收起')
    expect(wrapper.find('[data-skeleton-fields]').isVisible()).toBe(true)
    expect(wrapper.find('[data-skeleton-summary]').isVisible()).toBe(false)

    await wrapper.find('[data-draft-main-plot]').setValue('新的主线')
    await wrapper.find('[data-draft-arcs]').setValue('第一行\n第二行')
    await wrapper.find('[data-draft-ending]').setValue('')
    await toggle.trigger('click')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(toggle.text()).toContain('展开编辑')
    expect(wrapper.find('[data-skeleton-fields]').isVisible()).toBe(false)
    const summary = wrapper.find('[data-skeleton-summary]')
    expect(summary.text()).toContain('新的主线')
    expect(summary.text()).toContain('第一行；第二行')
    expect(summary.text()).toContain('未填写')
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

  it('保存草稿阶段确认规划按钮同步显示加载并禁用，避免点击无反馈', () => {
    const wrapper = mountEditor(draft(), { savingDraft: true })
    const confirmButton = wrapper.find('[data-confirm-plan]')
    expect(confirmButton.attributes('disabled')).toBeDefined()
    expect(confirmButton.find('.animate-spin').exists()).toBe(true)
    expect(wrapper.find('[data-save-draft]').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('版本历史按钮触发 history 事件', async () => {
    const wrapper = mountEditor(draft())
    await wrapper.find('[data-plan-history]').trigger('click')
    expect(wrapper.emitted('history')).toHaveLength(1)
    wrapper.unmount()
  })

  it('锁定约束渲染，追加后选中新章，保存与确认提交原结构内容', async () => {
    const wrapper = mountEditor(draft())
    expect(wrapper.find('[data-locked-constraint="0"]').text()).toContain('寄信人身份第 8 章方可揭晓')

    await wrapper.find('[data-skeleton-toggle]').trigger('click')
    await wrapper.find('[data-card-quality="0"]').setValue('PRECISE')
    await wrapper.find('[data-draft-main-plot]').setValue('新的主线')
    await wrapper.find('[data-append-card]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[data-draft-spine-chapter]')).toHaveLength(3)
    expect(wrapper.find('[data-chapter-card="2"]').exists()).toBe(true)
    expect(wrapper.find('[data-chapter-progress]').text()).toContain('第 3 章 / 共 3 章')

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
