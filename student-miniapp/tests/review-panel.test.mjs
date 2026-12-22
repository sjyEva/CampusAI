import assert from 'node:assert/strict'
import { register } from 'node:module'
import { test } from 'node:test'
import { createRenderer, h, nextTick, shallowReactive } from 'vue'
import { getWorkspace } from '../src/api/workspace.js'
import { setToken } from '../src/utils/auth.js'

register('./vue-loader.mjs', import.meta.url)
const { default: StudyReview } = await import('../src/components/StudyReview.vue')

// A small Vue host for action/state tests. Each network call is resolved by the test,
// so a late response can arrive after abort, navigation or an account switch.
const node = (tag, text = '') => ({ tag, text, children: [], props: {}, addEventListener() {}, removeEventListener() {} })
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

function mount(t) {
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
  const app = createApp({ render: () => h(StudyReview, { ...state }) })
  app.component('scroll-view', { render() { return h('scroll-view', this.$slots.default?.()) } })
  app.mount(root)
  t.after(() => app.unmount())
  const button = label => flatten(root).find(el => el.tag === 'button' && content(el) === label)
  return {
    calls, state, button, text: () => content(root),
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
