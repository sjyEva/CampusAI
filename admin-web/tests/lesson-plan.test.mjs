import test from 'node:test'
import { runInNewContext } from 'node:vm'
import assert from 'node:assert/strict'
import { composeLesson, lessonChecks, materialIdeas, promptFor, teacherNotes } from '../src/lessonPlan.js'
import { useLessonDesk } from '../src/composables/lessonDesk.js'

const first = '边界值分析通过选取边界和相邻值来检查临界条件。'
const second = '等价类划分把预期行为相同的输入归为一组。'
const list = '测试用例应记录前置条件、输入、预期结果和实际结果。'
const source = { courseId: 2, version: 1, filename: '测试.txt', paragraphStart: 1, text: first + second + list,
  chunkId: '10000000-0000-4000-8000-000000000001', materialId: '20000000-0000-4000-8000-000000000002' }
const point = quote => ({ text: quote, quote, source })
const locate = s => s.filename
const prompt = '边界值分析和等价类划分有什么区别？'

test('only handout content supplies topics and paired concepts have distinct answers', () => {
  const ideas = materialIdeas([{ filename: '课程介绍.txt', text: '主讲老师是软件工程方向的任课老师。' }, source])
  assert.equal(ideas.length, 1)
  assert.equal(ideas[0].question, prompt)
  const [item] = lessonChecks([point(first), point(second)], prompt)
  assert.equal(item.type, '概念辨析')
  assert.doesNotMatch(item.check, /等价类|边界值分析/)
  assert.equal(item.answer, '① 等价类划分。② 边界值分析。')
  const related = materialIdeas([{ ...source, text: list + '功能需求描述用户可以执行的操作。非功能需求描述系统必须满足的性能要求。' }])
  assert.equal(related[0].title, '功能需求 与 非功能需求')
})

test('a missing item is recovered from cited text, never hardcoded in the prompt', () => {
  const items = lessonChecks([point(list)], '如何写测试用例？')
  assert.equal(items[0].type, '找出遗漏')
  assert.doesNotMatch(items[0].check, /实际结果/)
  assert.ok(items[0].answer.includes(list))
  assert.ok(items.length > 1)
  assert.equal(lessonChecks([point('本学期授课老师是课程负责人。')], '谁授课？').length, 0)
})

function handout(quote, extra = {}) {
  return { text: quote, quote, source: { ...source, text: quote, ...extra } }
}
const fallback = (points, question) => composeLesson({ mode: 'source', points }, '本课', question, null, locate)

test('select the question subject before choosing an exercise type', () => {
  const question = '边界值分析是什么？'
  const [exercise] = lessonChecks([point(source.text)], question)
  assert.ok(exercise.answer.includes(first))
  const lesson = fallback([handout(list), handout(source.text)], question)
  assert.equal(lesson.draft.explanation, first)
  assert.doesNotMatch(JSON.stringify(lesson.checks), /测试用例|等价类划分/)
  assert.equal(fallback([handout(list)], question), null)
  const unrelated = '数据库事务具有原子性、一致性、隔离性和持久性。' + list
  assert.equal(materialIdeas([handout(unrelated).source])[0].title, '数据库事务')
})

test('a fallback keeps exact safe sentences and original sources across multiple hits', () => {
  const intro = '本学期任课教师负责课程安排。'
  const later = handout(intro + first + '学生名单：示例甲和示例乙。', { chunkId: 'later' })
  const other = handout(second, { chunkId: 'other' })
  const lesson = fallback([handout(intro), later, other], prompt)
  assert.deepEqual(lesson.points.map(p => p.quote), [first, second])
  assert.equal(lesson.sources[0], later.source)
  assert.deepEqual(lesson.sources.map(s => s.chunkId), ['later', 'other'])
  assert.ok(lesson.points.every(p => p.source.text.includes(p.quote)))
  assert.equal(lesson.checks[0].type, '概念辨析')
  assert.doesNotMatch(teacherNotes(lesson.draft, '', lesson.points, locate), /任课|名单|示例甲/)
})

test('avoid names, contact details, personal filenames and unsafe model statements', () => {
  const mixed = '联络员Alice负责通知课程的相关安排。示例甲是我们班的项目小组组长。' + first
  assert.equal(materialIdeas([handout(mixed).source])[0].title, '边界值分析')
  for (const text of ['示例甲同学是本次测验的优秀代表。', '学生名单包括甲组成员、乙组成员和丙组成员。',
    '联系号码是１３８ ００００ ００００。', '学 号是每名学生的身份标识。', '课程邮箱是help＠example.invalid。']) {
    assert.deepEqual(materialIdeas([handout(text).source]), [])
    assert.equal(promptFor({ title: text }), '')
    const contaminated = { ...point(first), text: first + text }
    assert.equal(composeLesson({ mode: 'ai', points: [contaminated] }, '本课', prompt, null, locate), null)
  }
  const privateFile = handout(first, { filename: '学生名单.xlsx' })
  assert.deepEqual(materialIdeas([privateFile.source]), [])
  assert.equal(fallback([privateFile], prompt), null)
})

test('similar suffixes and incomplete comparisons cannot turn a different topic into a lesson', () => {
  for (const [question, excerpt] of [
    ['非功能需求是什么？', '功能需求描述用户可以执行的操作。'],
    ['功能需求是什么？', '非功能需求描述系统必须满足的性能要求。'],
    ['什么是系统测试？', '单元测试用于检查单个程序模块的逻辑。'],
    ['系统测试是什么？', '单元测试用于检查单个程序模块的逻辑。'],
    [prompt, first], ['边界值分析与等价类划分的区别？', second],
  ]) {
    assert.equal(fallback([handout(excerpt)], question), null, question)
    assert.equal(lessonChecks([point(excerpt)], question).length, 0)
  }
})

test('do not offer unanswerable comparisons or mistake a prefix for two subjects', () => {
  const same = '耦合是软件模块的基本属性。内聚是指软件模块的基本属性。'
  assert.deepEqual(lessonChecks([point(same)], '耦合和内聚有什么区别？'), [])
  const pair = '功能需求描述用户可以执行的操作。非功能需求描述系统必须满足的性能要求。'
  const single = fallback([handout(pair)], '什么是非功能需求？')
  assert.equal(single.draft.explanation, '非功能需求描述系统必须满足的性能要求。')
  assert.equal(single.checks[0].type, '概念回忆')
  assert.equal(fallback([handout(pair)], '功能需求和非功能需求有什么区别？').checks[0].type, '概念辨析')
})

test('course abbreviations can select Chinese handouts without rewriting the quotation', () => {
  const line = '中央处理器通常按照取指、译码和执行的过程处理机器指令。'
  const lesson = fallback([handout(list + line)], 'CPU 如何处理指令？')
  assert.equal(lesson.draft.explanation, line)
  assert.equal(lesson.points[0].quote, line)
})

test('weekly comparisons keep both approved terms and a definition outranks a passing reference', () => {
  const thread = '线程是进程内部的执行单元。'
  const process = '进程是资源分配的基本单位。'
  const question = promptFor({ title: '线程 与 进程', intent: '辨析' })
  assert.equal(question, '线程和进程有什么区别？')
  assert.equal(promptFor({ title: '进程', intent: '辨析' }), '进程是什么？')
  const lesson = fallback([handout(thread + process)], '进程是什么？')
  assert.equal(lesson.draft.explanation, process)
  assert.equal(lesson.draft.answer, process)
  assert.equal(fallback([handout(thread)], question), null)
  assert.equal(fallback([handout(thread)], '进程是什么？'), null)
  const comparison = fallback([handout(thread + process)], question)
  assert.ok(comparison.draft.explanation.includes(thread) && comparison.draft.explanation.includes(process))
})

test('draft edits do not mutate evidence and student data is excluded from notes', () => {
  const lesson = composeLesson({ mode: 'ai', points: [point(first), point(second)] }, '本课', prompt,
    { title: '软件测试', people: 5, count: 9, student: '学生信息', activity: '演示判断步骤' }, locate)
  assert.equal(lesson.sources.length, 1)
  const edited = { ...lesson.draft, explanation: '教师改写' }
  const notes = teacherNotes(edited, lesson.activity, lesson.points, locate)
  assert.match(notes, /教师改写/)
  assert.match(notes, /演示判断步骤/)
  assert.ok(notes.includes(first) && notes.includes(second) && notes.includes('测试.txt'))
  assert.doesNotMatch(notes, /学生信息/)
  assert.equal(composeLesson({ mode: 'empty', points: [] }, '本课', prompt, null, locate), null)
})

const ok = data => Response.json({ code: 200, data })
const courses = [{ id: 1, name: '空课' }, { id: 2, name: '软件工程' }]
function setup(t, handle) {
  const old = globalThis.sessionStorage
  globalThis.sessionStorage = { getItem: () => 'teacher-demo' }
  t.after(() => { if (old === undefined) delete globalThis.sessionStorage; else globalThis.sessionStorage = old })
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    if (url.endsWith('/materials')) return ok(url.includes('/2/') ? [{ id: source.materialId, version: 1,
      courseId: 2, filename: source.filename, published: true, parseStatus: 'READY' }] : [])
    if (url.endsWith('/teaching-weekly')) return ok({ minPeople: 3, topics: [] })
    if (url.includes('/preview?')) return ok({ sources: [source] })
    return handle(url, options)
  })
  return useLessonDesk({ replace() { assert.fail('unexpected redirect') } })
}

test('late generation cannot populate another course, even if transport ignores abort', async t => {
  let resolve, signal
  const desk = setup(t, (url, options) => {
    assert.ok(url.endsWith('/ask'))
    signal = options.signal
    return new Promise(done => { resolve = done })
  })
  await desk.start(courses, 'all')
  assert.equal(desk.course.value.id, 2)
  assert.equal(desk.prompt.value, prompt)
  const old = desk.generate()
  await desk.start(courses, 1)
  assert.equal(signal.aborted, true)
  resolve(ok({ status: 'retrieval_only', evidence: [{ source }] }))
  await old
  assert.equal(desk.course.value.id, 1)
  assert.equal(desk.prompt.value, '')
  assert.equal(desk.draft.value, null)
  assert.equal(desk.ideas.value.length, 0)
})

test('stale or withdrawn references block presentation and export', async t => {
  let stale = false
  const desk = setup(t, url => {
    if (url.endsWith('/ask')) return ok({ status: 'retrieval_only', evidence: [{ source }] })
    assert.ok(url.endsWith('/sources/' + source.chunkId))
    return ok(stale ? { ...source, version: 2 } : source)
  })
  await desk.start(courses, 2)
  await desk.generate()
  assert.equal(desk.plan.value.mode, 'source')
  assert.equal(desk.ready.value, true)
  await desk.deliver('present')
  assert.equal(desk.presenting.value, true)
  desk.presenting.value = false
  stale = true
  await desk.deliver('export', () => assert.fail('unexpected download'))
  assert.match(desk.topicError.value, /讲义已变化/)
  assert.equal(desk.draft.value, null)
  assert.equal(desk.report.value, null)
  assert.deepEqual(desk.ideas.value, [])
  assert.equal(desk.prompt.value, '')
  await desk.start(courses, 2)
  await desk.generate()
  assert.equal(desk.ready.value, true)
  await desk.deliver('present')
  assert.equal(desk.presenting.value, false)
  assert.equal(desk.ready.value, false)
})

test('insufficient evidence gives a gap message and no slides', async t => {
  const desk = setup(t, () => ok({ status: 'no_evidence', evidence: [{ source }] }))
  await desk.start(courses, '2')
  await desk.generate()
  assert.equal(desk.gap.value, true)
  assert.equal(desk.ready.value, false)
  assert.match(desk.failure.value, /依据/)
})

test('export renders only the lesson fields, escapes teacher text and hides the answer', async () => {
  const { lessonSlides } = await import('../src/lessonSlides.js')
  const slide = lessonSlides({course:'本课', title:'<img src="outside">', question:'问 & 答',
    check:'<button>检查</button>', answer:'只能由教师揭晓', location:'讲义第 2 页',
    explanation:'</script><script>unexpected</script>', token:'test-secret', people:7, student:'个人标记'}, '')
  assert.equal(slide.match(/<script>/g).length, 1)
  assert.doesNotMatch(slide, /<img|test-secret|个人标记|<button>检查|parent.postMessage/)
  assert.match(slide, /问 &amp; 答/)
  assert.match(slide, /id="answer" hidden/)
  assert.match(slide, /default-src 'none'/)
})

test('slide controls reset the answer after navigating away and after restarting', async () => {
  const { lessonSlides } = await import('../src/lessonSlides.js')
  const html = lessonSlides({ course: '测试', title: '课题', question: 'Q', explanation: 'E', check: 'T', answer: 'A' }, '')
  const control = () => ({
    focus() {}, scrollIntoView() {}, setAttribute() {}, removeAttribute() {}, click() { this.onclick() },
  })
  const buttons = Object.fromEntries(['next', 'back', 'reveal', 'answer', 'exit'].map(key => [key, control()]))
  const pages = [control(), control(), control()]
  const nav = [control(), control(), control()]
  let key
  const document = {
    getElementById: id => buttons[id], querySelector: () => control(),
    querySelectorAll: name => name === 'article' ? pages : nav,
    addEventListener(name, fn) { key = value => fn({ key: value, preventDefault() {}, target: {} }) },
  }
  // Only run the fixed navigation code produced by this unit's synthetic fixture.
  runInNewContext(html.split('<script>')[1].split('</script>')[0], { document }, { timeout: 1000 })
  assert.deepEqual(pages.map(p => p.hidden), [false, true, true])
  buttons.next.click()
  key('ArrowRight')
  assert.equal(pages[2].hidden, false)
  assert.equal(buttons.answer.hidden, true)
  key(' ')
  assert.equal(buttons.answer.hidden, false)
  buttons.back.click()
  nav[2].click()
  assert.equal(buttons.answer.hidden, true)
  buttons.reveal.click()
  buttons.exit.click()
  assert.equal(buttons.answer.hidden, true)
  assert.equal(pages[0].hidden, false)
})
