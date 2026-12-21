import { describe, expect, it } from 'vitest'
import { sanitizeDraftText, sanitizeTiptapContent } from '../draftText'

describe('sanitizeDraftText 正文兜底清洗', () => {
  it('剥离伏笔注释与 markdown 标题/强调', () => {
    const raw = '# 第一章　潮汐与邮筒\n正文<!--plot: 伏笔 -->\n*致——还在等的人*'
    const clean = sanitizeDraftText(raw)
    expect(clean).not.toContain('<!--')
    expect(clean).not.toContain('# 第一章')
    expect(clean).not.toContain('*致')
    expect(clean).toContain('正文')
    expect(clean).toContain('致——还在等的人')
    expect(clean).not.toContain('*')
  })

  it('拆包行内强调，不只是独立成行', () => {
    expect(sanitizeDraftText('右下角写着：*致——还在等的人。*没有署名')).toBe('右下角写着：致——还在等的人。没有署名')
  })

  it('跨 chunk 的半截注释不泄漏', () => {
    expect(sanitizeDraftText('正文<!--plot: 未完成')).toBe('正文')
    expect(sanitizeDraftText('正文<!--')).toBe('正文')
  })

  it('纯文本出口剥离 [wiki:id] 引文标记', () => {
    expect(sanitizeDraftText('他走进青云宗[wiki:12]。')).toBe('他走进青云宗。')
  })

  it('普通正文保持不变', () => {
    expect(sanitizeDraftText('夜色渐沉，海风未停。')).toBe('夜色渐沉，海风未停。')
  })

  it('清洗历史 Tiptap 文档里的文本节点，保留结构', () => {
    const doc = sanitizeTiptapContent({
      type: 'doc',
      content: [
        { type: 'paragraph', content: [{ type: 'text', text: '正文<!--plot: 伏笔 -->尾' }] },
      ],
    })
    expect(JSON.stringify(doc)).not.toContain('<!--plot')
    expect(JSON.stringify(doc)).toContain('正文尾')
    expect(doc.type).toBe('doc')
  })
})
