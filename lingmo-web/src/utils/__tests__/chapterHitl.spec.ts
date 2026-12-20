import { describe, expect, it } from 'vitest'
import type { ReviewDigest } from '@/api/types'
import {
  buildChapterDecisionRequest,
  buildChapterDirective,
  withAuthorDirective,
} from '../chapterHitl'

const review: ReviewDigest = {
  issues: [
    { severity: 'LOW', problem: '量词生硬', suggestion: '改为一小片' },
    { severity: 'HIGH', problem: '季节与正典冲突', suggestion: '改为冬末', evidence: '第二章已有薄冰' },
    { severity: 'MEDIUM', problem: '意象重复', suggestion: '保留首尾两处' },
    { severity: 'LOW', problem: '第四条不进入本轮', suggestion: '忽略' },
  ],
}

describe('chapterHitl · 真实审校结果转作者决策', () => {
  it('按严重度取前三条真实问题，不伪造额外观点', () => {
    const request = buildChapterDecisionRequest(review, 91)

    expect(request).not.toBeNull()
    expect(request?.requestId).toBe('chapter-review-91')
    expect(request?.options?.map((option) => option.label)).toEqual([
      '季节与正典冲突',
      '意象重复',
      '量词生硬',
    ])
    expect(request?.options?.[0]).toMatchObject({ recommended: true, description: '改为冬末' })
    expect(request?.intro).toContain('新起一次')
  })

  it('没有真实 issue 时不出现待决卡', () => {
    expect(buildChapterDecisionRequest(null, null)).toBeNull()
    expect(buildChapterDecisionRequest({ issues: [] }, 1)).toBeNull()
  })

  it('选中方案与补充说明合并为作者指令', () => {
    const request = buildChapterDecisionRequest(review, 91)!
    const directive = buildChapterDirective(request, {
      replyType: 'ANSWER',
      optionId: request.options![0].id,
      text: '保留章尾铜铃',
    })

    expect(directive).toContain('季节与正典冲突')
    expect(directive).toContain('改为冬末')
    expect(directive).toContain('保留章尾铜铃')
  })

  it('其他或聊天输入只使用作者真实文本', () => {
    const request = buildChapterDecisionRequest(review, 91)!
    expect(buildChapterDirective(request, { replyType: 'ANSWER', optionId: null, text: '先压缩对话' }))
      .toBe('作者修订决定：先压缩对话')
    expect(buildChapterDirective(request, { replyType: 'ANSWER', optionId: null, text: null })).toBe('')
  })

  it('作者决定进入独立字段并固定为新的 STANDARD 修订', () => {
    const revised = withAuthorDirective({
      bookId: 8,
      chapterId: 3,
      userInput: '原章正文',
      mode: 'PRECISE',
      maxRewriteRounds: 3,
    }, '优先修复季节')

    expect(revised).toMatchObject({
      bookId: 8,
      chapterId: 3,
      userInput: '原章正文',
      mode: 'STANDARD',
      authorDirective: '优先修复季节',
    })
  })
})
