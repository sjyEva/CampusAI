<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { describeLocation } from '../api/weekly.js'
import { locationOf } from '../api/lesson.js'
import { useCourseLoader } from '../composables/courseLoader.js'
import { useLessonDesk } from '../composables/lessonDesk.js'
import { promptFor, teacherNotes } from '../lessonPlan.js'
import { lessonSlides } from '../lessonSlides.js'
import projectionStyle from '../components/lessonProjection.css?raw'
import LessonPresentation from '../components/LessonPresentation.vue'

const router = useRouter()
const { courses, selectedId, load, loading, error } = useCourseLoader(router)
const { course, report, ideas, selected, prompt, plan, draft, presenting, busy, failure, topicError,
  gap, hasMaterials, edited, ready, clear, choose, start, cancel, generate, deliver } = useLessonDesk(router)
const checkIndex = ref(0)
const editing = ref(false)
const search = ref(null)
const chosen = computed(() => selected.value && prompt.value.trim() === promptFor(selected.value) ? selected.value : null)
const topics = computed(() => report.value?.topics || [])
const explain = computed(() => plan.value?.mode === 'ai' ? 'AI 讲解' : '讲义摘录')
watch(courses, list => start(list, selectedId.value), { immediate: true, flush: 'sync' })
watch(plan, () => { editing.value = false; checkIndex.value = 0 })
onMounted(() => { if (!loading.value) load() })
onBeforeUnmount(clear)
onBeforeRouteLeave(() => canDiscard())

async function canDiscard() {
  if (!edited.value) return true
  try {
    await ElMessageBox.confirm('教案有修改，离开后将丢失。你也可以先导出教案。', '放弃本次修改？',
      { confirmButtonText: '放弃修改', cancelButtonText: '继续备课' })
    return true
  } catch { return false }
}

async function changeCourse(id) {
  if (await canDiscard()) start(courses.value, id)
}

async function selectTopic(item) {
  if (!await canDiscard()) return
  choose(item)
  if (!prompt.value) search.value?.focus()
}

async function backToPrompt() {
  if (!await canDiscard()) return
  const last = prompt.value
  choose(selected.value)
  prompt.value = last
}

function updatePrompt(value) {
  if (busy.value) return
  failure.value = ''
  gap.value = false
  prompt.value = value
}

function nextCheck() {
  const checks = plan.value.checks
  checkIndex.value = (checkIndex.value + 1) % checks.length
  const { check, answer } = checks[checkIndex.value]
  Object.assign(draft.value, { check, answer })
}

function openDocs() {
  selectedId.value = String(course.value.id)
  router.push({ name: 'docs' })
}

function download(offline = false) {
  const text = offline ? lessonSlides(draft.value, projectionStyle)
    : teacherNotes(draft.value, plan.value.activity, plan.value.points, locationOf)
  const url = URL.createObjectURL(new Blob(['\uFEFF', text], { type: offline ? 'text/html;charset=utf-8' : 'text/plain;charset=utf-8' }))
  const link = document.createElement('a')
  link.download = (draft.value.course + '-' + draft.value.title).replace(/[\\/:*?"<>|\s]+/g, '_').slice(0, 80) + (offline ? '-课堂演示.html' : '-教案.txt')
  link.href = url
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
</script>

<template>
  <div class="desk-page prep">
    <header class="desk-head">
      <div class="desk-label">
        <h2>AI 备课</h2>
        <span class="desk-en">Lesson studio</span>
        <p>选一个难点，用本课讲义准备 5 分钟的讲解和随堂检测。</p>
      </div>
      <div class="desk-tools">
        <el-select :model-value="course?.id" class="scope-select" aria-label="备课课程" placeholder="选择课程"
          :disabled="!courses.length" @change="changeCourse">
          <el-option v-for="c in courses" :key="c.id" :value="c.id" :label="c.name" />
        </el-select>
        <button v-if="!plan" class="subtle" :disabled="!!busy || !course" @click="changeCourse(course.id)">刷新选题</button>
        <template v-else>
          <el-button :disabled="!ready || !!busy" :loading="busy === 'export'" @click="deliver('export', download)">导出教案</el-button>
          <el-button :disabled="!ready || !!busy" :loading="busy === 'offline'" @click="deliver('offline', () => download(true))">离线课件</el-button>
          <button class="solid" :disabled="!ready || !!busy" @click="deliver('present')">
            {{ busy === 'present' ? '核对出处…' : '▶　课堂演示' }}
          </button>
        </template>
      </div>
      <div class="desk-rule" />
    </header>

    <p v-if="error" class="error" role="alert">{{ error }} <button class="subtle" @click="load({force:true})">重试</button></p>
    <p v-else-if="loading || !course" class="quiet">{{ loading ? '正在读取课程…' : '暂无可备课的课程。' }}</p>
    <div v-else class="studio">
      <aside class="block rail">
        <h3>本周共性问题</h3>
        <div class="choices">
          <p v-if="busy === 'topics'" role="status">正在归纳本周提问，核对讲义…</p>
          <p v-else-if="report && !topics.length">本次分析未找到可展示的共性问题。可从讲义选题或自行输入。</p>
          <p v-if="topicError" class="error" role="alert">{{ topicError }}</p>
          <button v-for="item in topics" :key="item.title" :aria-pressed="chosen === item" class="topic" @click="selectTopic(item)">
            <span><strong>{{ item.title }}</strong><em>{{ item.intent }}</em></span>
            <small>{{ item.people }} 人有疑问 · {{ item.candidate ? '有候选讲义' : '待查资料' }}</small>
          </button>
          <small v-if="report">按课程术语归类，仅展示近 7 天至少 {{ report.minPeople }} 人关注的主题。</small>
          <small v-if="report?.recentOnly || report?.sampledMaterials">本次最多分析最近 500 条提问和 256 个讲义片段。</small>
        </div>
        <h3>从讲义选题</h3>
        <div class="choices">
          <button v-for="item in ideas" :key="item.title" class="topic" :aria-pressed="chosen === item" @click="selectTopic(item)">
            <span><strong>{{ item.title }}</strong><em>{{ item.intent }}</em></span>
            <small>{{ item.filename }}</small>
          </button>
          <p v-if="!ideas.length && !busy">{{ hasMaterials === false ? '本课暂无已发布讲义。' : '没有合适的推荐选题，可直接输入。' }}</p>
          <button class="subtle custom" :disabled="busy === 'topics'" @click="selectTopic(null)">＋ 自定课堂问题</button>
        </div>
      </aside>

      <main class="work">
        <section v-if="!plan" class="block compose">
          <div class="sheet">
            <div class="overline">{{ course.courseCode }}　/　{{ chosen?.people ? '共性问题' : chosen ? '讲义选题' : '自定选题' }}</div>
            <h3>{{ chosen?.title || '这节课想讲清什么？' }}</h3>
            <div v-if="chosen?.people" class="context">
              <p>{{ chosen.people }} 名学生围绕这个主题提问了 {{ chosen.count }} 次。<template v-if="chosen.missing">其中 {{ chosen.missing }} 次没有找到依据。</template>
                <template v-if="chosen.changed">{{ chosen.changed }} 次的资料来源发生过变化。</template>
                <template v-if="chosen.negative">{{ chosen.negative }} 次收到「没有帮助」反馈。</template>
              </p>
              <p v-if="chosen.candidate">建议先核对　{{ describeLocation(chosen.candidate) }}</p>
              <p v-else>本周未匹配到候选讲义。生成时会再检索本课已发布的全部资料。</p>
            </div>
            <form @submit.prevent="generate">
              <label for="lesson-question">课堂导入问题</label>
              <textarea id="lesson-question" ref="search" rows="2" maxlength="500" :value="prompt"
                :disabled="!!busy" placeholder="输入本课的知识点或完整问题" @input="updatePrompt($event.target.value)"
                @keydown.ctrl.enter.prevent="generate" />
              <div class="actions">
                <small>生成时，问题和本课已发布的相关片段会交给已配置的模型。请勿包含学生个人信息。</small>
                <button v-if="busy === 'generate'" type="button" class="subtle" @click.prevent="cancel">取消生成</button>
                <button v-else type="submit" class="solid" :disabled="!prompt.trim() || !!busy">生成讲解与检测　→</button>
              </div>
            </form>
            <p v-if="busy === 'generate'" class="status" role="status">正在检索讲义、生成讲解并核对引用…</p>
            <div v-if="failure" class="notice" role="alert">
              <strong>{{ gap ? '当前资料不足以备课' : '操作未完成' }}</strong>
              <p>{{ failure }}</p>
              <button class="subtle" @click="openDocs">管理本课资料 →</button>
            </div>
            <div v-else-if="hasMaterials === false" class="notice">先为本课发布一份讲义。<button class="subtle" @click="openDocs">管理本课资料 →</button></div>
          </div>
          <div class="sequence">
            <div><b>01　抛出问题</b><small>1 分钟 · 学生先判断</small></div>
            <div><b>02　要点讲解</b><small>3 分钟 · 逐条核对原文</small></div>
            <div><b>03　随堂检测</b><small>1 分钟 · 作答后揭晓</small></div>
          </div>
        </section>
        <section v-if="!plan && chosen?.activity && !gap" class="tip">
          <strong>课堂建议</strong> {{ chosen.activity }}
        </section>

        <section v-if="plan" class="block ready">
          <div class="bar">
            <span class="overline">{{ edited ? '教师已修改' : explain }}　/　5 分钟教案</span>
            <div>
              <button class="subtle" :disabled="!!busy" @click="backToPrompt">重新选题</button>
              <button class="subtle" :disabled="!!busy" @click="editing = !editing">{{ editing ? '完成编辑' : '编辑教案' }}</button>
            </div>
          </div>
          <p v-if="failure || plan.reason" class="notice" role="alert">{{ failure || plan.reason }}</p>
          <div class="step">
            <span class="num">01</span>
            <div>
              <h4>课堂导入 <small>1 分钟</small></h4>
              <textarea v-if="editing" :disabled="!!busy" v-model="draft.question" aria-label="课堂导入" rows="2" maxlength="500" />
              <p v-else class="lead">{{ draft.question }}</p>
            </div>
          </div>
          <div class="step">
            <span class="num">02</span>
            <div>
              <h4>要点讲解 <small>3 分钟</small></h4>
              <textarea v-if="editing" :disabled="!!busy" v-model="draft.explanation" aria-label="要点讲解" rows="6" />
              <p v-else-if="draft.explanation !== plan.draft.explanation">{{ draft.explanation }}</p>
              <ol v-else>
                <li v-for="(point, i) in plan.points" :key="i">{{ point.text }}</li>
              </ol>
              <details>
                <summary>核对讲义原文 · {{ plan.points.length }} 条</summary>
                <blockquote v-for="(point, i) in plan.points" :key="i">
                  <small>{{ i + 1 }}　{{ locationOf(point.source) }}</small>
                  <p>{{ point.quote }}</p>
                </blockquote>
              </details>
            </div>
          </div>
          <div class="step">
            <span class="num">03</span>
            <div>
              <h4>随堂检测 <small>1 分钟 · {{ plan.checks[checkIndex].type }}</small>
                <button v-if="!editing && plan.checks.length > 1" class="subtle swap"
                  :disabled="!!busy || draft.check !== plan.checks[checkIndex].check || draft.answer !== plan.checks[checkIndex].answer"
                  @click="nextCheck">换一道</button>
              </h4>
              <textarea v-if="editing" :disabled="!!busy" v-model="draft.check" aria-label="随堂检测题" rows="3" />
              <p v-else>{{ draft.check }}</p>
              <label v-if="editing">参考答案<textarea :disabled="!!busy" v-model="draft.answer" aria-label="参考答案" rows="3" /></label>
              <details v-else class="solution"><summary>查看参考答案</summary><p>{{ draft.answer }}</p></details>
            </div>
          </div>
          <p v-if="!ready" class="notice">请填好导入、讲解、检测题和参考答案，再演示或导出。</p>
          <div class="tip" v-if="plan.activity"><strong>教学提示</strong> {{ plan.activity }}</div>
        </section>
        <small v-if="plan">草稿保留在本页。演示和导出前会核对资料版本。离线课件含参考答案，下载后不会随讲义更新。</small>
      </main>
    </div>
    <LessonPresentation v-if="presenting && draft" :lesson="draft" @close="presenting = false" />
  </div>
</template>

<style scoped src="./lesson.css"></style>
