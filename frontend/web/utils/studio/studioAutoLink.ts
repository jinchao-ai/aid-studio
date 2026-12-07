import { STUDIO_NODE_META } from '@/config/studioMeta'
import type { StudioCanvasNode, StudioMediaKind } from '@/types/studio'
import {
  studioNodeToComposerRef,
  studioReferencePickDisabledReason
} from '@/utils/studio/studioReferencePicker'

import { findStudioImageOrdinals } from './studioComposerImageOrder'

const TOKEN_END = /[\s，。、；：！？,.;:!?(\[{'"\u3000@]/

const DEFAULT_TITLES = new Set([
  STUDIO_NODE_META.image.label,
  STUDIO_NODE_META.video.label
])

export function isStudioAutoLinkEnabled(
  options: { autoLink?: boolean } | undefined,
  defaultEnabled = true
): boolean {
  return options?.autoLink ?? defaultEnabled
}

export type StudioAutoLinkCandidate = {
  nodeId: string
  title: string
  mediaKind: 'image' | 'video'
  previewUrl?: string
  x: number
  y: number
  width: number
  height: number
  updatedAt: string
}

export type StudioAutoLinkApplyInput = {
  prompt: string
  targetNodeId: string
  targetKind: 'image' | 'video'
  targetCenter: { x: number; y: number }
  candidates: StudioAutoLinkCandidate[]
  reserveImageOrdinals?: boolean
  existingRefIds?: ReadonlySet<string>
  existingSourceKeys?: ReadonlySet<string>
  /** An explicitly chosen title also takes precedence over other nodes with that title. */
  explicitTitles?: ReadonlySet<string>
}

export type StudioAutoLinkApplyResult = {
  prompt: string
  insertions?: Array<{ start: number; end: number; offset: number; growth: number; nodeId: string }>
  refs: Array<{
    id: string
    kind: 'node'
    nodeId: string
    title: string
    mediaKind: 'image' | 'video'
    previewUrl?: string
    sourceKey: string
  }>
  changed: boolean
}

type HitRange = {
  start: number
  end: number
  title: string
  nodeId: string
  mediaKind: 'image' | 'video'
  previewUrl?: string
}

function nodeSize(node: StudioCanvasNode): { width: number; height: number } {
  return {
    width: node.measured?.width ?? node.width ?? 280,
    height: node.measured?.height ?? node.height ?? 196
  }
}

function centerOf(c: { x: number; y: number; width: number; height: number }) {
  return { x: c.x + c.width / 2, y: c.y + c.height / 2 }
}

function distance(a: { x: number; y: number }, b: { x: number; y: number }) {
  return Math.hypot(a.x - b.x, a.y - b.y)
}

function rangesOverlap(
  a: { start: number; end: number },
  b: { start: number; end: number }
) {
  return a.start < b.end && b.start < a.end
}

/** Existing explicit references are protected at every position, including CJK text. */
export function findStudioAutoLinkProtectedRanges(
  prompt: string
): Array<{ start: number; end: number }> {
  const ranges: Array<{ start: number; end: number }> = []
  for (let i = 0; i < prompt.length; i += 1) {
    if (prompt[i] !== '@') continue
    let end = i + 1
    while (end < prompt.length) {
      const ch = prompt[end]!
      if (TOKEN_END.test(ch) || ch === '\n') break
      end += 1
    }
    if (end > i + 1) ranges.push({ start: i, end })
    i = Math.max(i, end - 1)
  }
  return ranges
}

function resolveUniqueCandidates(
  candidates: StudioAutoLinkCandidate[],
  targetCenter: { x: number; y: number }
): StudioAutoLinkCandidate[] {
  const byTitle = new Map<string, StudioAutoLinkCandidate[]>()
  for (const c of candidates) {
    const title = c.title.trim()
    if (title.length < 2 || DEFAULT_TITLES.has(title)) continue
    if (!c.previewUrl?.trim()) continue
    const list = byTitle.get(title) ?? []
    list.push({ ...c, title })
    byTitle.set(title, list)
  }
  const resolved: StudioAutoLinkCandidate[] = []
  for (const list of byTitle.values()) {
    list.sort((a, b) => {
      const da = distance(targetCenter, centerOf(a))
      const db = distance(targetCenter, centerOf(b))
      if (da !== db) return da - db
      return b.updatedAt.localeCompare(a.updatedAt)
    })
    resolved.push(list[0]!)
  }
  return resolved
}

function toRef(hit: HitRange): StudioAutoLinkApplyResult['refs'][number] {
  return {
    id: `node:${hit.nodeId}`,
    kind: 'node',
    nodeId: hit.nodeId,
    title: hit.title,
    mediaKind: hit.mediaKind,
    previewUrl: hit.previewUrl,
    sourceKey: `node:${hit.nodeId}`
  }
}

export function applyStudioAutoLink(
  input: StudioAutoLinkApplyInput
): StudioAutoLinkApplyResult {
  const unique = resolveUniqueCandidates(input.candidates, input.targetCenter).filter(candidate => {
    const source = 'node:' + candidate.nodeId
    return !input.existingRefIds?.has(source) && !input.existingSourceKeys?.has(source)
      && !input.explicitTitles?.has(candidate.title)
  })
  if (!unique.length) return { prompt: input.prompt, refs: [], changed: false }
  const protectedRanges = findStudioAutoLinkProtectedRanges(input.prompt)
  for (const range of protectedRanges) {
    for (const { title } of input.candidates) {
      if (input.prompt.startsWith(title, range.start + 1)) range.end = Math.max(range.end, range.start + 1 + title.length)
    }
  }
  if (input.reserveImageOrdinals) protectedRanges.push(...findStudioImageOrdinals(input.prompt))
  const titles = [...unique].sort((a, b) => b.title.length - a.title.length)
  const taken: HitRange[] = []

  for (const c of titles) {
    const { title } = c
    let from = 0
    while (from <= input.prompt.length - title.length) {
      const start = input.prompt.indexOf(title, from)
      if (start < 0) break
      const end = start + title.length
      const range = { start, end }
      const blocked = protectedRanges.some((p) => rangesOverlap(range, p))
        || taken.some((t) => rangesOverlap(range, t))
      if (!blocked) {
        taken.push({
          start,
          end,
          title,
          nodeId: c.nodeId,
          mediaKind: c.mediaKind,
          previewUrl: c.previewUrl
        })
        break
      }
      from = start + 1
    }
  }

  taken.sort((a, b) => a.start - b.start)
  const insertions: NonNullable<StudioAutoLinkApplyResult['insertions']> = []
  let cursor = 0
  let out = ''
  for (const hit of taken) {
    out += input.prompt.slice(cursor, hit.start)
    const afterChar = input.prompt[hit.end]
    const token = `@${hit.title}`
    const replacement = afterChar && !/\s/.test(afterChar) ? `${token} ` : token
    insertions.push({ start: hit.start, end: hit.end, offset: out.length, growth: replacement.length - hit.title.length, nodeId: hit.nodeId })
    out += replacement
    cursor = hit.end
  }
  out += input.prompt.slice(cursor)

  return { prompt: out, refs: taken.map(toRef), changed: insertions.length > 0, insertions }
}

function asImageOrVideoMediaKind(kind: StudioMediaKind): 'image' | 'video' {
  return kind === 'video' ? 'video' : 'image'
}

export function collectStudioAutoLinkCandidates(args: {
  target: Pick<StudioCanvasNode, 'id' | 'data'>
  nodes: StudioCanvasNode[]
}): StudioAutoLinkCandidate[] {
  const out: StudioAutoLinkCandidate[] = []
  for (const node of args.nodes) {
    if (node.id === args.target.id) continue
    if (node.data.kind !== 'image' && node.data.kind !== 'video') continue
    if (studioReferencePickDisabledReason(args.target as StudioCanvasNode, node)) continue
    if (!node.data.mediaUrl?.trim()) continue
    const title = node.data.title?.trim() ?? ''
    if (title.length < 2 || DEFAULT_TITLES.has(title)) continue
    const size = nodeSize(node)
    const ref = studioNodeToComposerRef(node)
    out.push({
      nodeId: node.id,
      title,
      mediaKind: asImageOrVideoMediaKind(ref.mediaKind),
      previewUrl: ref.previewUrl,
      x: node.position.x,
      y: node.position.y,
      width: size.width,
      height: size.height,
      updatedAt: node.data.updatedAt
    })
  }
  return out
}
