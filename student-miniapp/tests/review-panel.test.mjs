import assert from 'node:assert/strict'
import { register } from 'node:module'
import { test } from 'node:test'
import { createRenderer, h, nextTick, provide, shallowReactive } from 'vue'
import { memoryKey, useCourseMemory, memoryText, planDefaults, quizMemoryFields, quizTopic } from '../src/api/memory.js'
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
const draft = { status: 'generated', notes: [note] }
const question = { prompt: '选一项', options: ['站会', '冻结需求'], correct: 0, explanation: '解析内容', source }

function mount(t, component) {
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
    chapters: [{ id: null }, { id: 4, title: '第一章' }], materials: [{ id: 'ppt', version: 3, name: source.filename }]
  })
  let memory
  const app = createApp({
    setup() {
      if (component) {
        memory = useCourseMemory(() => state.session, () => state.course, () => state.active)
        provide(memoryKey, memory)
      }
      return () => {
        if (component === CourseMemory) return h(component)
        if (component === CourseAssistant) return h(component, {
          course: state.course, session: state.session, studyTools: true, active: state.active, startView: 'chat'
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

test('double tap starts once and a late outline cannot replace a new tool', async t => {
  const ui = mount(t)
  await ui.tap('梳理知识点', 2)
  assert.equal(ui.calls.length, 1)
  assert.deepEqual(ui.calls[0].data, { chapterId: 4 })
  await ui.tap('笔记')
  await ui.tap('整理笔记')
  await ui.respond(1, draft)
  await ui.respond(0, { status: 'extractive', topics: [{ ...note, title: '过期提纲' }] })
  assert.match(ui.text(), /迭代后回顾/)
  assert.doesNotMatch(ui.text(), /过期提纲/)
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
  await ui.tap('笔记')
  await ui.tap('整理笔记')
  await ui.respond(0, { ...draft, notes: [note, { ...note, source: { ...source, chunkId: 'other' } }] })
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
  await ui.tap('笔记')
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
  await ui.tap('笔记')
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
  await ui.tap('笔记')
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

test('returning to a corrected mistake discards its old answer and suggestion', async t => {
  const ui = mount(t)
  await ui.tap('错题')
  await ui.respond(0, { status: 'personalized', items: [{ key: 'old', prompt: '题干' }] })
  await ui.tap('查看错题解析', 2)
  assert.deepEqual(ui.calls[1].data, { key: 'old' })
  await ui.respond(1, { status: 'extractive', prompt: '题干', selected: '错选', correct: '正确选项', analysis: '旧解析', source })
  assert.match(ui.text(), /我的答案错选.*正确答案正确选项.*旧解析/)
  ui.state.active = false
  await settle()
  ui.state.active = true
  await settle()
  assert.match(ui.calls[2].url, /study\/mistakes$/)
  await ui.respond(2, { status: 'no_evidence', items: [] })
  assert.doesNotMatch(ui.text(), /旧解析|正确选项/)
  assert.match(ui.text(), /错题记录已变化/)
})

test('switching accounts during a save discards the draft and cannot write to either library', async t => {
  const ui = mount(t)
  const original = ui.state.session
  await ui.tap('笔记')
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
