import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { beforeAll, describe, expect, it, vi } from 'vitest'
import DraftPaper from '../DraftPaper.vue'
import { textToTiptapDoc } from '@/utils/tiptap'
import type { VermilionNote } from '@/composables/useAiCreation'

beforeAll(() => {
  // jsdom 没有 ResizeObserver；DraftPaper 仅用它做朱批重定位
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      disconnect() {}
    },
  )
})

describe('DraftPaper 稿纸挂载', () => {
  it('默认空文档仍渲染 ProseMirror（Tiptap 3.11 挂载守卫回归）', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })

    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))
    expect(wrapper.find('.paper-editor p').exists()).toBe(true)
    wrapper.unmount()
  })

  it('从 Wiki 拖入角色卡时插入角色名；非本应用拖拽忽略', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    const makeDT = (mime: string, value: string) => ({ getData: (t: string) => (t === mime ? value : '') })
    await wrapper.trigger('dragover')
    await wrapper.trigger('drop', { dataTransfer: makeDT('application/x-novel-character', '沈砚') })
    expect((wrapper.vm as unknown as { getPlainText: () => string }).getPlainText()).toContain('沈砚')

    const before = (wrapper.vm as unknown as { getPlainText: () => string }).getPlainText()
    await wrapper.trigger('drop', { dataTransfer: makeDT('text/plain', '外来文本') })
    expect((wrapper.vm as unknown as { getPlainText: () => string }).getPlainText()).toBe(before)
    wrapper.unmount()
  })

  it('引文标记渲染为可聚焦角标，点击发出 cite-click', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc(textToTiptapDoc('他走进青云宗[wiki:12]。'))
    await nextTick()

    const cite = wrapper.find('[data-cite-page="12"]')
    expect(cite.exists()).toBe(true)
    expect(cite.attributes('aria-label')).toContain('引用设定')
    await cite.trigger('click')
    expect(wrapper.emitted('cite-click')).toEqual([['12']])
    wrapper.unmount()
  })

  it('加载空 doc 后仍保留可编辑段落', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await nextTick()

    wrapper.vm.setDoc({ type: 'doc', content: [] })
    await nextTick()

    expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true)
    expect(wrapper.find('.paper-editor p').exists()).toBe(true)
    expect(wrapper.vm.getPlainText()).toBe('')
    wrapper.unmount()
  })

  it('工具栏字数与章节列表同口径：标点不计入字数', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '暮色四合，风起。' }] }],
    })
    await nextTick()

    expect((wrapper.vm as unknown as { wordCount: number }).wordCount).toBe(6)
    expect(wrapper.emitted('word-count-change')?.at(-1)).toEqual([6])
    wrapper.unmount()
  })

  it('已采纳朱批不再留在稿纸旁注里（避免跨章节复发）', async () => {
    const notes = [
      { id: 1, kind: '续写', label: '本章末尾', text: '待采纳的新稿', anchorPos: 0, status: 'ready' },
      { id: 2, kind: '续写', label: '本章末尾', text: '上一章已采纳的旧稿', anchorPos: 0, status: 'adopted' },
    ] as VermilionNote[]
    const wrapper = mount(DraftPaper, { props: { notes, marginNotes: true }, attachTo: document.body })
    await nextTick()

    const layer = wrapper.find('[aria-label="朱批旁注"]')
    expect(layer.exists()).toBe(true)
    expect(layer.text()).toContain('待采纳的新稿')
    expect(layer.text()).not.toContain('上一章已采纳的旧稿')
    wrapper.unmount()
  })

  it('加载有正文的 doc 后正文可读', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await nextTick()

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '暮色四合' }] }],
    })
    await nextTick()

    expect(wrapper.vm.getPlainText()).toContain('暮色四合')
    wrapper.unmount()
  })

  it('A1：落笔触发 change 事件，程序化 setDoc 不触发（自动保存脏标记依据）', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    // 程序化载入不置脏：切章/发布前 reload 不会误触发自动保存
    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '暮色四合' }] }],
    })
    await nextTick()
    expect(wrapper.emitted('change')).toBeUndefined()

    // 真实编辑路径（插入文本同用户落笔）触发 change
    ;(wrapper.vm as unknown as { appendText: (text: string) => void }).appendText('续写一笔')
    await nextTick()
    expect(wrapper.emitted('change')).toBeTruthy()
    expect(wrapper.emitted('change')?.length).toBeGreaterThanOrEqual(1)
    wrapper.unmount()
  })

  it('纸卡渲染章标题与「作者 · 草稿」署名', () => {
    const wrapper = mount(DraftPaper, {
      props: { notes: [], chapterTitle: '第三章 雪落山门', authorName: '雪中行' },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-paper-card]').exists()).toBe(true)
    expect(wrapper.find('[data-paper-title]').text()).toBe('第三章 雪落山门')
    expect(wrapper.find('[data-paper-byline]').text()).toBe('雪中行 · 草稿')
    wrapper.unmount()
  })

  it('无章节时不渲染标题与署名，纸卡仍在（空态不塌陷）', () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })

    expect(wrapper.find('[data-paper-card]').exists()).toBe(true)
    expect(wrapper.find('[data-paper-title]').exists()).toBe(false)
    expect(wrapper.find('[data-paper-byline]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('已选章节但标题为空时仍显示署名（草稿）', () => {
    const wrapper = mount(DraftPaper, {
      props: { notes: [], hasChapter: true, authorName: '雪中行' },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-paper-title]').exists()).toBe(false)
    expect(wrapper.find('[data-paper-byline]').text()).toBe('雪中行 · 草稿')
    wrapper.unmount()
  })

  it('缺作者名时署名只显示「草稿」，超长标题允许换行', () => {
    const wrapper = mount(DraftPaper, {
      props: { notes: [], chapterTitle: '第一章'.repeat(20) },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-paper-byline]').text()).toBe('草稿')
    expect(wrapper.find('[data-paper-title]').classes()).toContain('break-words')
    wrapper.unmount()
  })
})

describe('DraftPaper 单一朱批来源、微工具栏与选区悬浮条（Task 10）', () => {
  it('默认 marginNotes=false 且存在待采纳朱批时，不渲染浮动朱批卡且不保留 19.5rem 右边距', async () => {
    const notes = [
      { id: 1, kind: '续写', label: '本章末尾', text: '风雪夜归人', anchorPos: 1, status: 'ready' },
    ] as VermilionNote[]
    const wrapper = mount(DraftPaper, { props: { notes }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    expect(wrapper.find('[data-note-layer]').exists()).toBe(false)
    expect(wrapper.find('.vermilion-note').exists()).toBe(false)
    const column = wrapper.find('.paper-column')
    expect(column.classes().some((c) => c.includes('19.5rem'))).toBe(false)
    wrapper.unmount()
  })

  it('marginNotes=true 但无待采纳朱批时，仍回收 19.5rem 右边距', async () => {
    const notes = [
      { id: 2, kind: '续写', label: '旧稿', text: '已采纳', anchorPos: 1, status: 'adopted' },
    ] as VermilionNote[]
    const wrapper = mount(DraftPaper, { props: { notes, marginNotes: true }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    expect(wrapper.find('[data-note-layer]').exists()).toBe(false)
    const column = wrapper.find('.paper-column')
    expect(column.classes().some((c) => c.includes('19.5rem'))).toBe(false)
    wrapper.unmount()
  })

  it('移除常驻全宽格式化工具栏，改为纸内右上紧凑微工具（含撤销/重做/小节/分隔线/字数）', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    // 不再渲染常驻全宽 border-b 格式工具栏
    const oldBar = wrapper.find('.paper-shell > div.border-b')
    expect(oldBar.exists()).toBe(false)

    // 纸卡内右上紧凑微工具
    const micro = wrapper.find('[data-paper-micro-tools]')
    expect(micro.exists()).toBe(true)
    expect(wrapper.find('[data-paper-card]').element.contains(micro.element)).toBe(true)
    for (const label of ['撤销', '重做', '章内小节', '分隔线']) {
      expect(micro.find(`button[aria-label="${label}"]`).exists()).toBe(true)
    }
    expect(micro.text()).toContain('字')

    // 无选区时不渲染悬浮选区工具条
    expect(wrapper.find('[data-selection-toolbar]').exists()).toBe(false)
    expect(wrapper.find('button[aria-label="加粗"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('选中非空文本时显示悬浮选区工具条（加粗/斜体/删除线/引文/AI 润色这段），点击发射 ai-polish-selection', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '暮色四合，长街寂静。' }] }],
    })
    await nextTick()

    const pm = wrapper.find('.ProseMirror').element as HTMLElement
    // 聚焦编辑器并通过 Selection API 触发非空选区
    pm.focus()
    const textNode = pm.querySelector('p')?.firstChild
    expect(textNode).toBeTruthy()
    const range = document.createRange()
    range.setStart(textNode!, 0)
    range.setEnd(textNode!, 4)
    const sel = window.getSelection()!
    sel.removeAllRanges()
    sel.addRange(range)
    document.dispatchEvent(new Event('selectionchange'))
    await vi.waitFor(() => expect(wrapper.find('[data-selection-toolbar]').exists()).toBe(true))

    const bar = wrapper.get('[data-selection-toolbar]')
    for (const label of ['加粗', '斜体', '删除线', '引文']) {
      expect(bar.find(`button[aria-label="${label}"]`).exists()).toBe(true)
    }
    const polishBtn = bar.get('[data-selection-ai-polish]')
    expect(polishBtn.text()).toContain('AI 润色这段')
    await polishBtn.trigger('click')

    const emitted = wrapper.emitted('ai-polish-selection')
    expect(emitted).toBeTruthy()
    expect(emitted).toHaveLength(1)
    expect(emitted![0][0]).toMatchObject({ text: '暮色四合' })
    wrapper.unmount()
  })

  it('点击朱批锚定段落发射 select-note(noteId)，并暴露 scrollToNote(noteId)', async () => {
    const notes = [
      { id: 42, kind: '续写', label: '本章末尾', text: '锚定新稿', anchorPos: 2, status: 'ready' },
    ] as VermilionNote[]
    const wrapper = mount(DraftPaper, { props: { notes }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '长街风起，灯影摇曳。' }] }],
    })
    await nextTick()

    const anchorParagraph = wrapper.find('.paper-editor .vermilion-anchor')
    expect(anchorParagraph.exists()).toBe(true)
    await anchorParagraph.trigger('click')
    expect(wrapper.emitted('select-note')).toEqual([[42]])

    const vm = wrapper.vm as unknown as { scrollToNote: (id: number) => void }
    expect(typeof vm.scrollToNote).toBe('function')
    expect(() => vm.scrollToNote(42)).not.toThrow()
    expect(() => vm.scrollToNote(999)).not.toThrow()
    wrapper.unmount()
  })

  it('在朱批锚定段落内拖拽产生非空选区时，click 不发射 select-note', async () => {
    const notes = [
      { id: 42, kind: '续写', label: '本章末尾', text: '锚定新稿', anchorPos: 2, status: 'ready' },
    ] as VermilionNote[]
    const wrapper = mount(DraftPaper, { props: { notes }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '长街风起，灯影摇曳。' }] }],
    })
    await nextTick()

    const pm = wrapper.find('.ProseMirror').element as HTMLElement
    pm.focus()
    const anchorParagraph = wrapper.find('.paper-editor .vermilion-anchor')
    const textNode = anchorParagraph.element.firstChild
    expect(textNode).toBeTruthy()
    const range = document.createRange()
    range.setStart(textNode!, 0)
    range.setEnd(textNode!, 4)
    const sel = window.getSelection()!
    sel.removeAllRanges()
    sel.addRange(range)
    document.dispatchEvent(new Event('selectionchange'))
    await vi.waitFor(() => expect(wrapper.find('[data-selection-toolbar]').exists()).toBe(true))

    await anchorParagraph.trigger('click')
    expect(wrapper.emitted('select-note')).toBeUndefined()
    wrapper.unmount()
  })

  it('调用 setDoc 切章时重置悬浮选区工具条，避免残留浮条', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '第一章正文示例。' }] }],
    })
    await nextTick()

    const pm = wrapper.find('.ProseMirror').element as HTMLElement
    pm.focus()
    const textNode = pm.querySelector('p')?.firstChild
    const range = document.createRange()
    range.setStart(textNode!, 0)
    range.setEnd(textNode!, 3)
    const sel = window.getSelection()!
    sel.removeAllRanges()
    sel.addRange(range)
    document.dispatchEvent(new Event('selectionchange'))
    await vi.waitFor(() => expect(wrapper.find('[data-selection-toolbar]').exists()).toBe(true))

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '第二章新正文。' }] }],
    })
    await nextTick()
    expect(wrapper.find('[data-selection-toolbar]').exists()).toBe(false)
    wrapper.unmount()
  })
})
