import type { StudioCanvasNode, StudioComposerRef, StudioFlowEdge } from '@/types/studio'
import { isComposerRefStripVisible } from './studioComposerRefs'
import { listStudioComposerUpstreamThumbs } from './studioComposerUpstream'
import { parseStudioPromptToSpans, serializeStudioPromptSpans, studioPromptMentionOffsets, withStudioPromptMentionOffsets, type StudioPromptDocSpan } from './studioComposerPromptDoc'

/** Same left-to-right inputs used by the attachment strip and numbered mentions. */
export function studioComposerAttachmentOrder(
  nodeId: string,
  nodes: StudioCanvasNode[],
  edges: StudioFlowEdge[],
  refs: StudioComposerRef[] | undefined
) {
  const attachments = (refs ?? []).filter(isComposerRefStripVisible)
  const seen = new Set(attachments.flatMap(ref => ref.nodeId ? [ref.nodeId] : []))
  const upstream = listStudioComposerUpstreamThumbs(nodeId, nodes, edges).filter(item => {
    if (seen.has(item.nodeId)) return false
    seen.add(item.nodeId)
    return true
  })
  return { attachments, upstream }
}

export function studioComposerAttachmentMedia(ref: StudioComposerRef, source: StudioCanvasNode | undefined) {
  return {
    mediaKind: source?.data.mediaKind ?? ref.mediaKind,
    previewUrl: source?.data.mediaUrl ?? ref.previewUrl
  }
}

export function studioComposerOrderedImages(
  nodeId: string,
  nodes: StudioCanvasNode[],
  edges: StudioFlowEdge[],
  refs: StudioComposerRef[] | undefined
): StudioComposerRef[] {
  const { upstream, attachments } = studioComposerAttachmentOrder(nodeId, nodes, edges, refs)
  const byId = new Map(nodes.map(node => [node.id, node]))
  return [
    ...upstream.filter(item => item.mediaKind === 'image').map(item => ({
      id: 'node:' + item.nodeId, kind: 'node' as const, nodeId: item.nodeId,
      title: item.title, mediaKind: 'image' as const, previewUrl: item.previewUrl
    })),
    ...attachments.flatMap(ref => {
      const { mediaKind, previewUrl } = studioComposerAttachmentMedia(ref, ref.nodeId ? byId.get(ref.nodeId) : undefined)
      return mediaKind === 'image' && previewUrl ? [{ ...ref, mediaKind, previewUrl }] : []
    })
  ]
}

const chineseDigits = '零一二三四五六七八九'
const chineseUnits: Record<string, number> = { 十: 10, 百: 100, 千: 1000 }

function ordinalValue(raw: string): number {
  const digits = raw.normalize('NFKC').replaceAll('〇', '零').replaceAll('两', '二')
  if (/^[0-9]+$/.test(digits)) return Number(digits)
  if (!/[十百千]/.test(digits)) return Number([...digits].map(digit => chineseDigits.indexOf(digit)).join(''))
  let value = 0
  let digit: number | undefined
  let previousUnit = Number.POSITIVE_INFINITY
  for (const character of digits) {
    const unit = chineseUnits[character]
    if (!unit) {
      digit = chineseDigits.indexOf(character)
      continue
    }
    if (unit >= previousUnit) return NaN
    value += (digit ?? 1) * unit
    previousUnit = unit
    digit = undefined
  }
  return value + (digit ?? 0)
}

const chineseDigitPattern = '[一二两三四五六七八九]'
const chineseOrdinalPattern = [
  `${chineseDigitPattern}千零?(?:${chineseDigitPattern}百)?零?(?:${chineseDigitPattern}?十)?${chineseDigitPattern}?`,
  `${chineseDigitPattern}百零?(?:${chineseDigitPattern}?十)?${chineseDigitPattern}?`,
  `${chineseDigitPattern}?十${chineseDigitPattern}?`,
  chineseDigitPattern,
  '[零〇]'
].join('|')
const imageOrdinalPattern = new RegExp(`@?图片[ \t　]*([0-9０-９]+|${chineseOrdinalPattern})`, 'g')

export function findStudioImageOrdinals(text: string) {
  return Array.from(text.matchAll(imageOrdinalPattern), match => ({
    start: match.index, end: match.index + match[0].length, index: ordinalValue(match[1])
  }))
}

/** Undefined means ordinary title search. An unavailable ordinal stays reserved. */
export function studioImageOrdinalIndex(query: string): number | undefined {
  const [item] = findStudioImageOrdinals(query)
  return item?.start === 0 && item.end === query.length ? item.index : undefined
}

export function applyStudioNumberedImageMentions(
  prompt: string,
  refs: StudioComposerRef[] | undefined,
  images: StudioComposerRef[]
): { prompt: string; refs: StudioComposerRef[] | undefined } {
  if (!images.length || !prompt.includes('图片')) return { prompt, refs }
  const existing = refs ?? []
  const allRefs = new Map(existing.map(ref => [ref.id, ref]))
  let changed = false
  const spans = parseStudioPromptToSpans(prompt, existing).flatMap<StudioPromptDocSpan>(span => {
    if (span.type !== 'text') return [span]
    const result: StudioPromptDocSpan[] = []
    let cursor = 0
    for (const ordinal of findStudioImageOrdinals(span.text)) {
      // Explicit paste and @ suggestions require the existing confirmation gesture.
      if (span.text[ordinal.start] === '@') continue
      const source = images[ordinal.index - 1]
      if (!source) continue
      result.push({ type: 'text', text: span.text.slice(cursor, ordinal.start) })
      const ref = allRefs.get(source.id) ?? { ...source, channel: 'mention' as const }
      allRefs.set(ref.id, ref)
      result.push({ type: 'mention', ref })
      cursor = ordinal.end
      changed = true
    }
    result.push({ type: 'text', text: span.text.slice(cursor) })
    return result
  })
  if (!changed) return { prompt, refs }
  const nextPrompt = serializeStudioPromptSpans(spans)
  return {
    prompt: nextPrompt,
    refs: withStudioPromptMentionOffsets([...allRefs.values()], nextPrompt, studioPromptMentionOffsets(spans))
  }
}
