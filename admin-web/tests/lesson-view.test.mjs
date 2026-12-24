import { register } from 'node:module'
import assert from 'node:assert/strict'
import test from 'node:test'
import { createRenderer, h, markRaw, nextTick } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'

register('./lesson-loader.mjs', import.meta.url)
const { default: Desk } = await import('../src/views/WeeklyView.vue')
const { useLessonDesk } = await import('../src/composables/lessonDesk.js')

// Local Vue host for the teacher flow. No real account, network, downloads or browser required.
const node = (tag, text = '') => ({
  tag, text, children: [], props: {}, value: '', focus() {}, addEventListener() {}, removeEventListener() {},
  setAttribute() {}, removeAttribute() {}, showModal() {}, close() {}, contentWindow: markRaw({}),
})
function remove(child) {
  const list = child.parent?.children
  if (list?.includes(child)) list.splice(list.indexOf(child), 1)
}
const flat = node => [node, ...node.children.flatMap(flat)]
const text = node => flat(node).map(n => n.text).join('').trim()
const tick = async () => { await new Promise(resolve => setImmediate(resolve)); await nextTick() }
test('teacher chooses a real topic, reviews the draft, changes exercise and opens a clean projection', async t => {
  const root = node('root'), body = node('body')
  const events = {}
  const { createApp } = createRenderer({
    createElement: node, createText: str => node('text', str), createComment: () => node('comment'),
    insert(el, parent, anchor) {
      remove(el)
      el.parent = parent
      parent.children.splice(anchor ? parent.children.indexOf(anchor) : parent.children.length, 0, el)
    },
    querySelector: name => name === 'body' ? body : null,
    remove, parentNode: el => el.parent, nextSibling: el => el.parent?.children[el.parent.children.indexOf(el) + 1],
    setElementText(el, str) { el.text = str; el.children = [] }, setText(el, str) { el.text = str },
    patchProp(el, key, _, value) { el.props[key] = value },
  })
  globalThis.sessionStorage = { getItem: () => 'teacher' }
  globalThis.document = { activeElement: null }
  globalThis.window = {
    addEventListener: (name, fn) => { events[name] = fn },
    removeEventListener: name => { delete events[name] },
  }
  const quote = '验收标准应写明前置条件、触发操作和预期结果。'
  const file = { id: '10000000-0000-4000-8000-000000000001', version: 1, filename: '第1课.txt', published: true, parseStatus: 'READY', courseId: 2 }
  const source = { ...file, materialId: file.id, chunkId: '20000000-0000-4000-8000-000000000002', text: quote }
  const answer = { status: 'generated', citations: [source], evidence: [{ source }], claims: [
    { chunkId: source.chunkId, text: quote, quote, quoteStart: 0, quoteEnd: quote.length, citationNumber: 1 },
  ] }
  const topic = { title: '验收标准', intent: '概念', activity: '先复述', candidate: { filename: file.filename, version: 1 }, people: 3, count: 3 }
  const firstCourse = Promise.withResolvers()
  const verifying = Promise.withResolvers()
  t.mock.method(globalThis, 'fetch', async url => {
    if (url.endsWith('/1/rag/materials')) return firstCourse.promise
    if (url.endsWith(source.chunkId)) await verifying.promise
    const data = url.endsWith('/courses') ? [{ id: 1, name: '数据结构' }, { id: 2, name: '软件工程' }]
      : url.endsWith('/materials') ? [file]
        : url.includes('/preview?') ? { sources: [source] } : url.endsWith('/teaching-weekly') ? { minPeople: 3, topics: [topic] }
          : url.endsWith('/ask') ? answer : url.endsWith(source.chunkId) ? source : null
    assert.ok(data, url)
    return Response.json({ code: 200, data })
  })
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/weekly', component: Desk }] })
  await router.push('/weekly')
  const app = createApp({ render: () => h(RouterView) })
  for (const tag of ['el-select', 'el-option', 'el-button']) {
    app.component(tag, { render() { return h(tag, this.$slots.default?.()) } })
  }
  app.use(router)
  app.mount(root)
  t.after(() => { app.unmount(); delete globalThis.window; delete globalThis.document; delete globalThis.sessionStorage })
  const click = async str => {
    const n = flat(root).find(el => el.tag === 'button' && text(el).includes(str))
    assert.ok(n && !n.props.disabled, 'missing button: ' + str)
    await n.props.onClick({ preventDefault() {} })
    await tick()
  }
  await tick()
  const prompt = flat(root).find(n => n.tag === 'textarea')
  assert.ok(prompt.props.disabled)
  prompt.props.onInput({ target: { value: '第一门课的问题' } })
  firstCourse.resolve(Response.json({ code: 200, data: [] }))
  await tick()
  assert.match(text(root), /3 名学生/)
  assert.doesNotMatch(text(root), /练习正确率|课程进入/)
  assert.equal(flat(root).find(n => n.tag === 'textarea').props.value, '验收标准是什么？')
  await flat(root).find(n => n.tag === 'form').props.onSubmit({ preventDefault() {} })
  await tick()
  assert.match(text(root), /找出遗漏/)
  await click('换一道')
  assert.match(text(root), /概念回忆/)
  await click('编辑教案')
  assert.equal(flat(root).filter(n => n.tag === 'textarea').length, 4)
  const presentation = click('课堂演示')
  await tick()
  assert.ok(flat(root).filter(n => n.tag === 'textarea').every(n => n.props.disabled))
  verifying.resolve()
  await presentation
  const frame = flat(body).find(n => n.tag === 'iframe')
  assert.equal(frame.props.sandbox, 'allow-scripts')
  assert.match(frame.props.srcdoc, /预期结果/)
  assert.doesNotMatch(frame.props.srcdoc, /名学生|先复述|teacher/)
  events.message({ source: frame.contentWindow, data: 'campusai:close-lesson' })
  await tick()
  assert.ok(!flat(body).some(n => n.tag === 'iframe'))
  assert.match(text(root), /随堂检测/)
})

test('a missing course during parallel reads cannot publish the other request’s topic or evidence', async t => {
  globalThis.sessionStorage = { getItem: () => 'teacher' }
  t.after(() => { delete globalThis.sessionStorage })
  const file = { id: 'abc', courseId: 2, version: 1, filename: '工程.txt', published: true, parseStatus: 'READY' }
  const topic = { title: '验收标准', intent: '概念', count: 4, people: 3 }
  let revoked
  t.mock.method(globalThis, 'fetch', async url => {
    if (url.includes(revoked)) return Response.json({ code: 404, msg: '无权查看' }, { status: 404 })
    return Response.json({ code: 200, data: url.endsWith('/materials') ? [file] :
      url.endsWith('/teaching-weekly') ? { minPeople: 3, topics: [topic] } :
      { sources: [{ ...file, materialId: file.id, text: '验收标准应写明前置条件、触发操作和预期结果。' }] } })
  })
  for (revoked of ['/preview?', '/teaching-weekly']) {
    const desk = useLessonDesk({})
    await desk.start([{ id: 2, name: '软件工程' }])
    assert.match(desk.topicError.value, /刷新选题/)
    assert.equal(desk.report.value, null)
    assert.deepEqual(desk.ideas.value, [])
    assert.equal(desk.prompt.value, '')
  }
})

test('rejects incomplete or changed drafts while checking sources, and drops drafts after an account switch', async t => {
  let user = 'teacher'
  globalThis.sessionStorage = { getItem: () => user }
  t.after(() => { delete globalThis.sessionStorage })
  const source = {
    courseId: 2, materialId: '10000000-0000-4000-8000-000000000001', version: 1, filename: '工程.txt',
    chunkId: '20000000-0000-4000-8000-000000000002', text: '验收标准应写明前置条件、触发操作和预期结果。',
  }
  t.mock.method(globalThis, 'fetch', async url => Response.json({ code: 200,
    data: url.endsWith('/materials') ? [] : url.endsWith('/teaching-weekly') ? { minPeople: 3, topics: [] } : source }))
  const desk = useLessonDesk({})
  await desk.start([{ id: 2, name: '软件工程' }])
  desk.plan.value = { sources: [source], draft: {} }
  let downloads = 0
  for (const action of ['present', 'export', 'offline']) {
    desk.draft.value = { question: '问题', explanation: '解析', check: '检测', answer: '原答案' }
    const pending = desk.deliver(action, () => { downloads++ })
    desk.draft.value.answer = action === 'present' ? '' : '另一份答案'
    await pending
    assert.equal(desk.presenting.value, false)
    assert.match(desk.failure.value, /发生了修改/)
    assert.equal(downloads, 0)
  }
  user = 'teacher2'
  await desk.deliver('offline', () => { downloads++ })
  assert.equal(downloads, 0)
  assert.equal(desk.draft.value, null)
})
