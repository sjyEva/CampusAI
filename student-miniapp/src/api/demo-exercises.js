// Self-authored fixtures for the student practice flow. Replace with B's question API when available.
const choose = (id, chapters, prompt, options, correct, explanation) =>
  ({ id, chapters, type: 'single', prompt, options, correct, explanation })
const judge = (id, chapters, prompt, correct, explanation) =>
  ({ id, chapters, type: 'boolean', prompt, options: ['正确', '错误'], correct: correct ? 0 : 1, explanation })

const questions = {
  CS101: [
    choose('cs-system', ['课程导论', '计算机系统基础'], '计算机系统通常由哪两部分组成？',
      ['硬件和软件', '处理器和显示器', '操作系统和应用软件'], 0, '硬件和软件共同组成计算机系统。'),
    judge('cs-os', ['课程导论', '计算机系统基础'], '操作系统属于应用软件。', false,
      '操作系统负责管理硬件资源并为应用提供服务，属于系统软件。'),
    choose('cs-byte', ['数据表示'], '一个字节通常等于多少个比特？', ['2', '8', '16'], 1,
      '一个字节通常包含 8 个比特。'),
    judge('cs-binary', ['数据表示'], '二进制只用 0 和 1 表示数值。', true, '二进制的基数为 2。')
  ],
  SE101: [
    choose('se-requirement', ['软件需求与分析'], '哪项属于非功能需求？',
      ['学生可以收藏资料', '教师可以上传讲义', '课程列表应在两秒内返回'], 2,
      '响应时间是性能要求，属于非功能需求。'),
    judge('se-acceptance', ['软件需求与分析'], '好的验收标准应能通过观察或测试来核对。', true,
      '可观察、可测试的标准才能用于核对交付结果。'),
    choose('se-blackbox', ['软件测试'], '黑盒测试主要核对什么？', ['函数内部如何分支', '输入对应的外部行为', '源代码使用了哪种语言'], 1,
      '黑盒测试关注输入和可观察的输出，无须了解内部实现。'),
    judge('se-equivalence', ['软件测试'], '同一个等价类可选择有代表性的输入来测试。', true,
      '等价类按预期行为分组，可从每类选择代表值。')
  ],
  DS102: [
    choose('ds-stack', ['栈与队列'], '哪种结构适合记录撤销操作？', ['队列', '栈', '数组的任意位置'], 1,
      '撤销时通常先撤回最近的操作，符合栈的后进先出顺序。'),
    judge('ds-tree', ['树结构'], '在有根树中，根节点没有父节点。', true, '每个非根节点才有一个父节点。')
  ],
  OS210: [
    choose('os-round', ['进程与调度'], '时间片耗尽时，仍可运行的进程通常回到哪里？',
      ['就绪队列', '终止队列', '新建状态'], 0, '仍可运行的进程回到就绪队列等待下一次调度。'),
    judge('os-slice', ['进程与调度'], '时间片耗尽一定表示进程已完成。', false, '时间片限制本轮运行时间，进程可能还会继续执行。')
  ],
  NET221: [
    choose('net-tcp', ['运输层'], 'TCP 用什么跟踪字节流的传递进度？', ['域名', '序号和确认', '文件名'], 1,
      'TCP 使用序号和确认判断已传输的字节，并在需要时重传。'),
    judge('net-stream', ['运输层'], 'TCP 提供可靠的字节流。', true, '序号、确认和重传共同支持可靠传输。')
  ],
  DB202: [
    choose('db-key', ['关系模型'], '主键的用途是什么？', ['为列添加备注', '保证查询排序', '唯一标识一条记录'], 2,
      '同一关系表中的主键值必须唯一。'),
    judge('db-foreign', ['关系模型'], '外键可约束相关表之间的引用。', true, '外键要求引用值对应被引用表中的有效键。')
  ],
  WEB120: [
    choose('web-media', ['响应式样式'], '哪项可以根据视口宽度应用不同样式？', ['媒体查询', 'HTML 注释', '表单提交'], 0,
      'CSS 媒体查询可以按视口宽度等条件切换布局。'),
    judge('web-columns', ['响应式样式'], '窄屏布局可用媒体查询将多列改为单列。', true, '将多列转成单列有助于窄屏浏览。')
  ],
  AI101: [
    choose('ai-heuristic', ['搜索算法'], '启发式信息主要帮助搜索算法做什么？',
      ['替换目标条件', '估计代价并决定探索顺序', '删除可行路径'], 1, '启发式函数利用代价估计引导探索。'),
    judge('ai-order', ['搜索算法'], '启发式信息可用于比较不同候选路径。', true, '代价估计可以影响候选路径的优先级。')
  ],
  PM201: [
    choose('pm-milestone', ['项目计划'], '哪个内容适合与里程碑关联？', ['可核对的交付物', '没有日期的愿望', '随机编号'], 0,
      '里程碑用于检查阶段成果，应有能核对的交付物。'),
    judge('pm-review', ['项目计划'], '里程碑可以用于核对阶段目标是否完成。', true, '它标记了需要检查的阶段性成果。')
  ]
}

const chapterTitlesByQuestion = new Map(
  Object.values(questions).flat().map(question => [question.id, question.chapters])
)

export function demoQuestionChapterTitles(questionId) {
  return chapterTitlesByQuestion.get(questionId) || []
}

export function demoChapterMatches(title, chapterTitle) {
  const bare = value => String(value || '').replace(/^第\s*\d+\s*章\s*[·：:]\s*/, '').trim()
  return bare(title) === bare(chapterTitle)
}

export function demoQuestions(course, chapter) {
  const bank = questions[course.courseCode] || []
  if (!chapter || chapter.id == null) return bank
  return bank.filter(question => question.chapters.some(title => demoChapterMatches(title, chapter.title)))
}
