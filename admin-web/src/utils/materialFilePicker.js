import { materialUploadError } from '../api/materials.js'
import { toast } from './toast.js'

export function selectedMaterialFiles(input) {
  const selected = Array.from(input.files || [])
  const accepted = selected.filter(file => !materialUploadError(file))
  if (accepted.length === selected.length) return selected

  const rejected = selected.filter(file => materialUploadError(file))
  toast(`${rejected.map(file => file.name).join('、')}：${materialUploadError(rejected[0])}`)
  if (accepted.length) {
    const transfer = new DataTransfer()
    for (const file of accepted) transfer.items.add(file)
    input.files = transfer.files
  } else {
    input.value = ''
  }
  return accepted
}
