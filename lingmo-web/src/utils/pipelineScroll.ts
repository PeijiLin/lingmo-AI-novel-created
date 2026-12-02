/**
 * 创作卷轴的纯计算：模式拓扑、段落推导与结局判定。
 * 不依赖 DOM，便于单测；供 PipelineScroll 组件消费。
 *
 * SSE 事件语义（与 sseReducer 对齐）：
 * - STARTED 事件推进定位；REVISION(WRITING, round) 是审校打回的回锋（落笔段重新激活）；
 * - REVISION(POLISHING) 是润色草稿的整稿替换，不产生回锋轮次；
 * - index/total 是阶段在管道中的序号（PRECISE 双稿也只发一次 WRITING STARTED，无 A/B 信号）。
 */

/** 卷轴上的四个阶段段（COMPLETED/FAILED 是结局，不是段） */
export type ScrollStageCode = 'PLANNING' | 'WRITING' | 'CRITIC' | 'POLISHING'

export type ScrollSegmentState = 'done' | 'active' | 'pending'

export interface ScrollSegment {
  code: ScrollStageCode
  name: string
  /** 是否属于当前模式的拓扑（拓扑外段落折叠为短节点） */
  inTopology: boolean
  state: ScrollSegmentState
  /** 落笔重写轮次（回锋 N）；润色整稿替换不算 */
  round?: number
}

/** 运行结局：执行中 / 完成 / 墨尽（降级完成）/ 断笔（失败）/ 中止（虚线收尾） */
export type ScrollOutcome = 'running' | 'done' | 'faded' | 'broken' | 'stopped'

export const STAGE_ORDER: ScrollStageCode[] = ['PLANNING', 'WRITING', 'CRITIC', 'POLISHING']

export const stageNames: Record<string, string> = {
  PLANNING: '立纲',
  WRITING: '落笔',
  CRITIC: '审校',
  POLISHING: '润色',
  COMPLETED: '完成',
  FAILED: '失败',
}

export const TOPOLOGY: Record<string, ScrollStageCode[]> = {
  FAST: ['WRITING'],
  STANDARD: ['WRITING', 'CRITIC'],
  REFINED: ['PLANNING', 'WRITING', 'CRITIC', 'POLISHING'],
  PRECISE: ['PLANNING', 'WRITING', 'CRITIC', 'POLISHING'],
}

interface StageLike {
  code: string
  status: string
  round?: number
}

export function buildScrollSegments(
  mode: string,
  stages: StageLike[],
  currentStage: Pick<StageLike, 'code' | 'status'> | null,
  outcome: ScrollOutcome,
): ScrollSegment[] {
  const topology = TOPOLOGY[mode] ?? TOPOLOGY.REFINED

  // 定位：最后一个 STARTED 事件，或 REVISION(WRITING)（回锋回到落笔）
  let activeCode: ScrollStageCode | null = null
  let writeRound = 0
  let furthestIndex = -1
  for (const stage of stages) {
    if (stage.code === 'COMPLETED' || stage.code === 'FAILED') continue
    if (stage.status === 'STARTED' && isScrollCode(stage.code)) {
      activeCode = stage.code
      furthestIndex = Math.max(furthestIndex, topology.indexOf(stage.code))
    } else if (stage.status === 'REVISION' && stage.code === 'WRITING') {
      activeCode = 'WRITING'
      writeRound = Math.max(writeRound, stage.round ?? 1)
    }
  }
  // 异步通道：stages 恒为空，只有轮询回的当前阶段码
  if (!activeCode && currentStage && isScrollCode(currentStage.code)) {
    activeCode = currentStage.code
  }

  const activeIndex = activeCode === null ? -1 : topology.indexOf(activeCode)
  furthestIndex = Math.max(furthestIndex, activeIndex)
  const finished = outcome === 'done' || outcome === 'faded'

  return STAGE_ORDER.map((code) => {
    const inTopology = topology.includes(code)
    let state: ScrollSegmentState = 'pending'
    if (inTopology) {
      if (finished) state = 'done'
      else if (activeIndex >= 0) {
        const index = topology.indexOf(code)
        // 回锋期间：位于 active 与最远到访段之间的段落算「已走过」（墨迹到过、弧线回勾）
        state = index <= activeIndex ? (index === activeIndex ? 'active' : 'done') : index <= furthestIndex ? 'done' : 'pending'
      }
    }
    const round = code === 'WRITING' && writeRound > 0 ? writeRound : undefined
    return { code, name: stageNames[code], inTopology, state, round }
  })
}

/** 运行快照优先于当前选择：改了档位也不该篡改上一次运行的档位显示。 */
export function resolveRunMode(
  runMode: string | null | undefined,
  selectedMode: string,
  hasRun: boolean,
): string {
  return hasRun && runMode ? runMode : selectedMode
}

export function scrollOutcome(input: {
  running: boolean
  error?: string | null
  degraded?: boolean
  aborted?: boolean
}): ScrollOutcome {
  if (input.running) return 'running'
  if (input.aborted) return 'stopped'
  if (input.error) return 'broken'
  if (input.degraded) return 'faded'
  return 'done'
}

function isScrollCode(code: string): code is ScrollStageCode {
  return (STAGE_ORDER as string[]).includes(code)
}
