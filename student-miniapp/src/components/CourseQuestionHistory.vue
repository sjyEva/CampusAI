<template>
  <view class="assistant-history">
    <template v-if="record">
      <button class="study-text-btn study-back history-back" aria-label="返回问答历史列表" @tap="closeRecord">
        <view class="study-back-icon" />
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
            <view v-if="studyTools && detail.sources.length" class="study-actions">
              <button class="study-text-btn" @tap="$emit('follow', { id: record.id, question: record.question })">接着追问</button>
              <button class="study-text-btn" @tap="$emit('notes', { id: record.id, question: record.question })">整理成笔记</button>
            </view>
            <button v-if="memoryEnabled" class="study-text-btn" @tap="$emit('extract', record.id)">从我的提问提取记忆</button>
            <QuestionFeedback :value="detail.feedback" :demo="session.mode === 'demo'" :pending="savingFeedback" @change="vote" />
          </template>
        </view>
      </scroll-view>
    </template>
    <template v-else>
      <input v-model="query" class="study-field history-search" type="text" confirm-type="search"
        aria-label="搜索本课程问答历史" placeholder="搜索问题" />
      <scroll-view class="conversation" scroll-y @scrolltolower="showMore">
        <view v-if="loading && !records.length" class="study-note" role="status">正在读取问答历史…</view>
        <view v-if="loadError">
          <view class="study-error" role="alert">{{ loadError }}</view>
          <button class="study-text-btn" @tap="retryRecords">重新读取</button>
        </view>
        <view v-if="!loading && !loadError && !hasMore && !visible.length" class="study-note">
          {{ query.trim() ? '没有匹配的问题' : '本课程暂无问答历史' }}
        </view>
        <template v-if="visible.length">
          <button v-for="item in rendered" :key="item.id" class="learning-item history-item" @tap="openRecord(item)">
            <view class="learning-item-copy">
              <view class="study-subtitle">{{ item.question }}</view>
              <view class="study-small">{{ localDate(item.createdAt) }} · {{ answerStatusLabel(item) }}</view>
            </view>
            <view class="study-arrow" />
          </button>
        </template>
        <view v-if="loading && records.length" class="study-note" role="status">正在读取更多历史…</view>
        <button v-else-if="(hasMore || rendered.length < visible.length) && !loadError" class="study-text-btn" @tap="showMore">加载更多</button>
      </scroll-view>
    </template>
  </view>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import QuestionFeedback from './QuestionFeedback.vue'
import { listQuestionPage, questionDetail, saveQuestionFeedback } from '../api/learning.js'
import { answerStatusLabel, sourceLocation, studyCourse, studySource } from '../api/study.js'
import { localDate } from '../api/workspace.js'
import { readEntry, tell } from '../utils/study-ui.js'

defineOptions({ options: { virtualHost: true } })
const props = defineProps({
  session: { type: Object, required: true },
  course: { type: Object, required: true },
  active: { type: Boolean, default: true },
  studyTools: Boolean,
  memoryEnabled: Boolean,
  revision: { type: Number, default: 0 }
})
const emit = defineEmits(['feedback', 'follow', 'notes', 'extract'])
const pageSize = 20
const renderLimit = ref(pageSize)
const records = shallowRef([])
const query = ref('')
const selectedId = ref('')
const selectedRecord = shallowRef(null)
const hasMore = ref(true)
const loading = ref(false)
const loadError = ref('')
const checking = ref(false)
const checkError = ref('')
const detail = shallowRef(null)
const savingFeedback = ref(false)
let checkSequence = 0
let loadSequence = 0
let nextPage = 1
let readTask
let searchTimer
let searchAll = false

const record = computed(() => records.value.find(item => item.id === selectedId.value) || selectedRecord.value)
const visible = computed(() => {
  const key = query.value.trim().toLowerCase()
  return records.value.filter(item => item.question.toLowerCase().includes(key))
})
const rendered = computed(() => visible.value.slice(0, renderLimit.value))

watch(() => [props.session.owner, props.session.token, props.course.id], () => {
  closeRecord()
  records.value = []
  query.value = ''
  void loadRecords()
}, { immediate: true })
watch(() => [props.active, props.revision], ([active], [wasActive]) => {
  if (!active) {
    cancelRead()
    clearCheck()
    return
  }
  void loadRecords()
  if (!wasActive) void checkRecord()
})
watch(query, value => {
  renderLimit.value = pageSize
  clearTimeout(searchTimer)
  searchAll = false
  if (value.trim()) searchTimer = setTimeout(() => {
    searchAll = true
    void loadNext()
  }, 250)
})
onBeforeUnmount(() => { checkSequence++; cancelRead(); clearTimeout(searchTimer) })

function cancelRead() {
  loadSequence++
  readTask?.abort?.()
  readTask = null
  loading.value = false
}

function loadRecords() {
  cancelRead()
  if (!props.active) return
  records.value = []
  nextPage = 1
  hasMore.value = true
  renderLimit.value = pageSize
  void loadNext()
}

function retryRecords() {
  if (hasMore.value) void loadNext()
  else loadRecords()
}

function showMore() {
  if (rendered.value.length < visible.value.length) renderLimit.value += pageSize
  else if (!loading.value && hasMore.value) {
    renderLimit.value = Math.max(renderLimit.value, visible.value.length + pageSize)
    void loadNext()
  }
}

async function loadNext() {
  if (!props.active || loading.value || !hasMore.value) return
  const sequence = loadSequence
  const page = nextPage
  loading.value = true
  loadError.value = ''
  try {
    const result = await listQuestionPage(props.session, props.course.id, page, pageSize, task => { readTask = task })
    if (sequence !== loadSequence) return
    const byId = new Map(records.value.map(item => [item.id, item]))
    for (const item of result.items) byId.set(item.id, item)
    records.value = [...byId.values()]
    nextPage = page + 1
    hasMore.value = page * pageSize < result.total && result.items.length > 0
  }
  catch (error) {
    if (sequence !== loadSequence) return
    if ([401, 403, 404].includes(error.code)) {
      records.value = []
      hasMore.value = false
      closeRecord()
    }
    loadError.value = error.message
  } finally {
    if (sequence === loadSequence) {
      loading.value = false
      readTask = null
    }
  }
  if (sequence === loadSequence && searchAll && query.value.trim() && hasMore.value && !loadError.value) void loadNext()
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
  selectedRecord.value = null
  clearCheck()
}

function back() {
  if (!selectedId.value) return false
  closeRecord()
  return true
}

defineExpose({ back })

function openRecord(item) {
  clearCheck()
  selectedId.value = item.id
  selectedRecord.value = item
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
    const [course, answer] = await Promise.all([
      studyCourse(active, props.course.id), questionDetail(active, props.course.id, item)
    ])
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
    selectedRecord.value = { ...item, feedback }
    records.value = records.value.map(record => record.id === item.id ? { ...record, feedback } : record)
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
