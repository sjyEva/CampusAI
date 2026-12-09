<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import PageHead from '../components/PageHead.vue'
import { useLearningFeed } from '../composables/learningFeed.js'
import { summarizeLearning } from '../learning.js'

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
  if (!data?.accuracyKnown || !data.weak) return '本学期还没有已提交的练习，正确率暂无数据。'
  if (data.weak.delta < 0) {
    return `${data.weak.chapter}只有 ${data.weak.rate}%，比课程正确率低 ${Math.abs(data.weak.delta)} 个百分点`
  }
  return `各章都不低于课程正确率 ${data.mean}%`
})

const questionCallout = computed(() => {
  const data = picture.value
  if (!data?.questions) return '本学期还没有学生提问。'
  if (!data.ungroundedCount) return '本学期的提问都带回了依据。'
  if (data.missingHot) {
    return `${data.ungroundedCount} 问对不上资料。热门里的「${data.missingHot.question}」占 ${data.missingHot.share}%，还没有依据`
  }
  return `${data.ungroundedCount} 问对不上资料。`
})

function signed(value) {
  return value > 0 ? `+${value}` : `${value}`
}
</script>

<template>
  <div class="desk-page">
    <PageHead
      title="工作台"
      en="Overview"
      description="看本学期里，哪一章没学会，哪些提问还没有依据，以及哪些资料还不能发布。"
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
    <button v-if="error || listError" class="text-btn" type="button" @click="error ? load() : refresh()">重新加载</button>
    <div v-else class="scope-pills">
      <span>{{ loading || listing ? '正在读取课程' : scopeLabel }}</span>
      <em v-for="course in shownCourses" :key="course.id">{{ course.courseCode }} {{ course.name }}</em>
    </div>

    <template v-if="picture">
      <div class="desk-grid desk-visit">
        <section class="block">
          <h3>课程到访</h3>
          <div class="pad">
            <p class="callout">访问次数还没有记录接口，到访比例暂时算不出来。</p>
            <p class="quiet">这项要等进入课程的事件。练习正确率和提问依据已经按真实记录计算。</p>
          </div>
        </section>
        <section class="block">
          <h3>主要在看什么</h3>
          <div class="pad">
            <p class="callout">资料访问次数还没有记录，不能按文件名排占用。</p>
            <p class="quiet">收藏只在学生自己的列表里，教师端看不到全班收藏次数。</p>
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
            <p v-if="picture.accuracyKnown" class="quiet">竖线是课程正确率 {{ picture.mean }}%。本学期提交 {{ picture.exercises }} 次。</p>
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
                  <b>{{ item.share }}%</b>
                  <em v-if="item.missing">没有依据</em>
                </li>
              </ul>
            </template>
          </div>
        </section>
      </div>
    </template>
  </div>
</template>
