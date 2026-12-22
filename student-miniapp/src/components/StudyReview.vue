<template>
  <view class="learning-card detail-module study-stack review-panel">
    <view class="detail-main-heading">
      <text class="study-heading detail-section-title">智能复习</text>
      <text class="study-tag">{{ mode === 'quiz' ? '不计入成绩' : '本课程' }}</text>
    </view>
    <view class="review-modes" aria-label="复习方式">
      <button v-for="tool in tools" :key="tool.id" class="review-mode"
        :class="{ chosen: mode === tool.id }" :aria-pressed="mode === tool.id"
        @tap="choose(tool.id)">{{ tool.name }}</button>
    </view>
    <view class="study-small">{{ tool.hint }}</view>
    <template v-if="mode === 'plan'">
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
      <button v-if="mistakes.length" class="study-text-btn" :disabled="pending" @tap="loadMistakes">刷新错题列表</button>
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
      <view v-if="result.status === 'extractive'" class="study-caption">资料摘录 · 可点击出处核对原文</view>
      <view v-else-if="result.status === 'generated'" class="study-caption">AI 生成 · 请结合原文核对</view>
      <view v-if="result.partial" class="study-note">本次只覆盖部分资料，可缩小范围分次复习。</view>
      <template v-if="mode === 'outline' || mode === 'notes'">
        <view v-if="result.title" class="study-subtitle">{{ result.title }}</view>
        <view v-for="(item, index) in cards" :key="index" class="review-row">
          <view v-if="item.group" class="review-chapter">{{ item.group }}</view>
          <view class="study-subtitle">{{ index + 1 }}. {{ item.title }}</view>
          <view class="study-text">{{ item.summary }}</view>
          <ReviewCitation :item="item" @open="openSource" />
        </view>
        <button v-if="mode === 'notes'" class="study-btn" :disabled="!!saved || saving || opening" @tap="save">
          {{ saved ? '已存入本机个人笔记' : saving ? '正在核对出处…' : '确认保存到本机笔记' }}
        </button>
        <button v-if="saved" class="study-text-btn" @tap="readEntry(saved)">查看笔记 ›</button>
      </template>
      <template v-else-if="mode === 'quiz'">
        <view v-if="submitted" class="study-subtitle">答对 {{ score }} / {{ result.questions.length }} 题</view>
        <view v-for="(q, index) in result.questions" :key="index" class="review-row">
          <view class="study-subtitle">{{ index + 1 }}. {{ q.prompt }}</view>
          <button v-for="(option, n) in q.options" :key="n" class="quiz-option"
            :class="{ chosen: picks[index] === n }" :aria-pressed="picks[index] === n"
            :disabled="submitted" @tap="picks[index] = n">{{ letters[n] }}. {{ option }}</button>
          <template v-if="submitted">
            <view class="study-subtitle">{{ picks[index] === q.correct ? '答对了' : '再看一看' }} · 正确答案 {{ letters[q.correct] }}</view>
            <view class="study-text">{{ q.explanation }}</view>
            <ReviewCitation :item="q" @open="openSource" />
          </template>
        </view>
        <button v-if="!submitted" class="study-btn is-primary" :disabled="score === null" @tap="submitted = true">提交自测，查看解析</button>
        <button v-else class="study-btn" @tap="retryQuiz">重新作答</button>
      </template>
      <template v-else-if="mode === 'plan'">
        <view class="study-text">{{ result.advice }}</view>
        <view v-for="day in result.days" :key="day.day" class="review-row">
          <text class="study-tag">第 {{ day.day }} 天</text>
          <view v-for="(task, i) in day.tasks" :key="i" class="plan-task">
            <view class="study-subtitle">{{ task.title }} · {{ task.minutes }} 分钟</view>
            <view class="study-small">{{ task.reason }}</view>
          </view>
        </view>
      </template>
      <view v-else class="review-row">
        <view class="study-subtitle">{{ result.prompt }}</view>
        <view class="study-small">我的答案 · {{ result.selected }}</view>
        <view class="study-small">正确答案 · {{ result.correct }}</view>
        <view class="study-text">{{ result.analysis }}</view>
        <view v-if="result.status === 'no_evidence'" class="study-note">未找到匹配课件，保留题目原有解析。</view>
        <view v-if="result.suggestion" class="study-text">{{ result.suggestion }}</view>
        <ReviewCitation :item="result" @open="openSource" />
      </view>
    </template>
  </view>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import StudySelect from './StudySelect.vue'
import ReviewCitation from './ReviewCitation.vue'
import { outlineRows, planOptions, requestReview, saveReviewNotes, scoreQuiz } from '../api/review.js'
import { studySource } from '../api/study.js'
import { readEntry, tell } from '../utils/study-ui.js'

defineOptions({ options: { virtualHost: true } })
const props = defineProps({
  session: { type: Object, required: true }, course: { type: Object, required: true },
  chapters: { type: Array, required: true }, chapterIndex: Number,
  materials: { type: Array, required: true }, materialsPending: Boolean, materialsError: String,
  initialQuestion: Object
})
const emit = defineEmits(['chapter', 'retry', 'saved'])
const tools = [
  { id: 'outline', name: '提纲', action: '梳理知识点', hint: '从已发布资料提取复习要点，逐条核对出处。' },
  { id: 'notes', name: '笔记', action: '整理笔记', hint: '核对笔记草稿，确认后保存至课程资料中的个人笔记。' },
  { id: 'quiz', name: '自测', action: '生成自测题', hint: '完成全部题目后查看答案、解析与来源。' },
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
const score = computed(() => scoreQuiz(result.value?.questions || [], picks.value))
const blocked = computed(() => !question.value && ['outline', 'notes', 'quiz'].includes(mode.value) &&
  (props.materialsPending || !!props.materialsError || !props.materials.length))
let sequence = 0
let task

function retryQuiz() {
  picks.value = []
  submitted.value = false
}

function reset() {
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
  if (action === 'plan') return planOptions(days.value, minutes.value, goal.value)
  if (action === 'mistakes') return {}
  if (action === 'mistake') return { key: mistakes.value[mistakeIndex.value].key }
  if (question.value) return { questionId: question.value.id }
  const chapterId = props.chapters[props.chapterIndex]?.id
  const materialId = materialOptions.value[materialIndex.value]?.id
  return { ...(chapterId != null ? { chapterId: Number(chapterId) } : {}), ...(materialId ? { materialId } : {}) }
}

async function run() {
  if (pending.value || blocked.value || saving.value || opening.value) return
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
  if ([401, 403, 404, 409].includes(cause.code)) {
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
watch(() => props.materials, () => {
  if (!materialIndex.value) return
  materialIndex.value = 0
  if (!question.value && ['outline', 'notes', 'quiz'].includes(mode.value) && !error.value) reset()
})
onBeforeUnmount(reset)
</script>

<style scoped>
.review-panel { overflow-wrap: anywhere; }
.review-modes, .time-budget { display: flex; align-items: center; gap: 5px; }
.review-mode, .quiz-option {
  box-sizing: border-box; margin: 0; border: 1px solid var(--campus-line); border-radius: 10px;
  background: var(--campus-surface); color: var(--campus-ink); font-size: 14px; line-height: 1.5;
}
.review-mode::after, .quiz-option::after { border: 0; }
.review-mode { flex: 1; padding: 9px 0; font-weight: 600; }
.quiz-option { width: 100%; padding: 9px 12px; margin: 8px 0; white-space: normal; text-align: left; word-break: break-word; }
.review-mode.chosen, .quiz-option.chosen { border-color: var(--campus-gold); background: var(--campus-warm); }
.time-budget > view { flex: 1; min-width: 0; font-size: 13px; }
.time-budget .study-field { margin-top: 4px; }
.review-row { border-top: 1px solid var(--campus-line); padding: 14px 0 4px; }
.review-chapter { margin-bottom: 10px; padding: 8px 10px; background: var(--campus-warm); border-radius: 8px; font-size: 15px; font-weight: 700; }
.review-row .study-text, .plan-task { margin-top: 7px; }
.linked-question { padding: 10px; border-radius: 10px; background: var(--campus-warm); }
</style>
