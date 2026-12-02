/** 把 Wiki 初始化结果翻译成用户能据此行动的提示。 */
export type BootstrapHintKind = 'empty' | 'no-chunks' | 'ok'

export interface BootstrapHint {
  kind: BootstrapHintKind
  detail: string
}

export interface BootstrapResultLike {
  characterPages?: number
  worldRulePages?: number
  settingChunks?: number
}

export function describeBootstrapResult(result: BootstrapResultLike): BootstrapHint {
  const { characterPages = 0, worldRulePages = 0, settingChunks = 0 } = result
  if (characterPages + worldRulePages === 0) {
    return {
      kind: 'empty',
      detail: '没有可初始化的设定：先填写作品简介或创建角色卡，再点「初始化正典」。',
    }
  }
  if (settingChunks === 0) {
    return {
      kind: 'no-chunks',
      detail: '设定页已就绪，但检索片段为 0：Embedding 服务可能未配置，AI 检索暂不可用。',
    }
  }
  return { kind: 'ok', detail: `本次重建 ${settingChunks} 个检索片段，设定页已可供 AI 检索。` }
}
