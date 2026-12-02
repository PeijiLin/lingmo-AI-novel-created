/** 创作台偏好（模式/重写轮数/通道）的本地持久化，刷新后保持用户选择。 */
import type { CreationMode } from '@/api/types'
import type { RunChannel } from '@/composables/useAiCreation'

export const CREATOR_PREFS_KEY = 'novel_creator_prefs'

export interface CreatorPrefs {
  mode: CreationMode
  maxRewriteRounds: string
  channel: RunChannel
}

const DEFAULTS: CreatorPrefs = {
  mode: 'STANDARD',
  maxRewriteRounds: '2',
  channel: 'sync',
}

const MODES: CreationMode[] = ['FAST', 'STANDARD', 'REFINED', 'PRECISE']
const ROUNDS = ['1', '2', '3']
const CHANNELS: RunChannel[] = ['sync', 'async']

export function loadCreatorPrefs(
  storage: Pick<Storage, 'getItem'> = localStorage,
): CreatorPrefs {
  let raw: string | null
  try {
    raw = storage.getItem(CREATOR_PREFS_KEY)
  } catch {
    return { ...DEFAULTS }
  }
  if (!raw) return { ...DEFAULTS }
  try {
    const parsed = JSON.parse(raw) as Partial<CreatorPrefs>
    return {
      mode: MODES.includes(parsed.mode as CreationMode) ? (parsed.mode as CreationMode) : DEFAULTS.mode,
      maxRewriteRounds: ROUNDS.includes(parsed.maxRewriteRounds ?? '')
        ? (parsed.maxRewriteRounds as string)
        : DEFAULTS.maxRewriteRounds,
      channel: CHANNELS.includes(parsed.channel as RunChannel)
        ? (parsed.channel as RunChannel)
        : DEFAULTS.channel,
    }
  } catch {
    return { ...DEFAULTS }
  }
}

export function saveCreatorPrefs(
  prefs: CreatorPrefs,
  storage: Pick<Storage, 'setItem'> = localStorage,
): void {
  try {
    storage.setItem(CREATOR_PREFS_KEY, JSON.stringify(prefs))
  } catch {
    // 隐私模式/存储配额不足：偏好丢失不影响创作
  }
}
