export function canManageAccount(actor, target) {
  return actor?.role === 'admin' && target?.managed === true &&
    actor.userId !== target.userId && actor.userName !== target.userName
}

export function credentialError(mode, { username, nickName, oldPassword, newPassword, confirmation }) {
  if (mode === 'create') {
    if (!/^[a-zA-Z0-9_]{3,32}$/.test(username.trim())) return '教师账号须为 3 至 32 位字母、数字或下划线'
    if (!nickName.trim() || nickName.trim().length > 20) return '请输入 1 至 20 字的昵称'
  }
  if (mode === 'change' && !oldPassword.trim()) return '请输入当前密码'
  if (!newPassword.trim() || newPassword.length < 8 || new TextEncoder().encode(newPassword).length > 72) {
    return '密码至少 8 个字符，UTF-8 编码后最多 72 字节，不能全为空白'
  }
  if (mode === 'change' && oldPassword === newPassword) return '新密码不能与当前密码相同'
  if (newPassword !== confirmation) return '两次输入的密码不一致'
  return ''
}
