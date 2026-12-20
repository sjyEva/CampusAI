import assert from 'node:assert/strict'
import { test } from 'node:test'
import { spotlightBounds, spotlightPanels, spotlightPromptTop } from '../src/utils/guide-layout.js'
import { parsePageNumber, citationPage } from '../src/utils/reading.js'
import { spreadsheetPreview } from '../src/utils/spreadsheet-preview.js'
import { backToPrevious, returnToCoursePractice, returnToStudyHome } from '../src/utils/study-ui.js'
import { practiceRecordMatchesChapter, listQuestions } from '../src/api/learning.js'

test('spotlight geometry uses its actual viewport and leaves no uncovered area outside the target', () => {
  for (const [width, height, top] of [[320, 568, 0], [390, 844, 24], [430, 932, 0]]) {
    const viewport = { left: 0, top, width, height }
    const target = { left: 12, top: top + 80, right: width - 12, bottom: top + 128, width: width - 24, height: 48 }
    const box = spotlightBounds(target, viewport)
    const area = ({ left, top, right, bottom }) => (right - left) * (bottom - top)
    const panels = spotlightPanels(viewport, box)
    assert.equal(panels.reduce((sum, panel) => sum + area(panel), 0) + area(box), width * height)
    assert.equal(box.top, 77)
    const promptTop = spotlightPromptTop({ viewport, box, promptHeight: 72, safeTop: 56, safeBottom: 34 })
    assert.ok(promptTop >= 56 && promptTop + 72 <= height - 34)
    assert.ok(promptTop >= box.bottom || promptTop + 72 <= box.top)
    const partiallyVisible = spotlightBounds({ left: -12, top: top + height - 8, right: 60, bottom: top + height + 20, width: 72, height: 28 }, viewport)
    assert.equal(partiallyVisible.left, 0)
    assert.equal(partiallyVisible.bottom, height)
  }
})

test('jump accepts only a page in range and PPT citations use the actual slide number', () => {
  assert.equal(parsePageNumber(' 7 ', 12), 7)
  for (const input of ['0', '-1', '1.5', '13', '1e1', '', 'abc']) assert.equal(parsePageNumber(input, 12), null)
  assert.equal(citationPage({ slideNumber: 5, pageNumber: null }), 5)
  assert.equal(citationPage({ pageNumber: 3 }), 3)
  assert.equal(citationPage({ paragraphStart: 9 }), 1)
})

test('spreadsheet preview preserves sheet, row and column coordinates including long cell continuations', () => {
  const fragments = [
    { chunkId: 'one', sheetName: '练习统计', cellRange: 'A1:E2', text: 'A1: 章节\nB1: 知识点\nC1: 作答数\nD1: 正确数\nE1: 正确率\nA2: 需求分析\nB2: 需求基线\nC2: 20\nD2: 12\nE2: 60%' },
    { chunkId: 'two', sheetName: '练习统计', cellRange: 'B3:B3', text: 'B3: 长内容的第一部分' },
    { chunkId: 'three', sheetName: '练习统计', cellRange: 'B3', text: '第二部分' },
    { chunkId: 'four', sheetName: '第二张表', cellRange: 'B2:D3', text: 'B2: 0\nD2: 75%\nB3: 可换行\n第二行\nD3: 对应数值' },
    { chunkId: 'unknown', text: '旧资料缺少位置字段' }
  ]
  const result = spreadsheetPreview([...fragments, fragments[0]])
  assert.deepEqual(result.tables[0].columns, ['A', 'B', 'C', 'D', 'E'])
  assert.deepEqual(result.tables[0].rows[1], { number: 2, values: ['需求分析', '需求基线', '20', '12', '60%'] })
  assert.deepEqual(result.tables[0].rows[2], { number: 3, values: ['', '长内容的第一部分\n第二部分', '', '', ''] })
  assert.equal(result.tables[1].name, '第二张表')
  assert.deepEqual(result.tables[1].rows[1].values, ['可换行\n第二行', '对应数值'])
  assert.deepEqual(result.unparsed, [fragments[4]])
})

test('returning from practice records reveals the existing course instead of creating a duplicate route', () => {
  const calls = []
  globalThis.uni = {
    navigateBack: options => calls.push(['back', options.delta]),
    redirectTo: options => calls.push(['replace', options.url]),
    reLaunch: options => calls.push(['home', options.url])
  }
  const home = { route: 'pages/courses/index' }
  const detail = { route: 'pages/courses/detail', options: { id: '1' } }
  const records = { route: 'pages/learning/records' }
  returnToCoursePractice(1, [home, detail, records])
  returnToCoursePractice(2, [home, detail, records])
  returnToStudyHome([home, detail, records, { route: 'pages/library/reader' }])
  backToPrevious()
  assert.deepEqual(calls, [ ['back', 1], ['replace', '/pages/courses/detail?id=2&tab=practice'], ['back', 3], ['back', 1] ])
})

test('live practice history matches complete chapter titles or IDs, not partial long titles', () => {
  const attempt = { chapterId: null, chapterTitle: '全部章节', items: [{ id: 'live-uuid', chapterTitles: ['软件测试'] }] }
  assert.equal(practiceRecordMatchesChapter(attempt, { id: 1, title: '软件测试' }), true)
  assert.equal(practiceRecordMatchesChapter(attempt, { id: 2, title: '软件测试高级实践课程' }), false)
  attempt.items[0].chapterIds = [2]
  assert.equal(practiceRecordMatchesChapter(attempt, { id: '2', title: '改名后的章节' }), true)
  assert.equal(practiceRecordMatchesChapter(attempt, { id: 1, title: '软件测试' }), false)
})

test('question history publishes each completed page before later requests finish', async () => {
  const session = { mode: 'live', owner: 'student:1', token: 'test-token' }
  const requests = []
  globalThis.uni = {
    getStorageSync: () => session.token,
    request: options => requests.push(options)
  }
  const updates = []
  const pending = listQuestions(session, 1, page => updates.push(page.map(record => record.id)))
  requests[0].success({ statusCode: 200, data: { code: 200, data: { total: 101, items: [{ questionId: 'first' }] } } })
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(updates, [['first']])
  assert.equal(requests.length, 2)
  requests[1].success({ statusCode: 200, data: { code: 200, data: { total: 101, items: [{ questionId: 'last' }] } } })
  const result = await pending
  assert.deepEqual(result.map(record => record.id), ['first', 'last'])
  assert.deepEqual(updates, [['first'], ['first', 'last']])
  const cancelled = listQuestions(session, 1, () => false)
  requests[2].success({ statusCode: 200, data: { code: 200, data: { total: 101, items: [{ questionId: 'first' }] } } })
  assert.deepEqual((await cancelled).map(record => record.id), ['first'])
  assert.equal(requests.length, 3)
})
