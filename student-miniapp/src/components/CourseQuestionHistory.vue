<template>
  <view class="assistant-history">
    <template v-if="record">
      <button class="study-text-btn study-back history-back" @tap="closeRecord">
        <view class="study-back-icon" /><text>返回列表</text>
      </button>
      <scroll-view class="conversation" scroll-y>
        <view class="learning-card history-detail study-stack">
          <view class="study-subtitle">{{ record.question }}</view>
          <view class="study-caption">{{ localDate(record.createdAt) }} · {{ answerStatusLabel(detail || record) }}</view>
          <view v-if="checking" class="study-note">正在核对引用权限…</view>
          <view v-else-if="checkError">
            <view class="study-error" role="alert">{{ checkError }}</view>
            <button class="study-text-btn" @tap="checkRecord">重新检查</button>
          </view>
          <template v-else-if="detail">
            <view class="study-text">{{ detail.answer }}</view>
            <view v-for="source in detail.sources" :key="source.chunkId" class="source">
              <view class="source-name">{{ source.filename }}</view>
              <view class="study-caption">{{ sourceLocation(source) }}</view>
              <view class="study-text">{{ source.text }}</view>
              <button class="study-text-btn source-action" @tap="openSource(source)">打开原资料</button>
            </view>
            <QuestionFeedback :value="detail.feedback" :demo="session.mode === 'demo'" :pending="savingFeedback" @change="vote" />
          </template>
        </view>
      </scroll-view>
    </template>
    <template v-else>
      <input v-model="query" class="study-field history-search" type="text" confirm-type="search"
        aria-label="搜索本课程问答历史" placeholder="搜索问题" />
      <scroll-view class="conversation" scroll-y>
        <view v-if="loading" class="study-note" role="status">正在读取问答历史…</view>
        <view v-else-if="loadError">
          <view class="study-error" role="alert">{{ loadError }}</view>
          <button class="study-text-btn" @tap="loadRecords">重新读取</button>
        </view>
        <view v-else-if="!visible.length" class="study-note">
          {{ query.trim() ? '没有匹配的问题' : '本课程暂无问答历史' }}
        </view>
        <template v-else>
          <button v-for="item in visible" :key="item.id" class="learning-item history-item" @tap="openRecord(item)">
            <view class="learning-item-copy">
              <view class="study-subtitle">{{ item.question }}</view>
              <view class="study-small">{{ localDate(item.createdAt) }} · {{ answerStatusLabel(item) }}</view>
            </view>
            <view class="study-arrow" />
          </button>
        </template>
      </scroll-view>
    </template>
  </view>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import QuestionFeedback from './QuestionFeedback.vue'
import { listQuestions, questionDetail, saveQuestionFeedback } from '../api/learning.js'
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
const loading = ref(false)
const loadError = ref('')
const checking = ref(false)
const checkError = ref('')
const detail = shallowRef(null)
const savingFeedback = ref(false)
let checkSequence = 0
let loadSequence = 0

const record = computed(() => records.value.find(item => item.id === selectedId.value))
const visible = computed(() => {
  const key = query.value.trim().toLowerCase()
  return records.value.filter(item => item.question.toLowerCase().includes(key))
})

watch(() => [props.session.owner, props.session.token, props.course.id], () => {
  closeRecord()
  records.value = []
  query.value = ''
  void loadRecords()
}, { immediate: true })
watch(() => [props.active, props.revision], ([active], [wasActive]) => {
  if (!active) {
    loadSequence++
    loading.value = false
    clearCheck()
    return
  }
  void loadRecords()
  if (!wasActive) void checkRecord()
})
onBeforeUnmount(() => { checkSequence++; loadSequence++ })

async function loadRecords() {
  if (!props.active) return
  const sequence = ++loadSequence
  loading.value = true
  loadError.value = ''
  try {
    const result = await listQuestions(props.session, props.course.id)
    if (sequence !== loadSequence) return
    records.value = result
    if (selectedId.value && !record.value) closeRecord()
  }
  catch (error) {
    if (sequence !== loadSequence) return
    records.value = []
    closeRecord()
    loadError.value = error.message
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}

function clearCheck() {
  checkSequence++
  checking.value = false
  savingFeedback.value = false
  checkError.value = ''
  detail.value = null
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
  detail.value = null
  try {
    const course = await studyCourse(active, props.course.id)
    if (sequence !== checkSequence) return
    const answer = await questionDetail(active, course.id, item)
    if (sequence !== checkSequence) return
    if (active.mode === 'live' && ['generated', 'retrieval_only'].includes(answer.status) && !answer.sources.length) {
      throw new Error('该历史回答缺少可核对的来源。')
    }
    const sources = await Promise.all(answer.sources.map(source => studySource(active, course, source.chunkId, source)))
    if (sequence === checkSequence) detail.value = { ...answer, sources }
  } catch (error) {
    if (sequence === checkSequence) {
      checkError.value = [403, 404, 409, 410].includes(error.code) ? '原资料已变更或不可访问，历史回答暂不可查看。' : error.message
    }
  } finally {
    if (sequence === checkSequence) checking.value = false
  }
}

async function vote(value) {
  const item = record.value
  if (!item || !detail.value || detail.value.feedback === value || savingFeedback.value) return
  const sequence = checkSequence
  savingFeedback.value = true
  try {
    const feedback = await saveQuestionFeedback(props.session, props.course.id, item.id, value)
    if (sequence !== checkSequence) return
    detail.value = { ...detail.value, feedback }
    item.feedback = feedback
    emit('feedback', item.id, feedback)
  } catch (error) {
    if (sequence === checkSequence) tell(error)
  } finally {
    if (sequence === checkSequence) savingFeedback.value = false
  }
}

function openSource(source) {
  readEntry({ origin: props.session.mode, id: source.materialId, courseId: source.courseId, version: source.version }, source.chunkId)
}
</script>
