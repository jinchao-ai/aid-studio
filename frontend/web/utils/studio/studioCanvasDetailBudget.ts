import type { Viewport } from '@xyflow/react'
import type { StudioCanvasNode } from '@/types/studio'
import { studioNodeDimensions } from './studioNodeLod'

type Bounds = { left: number; right: number; top: number; bottom: number }
type Branch = Bounds & { count: number; children?: readonly [Branch, Branch]; cards?: Bounds[] }

function buildBranch(cards: Bounds[]): Branch {
  const bounds: Bounds = { left: Infinity, right: -Infinity, top: Infinity, bottom: -Infinity }
  for (const card of cards) {
    bounds.left = Math.min(bounds.left, card.left)
    bounds.right = Math.max(bounds.right, card.right)
    bounds.top = Math.min(bounds.top, card.top)
    bounds.bottom = Math.max(bounds.bottom, card.bottom)
  }
  if (cards.length <= 12) return { ...bounds, count: cards.length, cards }

  const horizontal = bounds.right - bounds.left >= bounds.bottom - bounds.top
  cards.sort(horizontal
    ? (a, b) => a.left + a.right - b.left - b.right
    : (a, b) => a.top + a.bottom - b.top - b.bottom)
  const middle = Math.floor(cards.length / 2)
  return { ...bounds, count: cards.length, children: [buildBranch(cards.slice(0, middle)), buildBranch(cards.slice(middle))] }
}

function intersects(a: Bounds, b: Bounds) {
  return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
}

function visibleCount(branch: Branch, view: Bounds, limit: number): number {
  if (!intersects(branch, view)) return 0
  if (view.left <= branch.left && view.right >= branch.right && view.top <= branch.top && view.bottom >= branch.bottom) {
    return branch.count
  }
  if (branch.children) {
    const [left, right] = branch.children
    const count = visibleCount(left, view, limit)
    return count >= limit ? count : count + visibleCount(right, view, limit - count)
  }
  let count = 0
  for (const card of branch.cards ?? []) {
    if (!intersects(card, view)) continue
    count++
    if (count >= limit) break
  }
  return count
}

export function createStudioCanvasDetailBudget(nodes: StudioCanvasNode[]) {
  const root = buildBranch(nodes.filter(node => !node.hidden).map(node => {
    const { x, y } = node.position
    const { width, height } = studioNodeDimensions(node)
    return { left: x, top: y, right: x + width, bottom: y + height }
  }))

  return {
    isExceeded({ x, y, zoom }: Viewport, { width, height }: { width: number; height: number }, limit: number) {
      if (root.count <= limit || zoom <= 0 || width <= 0 || height <= 0) return false
      const view = { left: -x / zoom, top: -y / zoom, right: (width - x) / zoom, bottom: (height - y) / zoom }
      return visibleCount(root, view, limit + 1) > limit
    }
  }
}
