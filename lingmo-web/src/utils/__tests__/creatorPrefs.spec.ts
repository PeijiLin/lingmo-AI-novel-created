import { describe, expect, it } from 'vitest'
import { loadCreatorPrefs, saveCreatorPrefs } from '../creatorPrefs'

function storageOf(value: string | null) {
  return { getItem: () => value, setItem: () => undefined }
}

describe('creatorPrefs 创作偏好持久化', () => {
  it('读取已保存的模式、轮数与通道', () => {
    const raw = JSON.stringify({ mode: 'FAST', maxRewriteRounds: '3', channel: 'async' })
    expect(loadCreatorPrefs(storageOf(raw))).toEqual({
      mode: 'FAST',
      maxRewriteRounds: '3',
      channel: 'async',
    })
  })

  it('无效或缺失的偏好回退到默认值', () => {
    expect(loadCreatorPrefs(storageOf(null))).toEqual({
      mode: 'STANDARD',
      maxRewriteRounds: '2',
      channel: 'sync',
    })
    expect(loadCreatorPrefs(storageOf('{not json')).mode).toBe('STANDARD')
    expect(loadCreatorPrefs(storageOf(JSON.stringify({ mode: 'NOPE' }))).mode).toBe('STANDARD')
  })

  it('保存时写入完整偏好', () => {
    let written = ''
    const storage = {
      getItem: () => null,
      setItem: (_key: string, value: string) => {
        written = value
      },
    }
    saveCreatorPrefs(
      { mode: 'REFINED', maxRewriteRounds: '1', channel: 'sync' },
      storage,
    )
    expect(JSON.parse(written)).toEqual({
      mode: 'REFINED',
      maxRewriteRounds: '1',
      channel: 'sync',
    })
  })
})
