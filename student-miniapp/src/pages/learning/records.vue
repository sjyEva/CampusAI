<template>
  <StudyHeader back title="练习记录" :mode="session?.mode" :show-profile="false" :before-back="backWithinRecords"
    :fallback="courseId ? '/pages/courses/detail?id=' + encodeURIComponent(courseId) + '&tab=practice' : undefined" />
  <view class="study-page learning-page">
    <view v-if="!courseId" class="study-note">请从课程内打开记录。</view>
    <view v-if="courseId && loading && !session" class="study-note">正在读取练习记录…</view>
    <view v-if="loadError" class="study-section">
      <view class="study-error" role="alert">{{ loadError }}</view>
      <button class="study-btn" :disabled="loading" @tap="load">重新读取</button>
    </view>
    <template v-if="session">
      <view class="study-section learning-head record-context">
        <text class="study-subtitle record-course">{{ courseName }}</text>
        <text v-if="session.mode === 'demo'" class="study-tag">模拟练习记录</text>
      </view>
      <view v-if="selected" class="study-section study-stack">
        <button class="study-text-btn study-back record-back" aria-label="返回记录列表" @tap="selected = null">
          <view class="study-back-icon" />
        </button>
        <template v-if="attempt">
          <view class="study-small">{{ selected.chapterTitle || attempt.chapterTitle }} · {{ localDate(attempt.createdAt) }}</view>
          <PracticeReview :attempt="attempt" :question-id="selected.questionId" />
          <button class="study-btn record-back" @tap="openPractice(attempt)">回课程练习</button>
        </template>
        <view v-else class="study-note">这条记录已不可用。</view>
      </view>
      <template v-else>
        <view class="study-tabs" aria-label="练习记录分类">
          <button v-for="item in practiceRecordTabs" :key="item.id" class="study-tab" :class="{ active: tab === item.id }"
            :aria-pressed="tab === item.id" @tap="changeTab(item.id)">{{ item.name }}</button>
        </view>
        <view class="study-section study-stack">
          <view v-if="tab === 'wrong'" class="study-small">
            这里按每道题最近一次提交显示课后错题。请回到课后练习重做订正。
            <button v-if="studyTools" class="study-text-btn" @tap="openQuizBook">智能复习 · 精练本机自测错题 ›</button>
          </view>
          <StudySelect ref="chapterSelect" class="record-chapter-filter" label="章节" :options="chapterOptions"
            label-key="title" :value="chapterIndex" :disabled="chapterOptions.length < 2" @change="selectChapter" />
          <input v-model="query" class="study-field record-search" type="text" confirm-type="search"
            aria-label="搜索练习记录" placeholder="搜索章节或题目" />
          <text class="study-small" v-if="ready[tab]">{{ visible.length }} 条记录</text>
          <view v-if="!ready[tab] && (loading || rowPending[tab])" class="study-note">正在读取记录…</view>
          <view v-else-if="ready[tab] && !visible.length" class="study-note">
            {{ query.trim() || chapterIndex ? '没有匹配的记录' : emptyNotes[tab] }}
          </view>
          <button v-for="row in rendered" :key="row.key" class="learning-item" @tap="openRecord(row)">
            <view class="learning-item-copy">
              <view class="study-subtitle">{{ row.title }}</view>
              <view class="study-small">{{ row.summary }}</view>
            </view>
            <view class="study-arrow" />
          </button>
          <button v-if="rendered.length < visible.length" class="study-text-btn" @tap="showMore">加载更多</button>
        </view>
      </template>
    </template>
  </view>
</template>

<script setup>
import { computed, ref, shallowRef, watch } from 'vue'
import { onHide, onLoad, onReachBottom, onShow, onUnload } from '@dcloudio/uni-app'
import { listAttempts, listWrongQuestions, practiceChapterOptions, practiceRecordMatchesChapter } from '../../api/learning.js'
import { studentSession } from '../../api/session.js'
import { studyCapabilities, studyChapters, studyCourse } from '../../api/study.js'
import { localDate } from '../../api/workspace.js'
import { getToken } from '../../utils/auth.js'
import PracticeReview from '../../components/PracticeReview.vue'
import StudyHeader from '../../components/StudyHeader.vue'
import StudySelect from '../../components/StudySelect.vue'
import { navigate, practiceRecordTabs, returnToCoursePractice } from '../../utils/study-ui.js'

const emptyNotes = {
  practice: '本课程暂无作答记录。完成一次课后练习后会显示。',
  wrong: '本课程暂无课后练习错题。答对后会从这里移除。'
}
const session = shallowRef(null)
const studyTools = ref(false)
const tab = ref('practice')
const courseId = ref('')
const query = ref('')
const attempts = shallowRef([])
const wrong = shallowRef([])
const chapters = shallowRef([])
const courseName = ref('')
const selectedChapter = ref(null)
const selected = ref(null)
const chapterSelect = ref(null)
const loading = ref(false)
const loadError = ref('')
const ready = ref({ practice: false, wrong: false })
const rowPending = ref({ practice: false, wrong: false })
const pageSize = 20
const renderLimit = ref(pageSize)
let loadSequence = 0

const attempt = computed(() => selected.value ? (
  attempts.value.find(item => item.id === selected.value.id) ||
  wrong.value.find(item => item.attempt.id === selected.value.id)?.attempt
) : null)
const chapterOptions = computed(() => {
  const history = new Map(attempts.value.map(item => [item.id, item]))
  for (const row of wrong.value) history.set(row.attempt.id, row.attempt)
  return practiceChapterOptions(chapters.value, [...history.values()])
})
const chapterIndex = computed(() => {
  const current = selectedChapter.value
  if (!current) return 0
  return Math.max(0, chapterOptions.value.findIndex((chapter, index) => index > 0 &&
    (current.id != null ? chapter.id != null && String(chapter.id) === String(current.id) : chapter.title === current.title)))
})
const chapterFilter = computed(() => chapterIndex.value ? chapterOptions.value[chapterIndex.value] : null)
const visible = computed(() => {
  const key = query.value.trim().toLowerCase()
  const scope = chapterFilter.value
  let rows
  if (tab.value === 'practice') {
    rows = attempts.value.filter(item => practiceRecordMatchesChapter(item, scope)).map(item => ({
      id: item.id, key: item.id, title: item.chapterTitle,
      summary: [localDate(item.createdAt), item.score + ' 分'].join(' · ')
    }))
  } else {
    const options = chapterOptions.value.slice(1)
    rows = wrong.value.filter(({ attempt, item }) => practiceRecordMatchesChapter(attempt, scope, item))
      .map(({ key, attempt, item }) => {
        const chapter = scope || options.find(option => practiceRecordMatchesChapter(attempt, option, item))
        const chapterTitle = chapter?.title || attempt.chapterTitle
        return {
          id: attempt.id, key, questionId: item.id, title: item.prompt, chapterTitle,
          summary: [chapterTitle, localDate(attempt.createdAt)].join(' · ')
        }
      })
  }
  return key ? rows.filter(row => (row.title + ' ' + row.summary).toLowerCase().includes(key)) : rows
})
const rendered = computed(() => visible.value.slice(0, renderLimit.value))
watch([query, selectedChapter, tab], () => { renderLimit.value = pageSize })

function showMore() {
  if (!selected.value && renderLimit.value < visible.value.length) renderLimit.value += pageSize
}

onLoad(options => {
  const id = String(options?.courseId ?? '')
  if (!/^[1-9]\d*$/.test(id)) return
  if (options?.tab === 'questions') {
    uni.redirectTo({ url: '/pages/courses/detail?id=' + id + '&ask=history' })
    return
  }
  courseId.value = id
  if (options?.tab === 'wrong') tab.value = 'wrong'
})
onShow(load)
onReachBottom(showMore)
onHide(cancelLoad)
onUnload(cancelLoad)

function cancelLoad() {
  loadSequence++
  loading.value = false
  rowPending.value = { practice: false, wrong: false }
}

async function load() {
  if (!courseId.value || loading.value) return
  const sequence = ++loadSequence
  loading.value = true
  studyTools.value = false
  loadError.value = ''
  ready.value = { practice: false, wrong: false }
  rowPending.value = { practice: false, wrong: false }
  try {
    const active = await studentSession()
    if (sequence !== loadSequence) return
    if (session.value?.owner !== active.owner || session.value?.token !== active.token) {
      session.value = null
      selected.value = null
      selectedChapter.value = null
      chapters.value = []
      attempts.value = []
      wrong.value = []
      ready.value = { practice: false, wrong: false }
      query.value = ''
    }
    const target = { id: courseId.value }
    const courseRequest = studyCourse(active, target.id)
    void loadChapters(active, target, sequence)
    const firstKind = tab.value
    // The active category gets the first request; the other is loaded when selected.
    const rowRequest = loadRows(active, target.id, sequence, firstKind)
    const course = await courseRequest
    if (sequence !== loadSequence) return
    courseName.value = course.name
    session.value = active
    await rowRequest
  } catch (error) {
    if (sequence === loadSequence) {
      loadSequence++
      loading.value = false
      if ([401, 403, 404].includes(error.code) || (session.value?.mode === 'live' && getToken() !== session.value.token)) {
        session.value = null
        attempts.value = []
        wrong.value = []
        ready.value = { practice: false, wrong: false }
      }
      loadError.value = error.message
    }
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}

async function loadRows(active, course, sequence, kind) {
  if (rowPending.value[kind] || ready.value[kind]) return
  rowPending.value[kind] = true
  if (kind === 'wrong' && active.mode === 'demo') studyTools.value = true
  if (kind === 'wrong' && active.mode === 'live') {
    studyCapabilities(active, course).then(caps => {
      if (sequence === loadSequence && getToken() === active.token) studyTools.value = caps.studyTools
    }).catch(() => { /* The formal exercise records remain available without study tools. */ })
  }
  try {
    const result = await (kind === 'practice' ? listAttempts(active, course) : listWrongQuestions(active, course))
    if (sequence !== loadSequence || (active.mode === 'live' && getToken() !== active.token)) return
    if (kind === 'practice') attempts.value = result
    else wrong.value = result
    ready.value[kind] = true
  } catch (failure) {
    if (sequence !== loadSequence) return
    if ([401, 403, 404].includes(failure.code) || (active.mode === 'live' && getToken() !== active.token)) {
      session.value = null
      attempts.value = []
      wrong.value = []
      ready.value = { practice: false, wrong: false }
      loadSequence++
      loading.value = false
      rowPending.value = { practice: false, wrong: false }
    }
    loadError.value = failure.message
  } finally {
    if (sequence === loadSequence) rowPending.value[kind] = false
  }
}

async function loadChapters(active, course, sequence) {
  try {
    const result = await studyChapters(active, course)
    if (sequence === loadSequence) chapters.value = result
  } catch {
    // Saved practice records also provide chapter options when the catalogue is unavailable.
  }
}

function selectChapter(event) {
  const index = Number(event.detail.value)
  selectedChapter.value = index > 0 ? event.option || null : null
}

function changeTab(value) {
  tab.value = value
  query.value = ''
  if (session.value) void loadRows(session.value, courseId.value, loadSequence, value)
}

function openRecord(row) {
  selected.value = { id: row.id, questionId: row.questionId, chapterTitle: row.chapterTitle }
}

function openPractice(item) {
  returnToCoursePractice(item.courseId)
}

function openQuizBook() {
  if (studyTools.value && session.value &&
      (session.value.mode === 'demo' ? !getToken() : session.value.token === getToken())) {
    navigate('/pages/courses/detail?id=' + encodeURIComponent(courseId.value) + '&tab=review&book=quiz')
  }
}

function backWithinRecords() {
  if (chapterSelect.value?.isOpen()) { chapterSelect.value.close(); return true }
  if (!selected.value) return false
  selected.value = null
  return true
}
</script>
