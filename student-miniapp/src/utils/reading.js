export function parsePageNumber(value, total) {
  const text = String(value ?? '').trim()
  if (!/^\d+$/.test(text)) return null
  const number = Number(text)
  return Number.isSafeInteger(number) && number >= 1 && number <= total ? number : null
}

export function citationPage(source) {
  const number = source?.slideNumber ?? source?.pageNumber ?? 1
  return Number.isSafeInteger(number) && number >= 1 ? number : 1
}
