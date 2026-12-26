import assert from 'node:assert/strict'
import { test } from 'node:test'
import { causeAdvice, contrastChoices, recallRound, sameRecallAnswer } from '../src/api/recall-round.js'

const quote = '等价类划分把输入域分成若干子集。'
const quiz = {
  prompt: '按原文填空：____把输入域分成若干子集。',
  options: Object.freeze(['等价类划分', '边界值分析', '路径测试']),
  correct: 0, selected: 1, quote, source: { text: '第一章\n' + quote }
}

test('a verified single blank enables recall, shuffles a copy and only hints at the term', () => {
  const round = recallRound(quiz, () => 0)
  assert.equal(round.canType, true)
  assert.equal(round.prompt, '____把输入域分成若干子集。')
  assert.equal(round.term, '等价类划分')
  assert.deepEqual(round.choices, ['边界值分析', '路径测试', '等价类划分'])
  assert.equal(quiz.options[quiz.correct], round.term)
  assert.match(round.hint, /5 个汉字/)
  assert.ok(!round.hint.includes(round.term))
  for (const term of ['ER', 'C++', 'User Story', '输入']) {
    const sentence = term + ' 表示本章的概念。'
    const next = recallRound({ ...quiz, prompt: '按原文填空：____ 表示本章的概念。',
      options: [term, '其他'], source: { text: sentence }, quote: sentence })
    assert.equal(next.canType, true)
    assert.ok(next.hint && !next.hint.includes(term))
  }
})

test('legacy, ambiguous or unsupported blanks retain choices with no hint', () => {
  for (const change of [
    { prompt: '哪一种方法用于划分输入域？' }, { prompt: '选一项：____ 与 ____' },
    { prompt: '_____把输入域分成若干子集。' }, { correct: 1 }, { quote: undefined },
    { source: {} }, { source: { text: '另一段资料' } },
    { prompt: '____是等价类划分', quote: '等价类划分是等价类划分', source: { text: '等价类划分是等价类划分' } }
  ]) {
    const round = recallRound({ ...quiz, ...change }, () => 0.99)
    assert.equal(round.canType, false)
    assert.equal(round.hint, '')
    assert.deepEqual(round.choices, quiz.options)
  }
})

test('recall tolerates widths and case without erasing meaningful symbols or words', () => {
  for (const [input, expected] of [[' Ｂｍ２５ ', 'BM25'], ['Ｃ＋＋', 'c++'],
    ['User　 STORY', 'user story'], [' 边界值分析　', '边界值分析']]) {
    assert.equal(sameRecallAnswer(input, expected), true)
  }
  for (const [input, expected] of [['C#', 'C++'], ['C', 'C++'], ['x²', 'x2'],
    ['BM2', 'BM25'], ['可达', '不可达'], ['等价类', '等价类划分'], ['A B', 'AB'],
    ['O(n)', 'O(n²)'], ['', ''], [null, 'null']]) {
    assert.equal(sameRecallAnswer(input, expected), false)
  }
})

test('practice contrast exposes two distinct choices only, in either order', () => {
  const item = Object.freeze({ selected: '覆盖语句', correct: '覆盖判断' })
  assert.deepEqual(contrastChoices(item, () => 0), ['覆盖判断', '覆盖语句'])
  assert.deepEqual(contrastChoices(item, () => 0.9), ['覆盖语句', '覆盖判断'])
  for (const invalid of [{}, { selected: ' ', correct: '覆盖' }, { selected: 'ＵＭＬ', correct: 'uml' }]) {
    assert.deepEqual(contrastChoices(invalid), [])
  }
})

test('each student-selected mistake cause gets a different next step', () => {
  const advice = ['概念混淆', '漏看条件', '记不清', '审题失误'].map(causeAdvice)
  assert.equal(new Set(advice).size, 4)
  assert.ok(advice.every(Boolean))
  assert.equal(causeAdvice(''), '')
  assert.equal(causeAdvice('未知原因'), '')
})
