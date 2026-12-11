<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import PageHead from '../components/PageHead.vue'
import { useLearningFeed } from '../composables/learningFeed.js'
import { accuracyText, formatWhen, materialDonut, summarizeLearning } from '../learning.js'

const router = useRouter()
const period = ref('近 7 天')
const student = ref(null)
const {
  courses,
  visibleCourses,
  loading,
  error,
  scopeLabel,
  bundle,
  listError,
  listing,
  load,
  refresh,
} = useLearningFeed(router, period)

const shownCourses = computed(() => (visibleCourses.value.length ? visibleCourses.value : courses.value))
const picture = computed(() => summarizeLearning(bundle.value, period.value))
const officialFresh = computed(() => bundle.value?.loadedPeriod === period.value)
const officialAccuracy = computed(() => accuracyText(picture.value?.official?.accuracyPercent))

const chapterCallout = computed(() => {
  const data = picture.value
  if (!data?.accuracyKnown || !data.weak) return '这段时间还没有已提交的练习，章节正确率暂无数据。'
  if (data.weak.delta < 0) {
    return `${data.weak.chapter}只有 ${data.weak.rate}%，比练习记录的均值低 ${Math.abs(data.weak.delta)} 个百分点`
  }
  return `各章都不低于练习记录的均值 ${data.mean}%`
})

const visitCallout = computed(() => {
  if (listError.value) return '课程进入次数没有读到。'
  if (!officialFresh.value) return '正在按所选时间读取进入次数。'
  const count = picture.value?.official?.visitCount || 0
  if (!count) return '这段时间没有计入的课程进入。'
  return `这段时间学生进入课程 ${count} 次。`
})

const materialCallout = computed(() => {
  const official = picture.value?.official
  if (!official?.hasMaterials) return '这门课还没有资料。'
  if (!official.materialVisits || !official.lead) return '这些资料还没有学生打开或下载。'
  const lead = official.lead
  return `${materialName(lead)} 被打开或下载 ${lead.visitCount} 次，当前 ${lead.favoriteCount} 人收藏。`
})

const hotCallout = computed(() => {
  if (listError.value) return '热门问题没有读到。'
  if (!officialFresh.value) return '正在按所选时间读取热门问题。'
  const hot = picture.value?.official?.hot || []
  if (!hot.length) return '这段时间没有计入的提问。'
  return `「${hot[0].question}」被问到 ${hot[0].count} 次。`
})

function materialName(item) {
  const names = new Set((picture.value?.official?.materials || []).map((row) => row.courseName).filter(Boolean))
  return names.size > 1 && item.courseName ? `${item.courseName} · ${item.filename}` : item.filename
}

const studentCallout = computed(() => {
  const row = picture.value?.weakStudent
  if (!row) return '这段时间还没有学生交练习。'
  return `${row.name} 正确率 ${row.rate}，最近在看${row.recent}`
})

function signed(value) {
  return value > 0 ? `+${value}` : `${value}`
}

function optionText(item, index) {
  return item.options?.[index] ?? '—'
}
</script>

<template>
  <div class="desk-page">
    <PageHead
      title="学习统计"
      en="Statistics"
      description="课程进入、热门问题和正确率按所选北京时间读取。资料的打开和收藏次数从开始采集起累计。"
    >
      <el-select v-model="period" class="tool-period">
        <el-option label="近 7 天" value="近 7 天" />
        <el-option label="近 30 天" value="近 30 天" />
        <el-option label="本学期" value="本学期" />
      </el-select>
    </PageHead>

    <p v-if="error || listError" class="error" role="alert">{{ error || listError }}</p>
    <button v-if="error || listError" class="text-btn" type="button" @click="error ? load() : refresh()">重新加载</button>
    <div v-else class="scope-pills">
      <span>{{ loading || listing ? '正在读取课程' : `${scopeLabel} · ${period}` }}</span>
      <em v-for="course in shownCourses" :key="course.id">{{ course.courseCode }} {{ course.name }}</em>
    </div>

    <template v-if="picture">
      <div class="desk-grid desk-visit">
        <section class="block">
          <h3>课程到访</h3>
          <div class="pad visit-body">
            <div class="visit-rate">
              <strong>{{ officialFresh ? picture.official.visitCount : '—' }}</strong>
              <span>进入次数</span>
            </div>
            <div>
              <p class="callout">{{ visitCallout }}</p>
              <p class="quiet">只计算学生进入课程页。同一进入事件重复提交只计一次。多门课把次数相加。</p>
            </div>
          </div>
        </section>
        <section class="block">
          <h3>主要在看什么</h3>
          <div v-if="picture.official.materials.length" class="pad" :class="{ 'mix-body': picture.official.materialVisits }">
            <div
              v-if="picture.official.materialVisits"
              class="donut"
              :style="{ background: materialDonut(picture.official.materials) }"
            >
              <span>{{ picture.official.lead.share }}%</span>
            </div>
            <div>
              <p class="callout">{{ materialCallout }}</p>
              <ul class="mix-legend">
                <li v-for="item in picture.official.materials" :key="`${item.courseId}-${item.materialId}`">
                  <i class="swatch" :style="{ background: item.tone }" />
                  <span>{{ materialName(item) }}</span>
                  <span class="mix-meta">
                    <b>{{ item.visitCount }} 次</b>
                    <b>{{ item.favoriteCount }} 人收藏</b>
                  </span>
                </li>
              </ul>
              <p class="quiet">只显示学生打开或下载过的资料，最多 5 条。次数从开始采集起累计，不随上面的时间范围变化。</p>
            </div>
          </div>
          <div v-else class="pad">
            <p class="callout">{{ materialCallout }}</p>
          </div>
        </section>
      </div>

      <div class="desk-grid">
        <section class="block">
          <h3>哪里没学会</h3>
          <div class="pad">
            <p class="callout">{{ chapterCallout }}</p>
            <div v-if="picture.accuracyKnown" class="gap-chart">
              <div v-for="row in picture.chapters" :key="row.chapter" class="gap-row">
                <span class="bar-name">{{ row.chapter }}</span>
                <span class="gap-track">
                  <span class="gap-fill" :class="{ low: row.chapter === picture.weak.chapter }" :style="{ width: `${row.rate}%` }" />
                  <span class="gap-line" :style="{ left: `${picture.mean}%` }" />
                </span>
                <span class="gap-value" :class="{ low: row.chapter === picture.weak.chapter }">{{ signed(row.delta) }}</span>
              </div>
            </div>
            <p v-if="officialFresh" class="quiet">
              统计接口的课程正确率是 {{ officialAccuracy }}<template v-if="picture.official.answeredCount">（正确 {{ picture.official.correctCount }} / 作答 {{ picture.official.answeredCount }}）</template>。
              <template v-if="picture.accuracyKnown">竖线是练习记录里的章节均值 {{ picture.mean }}%，这段时间提交 {{ picture.exercises }} 次。</template>
            </p>
          </div>
        </section>

        <section class="block">
          <h3>热门问题</h3>
          <div class="pad">
            <p class="callout">{{ hotCallout }}</p>
            <ul v-if="officialFresh && picture.official.hot.length" class="hot-share">
              <li v-for="item in picture.official.hot" :key="item.question">
                <span>{{ item.question }}</span>
                <b>{{ item.count }} 次 · {{ item.share }}%</b>
              </li>
            </ul>
            <p class="quiet">按学生已保存的提问原文计数，没有依据的提问也计入。接口不标记哪一条缺少依据。</p>
          </div>
        </section>
      </div>

      <section class="block">
        <h3>谁需要跟进</h3>
        <div class="pad">
          <p class="callout">{{ studentCallout }}</p>
          <ul v-if="picture.students.length" class="record-list">
            <li v-for="row in picture.students" :key="row.name" :class="{ low: row.name === picture.weakStudent.name }">
              <div>
                <b>{{ row.name }}</b>
                <span>{{ row.recent }}</span>
              </div>
              <em>{{ row.rate }}</em>
              <button class="link" type="button" @click="student = row">记录</button>
            </li>
          </ul>
        </div>
      </section>
    </template>

    <p class="foot">课程正确率按统计接口的正确题数和作答题数相除，多门课先把分子分母相加，作答为零时显示暂无数据。热门问题按接口返回的原文计数。资料列表原样展示，包含尚未发布和已下架。章节图和跟进名单仍来自练习记录。</p>

    <el-dialog :model-value="Boolean(student)" title="练习记录" width="560px" class="glass-dialog" align-center @close="student = null">
      <template v-if="student">
        <p class="dialog-note">{{ student.name }} · 正确率 {{ student.rate }}</p>
        <div v-for="row in student.attempts" :key="row.id" class="attempt-item">
          <p><b>{{ row.courseName }} · {{ row.chapterTitle || '全部章节' }} · {{ row.score }} 分</b></p>
          <p class="dialog-note">{{ formatWhen(row.createdAt) }} · {{ row.correct }}/{{ row.total }}</p>
          <p v-for="item in row.items" :key="item.id" :class="item.isCorrect ? 'st-ok' : 'st bad'">
            {{ item.prompt }}：选择 {{ optionText(item, item.selected) }}
          </p>
        </div>
      </template>
      <template #footer>
        <el-button class="btn-ghost" @click="student = null">关闭</el-button>
        <el-button type="primary" @click="router.push({ name: 'quiz' })">去题库</el-button>
      </template>
    </el-dialog>
  </div>
</template>
