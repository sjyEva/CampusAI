<template>
  <view class="course-join">
    <view class="join-shade" @tap="close" />
    <view class="join-sheet study-stack" role="dialog" aria-modal="true" aria-label="添加课程">
      <view class="join-heading">
        <text class="study-heading">添加课程</text>
        <button class="study-text-btn" :disabled="joining" @tap="close">关闭</button>
      </view>
      <view class="study-subtitle join-label">课程加入码</view>
      <input v-model="joinCode" class="study-field join-code"
        :maxlength="demo ? 16 : 32" :disabled="joining" aria-label="课程加入码"
        :placeholder="rehearsal ? '输入示例加入码' : demo ? '输入演示加入码' : '输入教师提供的加入码'" confirm-type="done"
        @blur="joinCode = $event.detail.value" @confirm="submit($event.detail.value)" />
      <button v-if="rehearsal" id="tour-join-code" class="study-btn join-example" @tap="fillExample">使用示例码 PM2026</button>
      <view v-else-if="demo" class="join-demo">
        <text class="study-small">演示码可用 AI2026 或 PM2026</text>
        <button class="study-text-btn" :disabled="joining" @tap="$emit('connect')">登录学生账号</button>
      </view>
      <view v-if="errorText" class="study-error" role="alert">{{ errorText }}</view>
      <button id="tour-join-submit" class="study-btn is-primary join-submit" :disabled="joining" @tap="submit()">
        {{ joining ? '正在加入…' : '加入课程' }}
      </button>
    </view>
    <GuideSpotlight v-if="rehearsal" :target="exampleReady ? '#tour-join-submit' : '#tour-join-code'"
      title="添加课程" :step="exampleReady ? 3 : 2" :total="3" exit-label="退出"
      :hint="exampleReady ? '点加入课程。' : '点示例码，填入加入码。'" @skip="$emit('skip-tour')" />
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import GuideSpotlight from './GuideSpotlight.vue'
import { joinCourse } from '../api/courses.js'
import { joinDemoCourse } from '../api/workspace.js'

const props = defineProps({ session: { type: Object, required: true }, rehearsal: Boolean })
const emit = defineEmits(['close', 'joined', 'connect', 'rehearsed', 'skip-tour'])
const demo = computed(() => props.session.mode === 'demo')
const joinCode = ref('')
const exampleReady = computed(() => joinCode.value.trim().toUpperCase() === 'PM2026')
const errorText = ref('')
const joining = ref(false)

function close() {
  if (!joining.value) emit('close')
}

function fillExample() {
  joinCode.value = 'PM2026'
  errorText.value = ''
}

async function submit(code = joinCode.value) {
  if (joining.value) return
  if (props.rehearsal) {
    if (code.trim().toUpperCase() === 'PM2026') emit('rehearsed')
    else errorText.value = '请使用示例码 PM2026'
    return
  }
  joining.value = true
  errorText.value = ''
  const active = props.session
  try {
    const result = active.mode === 'demo' ? joinDemoCourse(active, code) : await joinCourse(code)
    emit('joined', result, active)
  } catch (error) {
    errorText.value = error.message
  } finally {
    joining.value = false
  }
}
</script>
