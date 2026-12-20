import type { AiChatRequest, ReviewDigest, ReviewIssue } from '@/api/types'
import type { DecisionRequest, DecisionSubmitPayload } from '@/composables/dialogueTypes'

const severityRank: Record<string, number> = { HIGH: 0, MEDIUM: 1, LOW: 2 }

/** 只把本次真实审校问题转成修订选项；没有结果就不渲染 HITL 区域。 */
export function buildChapterDecisionRequest(
  review: ReviewDigest | null | undefined,
  taskId: number | null | undefined,
): DecisionRequest | null {
  const issues = [...(review?.issues ?? [])]
    .filter((issue) => issue.problem?.trim() || issue.suggestion?.trim())
    .sort((a, b) => (severityRank[a.severity ?? ''] ?? 3) - (severityRank[b.severity ?? ''] ?? 3))
    .slice(0, 3)
  if (!issues.length) return null

  return {
    requestId: `chapter-review-${taskId ?? 'current'}`,
    requestType: 'QUESTION',
    status: 'PENDING',
    version: 1,
    question: '这次修订优先采用哪个判断？',
    intro: '以下来自本次真实审校。提交后会新起一次「稳稿」修订，采纳朱批后才会修改正文。',
    allowOther: true,
    options: issues.map((issue: ReviewIssue, index) => ({
      id: `issue-${index}`,
      label: issue.problem?.trim() || issue.suggestion?.trim() || `修订重点 ${index + 1}`,
      description: issue.suggestion?.trim() || issue.evidence?.trim() || null,
      recommended: index === 0 && issue.severity === 'HIGH',
    })),
  }
}

export function buildChapterDirective(
  request: DecisionRequest,
  payload: DecisionSubmitPayload,
): string {
  const supplement = payload.text?.trim()
  const option = request.options?.find((item) => item.id === payload.optionId)
  if (!option) return supplement ? `作者修订决定：${supplement}` : ''

  return [
    `作者选择的修订重点：${option.label}`,
    option.description ? `对应审校建议：${option.description}` : '',
    supplement ? `作者补充：${supplement}` : '',
  ].filter(Boolean).join('\n')
}

/** 章节 HITL 是一次明确的新修订，不伪装成原任务暂停续跑。 */
export function withAuthorDirective(
  request: AiChatRequest,
  authorDirective: string,
): AiChatRequest {
  return { ...request, mode: 'STANDARD', maxRewriteRounds: 2, authorDirective }
}
