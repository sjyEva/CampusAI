<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import RankingPreview from '../components/RankingPreview.vue'
import MaterialWatchPanel from '../components/MaterialWatchPanel.vue'
import PageHead from '../components/PageHead.vue'
import { useLearningFeed } from '../composables/learningFeed.js'
import { accuracyText, summarizeLearning } from '../learning.js'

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

const shownCourses = computed(() => (visibleCourses.value.length ? visibleCourses.value : courses.value))
const picture = computed(() => summarizeLearning(bundle.value, '本学期'))
const officialFresh = computed(() => bundle.value?.loadedPeriod === '本学期')
const officialAccuracy = computed(() => accuracyText(picture.value?.official?.accuracyPercent))
const updating = computed(() => (loading.value || listing.value) && Boolean(picture.value))

const pending = computed(() => {
  const items = []
  const failed = picture.value?.failedMaterials || []
  if (failed.length) {
    items.push({
      key: 'docs',
      eyebrow: '资料还不能用',
      text: `${failed[0].filename} 提取不出文本，问答引用不到`,
      route: 'docs',
    })
  }
  const missing = picture.value?.missingHot
  if (missing) {
    items.push({
      key: 'qa',
      eyebrow: '热门问题没有依据',
      text: `「${missing.question}」被问到 ${missing.count} 次，资料里还没有出处`,
      route: 'qa',
    })
  } else if (picture.value?.ungroundedCount) {
    items.push({
      key: 'qa-plain',
      eyebrow: '有提问对不上资料',
      text: `${picture.value.ungroundedCount} 条提问未找到依据或来源已变更`,
      route: 'qa',
    })
  }
  const weak = picture.value?.weak
  if (picture.value?.accuracyKnown && weak && weak.delta < 0) {
    items.push({
      key: 'stats',
      eyebrow: '这一章明显偏弱',
      text: `${weak.chapter}正确率 ${weak.rate}%，需要核对练习`,
      route: 'stats',
    })
  }
  return items
})

const chapterCallout = computed(() => {
  const data = picture.value
  if (!data?.accuracyKnown || !data.weak) return '本学期还没有已提交的练习，章节正确率暂无数据。'
  if (data.weak.delta < 0) {
    return `${data.weak.chapter}只有 ${data.weak.rate}%，比练习记录的均值低 ${Math.abs(data.weak.delta)} 个百分点`
  }
  return `各章都不低于练习记录的均值 ${data.mean}%`
})

const visitCallout = computed(() => {
  if (listError.value) return '课程进入次数没有读到。'
  if (!officialFresh.value) return '正在读取本学期的进入次数。'
  const count = picture.value?.official?.visitCount || 0
  if (!count) return '本学期没有计入的课程进入。'
  return `本学期学生进入课程 ${count} 次。`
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
  if (!officialFresh.value) return '正在读取本学期的热门问题。'
  const hot = picture.value?.official?.hot || []
  if (!hot.length) return '本学期没有计入的提问。'
  return `「${hot[0].question}」被问到 ${hot[0].count} 次。`
})

function materialName(item) {
  const rows = picture.value?.official?.allMaterials || picture.value?.official?.materials || []
  const names = new Set(rows.map((row) => row.courseName).filter(Boolean))
  return names.size > 1 && item.courseName ? `${item.courseName} · ${item.filename}` : item.filename
}

function signed(value) {
  return value > 0 ? `+${value}` : `${value}`
}

function retry() {
  if (error.value) load({ force: true })
  else refresh()
}
</script>

<template>
  <div class="desk-page" :class="{ 'is-updating': updating }">
    <PageHead
      title="工作台"
      en="Overview"
      description="看本学期的课程进入、热门问题和练习正确率，以及资料被打开和收藏的次数。"
    />

    <section class="pending-board">
      <h3>待处理 · {{ pending.length }}</h3>
      <p v-if="listing && !picture" class="callout">正在读取课程记录…</p>
      <p v-else-if="pending.length === 0" class="callout">当前没有待处理。失败资料、没有依据的提问和偏弱章节会出现在这里。</p>
      <div v-else class="action-row">
        <button
          v-for="item in pending"
          :key="item.key"
          class="block action"
          type="button"
          @click="router.push({ name: item.route })"
        >
          <span>{{ item.eyebrow }}</span>
          <strong>{{ item.text }}</strong>
          <em>去处理</em>
        </button>
      </div>
    </section>

    <p v-if="error || listError" class="error" role="alert">{{ error || listError }}</p>
    <button v-if="error || listError" class="text-btn" type="button" @click="retry">重新加载</button>
    <div v-else class="scope-pills">
      <span>{{ listing && !picture ? '正在读取课程' : updating ? '正在更新' : scopeLabel }}</span>
      <em v-for="course in shownCourses" :key="course.id" :title="[course.courseCode, course.name].join(' ')">{{ course.courseCode }} {{ course.name }}</em>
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
          <MaterialWatchPanel
            :materials="picture.official.materials"
            :all-materials="picture.official.allMaterials"
            :material-visits="picture.official.materialVisits"
            :callout="materialCallout"
            quiet="只显示学生打开或下载过的资料，最多 5 条。次数从开始采集起累计，不随时间范围变化。"
          />
        </section>
      </div>

      <div class="desk-grid">
        <section class="block">
          <h3>哪里没学会</h3>
          <div class="pad">
            <p class="callout">{{ chapterCallout }}</p>
            <RankingPreview v-if="picture.accuracyKnown" :items="picture.chapters" title="哪里没学会" v-slot="{ items }">
              <div class="gap-chart">
                <div v-for="row in items" :key="row.chapter" class="gap-row">
                  <span class="bar-name" :title="row.chapter">{{ row.chapter }}</span>
                  <span class="gap-track">
                    <span class="gap-fill" :class="{ low: row.chapter === picture.weak.chapter }" :style="{ width: `${row.rate}%` }" />
                    <span class="gap-line" :style="{ left: `${picture.mean}%` }" />
                  </span>
                  <span class="gap-value" :class="{ low: row.chapter === picture.weak.chapter }">{{ signed(row.delta) }}</span>
                </div>
              </div>
            </RankingPreview>
            <p v-if="officialFresh" class="quiet">
              统计接口的课程正确率是 {{ officialAccuracy }}<template v-if="picture.official.answeredCount">（正确 {{ picture.official.correctCount }} / 作答 {{ picture.official.answeredCount }}）</template>。
              <template v-if="picture.accuracyKnown">竖线是练习记录里的章节均值 {{ picture.mean }}%，本学期提交 {{ picture.exercises }} 次。</template>
            </p>
          </div>
        </section>

        <section class="block">
          <h3>热门问题</h3>
          <div class="pad">
            <p class="callout">{{ hotCallout }}</p>
            <RankingPreview v-if="officialFresh && picture.official.hot.length" :items="picture.official.hot" title="热门问题" v-slot="{ items }">
              <ul class="hot-share">
                <li v-for="item in items" :key="item.question">
                  <span :title="item.question">{{ item.question }}</span>
                  <b>{{ item.count }} 次 · {{ item.share }}%</b>
                </li>
              </ul>
            </RankingPreview>
            <p class="quiet">按学生已保存的提问原文计数，没有依据的提问也计入。接口不标记哪一条缺少依据。</p>
          </div>
        </section>
      </div>
    </template>
  </div>
</template>
