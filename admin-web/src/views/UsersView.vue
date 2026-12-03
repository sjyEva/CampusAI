<script setup>
import { onMounted, ref } from 'vue'
import { listUsers } from '../api/content.js'
import PageHead from '../components/PageHead.vue'
import { profile, saveNickname } from '../session.js'
import { toast } from '../utils/toast.js'

const rows = ref([])
const editing = ref(false)
const saving = ref(false)
const nickName = ref('')

onMounted(async () => {
  rows.value = (await listUsers()).data
})

const roleText = { admin: '系统管理员', teacher: '教师', student: '学生' }

function openNickname() {
  nickName.value = profile.value?.nickName || ''
  editing.value = true
}

async function saveName() {
  saving.value = true
  try {
    await saveNickname(nickName.value.trim())
    editing.value = false
    toast('昵称已保存')
  } catch (error) {
    toast(error.message || '昵称保存失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="desk-page">
  <PageHead title="用户与角色" en="Accounts" description="管理员维护账号。教师权限仍受负责课程约束，不能跨课访问。">
    <el-button type="primary" @click="openNickname">修改昵称</el-button>
  </PageHead>
  <div class="meta">
    <span>当前登录 <b>{{ profile?.nickName }}</b></span>
    <span>账号 <b>{{ profile?.userName }}</b></span>
    <span>角色 <b>{{ roleText[profile?.role] || profile?.role }}</b></span>
  </div>
  <div class="sheet">
  <table class="data">
    <thead>
      <tr><th>姓名</th><th>账号</th><th>角色</th><th>课程范围</th><th>状态</th><th>操作</th></tr>
    </thead>
    <tbody>
      <tr v-for="row in rows" :key="row.account">
        <td>{{ row.name }}</td>
        <td>{{ row.account }}</td>
        <td>{{ row.role }}</td>
        <td>{{ row.scope }}</td>
        <td class="st-ok">启用</td>
        <td>
          <button class="link" type="button" @click="toast('账号列表接口尚未提供，这里仍是原型示例')">查看</button>
        </td>
      </tr>
    </tbody>
  </table>
  </div>
  <p class="foot">当前登录人的昵称会写入个人资料接口。账号列表、角色分配还没有查询和写入接口，上表仍是原型示例。</p>

  <el-dialog v-model="editing" title="修改昵称" width="480px" class="glass-dialog" align-center>
    <p class="dialog-note">只改当前登录账号的显示名，1 至 20 字。角色和课程范围不能在这里改。</p>
    <div class="field"><label>昵称</label><el-input v-model="nickName" maxlength="20" /></div>
    <template #footer>
      <el-button class="btn-ghost" @click="editing = false">取消</el-button>
      <el-button type="primary" :disabled="saving" @click="saveName">保存</el-button>
    </template>
  </el-dialog>
  </div>
</template>
