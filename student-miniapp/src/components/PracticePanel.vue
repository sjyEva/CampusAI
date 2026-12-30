<template>
  <view class="study-section detail-panel-alone study-stack practice-panel">
    <view class="learning-head">
      <text class="study-heading">课后练习</text>
      <text v-if="session.mode === 'demo'" class="study-caption">模拟题库 · 本机判分</text>
    </view>
    <view v-if="!practice" class="study-small">单选和判断。提交后可查看成绩和解析。</view>
    <template v-if="result">
      <PracticeReview :attempt="result" />
      <view class="study-actions">
        <button class="study-btn" @tap="reset">再练一次</button>
        <button class="study-btn" @tap="openRecords">练习记录</button>
      </view>
    </template>
    <template v-else-if="practice">
      <view class="study-small">{{ practice.chapter.title }} · 已答 {{ answered }} / {{ practice.questions.length }}</view>
      <view v-for="(question, index) in practice.questions" :key="question.id" class="learning-card study-stack">
        <view class="study-small">第 {{ index + 1 }} 题 · {{ question.type === 'boolean' ? '判断' : '单选' }}</view>
        <view class="study-subtitle">{{ question.prompt }}</view>
        <radio-group @change="selectAnswer(question.id, $event.detail.value)">
          <label v-for="(option, choice) in question.options" :key="option" class="practice-option"
            :class="{ 'is-selected': answers[question.id] === choice }">
            <radio class="practice-radio" :value="String(choice)" :checked="answers[question.id] === choice"
              :disabled="submitting || !!submittedAnswers" color="#161513" />
            <text>{{ option }}</text>
          </label>
        </radio-group>
      </view>
      <view v-if="submittedAnswers && !submitting" class="study-note" role="status">重试会继续提交同一份答案。</view>
      <view class="study-actions">
        <button class="study-btn is-primary" :loading="submitting" :disabled="submitting || answered !== practice.questions.length"
          @tap="submit">{{ submittedAnswers && !submitting ? '重试提交' : '提交答案' }}</button>
        <button class="study-text-btn" :disabled="submitting" @tap="reset">重选范围</button>
      </view>
    </template>
    <template v-else>
      <StudySelect ref="scopeSelect" label="章节范围" :options="scopes" label-key="title" :value="scopeIndex" :disabled="loading" @change="selectScope" />
      <view v-if="loading" class="study-note" role="status">正在取题…</view>
      <view v-if="notice" class="study-note" role="status">{{ notice }}</view>
      <view class="study-actions">
        <button class="study-btn is-primary" :loading="loading" :disabled="loading" @tap="start">开始练习</button>
        <button class="study-btn" @tap="openRecords">练习记录</button>
      </view>
    </template>
    <view v-if="error" class="study-error" role="alert">{{ error }}</view>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { getPractice, submitPractice } from '../api/learning.js'
import { navigate } from '../utils/study-ui.js'
import PracticeReview from './PracticeReview.vue'
import StudySelect from './StudySelect.vue'

const props = defineProps({
  course: { type: Object, required: true }, session: { type: Object, required: true },
  chapters: { type: Array, required: true }
})

const scopeId = ref(null)
const scopeSelect = ref(null)
const scopes = computed(() => [{ id: null, title: '全部章节' }, ...props.chapters])
const scopeIndex = computed(() => Math.max(0, scopes.value.findIndex(scope => scope.id == null
  ? scopeId.value == null : scopeId.value != null && String(scope.id) === String(scopeId.value))))
const loading = ref(false)
const submitting = ref(false)
const practice = ref(null)
const result = ref(null)
const answers = ref({})
const submittedAnswers = ref(null)
const notice = ref('')
const error = ref('')
const answered = computed(() => practice.value?.questions.filter(question => Number.isInteger(answers.value[question.id])).length || 0)

function selectScope(event) {
  scopeId.value = event.option?.id ?? null
  notice.value = ''
  error.value = ''
}

function reset() {
  practice.value = null
  result.value = null
  answers.value = {}
  submittedAnswers.value = null
  notice.value = ''
  error.value = ''
}

async function start() {
  if (loading.value) return
  loading.value = true
  reset()
  try {
    const round = await getPractice(props.session, props.course, scopes.value[scopeIndex.value])
    if (round.questions.length) practice.value = round
    else notice.value = props.session.mode === 'demo'
      ? '该范围暂无模拟题，请试试其他章节或全部章节。'
      : '该范围暂无题目，可以切换章节或联系老师。'
  } catch (failure) { error.value = failure.message }
  finally { loading.value = false }
}

function selectAnswer(id, value) {
  if (!submitting.value && !submittedAnswers.value) answers.value[id] = Number(value)
}

async function submit() {
  if (submitting.value || !practice.value || answered.value !== practice.value.questions.length) return
  submitting.value = true
  error.value = ''
  const snapshot = submittedAnswers.value || { ...answers.value }
  try {
    result.value = await submitPractice(props.session, props.course, practice.value, snapshot)
  } catch (failure) {
    submittedAnswers.value = failure.retryable ? snapshot : null
    error.value = failure.message
  }
  finally { submitting.value = false }
}

function openRecords() {
  navigate('/pages/learning/records?tab=practice&courseId=' + encodeURIComponent(props.course.id))
}

function back() {
  if (scopeSelect.value?.isOpen()) { scopeSelect.value.close(); return true }
  if (submitting.value || loading.value) return true
  if (!practice.value && !result.value) return false
  reset()
  return true
}

defineExpose({ back })
</script>
