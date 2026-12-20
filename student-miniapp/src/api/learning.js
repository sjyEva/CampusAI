import { newId } from '../utils/files.js'
import { demoChapterMatches, demoQuestionChapterTitles, demoQuestions } from './demo-exercises.js'
import { studentRequest } from './session.js'
import { normalizeStudyAnswer } from './study.js'

const allChaptersTitle = '全部章节'
const coursePath = id => '/campusai/courses/' + encodeURIComponent(id)
const historyPath = id => coursePath(id) + '/qa/history'

function keyFor(session, collection) {
  if (session?.mode !== 'demo' || !session.owner) throw new Error('仅演示模式使用本机练习和问答记录')
  return ['CampusAI-Learning-v1', 'demo', session.owner, collection].join(':')
}

function read(session, collection) {
  const data = uni.getStorageSync(keyFor(session, collection))
  return Array.isArray(data) ? data : []
}

function write(session, collection, data) {
  const key = keyFor(session, collection)
  try {
    uni.setStorageSync(key, data)
  } catch {
    throw new Error('本机记录保存失败，请检查设备可用空间')
  }
}

function inCourse(rows, courseId) {
  return courseId == null ? rows : rows.filter(row => row.courseId === String(courseId))
}

export async function getPractice(session, course, chapter) {
  if (session.mode === 'live') {
    const query = chapter?.id == null ? '' : '?chapterId=' + encodeURIComponent(chapter.id)
    const { data } = await studentRequest(session, { url: coursePath(course.id) + '/practice' + query })
    if (!Array.isArray(data?.questions) || (data.questions.length && (!data.id || !data.chapter?.title))) {
      throw new Error('后端返回的练习格式有误，请重新取题')
    }
    return data
  }
  const questions = demoQuestions(course, chapter).map(({ id, type, prompt, options }) =>
    ({ id, type, prompt, options: [...options] }))
  return { id: newId(), courseId: String(course.id), chapter, questions }
}

export async function submitPractice(session, course, practice, answers) {
  if (!practice?.id || String(practice.courseId) !== String(course.id)) throw new Error('练习已失效，请重新取题')
  if (session.mode === 'live') {
    const { data } = await studentRequest(session, {
      url: coursePath(course.id) + '/practice-attempts',
      method: 'POST',
      data: { practiceId: practice.id, answers }
    })
    if (!Array.isArray(data?.items) || !Number.isFinite(data.score)) throw new Error('后端返回的练习成绩格式有误')
    return data
  }
  const attempts = read(session, 'attempts')
  const saved = attempts.find(item => item.id === practice.id && item.courseId === practice.courseId)
  if (saved) return saved

  const questions = demoQuestions(course, practice.chapter)
  if (!questions.length || questions.length !== practice.questions.length ||
      questions.some((question, index) => question.id !== practice.questions[index].id)) {
    throw new Error('题目已变化，请重新取题')
  }
  const items = questions.map(question => {
    const selected = answers[question.id]
    if (!Number.isInteger(selected) || selected < 0 || selected >= question.options.length) {
      throw new Error('请完成全部题目后提交')
    }
    return {
      id: question.id, prompt: question.prompt, options: [...question.options],
      chapterTitles: [...question.chapters],
      selected, correct: question.correct, isCorrect: selected === question.correct, explanation: question.explanation
    }
  })
  const correct = items.filter(item => item.isCorrect).length
  const result = {
    id: practice.id, courseId: practice.courseId, courseName: course.name,
    chapterId: practice.chapter?.id ?? null, chapterTitle: practice.chapter?.title || allChaptersTitle, createdAt: Date.now(),
    correct, total: items.length, score: Math.round(correct * 100 / items.length), items
  }
  write(session, 'attempts', [result, ...attempts])
  return result
}

async function readLearningList(session, path, courseId) {
  const query = courseId == null ? '' : '?courseId=' + encodeURIComponent(courseId)
  const { data } = await studentRequest(session, { url: '/campusai/' + path + query, dedupe: true })
  if (!Array.isArray(data)) throw new Error('后端返回的练习记录格式有误')
  return data
}

export async function listAttempts(session, courseId) {
  if (session.mode === 'live') return readLearningList(session, 'practice-attempts', courseId)
  return inCourse(read(session, 'attempts'), courseId)
}

export async function listWrongQuestions(session, courseId) {
  if (session.mode === 'live') return readLearningList(session, 'wrong-questions', courseId)
  const seen = new Set()
  const wrong = []
  for (const attempt of inCourse(read(session, 'attempts'), courseId)) {
    for (const item of attempt.items) {
      const key = attempt.courseId + ':' + item.id
      if (seen.has(key)) continue
      seen.add(key)
      if (!item.isCorrect) wrong.push({ key, item, attempt })
    }
  }
  return wrong
}

function specificChapter(attempt) {
  return attempt.chapterId != null || (attempt.chapterTitle && attempt.chapterTitle !== allChaptersTitle)
    ? { id: attempt.chapterId ?? null, title: attempt.chapterTitle }
    : null
}

function sameChapter(a, b) {
  return a.id != null && b.id != null ? String(a.id) === String(b.id) : a.title === b.title
}

function questionChapterTitles(item) {
  // Older attempts stored only the question ID. Recover its chapter from the demo bank.
  return item.chapterTitles ?? demoQuestionChapterTitles(item.id)
}

export function practiceRecordMatchesChapter(attempt, chapter, item) {
  if (!chapter) return true
  const scope = specificChapter(attempt)
  if (scope) return sameChapter(scope, chapter)
  const matches = answer => {
    // Newer structured records can carry IDs; current live history only has title snapshots.
    if (chapter.id != null && Array.isArray(answer.chapterIds) && answer.chapterIds.length) {
      return answer.chapterIds.some(id => String(id) === String(chapter.id))
    }
    const demo = demoQuestionChapterTitles(answer.id).length > 0
    return questionChapterTitles(answer).some(title => demo ? demoChapterMatches(title, chapter.title) : title === chapter.title)
  }
  return item ? matches(item) : attempt.items.some(matches)
}

export function practiceChapterOptions(chapters, attempts) {
  const scopes = chapters.map(({ id, title }) => ({ id, title }))
  for (const attempt of attempts) {
    const scope = specificChapter(attempt)
    if (scope && !scopes.some(chapter => sameChapter(chapter, scope))) scopes.push(scope)
  }
  // Keep historical or mock chapters selectable if the live catalogue has no matching title.
  for (const attempt of attempts) {
    if (specificChapter(attempt)) continue
    for (const item of attempt.items) {
      const titles = questionChapterTitles(item)
      if (titles.length && !scopes.some(chapter => practiceRecordMatchesChapter(attempt, chapter, item))) {
        scopes.push({ id: null, title: titles[0] })
      }
    }
  }
  return [{ id: null, title: allChaptersTitle }, ...scopes]
}

export function saveQuestion(session, course, question, result) {
  const records = read(session, 'questions')
  const saved = {
    id: newId(), courseId: String(course.id), courseName: course.name,
    createdAt: Date.now(), question, status: result.status, answer: result.answer, reason: result.reason,
    sources: result.sources.map(({ chunkId, materialId, version }) => ({ chunkId, materialId, version })),
    feedback: ''
  }
  write(session, 'questions', [saved, ...records])
  return saved
}

export async function listQuestionPage(session, courseId, page = 1, pageSize = 20, onTask) {
  if (session.mode === 'demo') {
    const records = inCourse(read(session, 'questions'), courseId)
    return { items: records.slice((page - 1) * pageSize, page * pageSize), total: records.length }
  }
  const { data } = await studentRequest(session, {
    url: historyPath(courseId) + '?page=' + page + '&pageSize=' + pageSize, dedupe: true, onTask
  })
  if (!Array.isArray(data?.items) || !Number.isSafeInteger(data.total) || data.total < 0) {
    throw new Error('后端返回的问答历史格式有误')
  }
  return {
    items: data.items.map(record => ({ ...record, id: record.questionId, status: record.originalStatus })),
    total: data.total
  }
}

export async function listQuestions(session, courseId, onPage) {
  if (session.mode === 'demo') {
    const records = inCourse(read(session, 'questions'), courseId)
    onPage?.(records)
    return records
  }
  const pageSize = 100
  const records = new Map()
  let pages = 1
  for (let page = 1; page <= pages; page++) {
    const data = await listQuestionPage(session, courseId, page, pageSize)
    if (page === 1) pages = Math.ceil(data.total / pageSize)
    for (const record of data.items) {
      if (!records.has(record.id)) records.set(record.id, record)
    }
    if (onPage?.([...records.values()]) === false) break
  }
  return [...records.values()]
}

export async function questionDetail(session, courseId, record) {
  if (session.mode === 'demo') return record
  const { data } = await studentRequest(session, { url: historyPath(courseId) + '/' + encodeURIComponent(record.id) })
  if (data?.questionId !== record.id) throw new Error('后端返回的问答详情格式有误')
  return { ...normalizeStudyAnswer(data.result), feedback: data.feedback || '' }
}

export async function saveQuestionFeedback(session, courseId, id, feedback) {
  if (!['helpful', 'unhelpful'].includes(feedback)) throw new Error('请选择有效的反馈')
  if (session.mode === 'live') {
    const { data } = await studentRequest(session, {
      url: historyPath(courseId) + '/' + encodeURIComponent(id) + '/feedback', method: 'PUT', data: { feedback }
    })
    if (data?.questionId !== id || data.feedback !== feedback) throw new Error('后端返回的回答反馈格式有误')
    return data.feedback
  }
  const records = read(session, 'questions')
  const record = records.find(item => item.id === id && item.courseId === String(courseId))
  if (!record) throw new Error('该问答记录不可用')
  write(session, 'questions', records.map(item => item.id === id ? { ...item, feedback } : item))
  return feedback
}
