// Adapted from RuoYi-App utils/auth.js (MIT). See LICENSE-RuoYi-App.
import { expiredLoginUrl } from './review-route.js'

const TokenKey = 'CampusAI-Token'

export function getToken() {
  return uni.getStorageSync(TokenKey)
}

export function setToken(token) {
  return uni.setStorageSync(TokenKey, token)
}

export function removeToken() {
  return uni.removeStorageSync(TokenKey)
}

export function expireToken(token) {
  if (!token || getToken() !== token) return
  removeToken()
  uni.reLaunch({ url: expiredLoginUrl(typeof getCurrentPages === 'function' ? getCurrentPages() : []) })
}
