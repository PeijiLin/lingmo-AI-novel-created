import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { textToTiptapDoc } from '../tiptap'
import { sanitizeTiptapContent } from '../draftText'

interface FormatCase {
  name: string
  input: string
  doc: unknown
  plain?: string
}

/** 与后端 DraftMarkdownTest 共读同一份样例：规则漂移任一侧即失败。 */
const cases = JSON.parse(
  readFileSync(join(process.cwd(), '../shared/format-cases.json'), 'utf8'),
) as FormatCase[]

describe('format-cases.json · 前后端共享样例', () => {
  for (const item of cases) {
    it(item.name, () => {
      expect(textToTiptapDoc(item.input)).toEqual(item.doc)
    })
  }
})

describe('老草稿载入幂等（字面标记就地转 mark）', () => {
  it('二次载入不再变化，且不残留字面 **', () => {
    const raw = {
      type: 'doc',
      content: [
        {
          type: 'paragraph',
          content: [
            { type: 'text', text: '他说**别回头**。' },
            { type: 'text', text: '*风起*' },
          ],
        },
      ],
    }
    const once = sanitizeTiptapContent(raw)
    const twice = sanitizeTiptapContent(once)
    expect(once).toEqual(twice)
    expect(JSON.stringify(once)).not.toContain('**')
    const marks = once.content?.[0]?.content?.flatMap((node) => node.marks?.map((mark) => mark.type) ?? [])
    expect(marks).toEqual(['bold', 'italic'])
  })

  it('已带 mark 的节点不被重复加 mark', () => {
    const doc = {
      type: 'doc',
      content: [
        {
          type: 'paragraph',
          content: [{ type: 'text', text: '粗体', marks: [{ type: 'bold' }] }],
        },
      ],
    }
    const cleaned = sanitizeTiptapContent(doc)
    expect(cleaned.content?.[0]?.content?.[0]?.marks).toEqual([{ type: 'bold' }])
  })
})
