/**
 * 对话与决策卡提交载荷：`DialoguePanel` / `DecisionCard` / `DialogueTimeline`
 * 与整书 store 共用的纯类型（原放在已合并的 useBookDirector）。
 */
export interface DecisionSubmitPayload {
  replyType: 'ANSWER' | 'APPROVE' | 'REJECT'
  text: string | null
  optionId: string | null
}

export interface ProposalResolvePayload {
  accept: boolean
  note: string | null
}
