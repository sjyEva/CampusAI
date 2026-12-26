import assert from 'node:assert/strict'
import { register } from 'node:module'
import { test } from 'node:test'
import { createRenderer, h, nextTick, provide, shallowReactive } from 'vue'
import { memoryKey, useCourseMemory, memoryOverview, memoryText, planDefaults, quizMemoryFields, quizTopic } from '../src/api/memory.js'
import { quizMistakeStats, saveQuizAttempts } from '../src/api/quiz-mistakes.js'
import { getWorkspace } from '../src/api/workspace.js'
import { setToken } from '../src/utils/auth.js'

register('./vue-loader.mjs', import.meta.url)
const { default: StudyReview } = await import('../src/components/StudyReview.vue')
const { default: CourseMemory } = await import('../src/components/CourseMemory.vue')
const { default: CourseAssistant } = await import('../src/components/CourseAssistant.vue')

// A small Vue host for action/state tests. Each network call is resolved by the test,
// so a late response can arrive after abort, navigation or an account switch.
const node = (tag, text = '') => ({
  tag, text, children: [], props: {}, events: {},
  addEventListener(type, listener) { this.events[type] = listener },
  removeEventListener(type) { delete this.events[type] }
})
function remove(child) {
  const siblings = child.parent?.children
  if (siblings?.includes(child)) siblings.splice(siblings.indexOf(child), 1)
}
const { createApp } = createRenderer({
  patchProp(el, key, _, value) { el.props[key] = value },
  insert(child, parent, anchor) {
    remove(child)
    child.parent = parent
    parent.children.splice(anchor ? parent.children.indexOf(anchor) : parent.children.length, 0, child)
  },
  remove, createElement: node, createText: text => node('text', text), createComment: () => node('comment'),
  setText(el, text) { el.text = text },
  setElementText(el, text) { el.text = text; el.children = [] },
  parentNode: el => el.parent, nextSibling: el => el.parent.children[el.parent.children.indexOf(el) + 1]
})
const flatten = el => [el, ...el.children.flatMap(flatten)]
const content = el => flatten(el).map(item => item.text).join('').trim()
const settle = async () => { await new Promise(resolve => setImmediate(resolve)); await nextTick() }
const source = { courseId: 5, version: 3, filename: '敏捷实践.pptx', slideNumber: 4, chunkId: 'chunk', materialId: 'ppt', text: '迭代结束后回顾' }
const note = { title: '迭代', chapterTitle: '第一章', summary: '迭代后回顾', quote: '回顾', source }
const draft = { status: 'generated', topics: [note] }
const question = { prompt: '选一项', options: ['站会', '冻结需求'], correct: 0, explanation: '解析内容', source }
const recallSource = { ...source, text: '等价类划分把输入域分成若干子集。' }
const cloze = {
  ...question, source: recallSource, quote: recallSource.text,
  prompt: '按原文填空：____把输入域分成若干子集。', options: ['等价类划分', '边界值分析']
}

function mount(t, component, startView = 'chat', initial = {}) {
  const root = node('root')
  const calls = []
  const storage = new Map()
  const session = { mode: 'live', token: 'dummy', owner: 'student:7' }
  globalThis.uni = {
    getStorageSync: key => storage.get(key), setStorageSync: (key, value) => storage.set(key, value),
    showToast() {}, request(options) { calls.push(options); return { abort() {} } }
  }
  setToken(session.token)
  const state = shallowReactive({
    active: true, session, course: { id: 5, name: '软件工程' }, chapterIndex: 1,
    chapters: [{ id: null }, { id: 4, title: '第一章' }], materials: [{ id: 'ppt', version: 3, name: source.filename }],
    ...initial
  })
  if (state.session.mode === 'demo') setToken('')
  let memory, assistant
  const app = createApp({
    setup() {
      if (component) {
        memory = useCourseMemory(() => state.session, () => state.course, () => state.active)
        provide(memoryKey, memory)
      }
      return () => {
        if (component === CourseMemory) return h(component)
        if (component === CourseAssistant) return h(component, {
          ref: value => { assistant = value },
          course: state.course, session: state.session, studyTools: true, active: state.active, startView
        })
        return h(StudyReview, { ...state })
      }
    }
  })
  app.component('scroll-view', { render() { return h('scroll-view', this.$slots.default?.()) } })
  app.component('picker', { render() { return h('picker', this.$slots.default?.()) } })
  app.mount(root)
  t.after(() => app.unmount())
  const button = label => flatten(root).find(el => el.tag === 'button' && content(el) === label)
  return {
    calls, state, memory, button, text: () => content(root),
    get assistant() { return assistant },
    input: label => flatten(root).find(el => el.props['aria-label'] === label),
    async tap(label, count = 1) {
      const element = button(label)
      assert.ok(element && !element.props.disabled, 'missing or disabled ' + label)
      for (let i = 0; i < count; i++) element.props.onTap()
      await settle()
    },
    async respond(index, data, code = 200) {
      calls[index].success({ statusCode: code, data: { code, data } })
      await settle()
    }
  }
}

test('changing a review tool reports only its route name, including a return to notes from chat', async t => {
  const changes = []
  const ui = mount(t, null, 'chat', { onTool: (...args) => changes.push(args) })
  await ui.tap('自测')
  await ui.tap('错题精练')
  await ui.tap('计划')
  ui.state.initialQuestion = { id: 'private-id', question: '私人问题' }
  await settle()
  assert.deepEqual(changes, [['quiz'], ['mistakes'], ['plan'], ['notes']])
})

test('there is one default notes tool and a late outline cannot replace a new tool', async t => {
  const ui = mount(t)
  assert.ok(ui.button('复习笔记'))
  assert.equal(ui.button('提纲'), undefined)
  assert.equal(ui.button('笔记'), undefined)
  await ui.tap('整理笔记', 2)
  assert.equal(ui.calls.length, 1)
  assert.match(ui.calls[0].url, /\/study\/outline$/)
  assert.deepEqual(ui.calls[0].data, { chapterId: 4 })
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(1, { status: 'extractive', questions: [question] })
  await ui.respond(0, { status: 'extractive', topics: [{ ...note, title: '过期提纲' }] })
  assert.match(ui.text(), /选一项/)
  assert.doesNotMatch(ui.text(), /过期提纲/)
})

test('chapter headings and expandable notes share one request and save all collapsed content', async t => {
  const ui = mount(t)
  ui.state.chapterIndex = 0
  await settle()
  await ui.tap('整理笔记')
  const second = { ...source, materialId: 'other', chunkId: 'other', filename: '测试.pptx', text: '边界值分析关注边界两侧' }
  await ui.respond(0, { ...draft, topics: [
    note,
    { title: '边界值分析', chapterTitle: '第二章', summary: '关注边界两侧', quote: second.text, source: second },
    { ...note, title: '回顾会议', summary: '讨论改进措施' }
  ] })
  assert.match(ui.text(), /第一章.*迭代.*迭代后回顾.*回顾会议.*第二章.*边界值分析/s)
  assert.doesNotMatch(ui.text(), /讨论改进措施|关注边界两侧/)
  await ui.tap('展开全部')
  assert.match(ui.text(), /迭代后回顾.*讨论改进措施.*关注边界两侧/s)
  await ui.tap('收起全部')
  assert.doesNotMatch(ui.text(), /迭代后回顾|讨论改进措施|关注边界两侧/)
  assert.equal(ui.calls.length, 1)
  await ui.tap('确认保存到本机笔记')
  assert.equal(ui.calls.length, 3)
  await ui.respond(1, source)
  await ui.respond(2, second)
  const [saved] = getWorkspace(ui.state.session).library
  assert.match(saved.text, /第一章.*迭代后回顾.*讨论改进措施.*第二章.*关注边界两侧/s)
  assert.match(saved.text, /敏捷实践\.pptx/)
  assert.match(saved.text, /测试\.pptx/)
})

test('an individual section stays folded after returning from the source reader', async t => {
  const ui = mount(t)
  await ui.tap('整理笔记')
  await ui.respond(0, draft)
  assert.match(ui.text(), /迭代后回顾/)
  assert.equal(ui.button('展开全部'), undefined)
  await ui.tap('1迭代')
  assert.doesNotMatch(ui.text(), /迭代后回顾/)
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  await ui.respond(1, source)
  assert.doesNotMatch(ui.text(), /迭代后回顾/)
  await ui.tap('1迭代')
  assert.match(ui.text(), /迭代后回顾/)
  assert.equal(ui.calls.length, 2)
})

test('a linked answer creates a saveable note and can switch back to course materials', async t => {
  const ui = mount(t)
  const linked = { id: 'answer-1', question: '迭代结束后做什么？' }
  ui.state.initialQuestion = linked
  await settle()
  assert.equal(ui.calls.length, 1)
  assert.match(ui.calls[0].url, /\/study\/notes$/)
  assert.deepEqual(ui.calls[0].data, { questionId: linked.id })
  await ui.respond(0, { status: 'generated', title: linked.question, notes: [note] })
  assert.match(ui.text(), /迭代后回顾/)
  await ui.tap('确认保存到本机笔记')
  await ui.respond(1, source)
  const [saved] = getWorkspace(ui.state.session).library
  assert.match(saved.text, /迭代后回顾/)
  await ui.tap('改用课程资料')
  assert.doesNotMatch(ui.text(), /迭代后回顾|已存入本机个人笔记/)
  await ui.tap('整理笔记')
  assert.equal(ui.calls.length, 3)
  assert.match(ui.calls[2].url, /\/study\/outline$/)
  assert.deepEqual(ui.calls[2].data, { chapterId: 4 })
})

test('wrong choice has a distinct static verdict and survives a successful return check', async t => {
  const ui = mount(t)
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(0, { status: 'extractive', questions: [question] })
  assert.doesNotMatch(ui.text(), /解析内容|正确答案/)
  assert.ok(ui.button('提交自测，查看解析').props.disabled)
  await ui.tap('B. 冻结需求')
  await ui.tap('提交自测，查看解析')
  assert.match(ui.text(), /答对 0 \/ 1 题.*站会正确答案.*冻结需求我的答案.*解析内容/)
  assert.equal(ui.button('B. 冻结需求'), undefined)
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  assert.doesNotMatch(ui.text(), /解析内容|冻结需求/)
  await ui.respond(1, source)
  assert.match(ui.text(), /答对 0 \/ 1 题.*解析内容/)
  await ui.tap('重新作答')
  await ui.tap('A. 站会')
  await ui.tap('提交自测，查看解析')
  assert.match(ui.text(), /答对 1 \/ 1 题.*✓ 答对了/)
})

test('returning with one withdrawn citation drops the entire draft before rendering', async t => {
  const ui = mount(t)
  await ui.tap('整理笔记')
  await ui.respond(0, { ...draft, topics: [note, { ...note, source: { ...source, chunkId: 'other' } }] })
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  await ui.respond(1, source)
  assert.doesNotMatch(ui.text(), /迭代后回顾/)
  await ui.respond(2, null, 404)
  assert.match(ui.text(), /不可访问/)
  assert.doesNotMatch(ui.text(), /迭代后回顾|确认保存到本机笔记/)
})

test('a denied citation prevents note persistence even on duplicate confirmation', async t => {
  const ui = mount(t)
  await ui.tap('整理笔记')
  await ui.respond(0, draft)
  await ui.tap('确认保存到本机笔记', 2)
  assert.equal(ui.calls.length, 2)
  await ui.respond(1, null, 403)
  assert.equal(getWorkspace(ui.state.session).library.length, 0)
  assert.doesNotMatch(ui.text(), /迭代后回顾/)
})

test('a duplicate save writes once and the saved receipt survives a valid recheck', async t => {
  const ui = mount(t)
  await ui.tap('整理笔记')
  await ui.respond(0, draft)
  await ui.tap('确认保存到本机笔记', 2)
  await ui.respond(1, source)
  assert.equal(getWorkspace(ui.state.session).library.length, 1)
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  assert.doesNotMatch(ui.text(), /迭代后回顾/)
  await ui.respond(2, source)
  assert.match(ui.text(), /已存入本机个人笔记/)
  assert.equal(ui.button('确认保存到本机笔记'), undefined)
})

test('switching tools while a source is being rechecked cannot restore that old answer', async t => {
  const ui = mount(t)
  await ui.tap('整理笔记')
  await ui.respond(0, draft)
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  await ui.tap('计划')
  await ui.respond(1, source)
  assert.doesNotMatch(ui.text(), /迭代后回顾/)
  assert.ok(ui.button('制定复习计划'))
})

test('an unauthenticated quiz book link opens the local drill and offers a separate login for account tools', async t => {
  const ui = mount(t, null, 'chat', {
    initialTool: 'mistakes', session: { mode: 'demo', owner: 'demo' },
    course: { id: 2, name: '软件工程' }, chapters: [{ id: null }], chapterIndex: 0,
    materials: [{ id: 'note-0', name: '需求分析讲义.txt' }]
  })
  await settle()
  assert.match(ui.text(), /暂无本机自测错题/)
  let login
  uni.navigateTo = ({ url }) => { login = url }
  await ui.tap('登录学生账号 ›')
  assert.equal(login, '/pages/login/index?reviewCourse=2&tool=mistakes')
  await ui.tap('去做智能自测')
  await ui.tap('生成自测题')
  assert.match(ui.text(), /按原文填空.*黑盒测试/s)
  await ui.tap('计划')
  assert.match(ui.text(), /登录后可按学习记忆/)
  assert.equal(ui.button('制定复习计划'), undefined)
  assert.equal(ui.calls.length, 0)
})

test('empty self-test book stays local until the student explicitly switches to homework', async t => {
  const ui = mount(t)
  await ui.tap('错题精练')
  assert.match(ui.text(), /暂无本机自测错题/)
  assert.equal(ui.calls.length, 0)
  await ui.tap('去做智能自测')
  assert.ok(ui.button('生成自测题'))
  await ui.tap('错题精练')
  await ui.tap('课后辨析')
  assert.equal(ui.calls.length, 1)
  assert.match(ui.calls[0].url, /study\/mistakes$/)
  await ui.respond(0, { status: 'no_evidence', items: [] })
  assert.match(ui.text(), /暂无课后练习错题/)
  assert.ok(ui.button('去课后练习'))
  await ui.tap('自测错题')
  assert.match(ui.text(), /暂无本机自测错题/)
  assert.equal(ui.calls.length, 1)
})

test('homework contrast hides the explanation, grades only locally and forgets a corrected item on resume', async t => {
  const ui = mount(t)
  await ui.tap('错题精练')
  await ui.tap('课后辨析')
  await ui.respond(0, { status: 'personalized', items: [{ key: 'old', prompt: '题干' }] })
  await ui.tap('开始辨析', 2)
  assert.equal(ui.calls.length, 2)
  assert.match(ui.calls[1].url, /study\/mistake$/)
  assert.deepEqual(ui.calls[1].data, { key: 'old' })
  await ui.respond(1, { status: 'extractive', prompt: '题干', selected: '错选', correct: '正确选项', analysis: '旧解析', source })
  assert.ok(ui.button('错选'))
  assert.equal(ui.text().split('题干').length, 2)
  assert.ok(ui.button('核对答案').props.disabled)
  await ui.tap('正确选项')
  assert.doesNotMatch(ui.text(), /上次错选\s*错选|正确答案\s*正确选项|旧解析/)
  await ui.tap('核对答案')
  assert.match(ui.text(), /辨析正确.*上次错选\s*错选.*正确答案\s*正确选项.*旧解析/)
  assert.equal(ui.calls.length, 2)
  assert.equal(quizMistakeStats(ui.state.session, ui.state.course).total, 0)
  ui.state.active = false
  await settle()
  assert.doesNotMatch(ui.text(), /旧解析|正确选项/)
  ui.state.active = true
  await settle()
  assert.match(ui.calls[2].url, /study\/mistakes$/)
  await ui.respond(2, { status: 'no_evidence', items: [] })
  assert.doesNotMatch(ui.text(), /旧解析|正确选项|题干/)
  assert.match(ui.text(), /错题记录已变化|暂无课后练习错题/)
  assert.equal(ui.calls.length, 3)
})

test('a homework item without two distinguishable options can still show its original explanation', async t => {
  const ui = mount(t)
  await ui.tap('错题精练')
  await ui.tap('课后辨析')
  await ui.respond(0, { status: 'personalized', items: [{ key: 'blank', prompt: '题干' }] })
  await ui.tap('开始辨析')
  await ui.respond(1, {
    status: 'no_evidence', prompt: '题干', selected: '', correct: '正确选项', analysis: '题库原解析'
  })
  assert.equal(ui.button('核对答案'), undefined)
  assert.doesNotMatch(ui.text(), /正确选项|题库原解析/)
  await ui.tap('先看解析')
  assert.match(ui.text(), /正确答案正确选项.*题库原解析.*未找到匹配课件/)
  assert.equal(ui.calls.length, 2)
})

test('switching accounts during a save discards the draft and cannot write to either library', async t => {
  const ui = mount(t)
  const original = ui.state.session
  await ui.tap('整理笔记')
  await ui.respond(0, draft)
  await ui.tap('确认保存到本机笔记')
  ui.state.session = { mode: 'live', token: 'other', owner: 'student:9' }
  setToken('other')
  await settle()
  await ui.respond(1, source)
  assert.doesNotMatch(ui.text(), /迭代后回顾/)
  assert.equal(getWorkspace(original).library.length + getWorkspace(ui.state.session).library.length, 0)
})

const item = { id: 'm1', kind: 'goal', text: '掌握软件建模', state: 'active', source: '手动', updatedAt: 12000 }
const snapshot = {
  revision: 3, enabled: true, items: [item], suggestions: [], recommendations: ['上次自测仍有难点'],
  goal: item.text, minutesPerDay: 45, examDate: null
}

test('study memory validates time boundaries and selects the remaining exam preparation days', () => {
  for (const bad of ['9', '0', '241', '23.1', '+60', '1e2']) assert.throws(() => memoryText('minutes', bad))
  assert.equal(memoryText('minutes', '240'), '240')
  assert.throws(() => memoryText('exam', '2022-02-28'))
  assert.throws(() => memoryText('exam', '2099-02-30'))
  assert.throws(() => memoryText('goal', 'a'.repeat(101)))
  assert.equal(memoryText('preference', '先看例子\n再看概念'), '先看例子 再看概念')
  const blank = { ...question, prompt: '按原文填空：' + '一段较长的文字'.repeat(20) + '____' }
  assert.match(quizTopic(blank), /^站会 · /)
  assert.ok(quizTopic(blank).length <= 60)
  const plan = examDate => planDefaults({ ...snapshot, examDate }, '2026-12-30')
  assert.equal(plan('2027-01-01').days, '2')
  assert.equal(plan('2027-02-01').days, '14')
  assert.equal(plan('2026-12-30').days, '1')
  assert.equal(plan('2026-12-29').days, '7')
})

test('plan uses active study memory, drops private defaults when paused, and ignores an earlier account', async t => {
  const ui = mount(t, StudyReview)
  assert.deepEqual(ui.calls[0].data, { action: 'read' })
  assert.match(ui.calls[0].url, /courses\/5\/rag\/study\/memory$/)
  ui.state.session = { mode: 'live', owner: 'student:9', token: 'other' }
  setToken('other')
  await settle()
  await ui.respond(0, { ...snapshot, recommendations: ['其他账号的隐私'] })
  assert.doesNotMatch(ui.text(), /其他账号的隐私/)
  await ui.respond(1, snapshot)
  assert.match(ui.text(), /上次自测仍有难点/)
  await ui.tap('计划')
  await ui.tap('制定复习计划')
  assert.deepEqual(ui.calls[2].data, { minutesPerDay: 45, days: 7, goal: item.text, useMemory: true })
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  await ui.respond(3, { ...snapshot, enabled: false })
  assert.doesNotMatch(ui.text(), /上次自测仍有难点/)
  await ui.tap('制定复习计划')
  assert.deepEqual(ui.calls[4].data, { minutesPerDay: 30, days: 7 })
})

test('recording a self-test is voluntary, rechecks the source, and lets the next attempt correct a difficulty', async t => {
  const ui = mount(t, StudyReview)
  await ui.respond(0, snapshot)
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(1, { status: 'extractive', questions: [question] })
  await ui.tap('B. 冻结需求')
  await ui.tap('提交自测，查看解析')
  assert.equal(ui.calls.length, 2)
  await ui.tap('将本题记为难点', 2)
  assert.equal(ui.calls.length, 3)
  await ui.respond(2, source)
  assert.deepEqual(ui.calls[3].data, { action: 'quiz', revision: 3, topic: question.prompt, correct: false, chapterId: 4 })
  await ui.respond(3, { ...snapshot, revision: 4 })
  assert.equal(ui.button('将本题记为难点'), undefined)
  await ui.tap('重新作答')
  await ui.tap('A. 站会')
  await ui.tap('提交自测，查看解析')
  await ui.tap('记录本题已答对')
  await ui.respond(4, source)
  assert.deepEqual(ui.calls[5].data, { action: 'quiz', revision: 4, topic: question.prompt, correct: true, chapterId: 4 })
})

const citedQuestion = {
  ...question, prompt: '按原文填空：' + '本段文字用于定位填空题。'.repeat(8) + '\n____ 的作用是什么？',
  source: { ...source, chunkId: '3798426f-4782-3114-887c-ec6ba41023ac' }
}

test('a real quiz sends its original question and chunk regardless of the chapter filter, while old items stay compatible', () => {
  const fields = quizMemoryFields(citedQuestion, true, 4)
  assert.deepEqual(fields, quizMemoryFields(citedQuestion, true, null))
  assert.equal(fields.prompt, citedQuestion.prompt)
  assert.equal(fields.chunkId, citedQuestion.source.chunkId)
  assert.equal(fields.topic.length, 60)
  assert.equal('chapterId' in fields, false)
  const changed = quizMemoryFields({ ...citedQuestion, prompt: citedQuestion.prompt + '请举例。' }, true, 4)
  assert.equal(changed.topic, fields.topic)
  assert.notEqual(changed.prompt, fields.prompt)
  assert.equal(quizMemoryFields({ ...citedQuestion, prompt: '学'.repeat(2000) }, false).prompt.length, 2000)
  assert.throws(() => quizMemoryFields({ ...citedQuestion, prompt: '学'.repeat(2001) }, false), /2000/)
  assert.deepEqual(quizMemoryFields({ source: citedQuestion.source, topic: '章节回顾' }, false, 4),
    { topic: '章节回顾', correct: false, chapterId: 4 })
  assert.deepEqual(quizMemoryFields({ prompt: '旧题' }, true), { topic: '旧题', correct: true })
})

test('withdrawal during a quiz memory write discards the question without retrying with a weaker identity', async t => {
  const ui = mount(t, StudyReview)
  await ui.respond(0, snapshot)
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(1, { status: 'extractive', questions: [citedQuestion] })
  await ui.tap('B. 冻结需求')
  await ui.tap('提交自测，查看解析')
  await ui.tap('将本题记为难点')
  await ui.respond(2, citedQuestion.source)
  assert.deepEqual(ui.calls[3].data, {
    action: 'quiz', revision: 3, correct: false, topic: quizTopic(citedQuestion),
    chunkId: citedQuestion.source.chunkId, prompt: citedQuestion.prompt
  })
  await ui.respond(3, null, 404)
  assert.deepEqual(ui.calls[4].data, { action: 'read' })
  await ui.respond(4, snapshot)
  assert.equal(ui.calls.length, 5)
  assert.match(ui.text(), /引用已失效/)
  assert.doesNotMatch(ui.text(), /按原文填空|解析内容|已记入学习记忆/)
})

test('a withdrawn quiz source during preflight prevents the memory write entirely', async t => {
  const ui = mount(t, StudyReview)
  await ui.respond(0, snapshot)
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(1, { status: 'extractive', questions: [citedQuestion] })
  await ui.tap('A. 站会')
  await ui.tap('提交自测，查看解析')
  await ui.tap('记录本题已答对')
  await ui.respond(2, null, 410)
  assert.equal(ui.calls.length, 3)
  assert.match(ui.text(), /引用已失效/)
  assert.doesNotMatch(ui.text(), /按原文填空|解析内容|已记入学习记忆/)
})

test('memory pause, restore, edit, delete and clear respect confirmation and revision conflicts', async t => {
  const ui = mount(t, CourseMemory)
  await ui.respond(0, snapshot)
  await ui.tap('暂停', 2)
  assert.deepEqual(ui.calls[1].data, { action: 'pause', revision: 3 })
  await ui.respond(1, { ...snapshot, revision: 4, enabled: false })
  assert.equal(ui.button('修改'), undefined)
  await ui.tap('恢复记忆')
  assert.deepEqual(ui.calls[2].data, { action: 'enable', revision: 4 })
  await ui.respond(2, { ...snapshot, revision: 5 })
  await ui.tap('修改')
  await ui.tap('保存记忆')
  assert.deepEqual(ui.calls[3].data, { action: 'save', revision: 5, text: item.text, kind: item.kind, id: item.id })
  await ui.respond(3, null, 409)
  assert.deepEqual(ui.calls[4].data, { action: 'read' })
  await ui.respond(4, { ...snapshot, revision: 7 })
  assert.match(ui.text(), /核对后重试/)
  uni.showModal = ({ success }) => success({ confirm: false })
  await ui.tap('清空本课记忆')
  assert.equal(ui.calls.length, 5)
  uni.showModal = ({ success }) => success({ confirm: true })
  await ui.tap('删除')
  assert.deepEqual(ui.calls[5].data, { action: 'delete', id: 'm1', revision: 7 })
  await ui.respond(5, { ...snapshot, items: [{ ...item, id: 'm2' }], revision: 8 })
  await ui.tap('清空本课记忆')
  assert.deepEqual(ui.calls[6].data, { action: 'clear', revision: 8 })
})

test('chat preview uses three available priorities and skips expired or verified facts', () => {
  const data = { ...snapshot, examDate: '2026-12-26', minutesPerDay: 60, items: [
    item, { ...item, kind: 'preference', text: '多举例' },
    { ...item, kind: 'difficulty', text: '已掌握的内容', state: 'verified' },
    { ...item, kind: 'difficulty', text: '等价类划分' }
  ] }
  assert.deepEqual(memoryOverview(data, '2026-12-25'), [
    '考试日期 2026-12-26 · 还有 1 天', '每天复习 60 分钟', '学习难点 · 等价类划分'
  ])
  assert.deepEqual(memoryOverview(data, '2026-12-27'), [
    '每天复习 60 分钟', '学习难点 · 等价类划分', '课程目标 · 掌握软件建模'
  ])
  assert.deepEqual(memoryOverview({ ...data, enabled: false }), [])
  assert.deepEqual(memoryOverview({ enabled: true, items: [] }), [])
  assert.deepEqual(memoryOverview({ enabled: true, items: [item] }), ['课程目标 · 掌握软件建模'])
})

test('chat shows three of four memories while management retains every full entry', async t => {
  const ui = mount(t, CourseAssistant)
  const entries = [
    { ...item, id: 'p', kind: 'preference', text: '喜欢代码示例' },
    { ...item, id: 'd', kind: 'difficulty', text: '分不清边界值和等价类' },
    { ...item, id: 'm', kind: 'minutes', text: '60' },
    { ...item, id: 'e', kind: 'exam', text: '2099-02-03' }
  ]
  await ui.respond(0, { ...snapshot, items: entries, goal: '', examDate: entries[3].text, minutesPerDay: 60 })
  assert.match(ui.text(), /已确认记忆 · 4 条.*考试日期 2099-02-03.*每天复习 60 分钟.*分不清边界值和等价类.*已读取 4 条记忆/)
  assert.doesNotMatch(ui.text(), /讲解偏好|喜欢代码示例/)
  await ui.tap('查看全部与修改 ›')
  assert.match(ui.text(), /已记住 · 4/)
  for (const entry of entries) assert.ok(ui.text().includes(entry.text))
  assert.deepEqual(ui.memory.data.items, entries)
  assert.equal(ui.calls.length, 1)
})

test('back from review memory dismisses the editor first, then closes the drawer without opening chat', async t => {
  const ui = mount(t, CourseAssistant, '')
  await ui.respond(0, snapshot)
  assert.ok(ui.button('···课程问答'))
  ui.assistant.openMemory()
  await settle()
  await ui.tap('＋ 添加记忆')
  assert.ok(ui.button('保存记忆'))
  assert.equal(ui.assistant.back(), true)
  await settle()
  assert.ok(ui.button('＋ 添加记忆'))
  assert.equal(ui.input('返回问答'), undefined)
  ui.input('返回智能复习').props.onTap()
  await settle()
  assert.ok(ui.button('···课程问答'))
  assert.equal(ui.input('课程问题'), undefined)
  assert.equal(ui.assistant.back(), false)
})

test('closing review memory does not affect a later chat memory visit or its unsent draft', async t => {
  globalThis.document = { activeElement: null }
  t.after(() => { delete globalThis.document })
  const ui = mount(t, CourseAssistant, '')
  await ui.respond(0, snapshot)
  ui.assistant.openMemory()
  await settle()
  await ui.tap('收起')
  await ui.tap('···课程问答')
  await ui.respond(1, snapshot)
  const input = ui.input('课程问题')
  input.value = '还没发出的提问'
  input.events.input({ target: input })
  await settle()
  await ui.tap('记忆')
  assert.ok(ui.button('＋ 添加记忆'))
  ui.input('返回问答').props.onTap()
  await settle()
  assert.equal(ui.input('课程问题').value, '还没发出的提问')
  // Reset the draft in the component's shared per-session conversation.
  const draft = ui.input('课程问题')
  draft.value = ''
  draft.events.input({ target: draft })
  await ui.tap('记忆')
  await ui.tap('收起')
  assert.ok(ui.button('···课程问答'))
  assert.equal(ui.assistant.back(), false)
})

test('one private turn omits personalization and extraction, then a new turn suggests without saving', async t => {
  // Vue's v-model checks focus while clearing the submitted input.
  globalThis.document = { activeElement: null }
  t.after(() => { delete globalThis.document })
  const ui = mount(t, CourseAssistant)
  await ui.respond(0, snapshot)
  await ui.tap('本次不记')
  const send = async question => {
    const input = ui.input('课程问题')
    input.value = question
    input.events.input({ target: input })
    await settle()
    await ui.tap('发送')
  }
  await send('本次提问')
  await ui.respond(1, { studyTools: true })
  assert.equal('useMemory' in ui.calls[2].data, false)
  await ui.respond(2, { questionId: 'q1', answer: '回答' })
  assert.equal(ui.calls.length, 3)
  await send('我喜欢先看例子')
  assert.equal(ui.calls[3].data.useMemory, true)
  await ui.respond(3, { questionId: 'q2', answer: '回答' })
  assert.deepEqual(ui.calls[4].data, { action: 'extract', questionId: 'q2', revision: 3 })
  const suggestion = { questionId: 'q2', kind: 'preference', text: '先看例子' }
  await ui.respond(4, { ...snapshot, suggestions: [suggestion] })
  assert.equal(ui.calls.length, 5)
  assert.match(ui.text(), /记忆建议待确认/)
  await ui.tap('记忆')
  await ui.tap('确认记住', 2)
  assert.deepEqual(ui.calls[5].data, { action: 'save', ...suggestion, revision: 3 })
})

test('a delayed extraction cannot block pausing, restore a suggestion after clear or follow a course switch', async t => {
  const ui = mount(t, CourseMemory)
  const suggestions = [{ questionId: 'q2', kind: 'preference', text: '先看例子' }]
  await ui.respond(0, snapshot)
  const first = ui.memory.run('extract', { questionId: 'q2' })
  await ui.tap('暂停')
  await ui.respond(2, { ...snapshot, enabled: false, revision: 4 })
  await ui.respond(1, { ...snapshot, suggestions })
  assert.equal(await first, false)
  assert.doesNotMatch(ui.text(), /先看例子|正在整理记忆建议/)
  await ui.tap('恢复记忆')
  await ui.respond(3, { ...snapshot, revision: 5 })
  const second = ui.memory.run('extract', { questionId: 'q2' })
  uni.showModal = ({ success }) => success({ confirm: true })
  await ui.tap('清空本课记忆')
  await ui.respond(5, { ...snapshot, items: [], revision: 6 })
  await ui.respond(4, { ...snapshot, suggestions, revision: 5 })
  assert.equal(await second, false)
  const third = ui.memory.run('extract', { questionId: 'q2' })
  ui.state.course = { id: 6, name: '数据库' }
  await settle()
  assert.match(ui.calls[7].url, /courses\/6\/rag\/study\/memory$/)
  await ui.respond(7, { ...snapshot, items: [], revision: 6 })
  await ui.respond(6, { ...snapshot, suggestions, revision: 6 })
  assert.equal(await third, false)
  assert.doesNotMatch(ui.text(), /先看例子|掌握软件建模/)
})

const stats = ui => quizMistakeStats(ui.state.session, ui.state.course)

async function respondSource(ui, index, data) {
  assert.equal(ui.calls.length, index + 1)
  assert.match(ui.calls[index].url, /\/sources\/chunk$/)
  assert.equal(ui.calls[index].method, 'GET')
  await ui.respond(index, data)
}

async function typeRecall(ui, value) {
  ui.input('填入原文关键词').props.onInput({ detail: { value } })
  await settle()
}

test('a wrong self-test answer becomes a shuffled retry, rechecked before correction', async t => {
  const ui = mount(t)
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(0, { status: 'extractive', questions: [question] })
  await ui.tap('B. 冻结需求')
  await ui.tap('提交自测，查看解析')
  assert.match(ui.text(), /错题已保存到/)
  await ui.tap('错题精练')
  assert.doesNotMatch(ui.text(), /冻结需求/)
  await respondSource(ui, 1, source)
  assert.ok(ui.button('冻结需求'))
  assert.doesNotMatch(ui.text(), /上次错选|正确答案|解析内容/)
  await ui.tap('站会')
  await ui.tap('核对答案', 2)
  assert.equal(stats(ui).total, 1)
  assert.doesNotMatch(ui.text(), /已订正|解析内容/)
  await respondSource(ui, 2, source)
  assert.match(ui.text(), /已订正.*上次错选冻结需求.*正确答案站会.*解析内容/)
  assert.equal(stats(ui).total, 0)
  await ui.tap('完成精练')
  assert.match(ui.text(), /暂无本机自测错题/)
  assert.equal(ui.calls.length, 3)
})

test('cloze recall accepts a typed retry, remembers a local cause and never writes grades or course memory', async t => {
  const ui = mount(t, StudyReview)
  await ui.respond(0, snapshot)
  const memoryBefore = JSON.stringify(ui.memory.data)
  saveQuizAttempts(ui.state.session, ui.state.course, [cloze], [1])
  await ui.tap('错题精练')
  await respondSource(ui, 1, recallSource)
  assert.match(ui.text(), /____把输入域分成若干子集/)
  assert.doesNotMatch(ui.text(), /等价类划分|边界值分析|5 个汉字|正确答案|解析内容|概念混淆/)
  assert.ok(ui.button('核对答案').props.disabled)
  await ui.tap('给个提示')
  assert.match(ui.text(), /5 个汉字/)
  await typeRecall(ui, '输入域划分')
  await ui.tap('核对答案', 2)
  assert.equal(stats(ui).repeated, 0)
  await respondSource(ui, 2, recallSource)
  assert.match(ui.text(), /本次答案输入域划分.*上次错选边界值分析.*正确答案等价类划分.*解析内容/)
  assert.ok(ui.button('将本题记为难点'))
  for (const cause of ['概念混淆', '漏看条件', '记不清', '审题失误']) assert.ok(ui.button(cause))
  await ui.tap('概念混淆')
  assert.match(ui.text(), /把两个概念并排写下.*「边界值分析」.*「等价类划分」/)
  assert.ok(ui.text().includes(recallSource.text))
  assert.deepEqual(stats(ui), { total: 1, repeated: 1, topCause: '概念混淆', topCount: 1 })
  await ui.tap('再试一次')
  await respondSource(ui, 3, recallSource)
  assert.doesNotMatch(ui.text(), /输入域划分|等价类划分|解析内容|把两个概念并排写下|5 个汉字/)
  assert.ok(ui.button('核对答案').props.disabled)
  await typeRecall(ui, ' 等价类划分 ')
  await ui.tap('核对答案')
  await respondSource(ui, 4, recallSource)
  assert.match(ui.text(), /已订正/)
  assert.ok(ui.button('记录本题已答对'))
  assert.equal(stats(ui).total, 0)
  assert.equal(ui.calls.length, 5)
  assert.equal(JSON.stringify(ui.memory.data), memoryBefore)
})

test('reading an explanation keeps the item and its count, then a choice retry advances to the next item', async t => {
  const ui = mount(t)
  saveQuizAttempts(ui.state.session, ui.state.course, [question, cloze], [1, 1])
  await ui.tap('错题精练')
  await respondSource(ui, 0, recallSource)
  const before = stats(ui)
  await ui.tap('先看解析', 2)
  assert.doesNotMatch(ui.text(), /等价类划分|解析内容/)
  await respondSource(ui, 1, recallSource)
  assert.match(ui.text(), /本次只看解析.*正确答案等价类划分.*解析内容/)
  assert.deepEqual(stats(ui), before)
  await ui.tap('再试一次')
  await respondSource(ui, 2, recallSource)
  await ui.tap('看选项')
  assert.ok(ui.button('边界值分析'))
  await ui.tap('等价类划分')
  await ui.tap('核对答案')
  await respondSource(ui, 3, recallSource)
  assert.equal(stats(ui).total, 1)
  await ui.tap('继续下一题')
  await respondSource(ui, 4, source)
  assert.match(ui.text(), /选一项/)
  assert.ok(ui.button('站会'))
  assert.doesNotMatch(ui.text(), /等价类划分|解析内容|正确答案/)
  assert.equal(ui.calls.length, 5)
})

test('only explicit confirmation updates the original learning memory after a local correction', async t => {
  const ui = mount(t, StudyReview)
  await ui.respond(0, snapshot)
  saveQuizAttempts(ui.state.session, ui.state.course, [citedQuestion], [1])
  await ui.tap('错题精练')
  await ui.respond(1, citedQuestion.source)
  await ui.tap('站会')
  await ui.tap('核对答案')
  await ui.respond(2, citedQuestion.source)
  assert.equal(stats(ui).total, 0)
  assert.equal(ui.calls.length, 3)
  await ui.tap('记录本题已答对', 2)
  assert.equal(ui.calls.length, 4)
  assert.ok(ui.calls[3].url.endsWith('/sources/' + citedQuestion.source.chunkId))
  await ui.respond(3, citedQuestion.source)
  assert.deepEqual(ui.calls[4].data, { action: 'quiz', revision: 3, ...quizMemoryFields(citedQuestion, true) })
  await ui.respond(4, { ...snapshot, revision: 4 })
  assert.match(ui.text(), /已记入学习记忆/)
  assert.equal(ui.calls.length, 5)
})

test('a changed source cannot reveal the old quotation or clear a pending correction', async t => {
  const ui = mount(t)
  saveQuizAttempts(ui.state.session, ui.state.course, [cloze], [1])
  await ui.tap('错题精练')
  await respondSource(ui, 0, recallSource)
  await typeRecall(ui, '等价类划分')
  await ui.tap('核对答案')
  await respondSource(ui, 1, { ...recallSource, text: '新版讲义' })
  assert.match(ui.text(), /资料已变化/)
  assert.ok(ui.button('重新核对'))
  assert.doesNotMatch(ui.text(), /输入域|等价类划分|边界值分析|解析内容/)
  assert.equal(stats(ui).total, 1)
})

test('filtering repeated misses only shows unresolved repeats and rechecks the source on each switch', async t => {
  const ui = mount(t)
  saveQuizAttempts(ui.state.session, ui.state.course, [question], [1])
  saveQuizAttempts(ui.state.session, ui.state.course, [question, cloze], [1, 1])
  await ui.tap('错题精练')
  await respondSource(ui, 0, recallSource)
  assert.match(ui.text(), /待练2.*反复出错1/)
  assert.ok(ui.input('填入原文关键词'))
  await ui.tap('只练反复错题')
  await respondSource(ui, 1, source)
  assert.match(ui.text(), /累计答错 2 次.*选一项/)
  assert.ok(ui.button('下一题').props.disabled)
  await ui.tap('查看全部错题')
  await respondSource(ui, 2, recallSource)
  assert.ok(ui.input('填入原文关键词'))
  assert.equal(stats(ui).total, 2)
})

test('finishing the repeat filter keeps other mistakes available without replaying a corrected answer', async t => {
  const ui = mount(t)
  saveQuizAttempts(ui.state.session, ui.state.course, [question], [1])
  saveQuizAttempts(ui.state.session, ui.state.course, [question, cloze], [1, 1])
  await ui.tap('错题精练')
  await respondSource(ui, 0, recallSource)
  await ui.tap('只练反复错题')
  await respondSource(ui, 1, source)
  await ui.tap('站会')
  await ui.tap('核对答案')
  await respondSource(ui, 2, source)
  await ui.tap('完成精练')
  assert.match(ui.text(), /反复出错的题都已订正/)
  assert.doesNotMatch(ui.text(), /冻结需求|站会|解析内容/)
  assert.equal(stats(ui).total, 1)
  await ui.tap('查看全部错题')
  await respondSource(ui, 3, recallSource)
  assert.ok(ui.input('填入原文关键词'))
})

test('returning to the homework selector clears the outcome without a new submission', async t => {
  const ui = mount(t)
  await ui.tap('错题精练')
  await ui.tap('课后辨析')
  await ui.respond(0, { status: 'personalized', items: [{ key: 'a', prompt: '题一' }, { key: 'b', prompt: '题二' }] })
  await ui.tap('开始辨析')
  await ui.respond(1, { status: 'no_evidence', prompt: '题一', selected: '错选', correct: '应选', analysis: '第一题解析' })
  await ui.tap('先看解析')
  await ui.tap('辨析下一题', 2)
  assert.deepEqual(ui.calls[2].data, { key: 'b' })
  await ui.respond(2, { status: 'no_evidence', prompt: '题二', selected: '甲', correct: '乙', analysis: '第二题解析' })
  assert.doesNotMatch(ui.text(), /第一题解析|第二题解析|错选甲|正确答案/)
  assert.ok(ui.button('核对答案').props.disabled)
  await ui.tap('返回选题')
  assert.ok(ui.button('开始辨析'))
  assert.match(ui.text(), /题二/)
  assert.equal(ui.calls.length, 3)
})

test('leaving a drill while verifying an answer cancels the local correction', async t => {
  const ui = mount(t)
  saveQuizAttempts(ui.state.session, ui.state.course, [question], [1])
  await ui.tap('错题精练')
  await respondSource(ui, 0, source)
  await ui.tap('站会')
  await ui.tap('核对答案')
  await ui.tap('自测')
  await respondSource(ui, 1, source)
  assert.ok(ui.button('生成自测题'))
  assert.doesNotMatch(ui.text(), /已订正|解析内容|冻结需求/)
  assert.equal(stats(ui).total, 1)
})

test('switch source during load, retract and remove stale self-test', async t => {
  const ui = mount(t)
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(0, { status: 'generated', questions: [question] })
  await ui.tap('B. 冻结需求')
  await ui.tap('提交自测，查看解析')
  await ui.tap('错题精练')
  await ui.tap('课后辨析')
  await ui.respond(2, { status: 'no_evidence', items: [] })
  await ui.respond(1, source)
  assert.doesNotMatch(ui.text(), /冻结需求/)
  await ui.tap('自测错题')
  await ui.respond(3, source)
  assert.match(ui.text(), /冻结需求/)
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  assert.doesNotMatch(ui.text(), /冻结需求/)
  await ui.respond(4, null, 404)
  assert.doesNotMatch(ui.text(), /冻结需求/)
  assert.match(ui.text(), /资料已变化/)
  uni.showModal = ({ success }) => success({ confirm: true })
  await ui.tap('移除')
  assert.match(ui.text(), /暂无本机自测错题/)
})

test('informative no-evidence state', async t => {
  const ui = mount(t)
  await ui.tap('自测')
  await ui.tap('生成自测题')
  await ui.respond(0, { status: 'no_evidence', questions: [] })
  assert.match(ui.text(), /请选择包含概念、方法或例题的讲义/)
})

test('new chat shows the confirmed exam and refreshes it without exposing private turns in history', async t => {
  globalThis.document = { activeElement: null }
  t.after(() => { delete globalThis.document })
  const ui = mount(t, CourseAssistant)
  const exam = { ...item, kind: 'exam', text: '2099-02-03' }
  const active = { ...snapshot, items: [exam, item], examDate: exam.text, revision: 23 }
  await ui.respond(0, active)
  if (ui.button('新对话')) {
    await ui.tap('新对话')
    await ui.respond(1, active)
  }
  assert.match(ui.text(), /考试日期 2099-02-03/)
  assert.match(ui.text(), /掌握软件建模/)
  await ui.tap('本次不记')
  assert.doesNotMatch(ui.text(), /2099-02-03/)
  await ui.tap('取消')
  const box = ui.input('课程问题')
  box.value = '我的考试日期是什么时候'
  box.events.input({ target: box })
  await settle()
  await ui.tap('发送')
  let idx = ui.calls.length - 1
  if (ui.calls[idx].url.endsWith('/capabilities')) await ui.respond(idx++, { studyTools: true })
  assert.equal(ui.calls[idx].data.useMemory, true)
  await ui.respond(idx, { status: 'personal_memory', answer: '你记录的考试日期是 2099-02-03。', citations: [] })
  assert.match(ui.text(), /来自本课学习记忆/)
  assert.match(ui.text(), /你记录的考试日期是 2099-02-03/)
  assert.doesNotMatch(ui.text(), /当前后端未保存/)
  assert.equal(ui.calls.length, idx + 1)
  await ui.tap('新对话')
  assert.deepEqual(ui.calls[++idx].data, { action: 'read' })
  await ui.respond(idx, { ...active, revision: 24, examDate: '2099-02-05', items: [{ ...exam, text: '2099-02-05' }] })
  assert.doesNotMatch(ui.text(), /2099-02-03|我的考试日期是什么时候/)
  assert.match(ui.text(), /2099-02-05/)
})

test('pending memories are combined across turns but never shown as confirmed facts', async t => {
  const ui = mount(t, CourseMemory)
  const one = { kind: 'difficulty', text: '分不清类与对象', questionId: 'one' }
  const two = { kind: 'minutes', text: '55', questionId: 'two' }
  await ui.respond(0, snapshot)
  const first = ui.memory.run('extract', { questionId: 'one' })
  await ui.respond(1, { ...snapshot, suggestions: [one] })
  await first
  const second = ui.memory.run('extract', { questionId: 'two' })
  await ui.respond(2, { ...snapshot, suggestions: [{ ...one, questionId: 'two' }, two] })
  await second
  assert.equal(ui.memory.suggestions.length, 2)
  const refresh = ui.memory.run('read')
  await ui.respond(3, snapshot)
  await refresh
  assert.equal(ui.memory.suggestions.length, 2)
  assert.deepEqual(ui.memory.data.items, [item])
  const change = ui.memory.run('read')
  await ui.respond(4, { ...snapshot, revision: 4, items: [] })
  await change
  assert.equal(ui.memory.suggestions.length, 0)
})

const preferenceText = '我喜欢简单的回答'
const preferenceReply = {
  status: 'personal_memory', reason: 'preference_suggestion', answer: '要把这条讲解偏好加入本课记忆吗？', citations: []
}
const savedPreference = { ...item, kind: 'preference', id: 'p1', text: preferenceText, source: '对话' }
const afterConfirm = { ...snapshot, revision: 4, items: [savedPreference, item] }

async function preferenceChat(t) {
  globalThis.document = { activeElement: null }
  t.after(() => { delete globalThis.document })
  const ui = mount(t, CourseAssistant)
  await ui.respond(0, snapshot)
  if (ui.button('新对话')) {
    await ui.tap('新对话')
    await ui.respond(1, snapshot)
  }
  ui.ask = async (question = preferenceText) => {
    const input = ui.input('课程问题')
    input.value = question
    input.events.input({ target: input })
    await settle()
    await ui.tap('发送')
    let index = ui.calls.length - 1
    if (ui.calls[index].url.endsWith('/capabilities')) await ui.respond(index++, { studyTools: true })
    assert.match(ui.calls[index].url, /\/ask$/)
    return index
  }
  return ui
}

test('a private preference can be confirmed inline without retrieving slides or replacing the current follow-up', async t => {
  const ui = await preferenceChat(t)
  const first = await ui.ask('什么是需求分析？')
  await ui.respond(first, { status: 'generated', questionId: 'question', answer: '课程回答', citations: [source] })
  assert.equal(ui.calls[first + 1].data.action, 'extract')
  await ui.tap('接着追问')
  const index = await ui.ask()
  assert.equal(ui.calls[index].data.useMemory, true)
  assert.equal(ui.calls[index].data.parentQuestionId, 'question')
  await ui.respond(index, preferenceReply)
  assert.equal(ui.calls.length, index + 1)
  assert.match(ui.text(), /我喜欢简单的回答.*讲解偏好.*确认记住.*忽略/)
  assert.doesNotMatch(ui.text(), /当前后端未保存|已记住你的讲解偏好/)
  assert.deepEqual(ui.memory.data.items, [item])
  // A delayed question-based suggestion must not replace the direct one.
  await ui.respond(first + 1, { ...snapshot, suggestions: [
    { kind: 'preference', questionId: 'question', text: '喜欢简单的回答。' }
  ] })
  assert.equal(ui.memory.suggestions.length, 1)
  await ui.tap('确认记住', 2)
  assert.equal(ui.calls.length, index + 2)
  assert.deepEqual(ui.calls[index + 1].data, { action: 'confirmPreference', text: preferenceText, revision: 3 })
  await ui.respond(index + 1, afterConfirm)
  assert.match(ui.text(), /已记住你的讲解偏好/)
  assert.equal(ui.memory.suggestions.length, 0)
  assert.equal(ui.button('确认记住'), undefined)
  const next = await ui.ask('那它的作用是什么？')
  assert.equal(ui.calls[next].data.parentQuestionId, 'question')
  await ui.respond(next, { status: 'no_evidence', answer: '未找到相关资料' })
})

test('private suggestions survive a new chat, can be confirmed in memory, and are not offered again when saved', async t => {
  const ui = await preferenceChat(t)
  await ui.respond(await ui.ask(), preferenceReply)
  await ui.respond(await ui.ask(), preferenceReply)
  assert.equal(ui.memory.suggestions.length, 1)
  await ui.tap('新对话')
  await ui.respond(ui.calls.length - 1, snapshot)
  assert.match(ui.text(), /1 条记忆建议待确认.*我喜欢简单的回答/)
  await ui.tap('记忆')
  await ui.tap('确认记住')
  assert.deepEqual(ui.calls.at(-1).data, { action: 'confirmPreference', text: preferenceText, revision: 3 })
  await ui.respond(ui.calls.length - 1, afterConfirm)
  assert.match(ui.text(), /已记住 · 2.*我喜欢简单的回答/)
  assert.equal(ui.memory.suggestions.length, 0)
  ui.assistant.back()
  await settle()
  await ui.respond(await ui.ask(), { ...preferenceReply, reason: 'preference_saved', answer: '已记住这条讲解偏好。' })
  assert.match(ui.text(), /已记住这条讲解偏好/)
  assert.equal(ui.button('确认记住'), undefined)
  assert.equal(ui.memory.suggestions.length, 0)
})

test('ignoring a preference does not write, and a stale or opted-out answer cannot recreate it', async t => {
  const ui = await preferenceChat(t)
  const index = await ui.ask()
  await ui.respond(index, preferenceReply)
  await ui.tap('忽略')
  assert.match(ui.text(), /这条建议未保存/)
  assert.equal(ui.calls.length, index + 1)
  assert.equal(ui.memory.suggestions.length, 0)
  await ui.tap('本次不记')
  const off = await ui.ask()
  assert.equal(ui.calls[off].data.useMemory, undefined)
  await ui.respond(off, preferenceReply)
  assert.equal(ui.memory.suggestions.length, 0)
  await ui.tap('取消')
  const old = await ui.ask()
  ui.state.course = { id: 6, name: '数据库' }
  await settle()
  await ui.respond(old + 1, snapshot)
  await ui.respond(old, preferenceReply)
  assert.equal(ui.memory.suggestions.length, 0)
  assert.doesNotMatch(ui.text(), /我喜欢简单的回答|确认记住/)
})

test('a stale preference confirmation reloads a paused snapshot and never claims a successful save', async t => {
  const ui = await preferenceChat(t)
  await ui.respond(await ui.ask(), preferenceReply)
  await ui.tap('确认记住')
  const index = ui.calls.length - 1
  await ui.respond(index, null, 409)
  assert.deepEqual(ui.calls[index + 1].data, { action: 'read' })
  await ui.respond(index + 1, { ...snapshot, enabled: false, revision: 4 })
  assert.match(ui.text(), /核对后重试/)
  assert.doesNotMatch(ui.text(), /我喜欢简单的回答|确认记住|已记住你的讲解偏好/)
  assert.equal(ui.memory.suggestions.length, 0)
})
