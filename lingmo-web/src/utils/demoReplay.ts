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
  key: string
  code: string
  label: string
  round?: number
  tokens?: number
  createdAt?: string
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
const RANK: Record<string, number> = { PLANNING: 0, WRITING: 1, CRITIC: 2, POLISHING: 3 }

/**
 * 回放步：同一阶段可能有多轮产物（落笔 1→审校 1→落笔 2…），每轮都保留；
 * 先按轮次、再按阶段拓扑排序（轮次缺失时按阶段归并），不按阶段去重（旧实现只剩末轮）。
 */
export function buildReplaySteps(artifacts: StageArtifact[]): ReplayStep[] {
  const entries = (artifacts ?? [])
    .map((a, index) => ({ a, index, code: (a?.stage ?? '').toUpperCase() }))
    .filter(({ code }) => code in RANK)
    .sort(
      (x, y) =>
        (x.a.round ?? 0) - (y.a.round ?? 0) ||
        RANK[x.code] - RANK[y.code] ||
        x.index - y.index,
    )
  const seen = new Map<string, number>()
  return entries.map(({ a, code }) => {
    const round = a.round
    const count = (seen.get(`${code}:${round ?? ''}`) ?? 0) + 1
    seen.set(`${code}:${round ?? ''}`, count)
    // 正文型产物优先展示正文；真实接口产物不含正文，回放其元数据（该阶段确实执行过即成步）
    const text =
      typeof a.text === 'string' && a.text
        ? a.text
        : [
            round != null ? `第 ${round} 轮` : null,
            a.tokens != null ? `${a.tokens} tokens` : null,
          ]
            .filter(Boolean)
            .join(' · ')
    return {
      key: `${code}:${round ?? 'x'}:${count}`,
      code,
      label: STAGE_LABELS[code] ?? code,
      round,
      tokens: a.tokens,
      createdAt: a.createdAt,
      text,
      review: a.review,
    }
  })
}
