function address(value) {
  const match = /^([A-Z]{1,3})([1-9]\d{0,6})$/.exec(value || '')
  if (!match) return null
  const column = Array.from(match[1]).reduce((number, char) => number * 26 + char.charCodeAt(0) - 64, 0)
  const row = Number(match[2])
  if (column > 16384 || row > 1048576) return null
  return { label: match[1], column, row, address: value }
}

function coordinates(value) {
  const [first, last = first] = String(value || '').split(':')
  const start = address(first)
  const end = address(last)
  return start && end && start.row <= end.row && start.column <= end.column ? { start, end } : null
}

function inside(cell, range) {
  return cell && cell.row >= range.start.row && cell.row <= range.end.row &&
    cell.column >= range.start.column && cell.column <= range.end.column
}

function parseCells(source) {
  const range = coordinates(source.cellRange)
  if (!range || !source.sheetName || typeof source.text !== 'string') return null
  if (range.start.address === range.end.address) {
    // The server gives every continuation of an oversized cell the same single-cell range.
    const prefix = range.start.address + ':'
    const value = source.text.startsWith(prefix) ? source.text.slice(prefix.length).replace(/^ /, '') : source.text
    return [{ ...range.start, value }]
  }
  const cells = []
  for (const line of source.text.split('\n')) {
    const match = /^([A-Z]{1,3}[1-9]\d{0,6}): ?(.*)$/.exec(line)
    const cell = match && address(match[1])
    const previous = cells[cells.length - 1]
    const follows = !previous || cell && (cell.row > previous.row || (cell.row === previous.row && cell.column > previous.column))
    if (inside(cell, range) && follows) cells.push({ ...cell, value: match[2] })
    else if (previous) previous.value += '\n' + line
    else return null
  }
  return cells.length ? cells : null
}

export function spreadsheetPreview(sources) {
  const sheets = new Map()
  const unparsed = []
  const seen = new Set()
  for (const source of sources) {
    if (source.chunkId && seen.has(source.chunkId)) continue
    if (source.chunkId) seen.add(source.chunkId)
    const cells = parseCells(source)
    if (!cells) { unparsed.push(source); continue }
    if (!sheets.has(source.sheetName)) sheets.set(source.sheetName, new Map())
    const sheet = sheets.get(source.sheetName)
    for (const cell of cells) {
      const previous = sheet.get(cell.address)
      if (previous) previous.value += '\n' + cell.value
      else sheet.set(cell.address, cell)
    }
  }
  const tables = []
  for (const [name, sheet] of sheets) {
    const columns = [...new Map([...sheet.values()].map(cell => [cell.column, cell.label]))]
      .sort(([left], [right]) => left - right)
    // Group wide sparse sheets to avoid allocating thousands of blank cells per row.
    for (let start = 0; start < columns.length; start += 24) {
      const group = columns.slice(start, start + 24)
      const included = new Set(group.map(([number]) => number))
      const rows = new Map()
      for (const cell of sheet.values()) {
        if (!included.has(cell.column)) continue
        if (!rows.has(cell.row)) rows.set(cell.row, new Map())
        rows.get(cell.row).set(cell.column, cell.value)
      }
      tables.push({
        name, key: name + ':' + start, columns: group.map(([, label]) => label),
        rows: [...rows].sort(([left], [right]) => left - right).map(([number, cells]) => ({
          number, values: group.map(([column]) => cells.get(column) ?? '')
        }))
      })
    }
  }
  return { tables, unparsed }
}
