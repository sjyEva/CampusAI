<template>
  <view v-if="expanded" class="assistant-backdrop" aria-hidden="true" @tap.stop="closeChat" />
  <button v-if="!expanded" class="study-btn is-primary study-launcher" @tap="openChat">
    <text class="dots">···</text>课程问答
  </button>
  <view v-else class="study-assistant course-chat" :class="{ 'memory-open': memoryOpen }">
    <view class="assistant-head">
      <button v-if="historyOpen || memoryOpen" class="study-text-btn study-back" :aria-label="backLabel" @tap="back">
        <view class="study-back-icon" />
      </button>
      <text class="study-subtitle">{{ memoryOpen ? '学习记忆' : '课程问答' }}</text>
      <text v-if="session.mode !== 'live'" class="study-tag">演示数据</text>
      <button v-if="!memoryOpen && !historyOpen && chat.turns.length" class="study-text-btn assistant-close"
        :disabled="chat.pending || memory.busy" @tap="newChat">新对话</button>
      <button v-if="canManage && !memoryOpen" class="study-text-btn assistant-close" aria-label="管理学习记忆" @tap="openMemory">记忆</button>
      <button v-if="!historyOpen && !memoryOpen" class="study-text-btn assistant-close" aria-label="查看本课程问答历史" @tap="toggleHistory">历史</button>
      <button class="study-text-btn assistant-close" :aria-label="memoryOpen ? '收起学习记忆' : '收起课程问答'" @tap="closeChat">收起</button>
    </view>
    <view class="study-caption context">{{ context || course.name }}</view>
    <CourseMemory v-if="memoryOpen && canManage" ref="memoryPanel" />
    <CourseQuestionHistory v-else-if="historyOpen" ref="history" :course="course" :session="session" :active="active"
      :memory-enabled="!!memory.data?.enabled && !memory.busy" @extract="extract"
      :revision="chat.turns.length" :study-tools="studyTools" @feedback="rememberFeedback" @follow="follow" @notes="notes" />
    <template v-else>
      <scroll-view class="conversation" scroll-y :scroll-into-view="anchor" scroll-with-animation>
        <view v-if="!chat.turns.length && overview.length" class="memory-summary">
          <view class="memory-head">
            <text class="memory-title">已确认记忆 · {{ memory.data.items.length }} 条</text>
            <button class="study-text-btn memory-detail" @tap="openMemory">查看全部与修改 ›</button>
          </view>
          <view v-for="line in overview" :key="line" class="memory-row">{{ line }}</view>
        </view>
        <view v-else-if="!chat.turns.length" class="study-note">
          {{ memory.busy ? '正在读取本课学习记忆…' : '可以就本课程的资料提问。' }}
        </view>
        <button v-if="visibleTurns.length < chat.turns.length" class="study-text-btn" @tap="turnLimit += pageSize">查看更早对话</button>
        <view v-for="turn in visibleTurns" :id="'chat-turn-' + turn.id" :key="turn.id" class="turn">
          <view class="question study-text">{{ turn.question }}</view>
          <view class="answer study-text">
            <view class="study-caption">{{ turn.preference ? '讲解偏好 · 仅自己可见' : pendingSummary(turn) ? '已整理出学习信息' : answerStatusLabel(turn) }}</view>
            <template v-if="turn.validated">
              <view v-if="turn.preference && !pendingPreference(turn)" class="answer-body">
                {{ savedPreference(turn) ? '已记住你的讲解偏好，下次提问时会使用。' : '这条建议未保存。' }}
              </view>
              <view v-else-if="pendingSummary(turn)" class="answer-body">
                {{ pendingSummary(turn) }}。确认后，下次对话和复习计划就可以使用。
              </view>
              <view v-else class="answer-body">{{ turn.answer }}</view>
              <view v-if="pendingPreference(turn)" class="study-actions preference-actions">
                <button class="study-btn is-primary" :disabled="memory.busy || chat.pending" @tap="memory.confirm(turn.preference)">确认记住</button>
                <button class="study-text-btn" :disabled="memory.busy || chat.pending" @tap="memory.dismiss(turn.preference)">忽略</button>
              </view>
              <button v-else-if="turn.status === 'personal_memory'" class="study-text-btn memory-detail" @tap="openMemory">查看或修改记忆 ›</button>
              <view v-for="source in turn.sources" :key="source.chunkId" class="source">
                <view class="source-name">{{ source.filename }}</view>
                <view class="study-caption">{{ sourceLocation(source) }}</view>
                <view class="study-actions">
                  <button class="study-text-btn source-action" @tap="inspect(turn, source, false)">{{ selected?.key === turn.id + source.chunkId ? '收起片段' : '查看片段' }}</button>
                  <button class="study-text-btn source-action" @tap="inspect(turn, source, true)">打开原资料</button>
                </view>
                <view v-if="selected?.key === turn.id + source.chunkId" class="excerpt study-text">{{ selected.text }}</view>
              </view>
            </template>
            <view v-else class="study-note">在问答历史中重新核对资料后可查看回答。</view>
            <view v-if="studyTools && turn.historyId && turn.validated && turn.sources.length" class="study-actions">
              <button class="study-text-btn" :disabled="chat.pending" @tap="follow({ id: turn.historyId, question: turn.question })">接着追问</button>
              <button class="study-text-btn" @tap="notes({ id: turn.historyId, question: turn.question })">整理成笔记</button>
            </view>
            <QuestionFeedback v-if="turn.historyId && turn.validated" :value="turn.feedback"
              :demo="session.mode === 'demo'" :pending="turn.savingFeedback" @change="vote(turn, $event)" />
            <view v-else-if="session.mode === 'live' && turn.validated && !turn.historyId && turn.status !== 'personal_memory'" class="study-note">
              当前后端未保存这条问答记录。
            </view>
          </view>
        </view>
        <view v-if="chat.pending" class="study-note">正在查找资料…</view>
        <view v-if="chat.error" class="study-error">{{ chat.error }}</view>
        <view id="conversation-bottom" class="anchor" />
      </scroll-view>
      <view v-if="!chat.turns.length && !chat.pending && examples.length" class="study-actions examples">
        <button v-for="question in examples" :key="question" class="study-btn example" @tap="send(question)">{{ question }}</button>
      </view>
      <view v-if="parent" class="study-actions">
        <text class="study-caption context">追问 · {{ parent.question.slice(0, 14) }}</text>
        <button class="study-text-btn" :disabled="chat.pending" @tap="parent = null">取消追问</button>
      </view>
      <button v-if="memory.suggestions.length && !temporary && !onlyInlineSuggestion" class="memory-inbox" @tap="openMemory">
        <text>{{ memory.suggestions.length }} 条记忆建议待确认   ›</text>
        <text class="memory-preview">{{ proposalSummary }}</text>
      </button>
      <button v-if="canManage && memory.error && !temporary" class="study-text-btn memory-error" @tap="openMemory">
        {{ memory.error }} · 查看记忆
      </button>
      <view v-if="memory.data?.enabled" class="memory-line">
        <text>{{ temporary ? '不使用或提取记忆，仍保留问答' : memory.extracting ? '正在整理记忆建议…' : memoryCaption }}</text>
        <button class="memory-choice" :aria-pressed="temporary" :disabled="chat.pending" @tap="temporary = !temporary">
          {{ temporary ? '取消' : '本次不记' }}
        </button>
      </view>
      <view class="composer">
        <!-- #ifdef H5 -->
        <textarea :key="chat.turns.length" confirm-type="return" v-model="chat.draft" class="study-field question-input" maxlength="500" placeholder="输入课程问题"
          aria-label="课程问题" :disabled="chat.pending" v-chat-enter />
        <!-- #endif -->
        <!-- #ifndef H5 -->
        <input v-model="chat.draft" class="study-field question-input" maxlength="500" placeholder="输入课程问题"
          aria-label="课程问题" confirm-type="send" :disabled="chat.pending" @confirm="send(chat.draft)" />
        <!-- #endif -->
        <button class="study-btn is-primary send" :disabled="chat.pending || memory.busy || !chat.draft.trim()" @tap="send(chat.draft)">发送</button>
      </view>
    </template>
  </view>
</template>

<script>
import { reactive } from 'vue'

const conversations = new Map()

function historyFor(session, course) {
  const key = JSON.stringify([session.token, session.owner, course.id])
  if (!conversations.has(key)) conversations.set(key, reactive({ turns: [], draft: '', pending: false, error: '', retry: null }))
  return conversations.get(key)
}
</script>
<script setup>
import { computed, inject, nextTick, onBeforeUnmount, provide, ref, watch } from 'vue'
import CourseMemory from './CourseMemory.vue'
import { kinds, memoryKey, memoryOverview, useCourseMemory } from '../api/memory.js'
import CourseQuestionHistory from './CourseQuestionHistory.vue'
import QuestionFeedback from './QuestionFeedback.vue'
import { saveQuestion, saveQuestionFeedback } from '../api/learning.js'
import { answerStatusLabel, exampleQuestions, sourceLocation, studyAnswer, studyCapabilities, studySource } from '../api/study.js'
import { newRequestId } from '../utils/files.js'
import { readEntry, tell } from '../utils/study-ui.js'

const props = defineProps({
  session: { type: Object, required: true }, course: { type: Object, required: true },
  studyTools: Boolean, context: String, startView: String, active: { type: Boolean, default: true }, sourceEpoch: { type: Number, default: 0 }
})
const emit = defineEmits(['expanded', 'notes'])
const parent = ref(null)
// Review can open memory directly. Showing the shared drawer must not start a chat.
const chatOpen = ref(!!props.startView)
const historyOpen = ref(props.startView === 'history')
const memoryOpen = ref(false)
const expanded = computed(() => chatOpen.value || memoryOpen.value)
const backLabel = computed(() => {
  if (!chatOpen.value) return '返回智能复习'
  if (memoryOpen.value && historyOpen.value) return '返回问答历史'
  return '返回问答'
})
const memoryPanel = ref(null)
const temporary = ref(false)
const sharedMemory = inject(memoryKey, null)
const readerTools = ref(false)
// The standalone document reader has no review panel. Check capabilities only
// when the question drawer is actually opened there.
if (!sharedMemory) {
  watch([expanded, () => props.active, () => props.session.token, () => props.course.id], async (_, __, cleanup) => {
    readerTools.value = false
    if (!expanded.value || !props.active || props.session.mode !== 'live') return
    let current = true
    cleanup(() => { current = false })
    const caps = await studyCapabilities(props.session, props.course.id).catch(() => null)
    if (current) readerTools.value = !!caps?.studyTools
  }, { immediate: true })
}
const canManage = computed(() => props.active && (sharedMemory ? props.studyTools : readerTools.value))
const memory = sharedMemory || useCourseMemory(() => props.session, () => props.course, () => canManage.value)
provide(memoryKey, memory)
const overview = computed(() => temporary.value ? [] : memoryOverview(memory.data))
const memoryCaption = computed(() => {
  const count = memory.data?.items.length || 0
  return count ? '已读取 ' + count + ' 条记忆 · 新建议需确认' : '已开启记忆 · 确认后保存'
})
function pendingSummary(turn) {
  if (turn.status !== 'no_evidence' || !turn.validated || !turn.historyId || /[？?]|为什么|如何|请问|怎么/.test(turn.question)) return ''
  const suggestions = memory.suggestions.filter(row => row.questionId === turn.historyId)
  return suggestions.length ? '可记住' + [...new Set(suggestions.map(row => kinds.find(k => k.id === row.kind)?.label))].join('、') : ''
}
const proposalSummary = computed(() => memory.suggestions.slice(0, 3).map(row => {
  if (row.kind === 'minutes') return '每天 ' + row.text + ' 分钟'
  return kinds.find(k => k.id === row.kind)?.label + ' · ' + row.text
}).join('　'))
watch([() => props.session.token, () => props.session.owner, () => props.course.id, canManage], () => {
  memoryOpen.value = temporary.value = false
})
const history = ref(null)
const chat = computed(() => historyFor(props.session, props.course))
function pendingPreference(turn) {
  return !!turn?.preference && memory.suggestions.includes(turn.preference)
}
function savedPreference(turn) {
  return !!turn.preference && memory.data?.items.some(row => row.kind === 'preference' && row.text === turn.question)
}
const onlyInlineSuggestion = computed(() => memory.suggestions.length === 1 &&
  pendingPreference(chat.value.turns[chat.value.turns.length - 1]))
// A private reply is not part of the teacher-visible question history.
// Keep the confirmation visible only while the same preference is still present.
watch([() => memory.data?.revision, () => memory.data?.enabled, () => props.active], () => {
  const turns = chat.value.turns
  if (turns.some(turn => turn.status === 'personal_memory')) {
    chat.value.turns = turns.filter(turn => turn.status !== 'personal_memory' ||
      (props.active && memory.data?.enabled && (pendingPreference(turn) || savedPreference(turn))))
  }
})
const pageSize = 20
const turnLimit = ref(pageSize)
const visibleTurns = computed(() => chat.value.turns.slice(-turnLimit.value))
const examples = computed(() => exampleQuestions(props.session, props.course))
const anchor = ref('')
const selected = ref(null)
let inspection = null
watch(() => [chat.value.turns.length, chat.value.pending], () => {
  if (expanded.value && !historyOpen.value && !memoryOpen.value) void scrollDown()
})
watch(expanded, value => emit('expanded', value), { immediate: true })
watch(() => props.active, value => { if (!value) inspection = null })
watch(() => [props.session.token, props.course.id, props.studyTools, props.active, props.sourceEpoch], () => {
  parent.value = null
})
watch(() => props.sourceEpoch, () => {
  selected.value = null
  inspection = null
  if (props.session.mode === 'live') {
    chat.value.turns.forEach(turn => { turn.validated = false })
  }
})
onBeforeUnmount(() => { inspection = null })

async function scrollDown() {
  anchor.value = ''
  await nextTick()
  // A long cited answer should open at the question, not at its last footnote.
  const latest = chat.value.turns[chat.value.turns.length - 1]
  if (!latest && !chat.value.pending) return
  anchor.value = latest && !chat.value.pending && !chat.value.error ? 'chat-turn-' + latest.id : 'conversation-bottom'
}

function openChat() {
  chatOpen.value = true
  if (canManage.value && !memory.busy) void memory.run('read')
  void scrollDown()
}

function newChat() {
  const state = chat.value
  if (state.pending || memory.busy) return
  state.turns = []
  state.retry = null
  state.error = ''
  parent.value = selected.value = inspection = null
  temporary.value = false
  turnLimit.value = pageSize
  if (canManage.value) void memory.run('read')
}

// #ifdef H5
// Capture the native event before uni-app normalizes keyboard modifiers.
const vChatEnter = {
  mounted(el) { el.addEventListener('keydown', submitOnEnter, true) },
  unmounted(el) { el.removeEventListener('keydown', submitOnEnter, true) }
}
function submitOnEnter(event) {
  if (event.key !== 'Enter' || event.shiftKey || event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  if (!event.repeat && !chat.value.pending && !memory.busy && chat.value.draft.trim()) send(chat.value.draft)
}
// #endif

function closeChat() {
  inspection = null
  chatOpen.value = false
  memoryOpen.value = false
  historyOpen.value = false
  turnLimit.value = pageSize
}

function openMemory() {
  if (!canManage.value) return
  memoryOpen.value = true
}

async function extract(questionId) {
  if (!memory.data?.enabled || memory.busy) return
  const ok = await memory.run('extract', { questionId })
  if (!canManage.value || !expanded.value) return
  if (!ok) tell(memory.error || '请重试')
  else if (!memory.suggestions.some(item => item.questionId === questionId)) tell('这条提问中没有新的记忆建议')
  else openMemory()
}

function follow(item) {
  if (!props.active || !props.studyTools || chat.value.pending) return
  parent.value = item
  historyOpen.value = false
  void scrollDown()
}

function notes(item) {
  if (!props.active || !props.studyTools) return
  closeChat()
  emit('notes', item)
}

function toggleHistory() {
  inspection = null
  historyOpen.value = !historyOpen.value
  if (!historyOpen.value) void scrollDown()
}

function back() {
  if (!expanded.value) return false
  if (memoryOpen.value) {
    if (!memoryPanel.value?.back()) memoryOpen.value = false
    return true
  }
  if (historyOpen.value) {
    if (!history.value?.back()) toggleHistory()
  } else closeChat()
  return true
}

defineExpose({ back, openMemory })

function rememberFeedback(id, feedback) {
  const turn = chat.value.turns.find(item => item.historyId === id)
  if (turn) turn.feedback = feedback
}

async function vote(turn, feedback) {
  if (turn.feedback === feedback || turn.savingFeedback) return
  turn.savingFeedback = true
  try { turn.feedback = await saveQuestionFeedback(props.session, props.course.id, turn.historyId, feedback) }
  catch (error) { tell(error) }
  finally { turn.savingFeedback = false }
}

async function send(value) {
  const question = value.trim()
  const state = chat.value
  if (!question || state.pending || memory.busy) return
  state.pending = true
  state.error = ''
  const { session, course, sourceEpoch } = props
  const parentQuestionId = parent.value?.id
  const snapshot = memory.data
  const useMemory = !!snapshot?.enabled && !temporary.value
  if (session.mode === 'live' && (state.retry?.question !== question || state.retry?.parentQuestionId !== parentQuestionId ||
      state.retry?.useMemory !== useMemory)) {
    state.retry = { question, parentQuestionId, useMemory, id: newRequestId() }
  }
  try {
    const result = await studyAnswer(session, course, question, state.retry?.id, parentQuestionId, useMemory)
    if (result.status === 'personal_memory' && (!useMemory || !props.active || state !== chat.value ||
        !memory.data?.enabled || memory.data.revision !== snapshot.revision)) {
      state.retry = null
      state.error = '学习记忆已更新，请重新提问。'
      return
    }
    const turn = {
      id: state.retry?.id || newRequestId(), question, ...result, historyId: result.questionId,
      validated: props.sourceEpoch === sourceEpoch, feedback: '', savingFeedback: false
    }
    const preference = result.status === 'personal_memory' &&
      (result.reason === 'preference_suggestion' || result.reason === 'preference_saved')
    if (preference && result.reason === 'preference_suggestion') {
      turn.preference = memory.offerPreference(question, turn.id)
    }
    if (session.mode === 'demo') {
      try { turn.historyId = saveQuestion(session, course, question, result).id }
      catch (error) { state.error = error.message }
    }
    state.turns.push(turn)
    if (state === chat.value) {
      if (!preference) parent.value = null
      temporary.value = false
      if (useMemory && result.questionId && snapshot.revision === memory.data?.revision &&
          memory.data?.enabled && !memory.busy && props.active) {
        void memory.run('extract', { questionId: result.questionId })
      }
    }
    state.retry = null
    if (state.draft.trim() === question) state.draft = ''
  } catch (error) {
    if (!error.retryable) state.retry = null
    state.error = error.message
  } finally {
    state.pending = false
  }
}

async function inspect(turn, source, openFile) {
  const key = turn.id + source.chunkId
  if (!openFile && selected.value?.key === key) {
    selected.value = null
    return
  }
  if (inspection) return
  const request = {}
  inspection = request
  try {
    const fresh = await studySource(props.session, props.course, source.chunkId, source)
    if (inspection !== request) return
    if (openFile) {
      readEntry({
        origin: props.session.mode, id: fresh.materialId, courseId: fresh.courseId, version: fresh.version
      }, fresh.chunkId)
    } else selected.value = { key, text: fresh.text }
  } catch (error) {
    if (inspection !== request) return
    if (selected.value?.key === key) selected.value = null
    tell(error)
  } finally {
    if (inspection === request) inspection = null
  }
}
</script>

<style scoped>
.study-assistant { height: 68vh; max-height: 590px; }
/* #ifdef H5 */
@media (min-width: 760px) {
  .study-assistant.course-chat {
    max-width: 680px !important;
    margin-left: auto !important;
    margin-right: auto !important;
    padding: 16px 20px;
    height: 78vh;
    max-height: 720px;
    background-color: #faf9f6 !important;
  }
  .course-chat .memory-row, .course-chat .answer-body { font-size: 15px; line-height: 1.65; }
}
/* #endif */
.study-assistant .assistant-close { flex: none; font-size: 13px; padding: 3px 5px; }
.memory-summary { display: flex; flex-direction: column; gap: 4px; padding: 5px 12px 11px; margin: 6px 0; background: var(--campus-warm); border-radius: 10px; }
.memory-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 0 6px; }
.memory-head .memory-detail { padding: 0; min-height: 36px; }
.memory-title { font-size: 14px; font-weight: 650; }
.memory-row, .memory-preview { display: block; white-space: nowrap; text-overflow: ellipsis; overflow: hidden; font-size: 13px; line-height: 1.55; }
.memory-detail { align-self: flex-start; margin: 0; font-size: 13px; color: #635124; }
.preference-actions { margin-top: 8px; }
.preference-actions button { margin: 0; font-size: 13px; }
.memory-error { text-align: left; font-size: 12px; color: #933c29; }
.answer-body { white-space: pre-line; overflow-wrap: anywhere; }
.study-assistant.memory-open { height: 78vh; max-height: 660px; }
.memory-line, .memory-inbox { flex: none; font-size: 12px; color: #535d68; }
.memory-line { display: flex; align-items: center; justify-content: space-between; gap: 7px; line-height: 1.55; }
.memory-inbox, .memory-choice { margin: 0; padding: 6px 8px; line-height: 1.65; border: 0; font-size: 13px; }
.memory-choice { flex: none; background: transparent; color: #292622; }
.memory-inbox { text-align: left; background: #f3f0e7; color: #5f4920; }
.memory-choice::after, .memory-inbox::after { border: 0; }
</style>
