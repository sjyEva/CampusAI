import assert from 'node:assert/strict'
import { test } from 'node:test'
import { demoCourses, demoJoinCourses } from '../src/api/demo-data.js'
import { demoReview } from '../src/api/demo-review.js'
import { recallRound } from '../src/api/recall-round.js'
import { reviewNoteDraft, scoreQuiz, verifyReviewSources } from '../src/api/review.js'
import { searchCourseMaterials } from '../src/api/study.js'

const session = { mode: 'demo', owner: 'demo:review' }
const joined = demoJoinCourses.map(item => item.course)
const software = demoCourses.find(course => course.courseCode === 'SE101')

function useDemoWorkspace(t) {
  const previous = globalThis.uni
  globalThis.uni = { getStorageSync: () => ({ joinedCourseIds: joined.map(course => course.id) }) }
  t.after(() => { globalThis.uni = previous })
}

test('all demo lectures yield traceable notes and exact, answerable recall blanks', async t => {
  useDemoWorkspace(t)
  for (const course of [...demoCourses, ...joined]) {
    const { sources } = await searchCourseMaterials(session, course, '.txt')
    const outline = demoReview('outline', sources)
    const quiz = demoReview('quiz', sources)
    assert.equal(outline.status, 'extractive', course.name)
    assert.equal(quiz.status, 'extractive', course.name)
    const { notes } = reviewNoteDraft(outline, course.name)
    for (const rows of [notes, quiz.questions]) {
      assert.deepEqual(new Set(rows.map(row => row.source.filename)), new Set(course.notes.map(note => note[0])))
      for (const row of rows) assert.ok(row.source.text.includes(row.quote))
    }
    for (const note of notes) {
      assert.ok(note.title && note.summary)
      assert.equal(note.chapterTitle, note.source.location)
    }
    for (const q of quiz.questions) {
      const round = recallRound(q)
      assert.ok(round.canType, q.prompt)
      assert.equal(round.prompt.replace('____', round.term), q.quote)
      assert.equal(new Set(q.options).size, 3)
      assert.ok(q.options.every(option => option.trim()))
      assert.ok(q.explanation)
    }
    assert.equal(scoreQuiz(quiz.questions, quiz.questions.map(q => q.correct)), quiz.questions.length)
    await verifyReviewSources(session, course, outline)
    await verifyReviewSources(session, course, quiz)
  }
})

test('software engineering self-tests use the selected lecture and never import the other chapter', async t => {
  useDemoWorkspace(t)
  const expected = [
    ['需求分析讲义.txt', ['功能需求', '非功能需求', '需求验收标准']],
    ['测试方法速查.txt', ['黑盒测试', '等价类划分']]
  ]
  for (const [filename, terms] of expected) {
    const { sources } = await searchCourseMaterials(session, software, filename)
    const { questions } = demoReview('quiz', sources)
    assert.deepEqual(questions.map(q => q.options[q.correct]), terms)
    assert.deepEqual(demoReview('outline', sources).topics.map(row => row.title), terms)
  }
})

test('empty, administrative and unrelated passages do not produce questions or notes', () => {
  for (const sources of [[], [{ text: '软件工程由陈老师授课。期末考试时间另行通知。' }], [{ text: '引用定位保留资料名与原文位置，支持核对检索依据。' }]]) {
    assert.deepEqual(demoReview('quiz', sources), { status: 'no_evidence', questions: [] })
    assert.deepEqual(demoReview('outline', sources), { status: 'no_evidence', topics: [] })
  }
})
