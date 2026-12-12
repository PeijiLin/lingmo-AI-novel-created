export interface StageArtifact {
  stage?: string
  status?: string
  text?: string
  review?: unknown
  /** 接口实际字段（运行详情同源）：产物不含正文，只有轮次/用量/时间元数据 */
  round?: number
  tokens?: number
  createdAt?: string
}

export interface ReplayStep {
  code: string
  label: string
  text: string
  review?: unknown
}

/** 与运行详情 stageNames 同源的阶段中文名（真实流水线四阶段） */
const STAGE_LABELS: Record<string, string> = {
  PLANNING: '立纲',
  WRITING: '落笔',
  CRITIC: '审校',
  POLISHING: '润色',
}

const ORDER = ['PLANNING', 'WRITING', 'CRITIC', 'POLISHING']

export function buildReplaySteps(artifacts: StageArtifact[]): ReplayStep[] {
  const byCode = new Map<string, StageArtifact>()
  for (const a of artifacts ?? []) {
    if (a?.stage) byCode.set(a.stage.toUpperCase(), a)
  }
  const out: ReplayStep[] = []
  for (const code of ORDER) {
    const a = byCode.get(code)
    if (!a) continue
    // 正文型产物优先展示正文；真实接口产物不含正文，回放其元数据（该阶段确实执行过即成步）
    const text = typeof a.text === 'string' && a.text
      ? a.text
      : [
          a.round != null ? `第 ${a.round} 轮` : null,
          a.tokens != null ? `${a.tokens} tokens` : null,
          a.createdAt ?? null,
        ].filter(Boolean).join(' · ')
    out.push({ code, label: STAGE_LABELS[code] ?? code, text, review: a.review })
  }
  return out
}
