const VIEWPORT_PADDING = 10
const CARET_GAP = 8
const PANEL_WIDTH = 324
const PANEL_HEIGHT = 336

export function resolveStudioMentionPanelAnchor(
  caret: Pick<DOMRect, 'left' | 'top' | 'bottom'>,
  viewport: { width: number; height: number }
) {
  const right = Math.max(0, viewport.width - VIEWPORT_PADDING)
  const bottom = Math.max(0, viewport.height - VIEWPORT_PADDING)
  const above = Math.max(VIEWPORT_PADDING, Math.min(bottom, caret.top - CARET_GAP))
  const below = Math.max(VIEWPORT_PADDING, Math.min(bottom, caret.bottom + CARET_GAP))
  const spaceAbove = above - VIEWPORT_PADDING
  const spaceBelow = bottom - below
  const openAbove = spaceBelow < PANEL_HEIGHT && spaceAbove > spaceBelow
  const width = Math.max(0, Math.min(PANEL_WIDTH, right - VIEWPORT_PADDING))

  return {
    width,
    left: Math.min(Math.max(VIEWPORT_PADDING, caret.left), right - width),
    top: openAbove ? above : below,
    maxHeight: Math.min(PANEL_HEIGHT, openAbove ? spaceAbove : spaceBelow),
    placement: openAbove ? 'above' : 'below'
  }
}
