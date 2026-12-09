<script setup>
import { computed, onMounted, ref } from 'vue'
import { getLearningStats } from '../api/content.js'
import PageHead from '../components/PageHead.vue'
import { useCourseScope } from '../composables/courseScope.js'
import { toast } from '../utils/toast.js'

const { courses, visibleCourses, loading, error, scopeLabel } = useCourseScope()
const stats = ref(null)
const period = ref('近 7 天')
const tones = ['#161513', '#7a7266', '#d4cbb8']

onMounted(async () => {
  stats.value = (await getLearningStats()).data
})

const shownCourses = computed(() => (visibleCourses.value.length ? visibleCourses.value : courses.value))

const picture = computed(() => {
  const data = stats.value
  if (!data) return null
  const frequency = data.visitFrequency.map((item, index) => ({
    ...item,
    tone: tones[index],
    peopleShare: percent(item.people, data.visitors),
    visitShare: percent(item.visits, data.courseVisits),
  }))
  const materialTotal = data.materialRows.reduce((sum, row) => sum + row.visits, 0)
  const materials = data.materialRows.map((row, index) => ({
    name: row.name.replace(/\.(pdf|docx|txt)$/i, ''),
    share: percent(row.visits, materialTotal),
    saves: row.saves,
    tone: tones[index],
  }))
  const mean = Number.parseInt(data.accuracy, 10)
  const chapters = data.chapterAccuracy.map((row) => {
    const rate = Number.parseInt(row.rate, 10)
    return { chapter: row.chapter, rate, attempts: row.attempts, delta: rate - mean, low: rate < mean }
  })
  const weak = chapters.reduce((lowest, row) => (row.delta < lowest.delta ? row : lowest))
  const groundedCount = Math.round((data.questions * Number.parseInt(data.groundedRate, 10)) / 100)
  const ungroundedCount = data.questions - groundedCount
  const hot = data.hotQuestions.map((item) => ({
    question: item.question,
    share: percent(item.count, data.questions),
    missing: item.question.includes('梯度消失'),
  }))
  const students = data.studentRecords.map((row) => ({
    ...row,
    rateValue: Number.parseInt(row.rate, 10),
  }))
  const weakStudent = students.reduce((lowest, row) => (row.rateValue < lowest.rateValue ? row : lowest))
  return {
    visitRate: percent(data.visitors, data.enrolled),
    enrolled: data.enrolled,
    visitors: data.visitors,
    frequency,
    frequent: frequency[0],
    materials,
    leadMaterial: materials[0],
    mean,
    chapters,
    weak,
    exercises: data.exercises,
    groundedRate: data.groundedRate,
    ungroundedCount,
    ungroundedRate: percent(ungroundedCount, data.questions),
    hot,
    hotShare: percent(data.hotQuestions.reduce((sum, item) => sum + item.count, 0), data.questions),
    missingHot: hot.find((item) => item.missing),
    students,
    weakStudent,
  }
})

const donut = computed(() => {
  if (!picture.value) return ''
  let cursor = 0
  const stops = picture.value.materials.map((item) => {
    const start = cursor
    cursor += item.share
    return `${item.tone} ${start}% ${cursor}%`
  })
  return `conic-gradient(${stops.join(', ')})`
})

function percent(part, total) {
  if (!total) return 0
  return Math.round((part / total) * 100)
}

function signed(value) {
  return value > 0 ? `+${value}` : `${value}`
}
</script>

<template>
  <div class="desk-page">
    <PageHead
      title="学习统计"
      en="Statistics"
      description="看这段时间里，学生有没有来、主要在看什么、哪一章没学会，以及谁需要跟进。"
    >
      <el-select v-model="period" class="tool-period" @change="toast('已切换统计范围：' + period)">
        <el-option label="近 7 天" value="近 7 天" />
        <el-option label="近 30 天" value="近 30 天" />
        <el-option label="本学期" value="本学期" />
      </el-select>
    </PageHead>

    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <div v-else class="scope-pills">
      <span>{{ loading ? '正在读取课程' : `${scopeLabel} · ${period}` }}</span>
      <em v-for="course in shownCourses" :key="course.id">{{ course.courseCode }} {{ course.name }}</em>
    </div>

    <template v-if="picture">
      <div class="desk-grid desk-visit">
        <section class="block">
          <h3>课程到访</h3>
          <div class="pad visit-body">
            <div class="visit-rate">
              <strong>{{ picture.visitRate }}%</strong>
              <span>到访比例</span>
              <p>{{ picture.enrolled }} 名学生里，{{ picture.visitors }} 人来过</p>
            </div>
            <div class="visit-freq">
              <p class="callout">
                {{ picture.frequent.people }} 人{{ picture.frequent.label }}，贡献了 {{ picture.frequent.visitShare }}% 的访问
              </p>
              <div class="stack-line">
                <span>人数</span>
                <div class="stack-bar">
                  <i
                    v-for="item in picture.frequency"
                    :key="`people-${item.label}`"
                    :style="{ width: `${item.peopleShare}%`, background: item.tone }"
                  />
                </div>
              </div>
              <div class="stack-line">
                <span>访问</span>
                <div class="stack-bar">
                  <i
                    v-for="item in picture.frequency"
                    :key="`visits-${item.label}`"
                    :style="{ width: `${item.visitShare}%`, background: item.tone }"
                  />
                </div>
              </div>
              <ul class="mix-legend">
                <li v-for="item in picture.frequency" :key="item.label">
                  <i class="swatch" :style="{ background: item.tone }" />
                  <span>{{ item.label }}</span>
                  <b>{{ item.people }} 人 · {{ item.visitShare }}% 访问</b>
                </li>
              </ul>
            </div>
          </div>
        </section>

        <section class="block">
          <h3>主要在看什么</h3>
          <div class="pad mix-body">
            <div class="donut" :style="{ background: donut }">
              <span>{{ picture.leadMaterial.share }}%</span>
            </div>
            <div>
              <p class="callout">{{ picture.leadMaterial.name }}占 {{ picture.leadMaterial.share }}%，收藏 {{ picture.leadMaterial.saves }} 次</p>
              <ul class="mix-legend">
                <li v-for="item in picture.materials" :key="item.name">
                  <i class="swatch" :style="{ background: item.tone }" />
                  <span>{{ item.name }}</span>
                  <b>{{ item.share }}% · {{ item.saves }} 收藏</b>
                </li>
              </ul>
            </div>
          </div>
        </section>
      </div>

      <div class="desk-grid">
        <section class="block">
          <h3>哪里没学会</h3>
          <div class="pad">
            <p class="callout">
              {{ picture.weak.chapter }}只有 {{ picture.weak.rate }}%，比课程正确率低 {{ Math.abs(picture.weak.delta) }} 个百分点
            </p>
            <div class="gap-chart">
              <div v-for="row in picture.chapters" :key="row.chapter" class="gap-row">
                <span class="bar-name">{{ row.chapter }}</span>
                <span class="gap-track">
                  <span class="gap-fill" :class="{ low: row.chapter === picture.weak.chapter }" :style="{ width: `${row.rate}%` }" />
                  <span class="gap-line" :style="{ left: `${picture.mean}%` }" />
                </span>
                <span class="gap-value" :class="{ low: row.chapter === picture.weak.chapter }">{{ signed(row.delta) }}</span>
              </div>
            </div>
            <p class="quiet">竖线是课程正确率 {{ picture.mean }}%。这几章一共作答 {{ picture.exercises }} 次。</p>
          </div>
        </section>

        <section class="block">
          <h3>提问有没有依据</h3>
          <div class="pad">
            <p class="callout">
              {{ picture.ungroundedCount }} 问对不上资料。热门里的「{{ picture.missingHot.question }}」占 {{ picture.missingHot.share }}%，还没有依据
            </p>
            <div class="split-meter" aria-hidden="true">
              <i class="yes" :style="{ width: picture.groundedRate }" />
              <i class="no" />
            </div>
            <div class="split-key">
              <span>有依据 {{ picture.groundedRate }}</span>
              <span class="miss">没有依据 {{ picture.ungroundedRate }}%</span>
            </div>
            <p class="quiet">下面四个问题占了全部提问的 {{ picture.hotShare }}%</p>
            <ul class="hot-share">
              <li v-for="item in picture.hot" :key="item.question" :class="{ missing: item.missing }">
                <span>{{ item.question }}</span>
                <b>{{ item.share }}%</b>
                <em v-if="item.missing">没有依据</em>
              </li>
            </ul>
          </div>
        </section>
      </div>

      <section class="block">
        <h3>谁需要跟进</h3>
        <div class="pad">
          <p class="callout">
            {{ picture.weakStudent.name }}正确率 {{ picture.weakStudent.rate }}，最近在看{{ picture.weakStudent.recent }}
          </p>
          <ul class="record-list">
            <li v-for="row in picture.students" :key="row.name" :class="{ low: row.name === picture.weakStudent.name }">
              <div>
                <b>{{ row.name }}</b>
                <span>{{ row.recent }} · 提问 {{ row.asks }} 次</span>
              </div>
              <em>{{ row.rate }}</em>
              <button class="link" type="button" @click="toast('打开该学生的练习与问答记录')">记录</button>
            </li>
          </ul>
        </div>
      </section>
    </template>

    <p class="foot">以上数字仍是示例，不依赖真实埋点。第 3 章正确率明显偏低，需要和练习记录核对。</p>
  </div>
</template>
