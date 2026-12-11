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

export async function signOut() {
  try {
    if (getToken()) await logout()
  } catch {
    // The local session can still be cleared when the service is unavailable.
  } finally {
    demoPassword = initialDemoPassword
    checkedToken = undefined
    pending = undefined
    removeToken()
  }
}

export function changeDemoPassword(session, { oldPassword, newPassword, confirmPassword }) {
  if (session.mode !== 'demo') throw new Error('真实改密接口待接入')
  if (oldPassword !== demoPassword) throw new Error('当前演示密码有误')
  if (newPassword.length < 8 || newPassword.length > 64 || !newPassword.trim()) {
    throw new Error('请输入 8 至 64 个字符的新密码')
  }
  if (newPassword !== confirmPassword) throw new Error('两次输入的新密码不一致')
  if (newPassword === oldPassword) throw new Error('请输入与当前密码不同的新密码')
  demoPassword = newPassword
}
