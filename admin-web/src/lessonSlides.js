// Same self-contained deck in the teacher's sandboxed preview and the downloaded file.
// Data is inserted as escaped text only; no arbitrary course fields or account state.
const escape = text => String(text ?? '').replaceAll('&', '&amp;').replaceAll('<', '&lt;')
  .replaceAll('>', '&gt;').replaceAll('"', '&quot;').replaceAll("'", '&#39;')

export function lessonSlides(lesson, css, embedded = false) {
  const { course, title, question, explanation, check, answer, location } = lesson
  const source = '<div class="source">课程资料　' + escape(location) + '</div>'
  const steps = ['抛出问题', '要点讲解', '随堂检测']
  const pages = [question, explanation, check].map((text, i) =>
    '<article' + (i ? ' hidden' : '') + '><div class="label">0' + (i + 1) + '　' + steps[i] + '</div>' +
    (i === 1 ? '<h1>' + escape(title) + '</h1>' : '') +
    '<p' + (text.length > 160 ? ' class="dense"' : i === 1 || text.length > 100 ? ' class="detail"' : '') +
    '>' + escape(text).replace(/\n{2,}/g, '\n') + '</p>' +
    (i === 1 ? source : '') +
    (i === 2 ? '<div id="answer" hidden><div class="answer"><div class="label">参考答案</div><p class="detail">' +
      escape(answer) + '</p></div>' + source + '</div>' : '') + '</article>'
  ).join('')
  const nav = steps.map((step, i) => '<button aria-label="' + step + '">0' + (i + 1) + ' <span>' + step + '</span></button>').join('')
  return `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
<title>${escape(course)} · ${escape(title)} · CampusAI</title>
<style>
* { box-sizing:border-box } [hidden] { display:none !important }
body { margin:0; --gold:#a8925a; font: 15px/1.55 "Microsoft YaHei", "PingFang SC", system-ui, sans-serif }
button { font:inherit; color:inherit }
${css}
</style></head>
<body><main class="projection">
<header><strong>${escape(course)}</strong><button class="exit" id="exit">${embedded ? '退出演示 <span>Esc</span>' : '回到开头 <span>Home</span>'}</button></header>
<section aria-live="polite" tabindex="-1">${pages}</section>
<footer><nav aria-label="演示进度">${nav}</nav>
<div class="actions"><button id="back">上一页</button><button id="next" class="primary">下一页 →</button>
<button id="reveal" hidden class="primary" aria-controls="answer" aria-expanded="false">显示答案</button></div></footer>
</main>
<script>
const byId = id => document.getElementById(id)
const pages = document.querySelectorAll('article')
const progress = document.querySelectorAll('nav button')
const panel = document.querySelector('section')
let step = 0
function showAnswer(show) {
  byId('answer').hidden = !show
  byId('reveal').textContent = show ? '收起答案' : '显示答案'
  byId('reveal').setAttribute('aria-expanded', String(show))
  if (show) byId('answer').scrollIntoView({block:'nearest'})
  else panel.scrollTop = 0
}
function go(i) {
  if (i < 0 || i >= pages.length) return
  step = i
  pages.forEach((page, n) => {
    page.hidden = n !== step
    if (n === step) progress[n].setAttribute('aria-current','step')
    else progress[n].removeAttribute('aria-current')
  })
  showAnswer(false)
  byId('back').disabled = step === 0
  byId('next').hidden = step === 2
  byId('reveal').hidden = step !== 2
  panel.focus()
}
progress.forEach((button,i) => button.onclick = () => go(i))
byId('back').onclick = () => go(step - 1)
byId('next').onclick = () => go(step + 1)
byId('reveal').onclick = () => {showAnswer(byId('answer').hidden);panel.focus({preventScroll:true})}
byId('exit').onclick = () => ${embedded ? "parent.postMessage('campusai:close-lesson','*')" : 'go(0)'}
document.addEventListener('keydown', event => {
  if (event.altKey || event.ctrlKey || event.metaKey || event.isComposing) return
  if (event.key === ' ' && event.target.tagName === 'BUTTON') return
  if (!['ArrowLeft','ArrowRight',' ','Home','Escape'].includes(event.key)) return
  event.preventDefault()
  if (event.repeat) return
  if (event.key === 'Escape') byId('exit').click()
  else if (event.key === 'Home') go(0)
  else if (event.key === 'ArrowLeft') go(step - 1)
  else if (step < 2) go(step + 1)
  else if (event.key === ' ') byId('reveal').click()
})
go(0)
</script></body></html>`
}
