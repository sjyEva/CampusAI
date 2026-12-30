<script setup>
import { onBeforeUnmount, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { changePassword, createTeacher, resetUserPassword } from '../api/accounts.js'
import { getToken, profile } from '../session.js'
import { endSession, redirectIfUnauthorized } from '../utils/authError.js'
import { canManageAccount, credentialError } from '../utils/credentials.js'
import { toast } from '../utils/toast.js'

const props = defineProps({
  mode: { type: String, required: true, validator: value => ['create', 'reset', 'change'].includes(value) },
  target: { type: Object, default: null },
})
const emit = defineEmits(['close', 'created'])
const router = useRouter()
const token = getToken()
const form = reactive({ username: '', nickName: '', oldPassword: '', newPassword: '', confirmation: '' })
const saving = ref(false)
const error = ref('')
const titles = { create: '创建教师账号', reset: '重置密码', change: '修改密码' }
const actions = { create: '创建账号', reset: '确认重置', change: '保存并重新登录' }

onBeforeUnmount(() => {
  form.oldPassword = form.newPassword = form.confirmation = ''
})

async function submit() {
  if (saving.value) return
  if (!token || getToken() !== token) {
    emit('close')
    toast('登录状态已变更，请重新操作')
    return
  }
  if ((props.mode === 'create' && profile.value?.role !== 'admin') ||
      (props.mode === 'reset' && !canManageAccount(profile.value, props.target))) {
    error.value = '没有权限执行此操作'
    return
  }
  error.value = credentialError(props.mode, form)
  if (error.value) return
  saving.value = true
  try {
    if (props.mode === 'change') {
      await changePassword(token, form.oldPassword, form.newPassword)
      if (getToken() !== token) return
      await endSession(router, token)
      toast('密码已修改，请使用新密码登录')
    } else if (props.mode === 'create') {
      const username = form.username.trim().toLowerCase()
      await createTeacher(token, username, form.nickName.trim(), form.newPassword)
      if (getToken() !== token) return
      emit('created', username)
      toast('教师账号已创建')
    } else {
      await resetUserPassword(token, props.target.userId, form.newPassword)
      if (getToken() !== token) return
      toast('密码已重置，对方需使用新密码登录')
    }
    emit('close')
  } catch (err) {
    if (getToken() !== token || await redirectIfUnauthorized(err, router, token)) return
    error.value = err.message || '操作失败，请重试'
    if (err.code === 408 || err.code === 0) {
      error.value = props.mode === 'create'
        ? '未收到结果，请先查询账号是否已创建，再决定是否重试。'
        : '未收到结果，请先用新密码尝试登录，再决定是否重试。'
    }
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog :model-value="true" :title="titles[mode]" width="460px" class="glass-dialog"
    align-center append-to-body :close-on-click-modal="false" :close-on-press-escape="!saving"
    :show-close="!saving" @close="emit('close')">
    <form id="credential-form" @submit.prevent="submit">
      <template v-if="mode === 'create'">
        <p class="dialog-note">新账号创建后即可登录管理后台，角色为教师。</p>
        <div class="field">
          <label for="teacher-username">教师账号</label>
          <el-input id="teacher-username" v-model="form.username" :disabled="saving" autocomplete="off"
            placeholder="3 至 32 位字母、数字或下划线" />
        </div>
        <div class="field">
          <label for="teacher-nickname">昵称</label>
          <el-input id="teacher-nickname" v-model="form.nickName" :disabled="saving" autocomplete="off"
            placeholder="1 至 20 字" />
        </div>
      </template>
      <template v-else-if="mode === 'change'">
        <p class="dialog-note">修改 {{ profile?.userName }} 的密码后，所有设备都需要重新登录。</p>
        <div class="field">
          <label for="current-password">当前密码</label>
          <el-input id="current-password" v-model="form.oldPassword" :disabled="saving"
            type="password" show-password autocomplete="current-password" />
        </div>
      </template>
      <p v-else class="dialog-note">
        将为 <strong>{{ target.nickName }}（{{ target.userName }}）</strong> 重置密码。
        该账号的所有设备都将退出登录，角色和启用状态保持不变。
      </p>
      <div class="field">
        <label for="new-password">{{ mode === 'create' ? '初始密码' : '新密码' }}</label>
        <el-input id="new-password" v-model="form.newPassword" :disabled="saving" type="password"
          show-password autocomplete="new-password" placeholder="至少 8 个字符，UTF-8 编码后最多 72 字节" />
      </div>
      <div class="field">
        <label for="confirm-password">确认密码</label>
        <el-input id="confirm-password" v-model="form.confirmation" :disabled="saving" type="password"
          show-password autocomplete="new-password" placeholder="再次输入密码" />
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <el-button class="btn-ghost" :disabled="saving" @click="emit('close')">取消</el-button>
      <el-button type="primary" native-type="submit" form="credential-form" :loading="saving">
        {{ actions[mode] }}
      </el-button>
    </template>
  </el-dialog>
</template>
