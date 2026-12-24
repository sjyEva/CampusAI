// A lesson is built from cited course statements. Keep the teacher's edits
// separate from the quotations, so editing cannot change the source shown.
const admin = /授课|主讲|学时|学分|考勤|考试安排|考试时间|任课|课程简介|课程介绍|教学安排|考核|答疑时间|课表|教学大纲|成绩占比|办公室/
const personal = /姓名|学号|工号|身份证|住址|宿舍号|名单|通讯录|花名册|同学|老师|助教|班长|课代表|联络员|联系人|组长|组员|班委|我们班|本班|个人成绩|学生成绩|优秀学生|邮箱|电子邮件|联系方式|电话|手机号|微信|钉钉|QQ|@|https?:\/\/|(?:\d[-()]*){8,}/i
const normalize = value => String(value ?? '').normalize('NFKC').replace(/[\s\u200b-\u200f\ufeff]/g, '').toLowerCase()
const excluded = value => admin.test(normalize(value)) || personal.test(normalize(value))
const safeSource = source => !excluded(source?.filename) && !excluded(source?.sheetName)
const predicate = /^([\p{L}\p{N}+#._ -]{2,18}?)((?:通常|主要|一般|可以|应当|需要|应|必须|可|重点|则)?(?:写明|写成|列出|包含|包括|分为|由|通过|用于|用来|把|将|描述|是指|定义为|是(?!否)|表示|记录|指的?是|解决|反映|采用|提供|检查|验证|划分为|说明|具有|选择|要求|负责|遵循|关注|针对|明确)\S{5,})$/u
const vague = /^(?:这个|该|它|这些|此时|其中|首先|其次|同时|为了|例如|比如|如果|假设|可以|通过|使用|按照|一般|系统$|课程$|老师|同学|学生$|教师$|如何|第[一二三四五六七八九十\d]+[章节])|[的与和及或在]$/
const compact = value => value.replace(/\s+/g, ' ').trim()
const unique = array => [...new Set(array)]

// Keep verbatim spans, including their original punctuation, for the notes.
// A contact line in a handout must not hide a usable definition on the next line.
function excerpts(text) {
  return unique((text.match(/[^\r\n。！？；]+[。！？；]?/gu) || [])
    .map(line => line.replace(/^[\s•·①-⑨]+/, '').trim())
    .filter(line => line.length >= 8 && line.length <= 161 && !excluded(line)))
}

const statement = quote => quote.replace(/[。！？；]$/, '').trim()

function terms(text) {
  const found = []
  for (const line of excerpts(text).map(statement)) {
    const match = line.match(predicate)
    if (!match || vague.test(match[1]) || /^(?:可|对|从|如|按|以|在|当|要|让)|^(故事|内容|程序|问题|步骤|例子|目标|要求|对象)$/.test(match[1]) ||
        !/\p{L}/u.test(match[1])) continue
    found.push({ name: match[1].trim(), rest: match[2], line })
  }
  return found
}

const description = fact => normalize(fact.rest).replace(/^(?:是指|定义为|是)/, '').replace(/\p{P}/gu, '')
const distinguishable = (a, b) => description(a) !== description(b) &&
  ![a, b].some(f => f.rest.includes(a.name) || f.rest.includes(b.name))

// A pair needs a relationship in the wording. Adjacent definitions from
// different sections of one chunk are not automatically a comparison.
function related(a, b) {
  const method = /(?:分析|划分|算法|排序|查找|方法|策略|测试)$/
  return b === '非' + a || (!a.includes(b) && !b.includes(a) &&
    (a.slice(-2) === b.slice(-2) || (method.test(a) && method.test(b))))
}

// Topic suggestions are extracted only from teacher-visible, published text.
// The same subject twice is a definition, not a pair of concepts.
export function materialIdeas(sources) {
  const ideas = []
  const seen = new Set()
  const files = new Set()
  for (const source of sources) {
    const file = source.materialId || source.filename
    if (files.has(file) || !safeSource(source)) continue
    const fresh = terms(source.text).filter(f => f.name.length <= 12 && !seen.has(f.name))
    if (!fresh.length) continue
    const first = fresh.find(f => fresh.some(g => g.name === '非' + f.name && distinguishable(f, g))) || fresh[0]
    const a = first.name
    const b = fresh.find(f => a.length + f.name.length <= 22 && !a.includes('的') && !f.name.includes('的') &&
      related(a, f.name) && distinguishable(first, f))?.name
    const entry = b ? { title: a + ' 与 ' + b, question: a + '和' + b + '有什么区别？', intent: '辨析' }
      : { title: a, question: a + '是什么？', intent: '概念' }
    ideas.push({ ...entry, filename: source.filename })
    files.add(file)
    seen.add(a)
    if (b) seen.add(b)
    if (ideas.length === 4) break
  }
  return ideas
}

export function promptFor(topic) {
  if (!topic?.title || /^待核对主题/.test(topic.title) || excluded(topic.title) || excluded(topic.question)) return ''
  if (topic.question) return topic.question
  if (topic.intent === '辨析' && topic.title.includes(' 与 ')) return topic.title.replace(' 与 ', '和') + '有什么区别？'
  return topic.title + (topic.intent === '方法' ? '的关键步骤是什么？' : '是什么？')
}

// Match the course abbreviations accepted by CourseTerms on a search copy.
// Never rewrite a quote or the source used for version revalidation.
const aliases = { cpu: '中央处理器', gpu: '图形处理器', alu: '算术逻辑单元', mmu: '内存管理单元',
  ram: '随机存取存储器', rom: '只读存储器', dbms: '数据库管理系统', uml: '统一建模语言',
  srs: '软件需求规格说明书', rag: '检索增强生成', dfd: '数据流图', ooa: '面向对象分析' }
const searchable = text => normalize(text).replace(/[a-z]+/g, word => Object.hasOwn(aliases, word) ? aliases[word] : word)

// A comparison needs evidence for both sides. For a named concept the
// generic suffix (e.g. 测试) alone is never evidence for the full name.
function namedSubjects(query) {
  const q = query.replace(/^(请问|请说明|请解释|请比较|比较|对比)/, '').replace(/[?？。!！]+$/, '')
  const pair = q.match(/^(.{1,24}?)(?:和|与|以及|跟|、|vs\.?)(.{1,24}?)(?:之间)?(?:有什么区别|有何区别|的区别|有什么不同|有何不同|的差异|怎么区分|如何区分)$/)
  if (pair) return pair.slice(1)
  const concept = q.match(/^什么是(.+)$/)?.[1] ||
    q.match(/^(.+?)(?:的关键步骤|的判断依据|的定义|的作用|的含义)?是什么$/)?.[1]
  return concept && concept.length <= 24 ? [concept] : []
}

function mentions(names, query) {
  const found = new Set()
  // Match the longer name first. A question about 非功能需求 alone does not
  // ask about 功能需求 too, but a question naming both still matches both.
  for (const name of unique(names).sort((a, b) => b.length - a.length)) {
    if (!query.includes(name)) continue
    found.add(name)
    query = query.replaceAll(name, ' ')
  }
  return found
}

function relevantLines(points, question) {
  const lines = points.flatMap(({ quote, source }) => excerpts(quote).map(span => ({
    quote: span, text: span, source, fact: terms(span)[0],
  })))
  const query = searchable(question)
  const required = namedSubjects(query)
  if (required.length) {
    const groups = required.map(subject => {
      const definitions = lines.filter(line => line.fact && searchable(line.fact.name) === subject)
      if (definitions.length) return definitions
      return lines.filter(line => searchable(line.fact?.name || line.quote)
        .replaceAll('非' + subject, '').includes(subject))
    })
    if (groups.some(group => !group.length)) return []
    // Include one passage per side before applying the four-excerpt limit.
    return unique([...groups.map(group => group[0]), ...groups.flat()])
  }
  const names = mentions(lines.filter(line => line.fact).map(line => searchable(line.fact.name)), query)
  if (names.size) return lines.filter(line => line.fact && names.has(searchable(line.fact.name)))

  // Short queries and prose do not always have a complete subject/predicate.
  // Prefer the strongest overlap before choosing a type of exercise.
  const keywords = query.replace(/为什么|是什么|有什么|如何|怎么|哪些|什么|请问|请说明|包括|区别|步骤|关键|要求|定义|作用|主要|依据|判断/g, ' ')
  const pairs = unique(Array.from(keywords.matchAll(/(?=([\p{L}\p{N}]{2}))/gu), match => match[1]))
  let best = 0
  for (const line of lines) {
    const text = searchable(line.quote)
    line.score = pairs.filter(pair => text.includes(pair)).length
    best = Math.max(best, line.score)
  }
  return best >= Math.min(2, pairs.length) && best > 0 ? lines.filter(line => line.score === best) : []
}

export function lessonChecks(points, question) {
  const focused = relevantLines(points, question)
  const lines = unique(focused.map(line => statement(line.quote)))
  const facts = focused.map(line => line.fact).filter(Boolean)
  const ambiguous = fact => facts.some(other => other.name !== fact.name && description(other) === description(fact))
  const items = []
  const add = (type, check, answer) => {
    if (!items.some(c => c.check === check)) items.push({ type, check, answer })
  }
  // When comparing concepts, hide their names and reverse the order of
  // the descriptions. Both descriptions and the answer come from the course.
  const names = unique(facts.map(f => f.name))
  const [a, b] = names.map(n => facts.find(f => f.name === n))
  if (names.length === 2 && distinguishable(a, b) && !ambiguous(a) && !ambiguous(b) &&
      names.every(name => searchable(question).includes(searchable(name)))) {
    add('概念辨析', '下面两种描述各对应哪个概念？请指出判断依据。\n① ' + b.rest + '。\n② ' + a.rest + '。',
      '① ' + b.name + '。② ' + a.name + '。')
  }
  for (const { name, rest } of facts) {
    const list = rest.match(/^((?:通常|主要|应当|需要|应|必须|可)?(?:包括|列出|写明|包含|分为|划分为|记录))(.+)$/)
    if (!list || !list[2].includes('、') || /[，,：:（）()]|等$/.test(list[2])) continue
    const parts = list[2].split(/、|以及|和|与/).map(s => s.trim())
    if (parts.length < 3 || !parts.every(s => s.length >= 2 && s.length < 30)) continue
    const missing = parts.pop()
    const partial = name + list[1] + parts.join('、')
    if (partial.includes(missing)) continue
    add('找出遗漏', '假设一份答案只写了“' + partial + '”。对照讲义，还缺少哪一项？', '还缺少“' + missing + '”。\n' + name + rest + '。')
  }
  for (const fact of facts) {
    const { name, rest } = fact
    if (!ambiguous(fact) && !rest.includes(name) && name.length <= 14) {
      add('概念回忆', '请补全横线处的概念，并说明你的判断依据。\n____' + rest + '。', name + rest + '。')
    }
  }
  for (const line of lines) {
    const split = line.match(/^(.{5,55}，)(.{6,65})$/)
    if (split && !split[1].includes(split[2])) {
      add('补全要点', '根据本课资料补全这句话。\n' + split[1] + '____。', line + '。')
    }
  }
  if (!items.length && lines.length && !facts.some(ambiguous)) {
    add('要点复述', '请合上讲义，用自己的话回答开场问题，并说明依据。\n' + question, lines[0] + '。')
  }
  return items.slice(0, 6)
}

export function composeLesson(result, course, question, topic, locate) {
  const selected = result.points.filter(point => safeSource(point.source))
  const points = result.mode === 'source'
    ? relevantLines(selected, question).slice(0, 4).map(({ text, quote, source }) => ({ text, quote, source }))
    : selected.filter(point => !excluded(point.quote) && !excluded(point.text))
  if (!points.length) return null
  const checks = lessonChecks(points, question)
  if (!checks.length) return null
  const sources = [...new Map(points.map(p => [p.source.chunkId, p.source])).values()]
  const title = topic?.title || compact(question).replace(/[?？。]+$/, '').slice(0, 38)
  const draft = {
    course, title, question,
    explanation: unique(points.map(point => compact(point.text))).join('\n\n'),
    check: checks[0].check, answer: checks[0].answer,
    location: unique(sources.map(locate)).join('\n'),
  }
  return { draft, points, sources, checks, mode: result.mode, reason: result.reason, activity: topic?.activity || '' }
}

export function teacherNotes(draft, activity, points, locate) {
  // Plain text preserves literal course content without interpreting markup.
  return [draft.course + ' · ' + draft.title, '一、课堂导入（1 分钟）', draft.question,
    '二、要点讲解（3 分钟）', draft.explanation, activity && '教学提示：' + activity,
    '三、随堂检测（1 分钟）', draft.check, '参考答案', draft.answer, '讲义原文与出处',
    ...points.map((p, i) => '〔' + (i + 1) + '〕' + locate(p.source) + '\n' + p.quote),
  ].filter(Boolean).join('\n\n')
}
