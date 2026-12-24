import { computed, ref } from 'vue'
import { getToken } from '../session.js'
import { fetchPreviewText, listCourseMaterials } from '../api/materials.js'
import { generateWeekly } from '../api/weekly.js'
import { askLesson, locationOf, verifyLessonSources } from '../api/lesson.js'
import { composeLesson, materialIdeas, promptFor } from '../lessonPlan.js'
import { redirectIfUnauthorized } from '../utils/authError.js'

// Read at most the first page of four published handouts to offer starting
// points. Retrieving the actual lesson still searches the whole course.
async function suggestions(token, files, signal) {
  const pages = await Promise.all(files.filter(file => !/教学安排|课程介绍|课程大纲/.test(file.filename)).slice(0, 4)
    .map(async file => {
      const { data } = await fetchPreviewText(token, file, 0, signal)
      return (data?.sources || []).filter(s => s.materialId === file.id && s.version === file.version &&
        String(s.courseId) === String(file.courseId) && typeof s.text === 'string')
    }))
  return materialIdeas(pages.flat())
}

export function useLessonDesk(router) {
  const course = ref(null)
  const report = ref(null)
  const ideas = ref([])
  const selected = ref(null)
  const prompt = ref('')
  const plan = ref(null)
  const draft = ref(null)
  const presenting = ref(false)
  const edited = computed(() => !!plan.value && Object.keys(plan.value.draft).some(key => draft.value?.[key] !== plan.value.draft[key]))
  const busy = ref('')
  const failure = ref('')
  const topicError = ref('')
  const gap = ref(false)
  const hasMaterials = ref(null)
  const ready = computed(() => !!draft.value && ['question', 'explanation', 'check', 'answer'].every(key => draft.value[key].trim()))
  let operation
  let owner

  function cancel() {
    operation?.abort()
    operation = null
    busy.value = ''
  }

  function choose(topic = null) {
    cancel()
    plan.value = draft.value = null
    presenting.value = false
    selected.value = topic
    prompt.value = promptFor(topic)
    failure.value = ''
    gap.value = false
  }

  function clear() {
    choose()
    owner = null
    course.value = report.value = null
    ideas.value = []
    hasMaterials.value = null
    topicError.value = ''
  }

  // A request can finish after abort (including after account changes).
  // Guard every assignment as well as side effects like opening the projection.
  async function run(action, work) {
    cancel()
    const token = getToken()
    if (!token) {
      clear()
      await router.replace({ name: 'login' })
      return
    }
    if (owner && owner !== token) {
      clear()
      return
    }
    owner = token
    const request = new AbortController()
    operation = request
    const valid = () => operation === request && getToken() === token
    busy.value = action
    failure.value = ''
    try {
      await work(token, request.signal, valid)
    } catch (err) {
      if (!valid() || err.name === 'AbortError') return
      if (await redirectIfUnauthorized(err, router, token) || !valid()) return
      if ([403, 404, 409].includes(err.code)) {
        // A revoked course is deliberately indistinguishable from a missing one.
        choose()
        report.value = hasMaterials.value = null
        ideas.value = []
        topicError.value = '课程权限或讲义已变化，请刷新选题。'
        return
      }
      if (action === 'topics') topicError.value = err.message || '暂时无法读取共性问题。'
      else failure.value = err.message || '未能完成操作，请重试。'
    } finally {
      if (operation === request) {
        operation = null
        busy.value = ''
        if (getToken() !== token) clear()
      }
    }
  }

  function start(courses, preferred) {
    clear()
    const chosen = courses.find(c => String(c.id) === String(preferred))
    course.value = chosen || courses[0] || null
    if (!course.value) return
    return run('topics', async (token, signal, valid) => {
      // No global course selection: prefer a course with published handouts.
      // Never change an explicit selection or query every course of an admin.
      let files = []
      for (const c of chosen ? [chosen] : courses.slice(0, 3)) {
        const { data } = await listCourseMaterials(token, c.id, signal)
        if (!valid()) return
        files = data.filter(f => String(f.courseId) === String(c.id) && f.published && f.parseStatus === 'READY')
        if (files.length) {
          course.value = c
          break
        }
      }
      hasMaterials.value = !!files.length
      const [weekly, materials] = await Promise.allSettled([
        generateWeekly(token, course.value.id, signal), suggestions(token, files, signal),
      ])
      if (!valid()) return
      for (const result of [weekly, materials]) {
        if (result.status === 'rejected' && [401, 403, 404, 409].includes(result.reason?.code)) throw result.reason
      }
      if (weekly.status === 'fulfilled') report.value = weekly.value
      else topicError.value = weekly.reason.message || '暂时无法读取共性问题。'
      if (materials.status === 'fulfilled') ideas.value = materials.value
      else topicError.value += ' 讲义选题读取失败，可手动输入问题。'
      if (!prompt.value && !selected.value) {
        const topic = report.value?.topics.find(t => t.candidate && promptFor(t)) || ideas.value[0] ||
          report.value?.topics.find(t => promptFor(t))
        if (topic) {
          selected.value = topic
          prompt.value = promptFor(topic)
        }
      }
    })
  }

  function generate() {
    const question = prompt.value.trim()
    if (!course.value || !question || busy.value) return
    const topic = question === promptFor(selected.value) ? selected.value : null
    const current = course.value
    gap.value = false
    plan.value = draft.value = null
    return run('generate', async (token, signal, valid) => {
      const result = await askLesson(token, current.id, question, signal)
      if (!valid()) return
      const lesson = composeLesson(result, current.name, question, topic, locationOf)
      if (!lesson) {
        gap.value = true
        failure.value = result.mode === 'empty' ? result.reason : '缺少可用于讲解和检测的知识点。请换一个具体的课程问题。'
        return
      }
      plan.value = lesson
      draft.value = { ...lesson.draft }
    })
  }

  function deliver(action, done) {
    if (!ready.value || busy.value) return
    const snapshot = { ...draft.value }
    return run(action, async (token, signal, valid) => {
      await verifyLessonSources(token, course.value.id, plan.value.sources, signal)
      if (!valid()) return
      if (!ready.value || Object.keys(snapshot).some(key => draft.value[key] !== snapshot[key])) {
        failure.value = '核对期间教案发生了修改，请确认后重试。'
        return
      }
      if (action === 'present') presenting.value = true
      else done()
    })
  }
  return { course, report, ideas, selected, prompt, plan, draft, presenting, busy, failure, topicError, gap,
    hasMaterials, ready, edited, cancel, clear, choose, start, generate, deliver }
}
