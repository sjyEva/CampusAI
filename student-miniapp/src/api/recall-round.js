// Fold ordinary full-width ASCII only. NFKC would also turn x² into x2.
function answerKey(value) {
  if (typeof value !== 'string') return ''
  return value.trim()
    .replace(/[！-～]/g, ch => String.fromCharCode(ch.charCodeAt(0) - 0xfee0))
    .replace(/[ \t　]+/g, ' ')
    .replace(/[A-Z]/g, ch => ch.toLowerCase())
}

export function sameRecallAnswer(input, term) {
  const expected = answerKey(term)
  return !!expected && answerKey(input) === expected
}

function shuffled(options, random) {
  const choices = [...options]
  for (let i = choices.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1))
    const value = choices[i]
    choices[i] = choices[j]
    choices[j] = value
  }
  return choices
}

function recallHint(term) {
  const chars = Array.from(term.replace(/\s/g, ''))
  const unit = /^[\u3400-\u9fff]+$/.test(term) ? '个汉字' : '个字符（不含空格）'
  return chars.length + ' ' + unit + (chars.length >= 4 ? '，首字是「' + chars[0] + '」' : '')
}

// Call only after loadQuizMistake has checked enrollment and source version.
// Legacy choices remain usable even if they don't encode an exact cloze.
export function recallRound(q, random = Math.random) {
  const prompt = q.prompt.replace(/^按原文填空[：:]\s*/, '')
  const term = q.options[q.correct]
  const at = prompt.indexOf('____')
  const canType = at >= 0 && at === prompt.lastIndexOf('____') &&
    !!answerKey(term) && !answerKey(prompt).includes(answerKey(term)) &&
    prompt.slice(0, at) + term + prompt.slice(at + 4) === q.quote &&
    typeof q.source?.text === 'string' && q.source.text.includes(q.quote)
  return { prompt, term, hint: canType ? recallHint(term) : '', choices: shuffled(q.options, random), canType }
}

export function contrastChoices(result, random = Math.random) {
  const { selected, correct } = result
  if (!answerKey(selected) || !answerKey(correct) || sameRecallAnswer(selected, correct)) return []
  return shuffled([selected, correct], random)
}

export function causeAdvice(cause, selected, correct) {
  switch (cause) {
    case '概念混淆':
      if (selected && correct && selected.length + correct.length <= 32) {
        return '把两个概念并排写下，分别说说什么时候用「' + selected + '」，什么时候用「' + correct + '」。'
      }
      return '把两个概念并排写下，各找一个只适用于它的条件。'
    case '漏看条件': return '圈出题干中的范围、前提和否定词，再逐项核对。'
    case '记不清': return '读一遍原文，遮住关键词，隔十分钟再凭记忆写一次。'
    case '审题失误': return '先用自己的话复述题目要找什么，再检查答案是否回应了它。'
    default: return ''
  }
}
