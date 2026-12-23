<template>
  <view v-if="active" class="learning-card detail-module study-stack review-panel">
    <view v-if="memory" class="memory-summary">
      <view class="memory-top">
        <text class="review-title">{{ memory.data?.enabled ? '复习建议' : '学习记忆' }}</text>
        <button class="review-refresh" @tap="$emit('memory')">
          {{ memory.data?.enabled ? '管理记忆 ›' : memory.busy ? '正在读取…' : '记忆设置 ›' }}
        </button>
      </view>
      <view v-if="memory.error" class="study-error" role="alert">{{ memory.error }}</view>
      <template v-if="memory.data?.enabled">
        <view v-for="(reason, i) in memory.data.recommendations" :key="i" class="review-copy">{{ reason }}</view>
        <view v-if="!memory.data.recommendations.length" class="review-hint">添加目标或记录自测结果后，可在这里查看复习建议。</view>
        <button v-if="memory.suggestions.length" class="review-refresh" @tap="$emit('memory')">
          {{ memory.suggestions.length }} 条记忆建议待确认   ›
        </button>
      </template>
      <view v-else-if="memory.data" class="review-hint">开启后，助手能根据你的目标、时间和难点安排复习。</view>
    </view>
    <view class="review-modes" aria-label="复习方式">
      <button v-for="tool in tools" :key="tool.id" class="review-mode"
        :class="{ chosen: mode === tool.id }" :aria-pressed="mode === tool.id"
        @tap="choose(tool.id)">{{ tool.name }}</button>
    </view>
    <view class="review-hint">{{ tool.hint }}</view>
    <template v-if="mode === 'plan'">
      <view v-if="memory?.data?.enabled" class="review-hint">
        {{ planHint }}本次调整不会修改已保存的记忆。
      </view>
      <view class="time-budget">
        <view>天数 · 1–14
          <input v-model="days" aria-label="复习天数" class="study-field" type="number" maxlength="2" @input="reset" />
        </view>
        <view>每天分钟数 · 10–240
          <input v-model="minutes" aria-label="每日分钟数" class="study-field" type="number" maxlength="3" @input="reset" />
        </view>
      </view>
      <input v-model="goal" class="study-field" maxlength="100" placeholder="复习目标（选填）" aria-label="复习目标" @input="reset" />
    </template>
    <template v-else-if="mode === 'mistakes'">
      <StudySelect v-if="mistakes.length" ref="mistakeSelect" label="错题" label-key="prompt"
        :options="mistakes" :value="mistakeIndex" @change="pickMistake" />
      <button v-if="mistakes.length && !pending" class="review-refresh" @tap="loadMistakes">刷新错题列表</button>
    </template>
    <view v-else-if="question" class="linked-question">
      <view class="study-subtitle">{{ question.question }}</view>
      <button class="study-text-btn" @tap="fromMaterials">改用课程资料</button>
    </view>
    <template v-else>
      <StudySelect v-if="chapters.length > 1" ref="chapterSelect" label="章节" :options="chapters"
        label-key="title" :value="chapterIndex" @change="pickChapter" />
      <StudySelect ref="materialSelect" label="资料" :options="materialOptions" label-key="name"
        :value="materialIndex" :disabled="materialsPending || !materials.length" @change="pickMaterial" />
      <view v-if="materialsPending" class="study-note">正在读取已发布资料…</view>
      <button v-else-if="materialsError" class="study-text-btn" @tap="$emit('retry')">读取资料失败，点击重试</button>
      <view v-else-if="!materials.length" class="study-note">所选范围暂无已发布资料</view>
    </template>
    <view v-if="pending" class="study-actions">
      <text class="study-note" role="status">正在{{ pending }}…</text>
      <button class="study-text-btn" @tap="reset">取消</button>
    </view>
    <button v-else class="study-btn is-primary" :disabled="blocked || saving || opening" @tap="run">
      {{ mode === 'mistakes' && !mistakes.length ? '读取错题' : tool.action }}
    </button>
    <view v-if="error" role="alert" class="study-error">{{ error }}</view>
    <view v-if="empty" class="study-note">{{ empty }}</view>
    <template v-if="result">
      <view v-if="result.status === 'generated' || result.status === 'extractive'" class="review-origin">
        <text class="origin-badge">{{ result.status === 'generated' ? 'AI 生成' : '资料摘录' }}</text>
        <text>{{ mode === 'quiz' && !submitted ? '提交后可核对出处' : '点击出处核对原文' }}</text>
      </view>
      <view v-if="result.partial" class="study-note">本次只覆盖部分资料，可缩小范围分次复习。</view>
      <template v-if="mode === 'outline' || mode === 'notes'">
        <view v-if="result.title" class="review-title">{{ result.title }}</view>
        <view v-for="(item, index) in cards" :key="index" class="review-row">
          <view v-if="item.group" class="review-chapter">{{ item.group }}</view>
          <view class="review-title">{{ index + 1 }}. {{ item.title }}</view>
          <view class="review-copy">{{ item.summary }}</view>
          <ReviewCitation :item="item" @open="openSource" />
        </view>
        <button v-if="mode === 'notes' && !saved" class="study-btn" :disabled="saving || opening" @tap="save">
          {{ saving ? '正在核对出处…' : '确认保存到本机笔记' }}
        </button>
        <button v-if="saved" class="study-btn" @tap="readEntry(saved)">已存入本机个人笔记 · 查看笔记 ›</button>
      </template>
      <template v-else-if="mode === 'quiz'">
        <view v-if="submitted" class="quiz-score" role="status">答对 {{ score }} / {{ result.questions.length }} 题</view>
        <view v-for="(q, index) in result.questions" :key="index" class="review-row">
          <view class="review-title">{{ index + 1 }}. {{ q.prompt }}</view>
          <template v-if="submitted">
            <view v-for="(option, n) in q.options" :key="n" class="quiz-option"
              :class="{ right: n === q.correct, wrong: picks[index] === n && n !== q.correct }">
              <text class="option-value">{{ letters[n] }}. {{ option }}</text>
              <text v-if="n === q.correct" class="verdict">{{ picks[index] === n ? '✓ 答对了' : '正确答案' }}</text>
              <text v-else-if="picks[index] === n" class="verdict">我的答案</text>
            </view>
            <view class="review-copy">{{ q.explanation }}</view>
            <ReviewCitation :item="q" @open="openSource" />
            <view v-if="memory?.data?.enabled" class="quiz-memory">
              <text v-if="recorded[index]" class="review-hint">已记入学习记忆</text>
              <button v-else class="review-refresh" :disabled="memory.busy || saving || opening" @tap="recordQuiz(index)">
                {{ picks[index] === q.correct ? '记录本题已答对' : '将本题记为难点' }}
              </button>
            </view>
          </template>
          <template v-else>
            <button v-for="(option, n) in q.options" :key="n" class="quiz-option"
              :class="{ chosen: picks[index] === n }" :aria-pressed="picks[index] === n"
              @tap="picks[index] = n">{{ letters[n] }}. {{ option }}</button>
          </template>
        </view>
        <button v-if="!submitted" class="study-btn is-primary" :disabled="score === null" @tap="submitted = true">提交自测，查看解析</button>
        <button v-else class="study-btn" :disabled="saving || opening" @tap="retryQuiz">重新作答</button>
      </template>
      <template v-else-if="mode === 'plan'">
        <view class="plan-overview">
          <view class="review-title">{{ result.days.length }} 天复习计划 · 每天 {{ minutes }} 分钟</view>
          <view class="review-copy">{{ result.advice }}</view>
        </view>
        <view v-for="day in result.days" :key="day.day" class="review-row">
          <text class="day-label">第 {{ day.day }} 天</text>
          <view v-for="(task, i) in day.tasks" :key="i" class="plan-task">
            <view class="task-header"><text class="review-title">{{ task.title }}</text><text class="task-time">{{ task.minutes }} 分钟</text></view>
            <view class="review-copy">{{ task.reason }}</view>
          </view>
        </view>
      </template>
      <view v-else class="review-row">
        <view class="review-title">{{ result.prompt }}</view>
        <view class="quiz-option wrong"><text class="verdict">我的答案</text><text class="option-value">{{ result.selected }}</text></view>
        <view class="quiz-option right"><text class="verdict">正确答案</text><text class="option-value">{{ result.correct }}</text></view>
        <view class="review-title reasoning">错题解析</view>
        <view class="review-copy">{{ result.analysis }}</view>
        <view v-if="result.status === 'no_evidence'" class="study-note">未找到匹配课件，保留题目原有解析。</view>
        <view v-if="result.suggestion" class="review-copy suggestion">{{ result.suggestion }}</view>
        <ReviewCitation :item="result" @open="openSource" />
      </view>
    </template>
  </view>
</template>

<script setup>
import { computed, inject, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { memoryKey, planDefaults, quizMemoryFields } from '../api/memory.js'
import StudySelect from './StudySelect.vue'
import ReviewCitation from './ReviewCitation.vue'
import { outlineRows, planOptions, requestReview, saveReviewNotes, scoreQuiz, verifyReviewSources } from '../api/review.js'
import { studySource } from '../api/study.js'
import { readEntry, tell } from '../utils/study-ui.js'

defineOptions({ options: { virtualHost: true } })
const props = defineProps({
  session: { type: Object, required: true }, course: { type: Object, required: true },
  chapters: { type: Array, required: true }, chapterIndex: Number,
  materials: { type: Array, required: true }, materialsPending: Boolean, materialsError: String,
  initialQuestion: Object, active: { type: Boolean, default: true }
})
const emit = defineEmits(['chapter', 'retry', 'saved', 'memory'])
const memory = inject(memoryKey, null)
const tools = [
  { id: 'outline', name: '提纲', action: '梳理知识点', hint: '从已发布资料提取复习要点，逐条核对出处。' },
  { id: 'notes', name: '笔记', action: '整理笔记', hint: '核对笔记草稿，确认后保存至课程资料中的个人笔记。' },
  { id: 'quiz', name: '自测', action: '生成自测题', hint: '完成后查看答案、解析与来源。本次自测不计入成绩。' },
  { id: 'mistakes', name: '错题', action: '查看错题解析', hint: '从本课程的练习错题中选一题，对照原文复习。' },
  { id: 'plan', name: '计划', action: '制定复习计划', hint: '结合个人学习情况，按每天可用的时间安排复习任务。' }
]
const letters = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ'
const mode = ref('outline')
const tool = computed(() => tools.find(item => item.id === mode.value))
const chapterSelect = ref(null)
const materialSelect = ref(null)
const mistakeSelect = ref(null)
const question = shallowRef(null)
const materialIndex = ref(0)
const materialOptions = computed(() => [{ name: '全部已发布资料' }, ...props.materials])
const mistakes = shallowRef([])
const mistakeIndex = ref(0)
const days = ref('7')
const minutes = ref('30')
const goal = ref('')
const planHint = computed(() => {
  const data = memory?.data
  const exam = data?.examDate ? '考试日期 ' + data.examDate + '，计划最长 14 天。' : ''
  return exam
})
const pending = ref('')
const error = ref('')
const empty = ref('')
const opening = ref(false)
const saving = ref(false)
const saved = shallowRef(null)
const result = shallowRef(null)
const cards = computed(() => result.value?.topics ? outlineRows(result.value.topics) : result.value?.notes || [])
const picks = ref([])
const submitted = ref(false)
const recorded = ref([])
const score = computed(() => scoreQuiz(result.value?.questions || [], picks.value))
const blocked = computed(() => !question.value && ['outline', 'notes', 'quiz'].includes(mode.value) &&
  (props.materialsPending || !!props.materialsError || !props.materials.length))
let sequence = 0
let task
let suspended

watch(() => memory?.data, (data, previous) => {
  const next = planDefaults(data)
  const prior = planDefaults(previous)
  // A late initial read must not overwrite a budget the student just entered.
  for (const [key, field] of Object.entries({ days, minutes, goal })) {
    if (!data?.enabled || field.value === prior[key]) field.value = next[key]
  }
  if (mode.value === 'plan' && (pending.value || result.value)) reset()
  if (!data?.enabled) recorded.value = []
}, { immediate: true })

async function recordQuiz(index) {
  const q = result.value?.questions?.[index]
  if (!memory?.data?.enabled || !submitted.value || !q || recorded.value[index] ||
      saving.value || opening.value || memory.busy) return
  const id = sequence
  const chapterId = props.chapters[props.chapterIndex]?.id
  const correct = q.correct === picks.value[index]
  saving.value = true
  try {
    const fields = quizMemoryFields(q, correct, chapterId)
    await verifyReviewSources(props.session, props.course, { questions: [q] })
    if (id !== sequence || !memory.data?.enabled) return
    const ok = await memory.run('quiz', fields)
    if (id === sequence && ok) {
      recorded.value[index] = true
      tell('已记入学习记忆')
    }
  } catch (cause) {
    if (id === sequence) sourceError(cause)
  } finally {
    if (id === sequence) saving.value = false
  }
}

function retryQuiz() {
  recorded.value = []
  picks.value = []
  submitted.value = false
}

function reset() {
  suspended = null
  sequence++
  task?.abort?.()
  task = null
  pending.value = error.value = empty.value = ''
  saving.value = opening.value = false
  result.value = saved.value = null
  retryQuiz()
}

function choose(next) {
  if (mode.value === next) return
  reset()
  mode.value = next
  question.value = null
  if (next === 'mistakes') void loadMistakes()
}

function pickChapter(event) {
  reset()
  materialIndex.value = 0
  emit('chapter', event)
}

function pickMaterial(event) {
  reset()
  materialIndex.value = event.detail.value
}

function pickMistake(event) {
  reset()
  mistakeIndex.value = event.detail.value
}

function fromMaterials() {
  reset()
  question.value = null
}

function loadMistakes() {
  mistakes.value = []
  mistakeIndex.value = 0
  return run()
}

function options(action) {
  if (action === 'plan') return {
    ...planOptions(days.value, minutes.value, goal.value),
    ...(memory?.data?.enabled ? { useMemory: true } : {})
  }
  if (action === 'mistakes') return {}
  if (action === 'mistake') return { key: mistakes.value[mistakeIndex.value].key }
  if (question.value) return { questionId: question.value.id }
  const chapterId = props.chapters[props.chapterIndex]?.id
  const materialId = materialOptions.value[materialIndex.value]?.id
  return { ...(chapterId != null ? { chapterId: Number(chapterId) } : {}), ...(materialId ? { materialId } : {}) }
}

async function run() {
  if (!props.active || pending.value || blocked.value || saving.value || opening.value) return
  reset()
  const id = sequence
  const action = mode.value === 'mistakes' && mistakes.value.length ? 'mistake' : mode.value
  pending.value = action === 'mistakes' ? '读取错题' : tool.value.action
  try {
    const data = await requestReview(props.session, props.course, action, options(action), value => { task = value })
    if (id !== sequence) return
    if (action === 'mistakes') {
      mistakes.value = data.items || []
      if (!mistakes.value.length) empty.value = '这门课还没有错题。'
    } else if (action !== 'mistake' && data.status === 'no_evidence') {
      empty.value = data.advice || '没有足够的资料依据，可尝试其他范围。'
    } else result.value = data
  } catch (cause) {
    if (id !== sequence) return
    if (cause.code === 409) {
      if (action === 'mistake') mistakes.value = []
      else emit('retry')
      error.value = '学习记录或资料已变化，请重新获取。'
    } else error.value = cause.message
  } finally {
    if (id === sequence) {
      pending.value = ''
      task = null
    }
  }
}

async function openSource(source) {
  if (opening.value || saving.value) return
  const id = sequence
  opening.value = true
  try {
    const fresh = await studySource(props.session, props.course, source.chunkId, source)
    if (id === sequence) readEntry({
      origin: props.session.mode, id: fresh.materialId, courseId: fresh.courseId, version: fresh.version
    }, fresh.chunkId)
  } catch (cause) {
    if (id === sequence) sourceError(cause)
  } finally {
    if (id === sequence) opening.value = false
  }
}

function sourceError(cause) {
  if ([401, 403, 404, 409, 410].includes(cause.code)) {
    reset()
    emit('retry')
    error.value = '引用已失效，请重新获取。'
  } else tell(cause)
}

async function save() {
  if (saving.value || saved.value || opening.value || !result.value?.notes) return
  const id = sequence
  saving.value = true
  try {
    const entry = await saveReviewNotes(props.session, props.course, result.value, () => id === sequence)
    if (id !== sequence || !entry) return
    saved.value = entry
    emit('saved')
    tell('已保存到本机笔记')
  } catch (cause) {
    if (id === sequence) sourceError(cause)
  } finally {
    if (id === sequence) saving.value = false
  }
}

// Keep the draft in this page instance only. Never show cached answers before
// every source has been rechecked after returning from the document reader.
function suspend() {
  const data = result.value
  const snapshot = data && (data.notes || data.topics || data.questions || data.source) ? {
    data, session: props.session, courseId: props.course.id, saved: saved.value, picks: picks.value, recorded: recorded.value,
    submitted: submitted.value, mistakeKey: mode.value === 'mistakes' ? mistakes.value[mistakeIndex.value]?.key : null
  } : null
  reset()
  mistakes.value = []
  mistakeIndex.value = 0
  suspended = snapshot
}

async function resume() {
  const previous = suspended
  suspended = null
  if (!previous || previous.session.token !== props.session.token || previous.session.owner !== props.session.owner ||
      String(previous.courseId) !== String(props.course.id)) return
  const id = sequence
  pending.value = '重新核对出处'
  try {
    if (previous.mistakeKey) {
      const current = await requestReview(props.session, props.course, 'mistakes', {}, value => { task = value })
      if (id !== sequence) return
      mistakes.value = current.items || []
      const index = mistakes.value.findIndex(item => item.key === previous.mistakeKey)
      if (index < 0) throw new Error('错题记录已变化，请重新选择。')
      mistakeIndex.value = index
    }
    await verifyReviewSources(props.session, props.course, previous.data)
    if (id !== sequence || !props.active) return
    result.value = previous.data
    saved.value = previous.saved
    picks.value = previous.picks
    recorded.value = previous.recorded
    submitted.value = previous.submitted
  } catch (cause) {
    if (id === sequence) error.value = [401, 403, 404, 409].includes(cause.code)
      ? '资料已变化或不可访问，请重新获取。' : cause.message
  } finally {
    if (id === sequence) {
      pending.value = ''
      task = null
    }
  }
}

function back() {
  for (const control of [chapterSelect.value, materialSelect.value, mistakeSelect.value]) {
    if (control?.isOpen()) { control.close(); return true }
  }
  return false
}

defineExpose({ back })
watch(() => props.initialQuestion, item => {
  if (!item) return
  reset()
  mode.value = 'notes'
  question.value = item
  void run()
}, { immediate: true })
watch(() => props.active, active => {
  if (!active) suspend()
  else void resume()
})
watch([() => props.session.token, () => props.session.owner, () => props.course.id], () => {
  reset()
  question.value = null
  mistakes.value = []
  mistakeIndex.value = materialIndex.value = 0
})
watch(() => props.materials, (next, previous) => {
  if (!materialIndex.value) return
  const selected = previous[materialIndex.value - 1]
  materialIndex.value = next.findIndex(item => item.id === selected?.id && item.version === selected.version) + 1
  if (!materialIndex.value && !question.value && ['outline', 'notes', 'quiz'].includes(mode.value) && !error.value) {
    reset()
    error.value = '所选资料已变化，请重新选择。'
  }
})
onBeforeUnmount(reset)
</script>

<style scoped>
.review-panel { overflow-wrap: anywhere; }
.memory-summary { padding: 10px 13px; border-radius: 12px; background: #f5f3ec; }
.memory-top { display: flex; align-items: center; gap: 8px; }
.memory-summary .review-copy { font-size: 13px; margin-top: 4px; line-height: 1.6; }
.quiz-memory { margin-top: 8px; padding-top: 4px; border-top: 1px solid #e5eaf0; }
.review-modes, .time-budget { display: flex; align-items: center; gap: 6px; }
.review-mode, .quiz-option {
  box-sizing: border-box; margin: 0; border: 1px solid #d4d9df; border-radius: 9px;
  background: #fff; color: #22272e; font-size: 14px; line-height: 1.5;
}
.review-mode::after, .quiz-option::after, .review-refresh::after { border: 0; }
.review-mode { flex: 1; padding: 9px 0; font-weight: 600; }
.review-mode.chosen { color: #fff; background: #282623; border-color: #282623; }
.review-refresh { margin: 0 0 0 auto; padding: 5px 0; color: #373f48; background: transparent; font-size: 14px; line-height: 1.5; }
.review-hint, .review-origin { color: #49515a; font-size: 13px; line-height: 1.6; }
.review-origin { display: flex; align-items: center; gap: 8px; margin-top: 5px; }
.origin-badge, .task-time, .day-label { padding: 3px 8px; font-size: 12px; font-weight: 650; border-radius: 6px; color: #343d47; background: #e5eaf0; }
.review-row, .plan-overview { padding: 15px 13px; background: rgba(255,255,255,.89); border: 1px solid rgba(22,21,19,.08); border-radius: 12px; }
.review-title, .quiz-score { font-size: 15px; font-weight: 650; color: var(--campus-ink); line-height: 1.65; }
.review-copy { margin-top: 7px; color: #303841; font-size: 14px; line-height: 1.75; white-space: pre-line; }
.quiz-score { font-size: 17px; }
.quiz-option { display: flex; align-items: center; gap: 8px; width: 100%; padding: 10px 11px; margin: 9px 0; white-space: normal; text-align: left; overflow-wrap: anywhere; }
.quiz-option.chosen { border-color: #373f48; background: #eceff3; font-weight: 650; }
.quiz-option.right { color: #125c45; border-color: #79b6a2; background: #e9f6f0; }
.quiz-option.wrong { color: #8e3525; border-color: #dca093; background: #fff1ed; }
.option-value { flex: 1; min-width: 0; }
.verdict { flex: none; font-weight: 700; font-size: 13px; }
.reasoning { margin-top: 16px; }
.time-budget > view { flex: 1; min-width: 0; font-size: 13px; }
.time-budget .study-field { margin-top: 4px; }
.review-chapter { margin-bottom: 9px; color: #565e68; font-size: 13px; font-weight: 600; }
.task-header { display: flex; align-items: flex-start; justify-content: space-between; gap: 7px; }
.task-time { flex: none; }
.day-label { background: #302f2d; color: #fff; }
.plan-task { margin-top: 12px; }
.plan-task + .plan-task { padding-top: 11px; border-top: 1px solid #e5eaf0; }
.linked-question, .suggestion { padding: 10px; border-radius: 10px; background: var(--campus-warm); }
</style>
