<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import PageHead from '../components/PageHead.vue'
import { useLearningFeed } from '../composables/learningFeed.js'
import { formatWhen, summarizeLearning } from '../learning.js'

const router = useRouter()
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
} = useLearningFeed(router)
const period = ref('近 7 天')
const student = ref(null)

const shownCourses = computed(() => (visibleCourses.value.length ? visibleCourses.value : courses.value))
const picture = computed(() => summarizeLearning(bundle.value, period.value))

const chapterCallout = computed(() => {
  const data = picture.value
  if (!data?.accuracyKnown || !data.weak) return '这段时间还没有已提交的练习，正确率暂无数据。'
  if (data.weak.delta < 0) {
    return `${data.weak.chapter}只有 ${data.weak.rate}%，比课程正确率低 ${Math.abs(data.weak.delta)} 个百分点`
  }
  return `各章都不低于课程正确率 ${data.mean}%`
})

const questionCallout = computed(() => {
  const data = picture.value
  if (!data?.questions) return '这段时间还没有学生提问。'
  if (!data.ungroundedCount) return '这段时间的提问都带回了依据。'
  if (data.missingHot) {
    return `${data.ungroundedCount} 问对不上资料。热门里的「${data.missingHot.question}」占 ${data.missingHot.share}%，还没有依据`
  }
  return `${data.ungroundedCount} 问对不上资料。`
})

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
      description="练习正确率和提问依据按北京时间从真实记录汇总。访问次数还没有接口。"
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
          <div class="pad">
            <p class="callout">访问次数还没有记录接口，到访比例暂时算不出来。</p>
            <p class="quiet">进入课程的事件要等后续接口。切换时间范围不会编造访问人数。</p>
          </div>
        </section>
        <section class="block">
          <h3>主要在看什么</h3>
          <div class="pad">
            <p class="callout">资料访问次数还没有记录，不能按文件名排占用。</p>
            <p class="quiet">学生收藏不能在这里按资料汇总。</p>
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
            <p v-if="picture.accuracyKnown" class="quiet">竖线是课程正确率 {{ picture.mean }}%。这段时间提交 {{ picture.exercises }} 次。分母为零时不显示百分比。</p>
          </div>
        </section>

        <section class="block">
          <h3>提问有没有依据</h3>
          <div class="pad">
            <p class="callout">{{ questionCallout }}</p>
            <template v-if="picture.questions">
              <div class="split-meter" aria-hidden="true">
                <i class="yes" :style="{ width: `${picture.groundedRate}%` }" />
                <i class="no" />
              </div>
              <div class="split-key">
                <span>有依据 {{ picture.groundedRate }}%</span>
                <span class="miss">没有依据 {{ picture.ungroundedRate }}%</span>
              </div>
              <p class="quiet">
                已生成 {{ picture.counts.generated }}，仅原文 {{ picture.retrievalCount }}，未找到依据 {{ picture.counts.no_evidence }}，来源已变更 {{ picture.counts.sources_changed }}。
                <template v-if="picture.hot.length">下面 {{ picture.hot.length }} 个问题占了全部提问的 {{ picture.hotShare }}%。</template>
              </p>
              <ul class="hot-share">
                <li v-for="item in picture.hot" :key="item.question" :class="{ missing: item.missing }">
                  <span>{{ item.question }}</span>
                  <b>{{ item.count }} 次 · {{ item.share }}%</b>
                  <em v-if="item.missing">没有依据</em>
                </li>
              </ul>
            </template>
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

    <p class="foot">正确率是已提交练习的正确题数除以题数。热门问题按去掉首尾空白、合并连续空白后的文本计数。提问次数没有按学生账号汇总，因为问答记录只给了学生编号。</p>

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
