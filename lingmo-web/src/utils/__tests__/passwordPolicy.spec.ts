import { describe, expect, it } from 'vitest'
import { weakPasswordReason } from '../passwordPolicy'

/** DEF-05：前端弱口令镜像规则（服务端为最终裁决） */
describe('weakPasswordReason', () => {
  it('强口令返回 null', () => {
    expect(weakPasswordReason('zhangsan', 'NewPass456!')).toBeNull()
    expect(weakPasswordReason('alice', 'mQ7!zR2p')).toBeNull()
    expect(weakPasswordReason('bob', '灵墨2026x')).toBeNull()
    // 3 位连续不算模式
    expect(weakPasswordReason('carol', 'Has123!run')).toBeNull()
  })

  it('常见弱口令与纯数字被拒绝', () => {
    expect(weakPasswordReason('u1', '123456')).toContain('常见弱口令')
    expect(weakPasswordReason('u1', 'PASSWORD')).toContain('常见弱口令')
    expect(weakPasswordReason('u1', '20261215')).toContain('纯数字')
  })

  it('连续与重复模式被拒绝', () => {
    expect(weakPasswordReason('u1', 'abcd1234!')).toContain('连续或重复')
    expect(weakPasswordReason('u1', 'Mk9876z!')).toContain('连续或重复')
    expect(weakPasswordReason('u1', 'Qaaaa77!')).toContain('连续或重复')
  })

  it('与用户名相同或包含用户名被拒绝', () => {
    expect(weakPasswordReason('zhangsan', 'Zhangsan#1')).toContain('用户名')
    expect(weakPasswordReason('zhangsan', 'zhangsan')).toContain('用户名')
  })
})
