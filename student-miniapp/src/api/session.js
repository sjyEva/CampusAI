import { getInfo, getProfile, logout, updateProfile } from './login.js'
import { getToken, removeToken } from '../utils/auth.js'
import request from '../utils/request.js'

const demoSession = { mode: 'demo', owner: 'demo', nickname: '同学' }
export const initialDemoPassword = 'Demo12345'
let demoPassword = initialDemoPassword
let checkedToken
let pending

export function studentSession() {
  const token = getToken()
  if (!token) return Promise.resolve(demoSession)
  if (token !== checkedToken) {
    checkedToken = token
    pending = getInfo().then(result => {
      if (token !== getToken()) throw new Error('登录状态已变化，请重试')
      if (!result.roles?.includes('student') || result.user?.userId == null) {
        throw new Error('请使用学生账号连接后端')
      }
      return {
        mode: 'live', owner: 'student:' + result.user.userId, token,
        nickname: result.user.nickName || result.user.userName || '同学'
      }
    }).catch(error => {
      if (checkedToken === token) checkedToken = undefined
      throw error
    })
  }
  return pending
}

export async function studentRequest(session, options) {
  if (!session.token || session.token !== getToken()) throw new Error('登录状态已变化，请重新登录')
  const result = await request(options)
  if (session.token !== getToken()) throw new Error('登录状态已变化，请重新登录')
  return result
}

export async function syncStudentNickname(session, nickname) {
  if (!session.token || session.token !== getToken()) throw new Error('登录状态已变化，请重新登录')
  const { data } = nickname === undefined ? await getProfile() : await updateProfile(nickname)
  if (session.token !== getToken()) throw new Error('登录状态已变化，请重新登录')
  session.nickname = data.nickName
  return data.nickName
}

function clearSession() {
  demoPassword = initialDemoPassword
  checkedToken = undefined
  pending = undefined
  removeToken()
}

export async function signOut() {
  try {
    if (getToken()) await logout()
  } catch {
    // The local session can still be cleared when the service is unavailable.
  } finally {
    clearSession()
  }
}

// TextEncoder is not available in every mini-program runtime.
function utf8Length(value) {
  let bytes = 0
  for (const char of value) {
    const point = char.codePointAt(0)
    bytes += point < 0x80 ? 1 : point < 0x800 ? 2 : point < 0x10000 ? 3 : 4
  }
  return bytes
}

export async function changeStudentPassword(session, { oldPassword, newPassword, confirmPassword }) {
  const demo = session.mode === 'demo'
  if (!oldPassword) throw new Error('请输入当前密码')
  if (demo && oldPassword !== demoPassword) throw new Error('当前演示密码有误')
  const invalid = newPassword.length < 8 || !newPassword.trim()
  if (demo && (invalid || newPassword.length > 64)) {
    throw new Error('请输入 8 至 64 个字符的新密码')
  }
  if (!demo && (invalid || utf8Length(newPassword) > 72)) {
    throw new Error('新密码至少 8 个字符，UTF-8 编码后最多 72 字节')
  }
  if (newPassword !== confirmPassword) throw new Error('两次输入的新密码不一致')
  if (newPassword === oldPassword) throw new Error('请输入与当前密码不同的新密码')
  if (demo) {
    demoPassword = newPassword
    return
  }
  try {
    await studentRequest(session, {
      url: '/campusai/profile/password', method: 'PUT', data: { oldPassword, newPassword }
    })
  } catch (error) {
    if (error.retryable && error.code !== 429) {
      throw new Error('未能确认修改结果，请先尝试用新密码登录，再决定是否重试')
    }
    throw error
  }
  // The server has already invalidated all sessions for this account.
  if (session.token !== getToken()) throw new Error('登录状态已变化，请重新登录')
  clearSession()
}
