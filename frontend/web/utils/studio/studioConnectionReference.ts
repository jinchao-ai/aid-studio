import type { StudioCanvasNode, StudioComposerRef, StudioNodeData } from '@/types/studio'
import {
  appendComposerRefInstance,
  isComposerRefFrameEligible,
  isComposerRefStripVisible,
  sourceKeyOfRef,
  studioComposerRefNodeId
} from '@/utils/studio/studioComposerRefs'
import { parseStudioPromptToSpans, serializeStudioPromptSpans, studioPromptMentionOffsets, withStudioPromptMentionOffsets } from './studioComposerPromptDoc'
import { libraryAutoRef } from '@/utils/studio/studioLibraryLink'
import {
  studioNodeToComposerRef,
  studioReferencePickDisabledReason,
  withStudioVideoReference
} from '@/utils/studio/studioReferencePicker'

function hasAttachmentSourceKey(
  refs: StudioComposerRef[] | undefined,
  sourceKey: string
): boolean {
  return (refs ?? []).some(
    (item) => isComposerRefStripVisible(item) && sourceKeyOfRef(item) === sourceKey
  )
}

/** 连线引用的同源键，供附件与正文引用共用。 */
export function studioConnectionReferenceSourceKey(source: Pick<StudioCanvasNode, 'id' | 'data'>): string {
  if (source.data.kind === 'style_library' || source.data.kind === 'official_asset') {
    return `library:${source.id}`
  }
  return `node:${source.id}`
}

/** @deprecated 兼容旧单例 id；新逻辑请用 studioConnectionReferenceSourceKey */
export function studioConnectionReferenceId(source: Pick<StudioCanvasNode, 'id' | 'data'>): string {
  return studioConnectionReferenceSourceKey(source)
}

/** 连线成功后，把上游可引用内容写入下游 composerRefs（同源 attachment 已有则跳过）。 */
export function applyStudioConnectionReference(
  source: StudioCanvasNode,
  target: StudioCanvasNode
): StudioNodeData | null {
  if (source.data.kind === 'style_library' || source.data.kind === 'official_asset') {
    const ref = libraryAutoRef(source)
    const sourceKey = studioConnectionReferenceSourceKey(source)
    if (hasAttachmentSourceKey(target.data.composerRefs, sourceKey)) {
      return source.data.kind === 'style_library'
        ? {
            ...target.data,
            generationOptions: {
              ...target.data.generationOptions,
              styleId: source.data.generationOptions?.styleId,
              styleName: source.data.generationOptions?.styleName ?? source.data.title,
              stylePreviewUrl: source.data.generationOptions?.stylePreviewUrl ?? source.data.mediaUrl,
              stylePrompt: source.data.generationOptions?.stylePrompt
            },
            updatedAt: new Date().toISOString()
          }
        : null
    }
    const appended = appendComposerRefInstance(target.data.composerRefs, {
      ...ref,
      sourceKey,
      channel: 'attachment'
    })
    return {
      ...target.data,
      composerRefs: appended.refs,
      generationOptions: source.data.kind === 'style_library'
        ? {
            ...target.data.generationOptions,
            styleId: source.data.generationOptions?.styleId,
            styleName: source.data.generationOptions?.styleName ?? source.data.title,
            stylePreviewUrl: source.data.generationOptions?.stylePreviewUrl ?? source.data.mediaUrl,
            stylePrompt: source.data.generationOptions?.stylePrompt
          }
        : target.data.generationOptions,
      updatedAt: new Date().toISOString()
    }
  }

  if (target.data.kind !== 'image' && target.data.kind !== 'video' && target.data.kind !== 'smart_edit') return null
  if (studioReferencePickDisabledReason(target, source)) return null

  const sourceKey = studioConnectionReferenceSourceKey(source)
  if (hasAttachmentSourceKey(target.data.composerRefs, sourceKey)) return null

  const base = studioNodeToComposerRef(source)
  const appended = appendComposerRefInstance(target.data.composerRefs, {
    kind: base.kind,
    nodeId: base.nodeId,
    title: base.title,
    mediaKind: base.mediaKind,
    previewUrl: base.previewUrl,
    sourceKey,
    channel: 'attachment'
  })
  return {
    ...target.data,
    composerRefs: appended.refs,
    generationOptions: target.data.kind === 'video'
      ? withStudioVideoReference(target.data.generationOptions ?? {}, appended.ref)
      : target.data.generationOptions,
    updatedAt: new Date().toISOString()
  }
}

export type StudioReferencePromptDraft = { prompt: string; offsets?: ReadonlyMap<string, number[]> }

/** Remove references by identity, reindexing the surviving structured prompt marks. */
export function removeStudioComposerRefs(
  data: StudioNodeData,
  matches: (ref: StudioComposerRef) => boolean,
  draft?: StudioReferencePromptDraft
): StudioNodeData | null {
  const refs = data.composerRefs ?? []
  const removed = refs.filter(matches)
  if (!removed.length) return null
  const ids = new Set(removed.map(ref => ref.id))
  const originalPrompt = draft?.prompt ?? data.prompt
  const promptRefs = draft?.offsets
    ? refs.map(ref => ({ ...ref, promptMentionOffsets: draft.offsets?.get(ref.id) ?? [] }))
    : refs
  const spans = parseStudioPromptToSpans(originalPrompt, promptRefs)
    .filter(span => span.type !== 'mention' || !ids.has(span.ref.id))
  const prompt = serializeStudioPromptSpans(spans)
  const composerRefs = withStudioPromptMentionOffsets(
    refs.filter(ref => !ids.has(ref.id)), prompt, studioPromptMentionOffsets(spans)
  )
  let generationOptions = data.generationOptions
  if (data.kind === 'video' && generationOptions) {
    const survivingUrls = new Set(composerRefs?.filter(isComposerRefFrameEligible).map(ref => ref.previewUrl))
    const removedUrls = new Set(removed.filter(isComposerRefFrameEligible).map(ref => ref.previewUrl))
    const { startFrameUrl, endFrameUrl } = generationOptions
    const clearStart = removedUrls.has(startFrameUrl) && !survivingUrls.has(startFrameUrl)
    const clearEnd = removedUrls.has(endFrameUrl) && !survivingUrls.has(endFrameUrl)
    if (clearStart || clearEnd) {
      generationOptions = {
        ...generationOptions,
        ...(clearStart ? { startFrameUrl: undefined } : {}),
        ...(clearEnd ? { endFrameUrl: undefined } : {})
      }
    }
  }
  return { ...data, prompt, composerRefs, generationOptions, updatedAt: new Date().toISOString() }
}

export function clearStudioConnectionReference(
  source: StudioCanvasNode,
  target: StudioCanvasNode,
  options: { includeMentions?: boolean; draft?: StudioReferencePromptDraft } = {}
): StudioNodeData | null {
  const sourceKey = studioConnectionReferenceSourceKey(source)
  const data = removeStudioComposerRefs(target.data, ref =>
    (options.includeMentions || isComposerRefStripVisible(ref))
    && (studioComposerRefNodeId(ref) === source.id || sourceKeyOfRef(ref) === sourceKey),
    options.draft
  )
  const styleId = source.data.generationOptions?.styleId
  const hadStyle = source.data.kind === 'style_library'
    && Boolean(styleId)
    && target.data.generationOptions?.styleId === styleId

  if (!hadStyle) return data
  const next = data ?? target.data
  const { styleId: _styleId, styleName: _styleName, stylePreviewUrl: _stylePreviewUrl, stylePrompt: _stylePrompt, ...rest } =
    next.generationOptions ?? {}
  return { ...next, generationOptions: rest, updatedAt: new Date().toISOString() }
}

export function studioComposerRefFromAsset(asset: {
  id: string
  title: string
  mediaUrl: string
  mediaKind?: StudioComposerRef['mediaKind']
  kind?: 'image' | 'video'
}): StudioComposerRef {
  const mediaKind = asset.mediaKind
    ?? (asset.kind === 'video' ? 'video' : 'image')
  return {
    id: `asset:${asset.id}`,
    kind: 'asset',
    assetId: asset.id,
    title: asset.title,
    mediaKind,
    previewUrl: asset.mediaUrl,
    sourceKey: `asset:${asset.id}`
  }
}
