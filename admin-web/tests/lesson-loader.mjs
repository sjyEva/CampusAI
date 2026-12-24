import { readFile } from 'node:fs/promises'
import { parse, compileScript } from 'vue/compiler-sfc'

export async function load(url, context, next) {
  if (url.endsWith('.css?raw')) {
    const css = await readFile(new URL(url.split('?')[0]), 'utf8')
    return { format: 'module', shortCircuit: true, source: 'export default ' + JSON.stringify(css) }
  }
  if (!url.endsWith('.vue')) return next(url, context)
  const { descriptor } = parse(await readFile(new URL(url), 'utf8'), { filename: url })
  const { content } = compileScript(descriptor, {
    id: 'lesson', inlineTemplate: true, templateOptions: { compilerOptions: { isCustomElement: tag => tag.startsWith('el-') } }
  })
  return { format: 'module', shortCircuit: true, source: content }
}
