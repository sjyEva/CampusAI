const clamp = (value, minimum, maximum) => Math.max(minimum, Math.min(maximum, value))

export function spotlightBounds(target, viewport, padding = 3) {
  if (!target?.width || !target.height || !viewport.width || !viewport.height) return null
  const left = target.left - viewport.left
  const top = target.top - viewport.top
  const right = target.right - viewport.left
  const bottom = target.bottom - viewport.top
  if (right <= 0 || bottom <= 0 || left >= viewport.width || top >= viewport.height) return null
  return {
    left: clamp(left - padding, 0, viewport.width), top: clamp(top - padding, 0, viewport.height),
    right: clamp(right + padding, 0, viewport.width), bottom: clamp(bottom + padding, 0, viewport.height)
  }
}

export function spotlightPanels(viewport, box) {
  const { width, height } = viewport
  if (!box) return []
  return [
    { left: 0, top: 0, right: width, bottom: box.top },
    { left: 0, top: box.bottom, right: width, bottom: height },
    { left: 0, top: box.top, right: box.left, bottom: box.bottom },
    { left: box.right, top: box.top, right: width, bottom: box.bottom }
  ]
}

export function spotlightPromptTop({ viewport, box, region, slot, promptHeight, safeTop, safeBottom }) {
  const gap = 8
  const top = Math.min(Math.max(gap, safeTop), Math.max(gap, viewport.height - promptHeight - safeBottom - gap))
  const bottom = Math.max(top, viewport.height - promptHeight - safeBottom - gap)
  if (!box) return top
  const content = region || box
  if (slot && slot.top >= top && slot.top + promptHeight <= content.top - gap) return clamp(slot.top, top, bottom)
  if (region && content.top - gap - promptHeight >= top) return content.top - gap - promptHeight
  if (content.bottom + gap <= bottom) return Math.max(top, content.bottom + gap)
  if (content.top - gap - promptHeight >= top) return content.top - gap - promptHeight
  if (box.top - gap - promptHeight >= top) return box.top - gap - promptHeight
  if (box.bottom + gap <= bottom) return Math.max(top, box.bottom + gap)
  // On short screens choose the side with more room and keep the prompt inside the safe area.
  return box.top - top >= viewport.height - safeBottom - box.bottom ? top : bottom
}
