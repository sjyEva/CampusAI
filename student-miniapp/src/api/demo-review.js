// Teaching cues for the self-authored demo notes. Each row names a sentence
// opening, the term to hide, two distractors and a brief explanation.
const cues = [
  ['功能需求说明系统', '功能需求', '非功能需求', '设计约束', '判断功能需求时，先问系统要为用户做什么。'],
  ['非功能需求描述系统', '非功能需求', '功能需求', '业务流程', '性能、安全性和可用性衡量系统做得怎么样。'],
  ['需求验收标准应写成', '需求验收标准', '需求优先级', '用户角色清单', '验收时要能观察结果，再对照条件判断是否达标。'],
  ['黑盒测试检查', '黑盒测试', '白盒测试', '静态检查', '判断依据是给定输入后能观察到的结果，无须检查内部代码。'],
  ['等价类划分把', '等价类划分', '边界值分析', '判定表法', '先按预期行为分组，再从每组中选出代表值。'],
  ['计算机系统由', '计算机系统', '操作系统', '应用软件', '硬件提供设备，软件提供运行所需的程序。'],
  ['硬件包括处理器', '硬件', '系统软件', '应用软件', '处理器、内存和输入输出设备都是物理部件。'],
  ['二进制只使用', '二进制', '八进制', '十六进制', '一个二进制位只有两种取值。'],
  ['一个字节通常包含', '八个比特', '两个比特', '十六个比特', '比特是单个二进制位，一个字节通常是八位。'],
  ['栈遵循后进先出', '栈', '队列', '优先队列', '撤销操作先撤回最近一步，符合后进先出的顺序。'],
  ['队列遵循先进先出', '队列', '栈', '堆', '按到达顺序处理消息时，最早加入的消息最先取出。'],
  ['树由节点和边', '树', '数组', '顺序表', '树中的边连接节点，体现节点之间的层次关系。'],
  ['除根节点外', '一个父节点', '两个父节点', '一个子节点', '沿着父子关系向上看，每个非根节点的直接上级唯一。'],
  ['时间片轮转让', '时间片轮转', '短作业优先', '先来先服务', '就绪进程轮流获得一段 CPU 时间。'],
  ['时间片结束时', '就绪队列', '阻塞队列', '终止状态', '进程仍能运行，只需排队等候下一次调度。'],
  ['TCP 提供可靠', '序号与确认', '地址与端口', '域名与地址', '发送方根据传输进度判断哪些数据需要重传。'],
  ['主键用于唯一', '主键', '外键', '普通索引', '每条记录都能通过主键值唯一确定。'],
  ['外键引用另一张表', '外键', '主键', '普通索引', '通过引用另一张表的候选键，可以约束两表间的关系。'],
  ['媒体查询可以根据', '媒体查询', '伪类选择器', '关键帧动画', '视口宽度变化时，可以按条件切换页面样式。'],
  ['启发式搜索用', '启发式搜索', '广度优先搜索', '深度优先搜索', '代价估计影响探索顺序，让更有希望的路径排在前面。'],
  ['里程碑是用于', '里程碑', '任务依赖', '工作分解', '检查项目进度时，可以逐个里程碑核对阶段成果。']
]

export function demoReview(action, sources) {
  if (!['outline', 'quiz'].includes(action)) throw new Error('演示讲义仅支持复习笔记和自测')
  const rows = []
  for (const source of sources) {
    for (const quote of source.text?.match(/[^。！？]+[。！？]/g) || []) {
      const cue = cues.find(([opening]) => quote.startsWith(opening))
      if (!cue) continue
      const [, term, first, second, explanation] = cue
      if (quote.split(term).length !== 2) continue
      if (action === 'outline') {
        rows.push({ source, quote, title: term, summary: quote, chapterTitle: source.chapterId })
      } else {
        const options = [first, second]
        const correct = Math.floor(Math.random() * (options.length + 1))
        options.splice(correct, 0, term)
        const prompt = '按原文填空：' + quote.replace(term, '____')
        rows.push({ source, quote, prompt, options, correct, explanation })
      }
    }
  }
  return { status: rows.length ? 'extractive' : 'no_evidence', [action === 'outline' ? 'topics' : 'questions']: rows }
}
