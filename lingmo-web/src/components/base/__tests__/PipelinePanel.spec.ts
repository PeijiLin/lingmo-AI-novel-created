import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h, ref } from 'vue'
import type { CreationMode } from '@/api/types'

const pipelineApi = vi.hoisted(() => ({
  queryDrafts: vi.fn().mockResolvedValue({ drafts: [], winner: null }),
  runPipeline: vi.fn().mockResolvedValue(undefined),
  submitAsyncPipeline: vi.fn(),
  queryCreationTask: vi.fn(),
  queryFinalDraft: vi.fn(),
}))

vi.mock('@/api/pipeline', () => pipelineApi)
vi.mock('@/api/user', () => ({
  listMyModelConfigs: vi.fn().mockResolvedValue([]),
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ toast: vi.fn(), success: vi.fn(), warning: vi.fn(), error: vi.fn() }),
}))

import PipelinePanel from '../PipelinePanel.vue'
import { useCreatorAi } from '@/composables/useCreatorAi'
import type { AiRunState, VermilionNote } from '@/composables/useAiCreation'
import type { useChapters } from '@/composables/useChapters'

function stateWith(overrides: Partial<AiRunState>): AiRunState {
  return {
    running: false,
    action: '续写',
    mode: 'STANDARD',
    channel: 'sync',
    stages: [],
    currentStage: null,
    streamText: '',
    usage: null,
    degraded: false,
    error: null,
    taskId: null,
    taskStatus: null,
    aborted: false,
    review: null,
    ...overrides,
  }
}

interface MountOptions {
  state?: Partial<AiRunState>
  notes?: VermilionNote[]
  revise?: ReturnType<typeof vi.fn>
  mode?: CreationMode
  action?: '续写' | '润色' | '审校'
  hasSelection?: boolean
  selectionLength?: number
}

function mountPanel(overrides: Partial<AiRunState> = {}, revise = vi.fn().mockResolvedValue(true), extra: Omit<MountOptions, 'state' | 'revise'> = {}) {
  return mount(PipelinePanel, {
    props: {
      state: stateWith({
        // 失败后 stages 非空（运行过至少一个阶段），错误区才会渲染
        stages: [{ code: 'WRITING', status: 'FAILED', index: 2, total: 4 }],
        ...overrides,
      }),
      hasSelection: extra.hasSelection ?? false,
      selectionLength: extra.selectionLength,
      notes: extra.notes ?? [],
      mode: extra.mode ?? 'STANDARD',
      maxRewriteRounds: '2',
      channel: 'sync',
      action: extra.action ?? '续写',
      targetWordCount: '',
      pov: '',
      revise,
    },
    global: {
      stubs: {
        PipelineScroll: true,
        ReviewInk: true,
        DraftCompare: true,
      },
    },
  })
}

describe('PipelinePanel Mira Copilot 页签与朱批', () => {
  it('使用 Reka UI Tabs 渲染助手 / 朱批 N / 甲乙稿，朱批页签展示徽标并转发采纳/放弃/定位', async () => {
    const notes: VermilionNote[] = [
      { id: 101, kind: '续写', label: '本章末尾', text: '风过竹林，青灯摇曳。', anchorPos: 12, status: 'ready' },
      { id: 102, kind: '润色', label: '选中 8 字', text: '暮色沉沉压低檐角。', anchorPos: 4, status: 'ready' },
      { id: 103, kind: '续写', label: '旧稿', text: '已放弃内容', anchorPos: 0, status: 'dismissed' },
    ]
    const wrapper = mountPanel({ stages: [] }, vi.fn(), { notes })

    expect(wrapper.find('[data-pipeline-tab="assistant"]').exists()).toBe(true)
    const notesTab = wrapper.get('[data-pipeline-tab="notes"]')
    expect(notesTab.text()).toContain('朱批')
    expect(wrapper.get('[data-notes-badge]').text()).toBe('2')
    expect(wrapper.find('[data-pipeline-tab="drafts"]').exists()).toBe(true)

    // 切换到朱批页签
    await notesTab.trigger('click')
    expect(wrapper.findAll('.vermilion-note')).toHaveLength(2)

    await wrapper.find('[aria-label="定位到稿纸锚点"]').trigger('click')
    expect(wrapper.emitted('locateNote')).toEqual([[101]])

    const adoptBtn = wrapper.findAll('button').find((b) => b.text().trim() === '采纳')
    expect(adoptBtn).toBeDefined()
    await adoptBtn!.trigger('click')
    expect(wrapper.emitted('adoptNote')).toEqual([[101]])

    const dismissBtn = wrapper.findAll('button').find((b) => b.text().trim() === '放弃')
    expect(dismissBtn).toBeDefined()
    await dismissBtn!.trigger('click')
    await new Promise((r) => setTimeout(r, 250))
    expect(wrapper.emitted('dismissNote')).toEqual([[101]])

    wrapper.unmount()
  })

  it('空态在助手页签展示 3 张一键起笔卡片，点击可发起续写/审校', async () => {
    const wrapper = mountPanel({ stages: [], taskId: null })
    const starters = wrapper.findAll('[data-starter-card]')
    expect(starters).toHaveLength(3)
    expect(wrapper.text()).toContain('承接上文续写冲突')
    expect(wrapper.text()).toContain('润色选中段落文风')
    expect(wrapper.text()).toContain('全章一致性审校')

    await starters[0].trigger('click')
    expect(wrapper.emitted('run')?.[0]).toEqual(['续写', undefined, '承接上文续写冲突'])
    wrapper.unmount()
  })

  it('PRECISE 完成后拉取甲乙稿并在甲乙稿页签显示数量徽标', async () => {
    pipelineApi.queryDrafts.mockResolvedValueOnce({
      drafts: [
        { variant: 1, text: '甲稿正文', tokens: 120 },
        { variant: 2, text: '乙稿正文', tokens: 140 },
      ],
      winner: 'B',
    })
    const wrapper = mountPanel(
      { taskId: 42, running: false, stages: [{ code: 'WRITING', status: 'DONE', index: 1, total: 1 }] },
      vi.fn(),
      { mode: 'PRECISE' },
    )
    await flushPromises()
    expect(wrapper.get('[data-drafts-badge]').text()).toBe('2')
    await wrapper.get('[data-pipeline-tab="drafts"]').trigger('click')
    expect(wrapper.findComponent({ name: 'DraftCompare' }).exists()).toBe(true)
    wrapper.unmount()
  })

  it('暴露 openNotesTab(noteId) 与 focusComposer() 供创作台联动', async () => {
    const notes: VermilionNote[] = [
      { id: 201, kind: '续写', label: '本章末尾', text: '高亮朱批', anchorPos: 2, status: 'ready' },
    ]
    const wrapper = mountPanel({ stages: [] }, vi.fn(), { notes })
    document.body.appendChild(wrapper.element)
    const vm = wrapper.vm as unknown as { openNotesTab: (id?: number) => void; focusComposer: () => void }

    vm.openNotesTab(201)
    await flushPromises()
    const card = wrapper.get('[data-note-card-id="201"]')
    expect(card.classes()).toContain('ring-cinnabar')

    vm.focusComposer()
    await flushPromises()
    expect(document.activeElement).toBe(wrapper.get('[data-pipeline-directive]').element)

    wrapper.unmount()
  })

  it('在朱批或甲乙稿页签通过输入框提交或重试时自动切回助手页签', async () => {
    const wrapper = mountPanel({ error: 'request timed out' })
    const assistantTab = wrapper.get('[data-pipeline-tab="assistant"]')
    const notesTab = wrapper.get('[data-pipeline-tab="notes"]')
    const draftsTab = wrapper.get('[data-pipeline-tab="drafts"]')

    await notesTab.trigger('click')
    expect(assistantTab.attributes('data-state')).not.toBe('active')
    await wrapper.get('[data-composer-submit]').trigger('click')
    await flushPromises()
    expect(assistantTab.attributes('data-state')).toBe('active')

    await draftsTab.trigger('click')
    expect(assistantTab.attributes('data-state')).not.toBe('active')
    const vm = wrapper.vm as unknown as { retryRun?: (m?: CreationMode) => void }
    if (typeof vm.retryRun === 'function') vm.retryRun()
    else await wrapper.get('[data-composer-submit]').trigger('click')
    await flushPromises()
    expect(assistantTab.attributes('data-state')).toBe('active')
    wrapper.unmount()
  })
})

describe('PipelinePanel 步骤轨迹入口', () => {
  it('无 agent 事件时不出现空面板入口', () => {
    const wrapper = mountPanel({ stages: [{ code: 'WRITING', status: 'STARTED', index: 1, total: 4 }] })
    expect(wrapper.find('[data-trace-entry-point]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('有 agent 事件时先显示最近 3 条紧凑笔路，展开后显示全部', async () => {
    const trace = [
      { key: 'STEP:PLAN:1', kind: 'STEP' as const, status: 'done' as const, nodeId: 'PLAN:1', step: 1 },
      { key: 'STAGE:WRITE:2', kind: 'STAGE' as const, status: 'done' as const, nodeId: 'WRITE', step: 2 },
      { key: 'TOOL:wiki.get:3', kind: 'TOOL' as const, status: 'done' as const, tool: 'wiki.get', step: 3 },
      { key: 'STEP:CRITIC:4', kind: 'STEP' as const, status: 'failed' as const, nodeId: 'CRITIC:1', step: 4, detail: '本步失败' },
    ]
    const wrapper = mountPanel({ stages: [{ code: 'CRITIC', status: 'STARTED', index: 2, total: 4 }], trace })
    const open = wrapper.find('[data-trace-open]')
    expect(open.exists()).toBe(true)
    expect(open.attributes('aria-expanded')).toBe('false')
    expect(open.text()).toContain('查看笔路 · 4 步')
    expect(wrapper.findAll('[data-trace-preview] [data-trace-entry]')).toHaveLength(3)

    await open.trigger('click')
    expect(open.attributes('aria-expanded')).toBe('true')
    expect(wrapper.find('[data-trace-preview]').exists()).toBe(false)
    expect(wrapper.findAll('[data-ink-trace] [data-trace-entry]')).toHaveLength(4)
    expect(wrapper.find('[data-ink-trace] [role="alert"]').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('PipelinePanel 作者判断（HITL）', () => {
  const review = {
    issues: [
      { severity: 'HIGH', problem: '季节与正典冲突', suggestion: '改为冬末' },
      { severity: 'MEDIUM', problem: '意象重复', suggestion: '保留首尾两处' },
    ],
  }

  it('真实审校结果生成选项，提交选择与补充后交给修订回调', async () => {
    const revise = vi.fn().mockResolvedValue(true)
    const wrapper = mountPanel({ review, taskId: 91 }, revise)

    expect(wrapper.find('[data-chapter-hitl]').exists()).toBe(true)
    await wrapper.find('[data-option-id="issue-0"]').trigger('click')
    await wrapper.find('[data-decision-supplement]').setValue('保留章尾铜铃')
    await wrapper.find('[data-decision-submit]').trigger('click')
    await flushPromises()

    expect(revise).toHaveBeenCalledWith(expect.stringContaining('季节与正典冲突'))
    expect(revise).toHaveBeenCalledWith(expect.stringContaining('保留章尾铜铃'))
    expect(wrapper.text()).toContain('新起一次')
    wrapper.unmount()
  })

  it('DecisionCard 下不再渲染第二个 DialogueComposer，改由底部 PipelineComposer 提示并保留 mode/action 透传指令', async () => {
    const revise = vi.fn().mockResolvedValue(true)
    const wrapper = mountPanel({ review, taskId: 91 }, revise, { mode: 'REFINED', action: '审校' })

    expect(wrapper.find('[data-chapter-hitl]').exists()).toBe(true)
    expect(wrapper.find('[data-dialogue-input]').exists()).toBe(false)
    expect(wrapper.get('[data-composer-hitl-hint]').text()).toContain('当前输入将作为本轮审校修订指令')

    await wrapper.get('[data-pipeline-directive]').setValue('让主角先隐忍')
    await wrapper.get('[data-composer-submit]').trigger('click')
    expect(wrapper.emitted('run')).toEqual([['审校', undefined, '让主角先隐忍']])
    wrapper.unmount()

    const empty = mountPanel({ review: null })
    expect(empty.find('[data-chapter-hitl]').exists()).toBe(false)
    expect(empty.find('[data-composer-hitl-hint]').exists()).toBe(false)
    empty.unmount()
  })
})

describe('PipelinePanel 错误分类与降级重试（QA #06）', () => {
  it('限流错误显示建议等待时长', () => {
    const wrapper = mountPanel({ error: '429 Too Many Requests' })
    const err = wrapper.find('[data-pipeline-error]')
    expect(err.exists()).toBe(true)
    expect(err.text()).toContain('额度不足或请求过于频繁')
    expect(err.text()).toContain('建议等待约 60 秒')
    wrapper.unmount()
  })

  it('错误区作为实时播报', () => {
    const wrapper = mountPanel({ error: '429 Too Many Requests' })
    const err = wrapper.find('[data-pipeline-error]')
    expect(err.attributes('role')).toBe('alert')
    wrapper.unmount()
  })

  it('限流/超时错误且非 FAST 档时提供「降级 FAST 重试」并发送 FAST', async () => {
    const wrapper = mountPanel({ error: 'request timed out' })
    const fast = wrapper.find('[data-fast-retry]')
    expect(fast.exists()).toBe(true)

    await fast.trigger('click')
    expect(wrapper.emitted('run')).toEqual([['续写', 'FAST']])
    wrapper.unmount()
  })

  it('普通重试不带强制档位', async () => {
    const wrapper = mountPanel({ error: 'request timed out' })
    const buttons = wrapper.findAll('button').filter((b) => b.text().includes('重试'))
    await buttons[0].trigger('click')
    expect(wrapper.emitted('run')).toEqual([['续写']])
    wrapper.unmount()
  })

  it('鉴权类错误不提供降级 FAST（重试无意义时只保留文案）', () => {
    const wrapper = mountPanel({ error: 'Invalid API key provided' })
    expect(wrapper.find('[data-fast-retry]').exists()).toBe(false)
    expect(wrapper.find('[data-pipeline-error]').text()).toContain('管理员')
    wrapper.unmount()
  })

  it('审校动作不做 FAST 降档（深度审校强制 REFINED+）', () => {
    const wrapper = mountPanel(
      { error: '429 Too Many Requests', stages: [{ code: 'WRITING', status: 'FAILED', index: 2, total: 4 }] },
      vi.fn(),
      { mode: 'REFINED', action: '审校' },
    )
    expect(wrapper.find('[data-fast-retry]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('提交指令后在 running 真正变为 true 前保留输入；running 启动后清空，重试与降级重试沿用上次指令', async () => {
    const wrapper = mountPanel({ error: 'request timed out' })
    const input = wrapper.get('[data-pipeline-directive]')

    await input.setValue('保留悬念')
    await wrapper.get('[data-composer-submit]').trigger('click')

    // 若前置校验拦截（running 未变为 true），不清空用户输入
    expect((input.element as HTMLTextAreaElement).value).toBe('保留悬念')
    expect(wrapper.emitted('run')?.[0]).toEqual(['续写', undefined, '保留悬念'])

    // 报错重试与降级 FAST 重试仍携带上次指令
    const retryBtn = wrapper.findAll('button').find((b) => b.text().trim() === '重试续写')
    await retryBtn!.trigger('click')
    expect(wrapper.emitted('run')?.[1]).toEqual(['续写', undefined, '保留悬念'])

    await wrapper.get('[data-fast-retry]').trigger('click')
    expect(wrapper.emitted('run')?.[2]).toEqual(['续写', 'FAST', '保留悬念'])

    // 真正开始运行后自动清空输入框
    await wrapper.setProps({
      state: stateWith({
        running: true,
        stages: [{ code: 'WRITING', status: 'RUNNING', index: 1, total: 2 }],
      }),
    })
    expect((input.element as HTMLTextAreaElement).value).toBe('')
    wrapper.unmount()
  })
})

describe('useCreatorAi handleRun 透传 authorDirective', () => {
  it('直接携带 directive 时保留用户所选 REFINED 与 3 轮重写上限，不退化为 STANDARD/2', async () => {
    pipelineApi.runPipeline.mockClear()
    let api!: ReturnType<typeof useCreatorAi>
    const Host = defineComponent({
      setup() {
        const paper = ref({
          getPlainText: () => '夜雪压松。',
          getEndPos: () => 5,
          appendText: vi.fn(),
          replaceRange: vi.fn(),
          setDoc: vi.fn(),
          textBetween: () => '',
          scrollToAnchor: vi.fn(),
        })
        api = useCreatorAi({
          bookId: 9,
          book: ref({ id: 9, bookName: '测试书' } as never),
          chapters: { loadAll: vi.fn(), select: vi.fn(), chapters: ref([]) } as unknown as ReturnType<typeof useChapters>,
          currentChapter: ref({ id: 77, bookId: 9, number: 1, title: '第一章', content: { type: 'doc', content: [] }, wordCount: 5 }),
          paperRef: paper as never,
          dirty: ref(false),
          persistAdopted: vi.fn().mockResolvedValue(undefined),
          applyChapter: vi.fn(),
        })
        return () => h('div')
      },
    })
    const host = mount(Host)
    api.mode.value = 'REFINED'
    api.maxRewriteRounds.value = '3'
    api.channel.value = 'sync'

    await api.handleRun('审校', undefined, '  让主角先隐忍  ')

    expect(pipelineApi.runPipeline).toHaveBeenCalledTimes(1)
    const sent = pipelineApi.runPipeline.mock.calls[0][0]
    expect(sent).toMatchObject({
      mode: 'REFINED',
      maxRewriteRounds: 3,
      authorDirective: '让主角先隐忍',
    })
    host.unmount()
  })
})
