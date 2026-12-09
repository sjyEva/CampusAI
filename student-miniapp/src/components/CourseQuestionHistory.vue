<template>
  <view class="assistant-history">
    <template v-if="record">
      <button class="study-text-btn study-back history-back" @tap="closeRecord">
        <view class="study-back-icon" /><text>返回列表</text>
      </button>
      <scroll-view class="conversation" scroll-y>
        <view class="learning-card history-detail study-stack">
          <view class="study-subtitle">{{ record.question }}</view>
          <view class="study-caption">{{ localDate(record.createdAt) }} · {{ answerStatusLabel(record) }}</view>
          <view v-if="checking" class="study-note">正在核对引用权限…</view>
          <view v-else-if="checkError">
            <view class="study-error" role="alert">{{ checkError }}</view>
            <button class="study-text-btn" @tap="checkRecord">重新检查</button>
          </view>
          <template v-else-if="sources">
            <view class="study-text">{{ record.answer }}</view>
            <view v-for="source in sources" :key="source.chunkId" class="source">
              <view class="source-name">{{ source.filename }}</view>
              <view class="study-caption">{{ sourceLocation(source) }}</view>
              <view class="study-text">{{ source.text }}</view>
              <button class="study-text-btn source-action" @tap="openSource(source)">打开原资料</button>
            </view>
            <QuestionFeedback :value="record.feedback" @change="vote" />
          </template>
        </view>
      </scroll-view>
    </template>
    <template v-else>
      <input v-model="query" class="study-field history-search" type="text" confirm-type="search"
        aria-label="搜索本课程问答历史" placeholder="搜索问题" />
      <scroll-view class="conversation" scroll-y>
        <view v-if="loadError">
          <view class="study-error" role="alert">{{ loadError }}</view>
          <button class="study-text-btn" @tap="loadRecords">重新读取</button>
        </view>
        <view v-else-if="!visible.length" class="study-note">
          {{ query.trim() ? '没有匹配的问题' : '本课程暂无问答历史' }}
        </view>
        <button v-for="item in visible" :key="item.id" class="learning-item history-item" @tap="openRecord(item)">
          <view class="learning-item-copy">
            <view class="study-subtitle">{{ item.question }}</view>
            <view class="study-small">{{ localDate(item.createdAt) }} · {{ answerStatusLabel(item) }}</view>
          </view>
          <view class="study-arrow" />
        </button>
      </scroll-view>
    </template>
  </view>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import QuestionFeedback from './QuestionFeedback.vue'
import { listQuestions, saveQuestionFeedback } from '../api/learning.js'
import { answerStatusLabel, sourceLocation, studyCourse, studySource } from '../api/study.js'
import { localDate } from '../api/workspace.js'
import { readEntry, tell } from '../utils/study-ui.js'

defineOptions({ options: { virtualHost: true } })
const props = defineProps({
  session: { type: Object, required: true },
  course: { type: Object, required: true },
  active: { type: Boolean, default: true },
  revision: { type: Number, default: 0 }
})
const emit = defineEmits(['feedback'])
const records = ref([])
const query = ref('')
const selectedId = ref('')
const loadError = ref('')
const checking = ref(false)
const checkError = ref('')
const sources = shallowRef(null)
let checkSequence = 0

const record = computed(() => records.value.find(item => item.id === selectedId.value))
const visible = computed(() => {
  const key = query.value.trim().toLowerCase()
  return records.value.filter(item => item.question.toLowerCase().includes(key))
})

watch(() => [props.session.owner, props.session.token, props.course.id], () => {
  closeRecord()
  query.value = ''
  loadRecords()
}, { immediate: true })
watch(() => [props.active, props.revision], ([active], [wasActive]) => {
  if (!active) {
    clearCheck()
    return
  }
  loadRecords()
  if (!wasActive) void checkRecord()
})
onBeforeUnmount(() => { checkSequence++ })

function loadRecords() {
  loadError.value = ''
  try { records.value = listQuestions(props.session, props.course.id) }
  catch (error) {
    records.value = []
    closeRecord()
    loadError.value = error.message
  }
}

function clearCheck() {
  checkSequence++
  checking.value = false
  checkError.value = ''
  sources.value = null
}

function closeRecord() {
  selectedId.value = ''
  clearCheck()
}

function openRecord(item) {
  clearCheck()
  selectedId.value = item.id
  void checkRecord()
}

async function checkRecord() {
  const item = record.value
  if (!item || !props.active || checking.value) return
  const active = props.session
  const sequence = ++checkSequence
  checking.value = true
  checkError.value = ''
  sources.value = null
  try {
    const course = await studyCourse(active, props.course.id)
    if (sequence !== checkSequence) return
    if (active.mode === 'live' && ['generated', 'retrieval_only'].includes(item.status) && !item.sources.length) {
      throw new Error('该历史回答缺少可核对的来源。')
    }
    const verified = await Promise.all(item.sources.map(source => studySource(active, course, source.chunkId, source)))
    if (sequence === checkSequence) sources.value = verified
  } catch (error) {
    if (sequence === checkSequence) {
      checkError.value = [403, 404, 409, 410].includes(error.code) ? '原资料已变更或不可访问，历史回答暂不可查看。' : error.message
    }
  } finally {
    if (sequence === checkSequence) checking.value = false
  }
}

function vote(value) {
  const item = record.value
  if (!item || item.feedback === value) return
  try {
    item.feedback = saveQuestionFeedback(props.session, item.id, value)
    emit('feedback', item.id, item.feedback)
  } catch (error) { tell(error) }
}

function openSource(source) {
  readEntry({ origin: props.session.mode, id: source.materialId, courseId: source.courseId, version: source.version }, source.chunkId)
}
</script>
