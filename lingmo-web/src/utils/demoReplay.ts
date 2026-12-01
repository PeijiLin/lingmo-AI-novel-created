export interface StageArtifact {
  stage?: string
  status?: string
  text?: string
  review?: unknown
}

export interface ReplayStep {
  code: string
  label: string
  text: string
  review?: unknown
}

const ORDER = ['WRITING', 'CRITIC', 'REVIEW', 'POLISHING']

export function buildReplaySteps(artifacts: StageArtifact[]): ReplayStep[] {
  const byCode = new Map<string, StageArtifact>()
  for (const a of artifacts ?? []) {
    if (a?.stage) byCode.set(a.stage.toUpperCase(), a)
  }
  const out: ReplayStep[] = []
  for (const code of ORDER) {
    const a = byCode.get(code)
    if (!a) continue
    const text = typeof a.text === 'string' ? a.text : ''
    if (!text && a.status !== 'done' && a.status !== 'faded') continue
    out.push({ code, label: code, text, review: a.review })
  }
  return out
}
