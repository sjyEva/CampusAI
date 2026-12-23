<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { describeLocation, generateWeekly } from '../api/weekly.js'
import { useCourseLoader } from '../composables/courseLoader.js'
import { getToken } from '../session.js'
import { redirectIfUnauthorized } from '../utils/authError.js'

const router = useRouter()
const { courses, selectedId, load, loading, error } = useCourseLoader(router)
const courseId = ref('')
const current = computed(() => courses.value.find(course => String(course.id) === courseId.value))
const report = ref(null)
const failure = ref('')
const generating = ref(false)
const onlyChecks = ref(false)
const topics = computed(() => report.value?.topics || [])
const checks = computed(() => topics.value.filter(t => t.checks.length))
let active

function clear() {
  active?.abort()
  active = undefined
  report.value = null
  failure.value = ''
  generating.value = false
  onlyChecks.value = false
}
watch(courses, list => {
  clear()
  courseId.value = list.some(course => String(course.id) === selectedId.value)
    ? selectedId.value : String(list[0]?.id ?? '')
}, { immediate: true })
watch(courseId, clear, { flush: 'sync' })
onBeforeUnmount(clear)
onMounted(() => { if (!loading.value) load() })

async function generate() {
  const token = getToken()
  if (!token || !current.value || generating.value) return
  clear()
  generating.value = true
  const controller = new AbortController()
  active = controller
  const valid = () => active === controller && token === getToken()
  try {
    const data = await generateWeekly(token, courseId.value, controller.signal)
    if (valid()) report.value = data
  } catch (err) {
    if (!valid() || err.name === 'AbortError') return
    if (!await redirectIfUnauthorized(err, router, token) && valid()) {
      failure.value = err.message || '本次生成未完成，请稍后重试。'
    }
  } finally {
    if (active === controller) {
      active = undefined
      generating.value = false
    }
  }
}

function open(name) {
  if (!current.value) return
  selectedId.value = courseId.value
  router.push({ name })
}
</script>

<template>
  <div class="desk-page weekly">
    <header class="desk-head">
      <div class="desk-label">
        <h2>教学周报</h2>
        <span class="desk-en">Weekly review</span>
        <p>按课程回顾近 7 天的学习情况，含今天，按北京时间统计。</p>
      </div>
      <div class="desk-tools">
        <el-select v-model="courseId" class="scope-select" aria-label="周报课程" placeholder="选择课程" :disabled="!courses.length">
          <el-option v-for="course in courses" :key="course.id" :value="String(course.id)" :label="course.name" />
        </el-select>
        <el-button type="primary" :loading="generating" :disabled="!current || loading" @click="generate">
          {{ generating ? '核对中' : report ? '重新生成' : '生成周报' }}
        </el-button>
      </div>
      <div class="desk-rule" />
    </header>

    <p v-if="error" class="error" role="alert">{{ error }} <button class="link" @click="load({ force: true })">重新加载</button></p>
    <p v-else-if="failure" class="error" role="alert">
      {{ failure }} <button class="link" @click="open('stats')">学习统计</button>
    </p>
    <p v-else-if="loading || generating" class="quiet" role="status">
      {{ generating ? '正在归并相似提问，核对已发布的资料版本…' : '正在读取负责课程…' }}
    </p>
    <p v-else-if="!current" class="quiet">暂无可生成周报的课程。</p>
    <section v-else-if="!report" class="block preview">
      <h3>{{ current.name }}</h3>
      <div class="pad">
        <p>点击“生成周报”，查看学生集中在哪些概念、方法或辨析问题上遇到了困难。</p>
        <ol>
          <li><strong>相似提问</strong>按共同术语和中英文别名归组，每组至少有 3 名学生。</li>
          <li><strong>资料缺口复核</strong>定位缺乏依据、收到负面反馈或引用发生变化的主题。</li>
          <li><strong>下周教学建议</strong>结合当前可用的资料位置，选择课堂讲解与复习活动。</li>
        </ol>
        <p class="quiet">周报仅在本页展示。模型可用时，只向模型发送归纳后的类别与复核信号，不发送提问原文或身份信息。</p>
      </div>
    </section>
    <template v-else>
      <section class="block summary">
        <h3>{{ current.name }} <span>{{ report.fromDate }} 至 {{ report.untilTime }}</span></h3>
        <div class="pad">
          <dl>
            <div><dt>课程进入</dt><dd>{{ report.visits ?? '—' }} <small>次</small></dd></div>
            <div><dt>纳入分析的提问</dt><dd>{{ report.questions ?? '—' }} <small>条</small></dd></div>
            <div><dt>提交练习</dt><dd>{{ report.practice?.submissions ?? '—' }} <small>次</small></dd></div>
            <div><dt>练习正确率</dt><dd>{{ report.practice ? report.practice.accuracy + '%' : '—' }}
              <small v-if="report.practice">答对 {{ report.practice.correct }} / {{ report.practice.answered }} 题</small></dd></div>
          </dl>
          <p class="quiet">各项分别统计当前在课学生。参与者不足 {{ report.minPeople }} 人时显示“—”。正确率按所有已提交的题次计算。</p>
          <p v-if="report.recentOnly || report.sampledMaterials" class="quiet">
            {{ report.recentOnly ? '提问较多，本次只分析最新 500 条。' : '' }}
            {{ report.sampledMaterials ? '已从发布资料中抽取 256 个片段复核，未命中时请再核对完整资料。' : '' }}
          </p>
          <div class="priority"><b>下周建议</b><p>{{ report.recommendation }}</p></div>
          <p class="quiet">{{ report.assisted ? '课堂活动由模型从备选方案中选择。' : '本次按本地规则生成建议。' }}周报不包含学生身份或提问原文。</p>
        </div>
      </section>

      <section class="block">
        <h3>相似提问与资料缺口 <span>每条提问只计一次，最多展示 8 组</span></h3>
        <div class="pad">
          <nav v-if="topics.length" aria-label="主题筛选">
            <button :aria-pressed="!onlyChecks" @click="onlyChecks = false">全部主题 · {{ topics.length }}</button>
            <button :aria-pressed="onlyChecks" @click="onlyChecks = true">待复核 · {{ checks.length }}</button>
          </nav>
          <p v-if="!topics.length">暂未发现至少 {{ report.minPeople }} 名学生共同关注的主题。少量提问不会单独列出。</p>
          <p v-else-if="onlyChecks && !checks.length">这些主题没有触发复核条件。</p>
          <article v-for="item in (onlyChecks ? checks : topics)" :key="item.title">
            <div class="topic-head">
              <h4>{{ item.title }} <small>{{ item.intent }}</small></h4>
              <span>{{ item.people }} 人 · {{ item.count }} 次提问</span>
            </div>
            <div v-if="item.checks.length" class="signals">
              <span v-if="item.missing">原回答缺少依据 {{ item.missing }} 次</span>
              <span v-if="item.changed">来源变更或失效 {{ item.changed }} 次</span>
              <span v-if="item.negative">反馈没有帮助 {{ item.negative }} 次</span>
            </div>
            <p class="location">候选位置　{{ describeLocation(item.candidate) }}</p>
            <ul v-if="item.checks.length"><li v-for="step in item.checks" :key="step">{{ step }}</li></ul>
            <p><b>课堂活动</b>　{{ item.activity }}</p>
          </article>
          <p class="quiet">各项复核信号可能重叠。候选位置按共同术语匹配，需核对上下文后再决定是否补充资料。无法从课程词表或当前资料确认名称的主题只显示编号。</p>
          <footer>
            <button class="link" @click="open('docs')">查看本课资料 →</button>
            <button class="link" @click="open('qa')">核对问答与反馈 →</button>
            <button class="link" @click="open('quiz')">查看本课题库 →</button>
          </footer>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.weekly .block { overflow-wrap: anywhere; }
.weekly h3, .topic-head, nav, footer, .signals { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 20px; }
.weekly h3, .topic-head { justify-content: space-between; }
.weekly h3 span, .topic-head span, small, dt { font-size: 12px; font-weight: 400; color: #625f59; }
.weekly p, .weekly li { line-height: 1.8; margin: 7px 0; }
.preview ol, .weekly ul { padding-left: 1.4em; }
.preview strong { margin-right: 14px; }
dl { display: grid; grid-template-columns: repeat(4, 1fr); gap: 16px; margin: 0 0 14px; }
dd { margin: 3px 0 0; font-size: 25px; font-weight: 600; font-variant-numeric: tabular-nums; }
dd small { display: inline-block; }
.priority { margin: 18px 0 10px; padding: 12px 16px; background: #f6f3ea; border-left: 3px solid var(--gold); }
.priority p { margin: 3px 0; }
nav button { border: 0; border-bottom: 2px solid transparent; background: transparent; cursor: pointer; color: var(--muted); padding: 5px 0; }
nav button[aria-pressed=true] { border-color: var(--gold); color: var(--fg); font-weight: 600; }
article { border-bottom: 1px solid var(--line); padding: 20px 0 15px; }
h4 { margin: 0; font-size: 17px; }
h4 small { margin-left: 6px; }
.signals { margin: 10px 0; font-size: 12px; font-weight: 600; color: #88452b; }
.location { color: #65552e; }
footer { margin-top: 18px; }
@media (max-width: 820px) { dl { grid-template-columns: 1fr 1fr; } }
</style>
