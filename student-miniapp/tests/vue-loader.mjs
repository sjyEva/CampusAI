import { readFile } from 'node:fs/promises'
import { parse, compileScript } from 'vue/compiler-sfc'

// Compile local SFCs in Node tests. Render uni-app elements as native host nodes.
export async function load(url, context, next) {
  if (!url.endsWith('.vue')) return next(url, context)
  const { descriptor } = parse(await readFile(new URL(url), 'utf8'), { filename: url })
  const { content } = compileScript(descriptor, {
    id: 'test', inlineTemplate: true,
    templateOptions: { compilerOptions: { isCustomElement: tag => /^[a-z]/.test(tag) } }
  })
  return { shortCircuit: true, format: 'module', source: content }
}
