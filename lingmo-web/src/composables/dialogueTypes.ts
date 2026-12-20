/**
 * 对话与决策卡提交载荷：`DialoguePanel` / `DecisionCard` / `DialogueTimeline`
 * 与整书 store 共用的纯类型（原放在已合并的 useBookDirector）。
 */
export interface AuthorOption {
  id: string
  label: string
  description?: string | null
  recommended?: boolean | null
}

/** 决策卡最小契约：整书服务端请求与章节本地审校决策共用。 */
export interface DecisionRequest {
  requestId: string
  requestType: 'QUESTION' | 'REWRITE_AUTHORIZATION'
  question: string
  status: string
  version: number
  candidateId?: number | null
  replyType?: string | null
  replyText?: string | null
  replyOptionId?: string | null
  intro?: string | null
  options?: AuthorOption[] | null
  allowOther?: boolean
}

export interface DecisionSubmitPayload {
  replyType: 'ANSWER' | 'APPROVE' | 'REJECT'
  text: string | null
  optionId: string | null
}

export interface ProposalResolvePayload {
  accept: boolean
  note: string | null
}
