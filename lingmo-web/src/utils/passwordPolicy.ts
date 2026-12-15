/**
 * 弱口令策略（DEF-05，2026-12-15 测试修复）——与服务端
 * `com.linpj.novel.create.utils.PasswordPolicy` 同规则的镜像实现，用于前端提交前拦截。
 * 规则刻意确定性、零依赖；最终裁决以服务端为准（前端拦截只是提前止损）。
 */

const WEAK_PASSWORDS: ReadonlySet<string> = new Set([
  '123456', '1234567', '12345678', '123456789', '1234567890',
  '111111', '111111111', '112233', '121212', '123123', '123321', '12341234', '12344321',
  '654321', '666666', '888888', '000000', '147258369', '987654321',
  '520520', 'woaini', 'woaini1314', 'woaini520',
  'a123456', '123456a', 'abc123', 'abc123456', 'aa123456', 'qq123456',
  'password', 'password1', 'password123', 'passwd', 'passw0rd', 'p@ssw0rd',
  'admin', 'admin123', 'administrator', 'root',
  'qwerty', 'qwerty123', 'qwertyuiop', '1qaz2wsx', '1q2w3e4r', 'qwe123', '123qwe',
  'zxcvbnm', 'asdfghjkl',
  'letmein', 'welcome', 'iloveyou', 'monkey', 'dragon', 'sunshine', 'master', 'superman',
  'test123', 'test1234',
])

/** 连续/重复模式的判定长度（≥4 视为模式） */
const PATTERN_LENGTH = 4

/** 返回弱口令原因；合格返回 null */
export function weakPasswordReason(account: string | null | undefined, password: string): string | null {
  if (!password) return null
  const normalized = password.trim().toLowerCase()
  if (WEAK_PASSWORDS.has(normalized)) return '不能使用常见弱口令'
  if (/^\d+$/.test(normalized)) return '不能使用纯数字'
  if (hasRepeatedRun(normalized) || hasSequentialRun(normalized)) {
    return '不能使用连续或重复字符（如 abcd、1234、aaaa）'
  }
  const accountLower = account?.trim().toLowerCase()
  if (accountLower) {
    if (normalized === accountLower) return '不能与用户名相同'
    if (accountLower.length >= 4 && normalized.includes(accountLower)) return '不能包含用户名'
  }
  return null
}

function hasRepeatedRun(value: string): boolean {
  let run = 1
  for (let i = 1; i < value.length; i++) {
    if (value[i] === value[i - 1]) {
      run++
      if (run >= PATTERN_LENGTH) return true
    } else {
      run = 1
    }
  }
  return false
}

function hasSequentialRun(value: string): boolean {
  for (let i = 1; i < value.length; i++) {
    const prev = value.charCodeAt(i - 1)
    const curr = value.charCodeAt(i)
    const diff = curr - prev
    if (diff !== 1 && diff !== -1) continue
    if (!sameClass(prev, curr)) continue
    let len = 2
    let j = i + 1
    while (j < value.length && len < PATTERN_LENGTH) {
      const next = value.charCodeAt(j)
      if (next - value.charCodeAt(j - 1) !== diff || !sameClass(next, value.charCodeAt(j - 1))) break
      len++
      j++
    }
    if (len >= PATTERN_LENGTH) return true
  }
  return false
}

function sameClass(a: number, b: number): boolean {
  const aDigit = a >= 48 && a <= 57
  const bDigit = b >= 48 && b <= 57
  const aLower = a >= 97 && a <= 122
  const bLower = b >= 97 && b <= 122
  return aDigit === bDigit || (aLower && bLower)
}
