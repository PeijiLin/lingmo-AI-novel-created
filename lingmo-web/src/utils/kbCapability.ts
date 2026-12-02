/** 入库能力判定（QA #10）：只有后端明确返回 embeddingConfigured=false 才置灰。 */
export interface KbCapabilityLike {
  chatConfigured?: boolean
  embeddingConfigured?: boolean
}

/**
 * 探测失败/未知时保持可用（fail-open）：不能因为一个辅助端点挂掉就禁掉主流程。
 */
export function isEmbeddingReady(capability: KbCapabilityLike | null | undefined): boolean {
  return capability?.embeddingConfigured !== false
}
