'use client'

/* eslint-disable @next/next/no-img-element -- 引用面板需预览 blob / 运行时素材 URL。 */
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useStudioComposerPresentation } from './studioComposerPresentationContext'
import {
  AudioOutlined,
  DownOutlined,
  FileTextOutlined,
  PictureOutlined,
  PlaySquareOutlined,
  SearchOutlined,
  UpOutlined
} from '@ant-design/icons'
import { useStudioUiStore } from '@/stores/studioUi'
import type { StudioCanvasNode, StudioComposerRef, StudioMediaKind, StudioSavedAsset } from '@/types/studio'
import { studioImageOrdinalIndex } from '@/utils/studio/studioComposerImageOrder'
import { studioComposerRefFromAsset } from '@/utils/studio/studioConnectionReference'
import { hasStudioMentionableContent, studioNodeToComposerRef } from '@/utils/studio/studioReferencePicker'
import { resolveStudioMentionPanelAnchor } from '@/utils/studio/studioMentionAnchor'
import './studio-canvas-dropdown.css'
import { StudioCanvasCollapse } from '@/components/studio/canvas/StudioCanvasCollapse'
import { StudioCanvasTooltip } from '@/components/studio/canvas/StudioCanvasTooltip'

type MentionCategory = 'image' | 'video' | 'audio' | 'text'

interface MentionCandidate {
  id: string
  title: string
  subtitle?: string
  mediaKind: StudioMediaKind
  previewUrl?: string
  ref: StudioComposerRef
}

const CATEGORIES: Array<{
  key: MentionCategory
  label: string
  icon: typeof PictureOutlined
}> = [
  { key: 'image', label: '图片', icon: PictureOutlined },
  { key: 'video', label: '视频', icon: PlaySquareOutlined },
  { key: 'audio', label: '音频', icon: AudioOutlined },
  { key: 'text', label: '文本', icon: FileTextOutlined }
]

const REFERENCED_COLLAPSE_THRESHOLD = 6

function matchesCategory(node: StudioCanvasNode, category: MentionCategory): boolean {
  if (category === 'image') return node.data.kind === 'image' || node.data.mediaKind === 'image'
  if (category === 'video') return node.data.kind === 'video' || node.data.mediaKind === 'video'
  if (category === 'audio') return node.data.kind === 'voice' || node.data.mediaKind === 'audio'
  return node.data.kind === 'text' || node.data.kind === 'note' || node.data.kind === 'storyboard_script'
    || node.data.mediaKind === 'text'
}

function matchesAssetCategory(asset: StudioSavedAsset, category: MentionCategory): boolean {
  if (category === 'image') return asset.kind === 'image' || asset.mediaKind === 'image'
  if (category === 'video') return asset.kind === 'video' || asset.mediaKind === 'video'
  if (category === 'audio') return asset.mediaKind === 'audio'
  return false
}

function previewIcon(mediaKind: StudioMediaKind) {
  if (mediaKind === 'video') return <PlaySquareOutlined />
  if (mediaKind === 'audio') return <AudioOutlined />
  if (mediaKind === 'text') return <FileTextOutlined />
  return <PictureOutlined />
}

function candidateFromNode(node: StudioCanvasNode): MentionCandidate {
  const ref = studioNodeToComposerRef(node)
  return {
    id: `node:${node.id}`,
    title: node.data.title,
    subtitle: '画布节点',
    mediaKind: ref.mediaKind,
    previewUrl: ref.previewUrl,
    ref
  }
}

function candidateFromAsset(asset: StudioSavedAsset): MentionCandidate {
  const ref = studioComposerRefFromAsset(asset)
  return {
    id: `asset:${asset.id}`,
    title: asset.title,
    subtitle: '资产库',
    mediaKind: ref.mediaKind,
    previewUrl: ref.previewUrl,
    ref
  }
}

function MentionPreview({ candidate }: { candidate: MentionCandidate }) {
  if (candidate.previewUrl && candidate.mediaKind === 'image') {
    return <img src={candidate.previewUrl} alt="" loading="lazy" />
  }
  if (candidate.previewUrl && candidate.mediaKind === 'video') {
    return <video src={candidate.previewUrl} muted preload="metadata" />
  }
  return previewIcon(candidate.mediaKind)
}

function MentionRow({ item, onSelect }: {
  item: MentionCandidate
  onSelect: (ref: StudioComposerRef) => void
}) {
  return (
    <StudioCanvasTooltip title={item.title} anchorToChild placement="top">
      <button
        type="button"
        className="studio-mention-panel__row"
        onMouseDown={(event) => { if (event.button === 0) event.preventDefault() }}
        onClick={() => onSelect(item.ref)}
      >
        <i className="studio-mention-panel__preview" aria-hidden="true"><MentionPreview candidate={item} /></i>
        <span className="studio-mention-panel__label">
          <strong>{item.title}</strong>
          {item.subtitle ? <small>{item.subtitle}</small> : null}
        </span>
      </button>
    </StudioCanvasTooltip>
  )
}

export function StudioMentionPanel({
  target,
  query,
  resolveNumberedImages,
  rect,
  getEditorElement,
  onSelect,
  onDismiss,
  onQueryChange,
  exiting = false
}: {
  target: StudioCanvasNode
  query: string
  resolveNumberedImages?: () => StudioComposerRef[]
  rect: DOMRect
  getEditorElement: () => HTMLElement | undefined
  onSelect: (ref: StudioComposerRef) => void
  onDismiss: (restoreFocus?: boolean) => void
  onQueryChange: (query: string) => void
  exiting?: boolean
}) {
  const assets = useStudioUiStore((state) => state.savedAssets)
  const presentation = useStudioComposerPresentation()
  // The editor owns the pending range. The popup only owns candidate search and focus.
  const [nodes] = useState(() => useStudioUiStore.getState().nodes)
  const [activeCategory, setActiveCategory] = useState<MentionCategory>('image')
  const [referencedCollapsed, setReferencedCollapsed] = useState(false)
  const [viewport, setViewport] = useState(() => ({ width: window.innerWidth, height: window.innerHeight }))
  const rootRef = useRef<HTMLDivElement>(null)
  const listRef = useRef<HTMLDivElement>(null)
  const keyword = query.trim().toLowerCase()
  const ordinal = resolveNumberedImages ? studioImageOrdinalIndex(keyword) : undefined
  const anchor = resolveStudioMentionPanelAnchor(rect, viewport)
  const numberedRef = ordinal === undefined ? undefined : resolveNumberedImages?.()[ordinal - 1]

  useEffect(() => {
    const resize = () => setViewport({ width: window.innerWidth, height: window.innerHeight })
    window.addEventListener('resize', resize)
    return () => window.removeEventListener('resize', resize)
  }, [])

  useLayoutEffect(() => {
    if (listRef.current) listRef.current.scrollTop = 0
  }, [activeCategory, keyword])

  useEffect(() => {
    if (exiting) return
    const onPointerDown = (event: PointerEvent) => {
      const target = event.target
      if (!(target instanceof Node) || rootRef.current?.contains(target) || getEditorElement()?.contains(target)) return
      onDismiss()
    }
    const onKeyDown = (event: KeyboardEvent) => {
      const root = rootRef.current
      const target = event.target
      if (!root || !(target instanceof HTMLElement) || event.isComposing || event.defaultPrevented
        || event.ctrlKey || event.altKey || event.metaKey) return
      const inside = root.contains(target)
      if (!inside && !getEditorElement()?.contains(target)) return
      if (event.key === 'Escape') {
        event.preventDefault()
        event.stopPropagation()
        onDismiss(inside)
        return
      }
      const rows = [...root.querySelectorAll<HTMLButtonElement>('.studio-mention-panel__row')]
        .filter(row => !row.closest('[inert]'))
      const index = rows.indexOf(target as HTMLButtonElement)
      if (event.key === 'Enter' && !event.shiftKey && (target instanceof HTMLInputElement || !inside)) {
        // An empty candidate list must never submit the surrounding composer.
        event.preventDefault()
        event.stopPropagation()
        rows[0]?.click()
      } else if (event.key === 'ArrowDown' || (event.key === 'ArrowUp' && inside)) {
        if (!rows.length) return
        event.preventDefault()
        event.stopPropagation()
        const direction = event.key === 'ArrowDown' ? 1 : -1
        const next = index < 0 ? 0 : Math.max(0, Math.min(index + direction, rows.length - 1))
        rows[next].focus()
      } else if (event.key === 'Tab' && !inside && !event.shiftKey) {
        event.preventDefault()
        root.querySelector('input')?.focus()
      }
    }
    window.addEventListener('pointerdown', onPointerDown, true)
    window.addEventListener('keydown', onKeyDown, true)
    return () => {
      window.removeEventListener('pointerdown', onPointerDown, true)
      window.removeEventListener('keydown', onKeyDown, true)
    }
  }, [exiting, getEditorElement, onDismiss])

  const groups = useMemo(() => {
    if (ordinal !== undefined) return { referenced: [], available: [] }
    const referencedIds = new Set((target.data.composerRefs ?? []).map(ref => ref.nodeId))
    const referenced: MentionCandidate[] = []
    const available: MentionCandidate[] = []
    for (const node of nodes) {
      if (node.id === target.id || !hasStudioMentionableContent(node)) continue
      if (keyword && !node.data.title.toLowerCase().includes(keyword)) continue
      if (!keyword && referencedIds.has(node.id)) referenced.push(candidateFromNode(node))
      else if (keyword || matchesCategory(node, activeCategory)) available.push(candidateFromNode(node))
    }
    for (const asset of assets) {
      if (keyword ? asset.title.toLowerCase().includes(keyword) : matchesAssetCategory(asset, activeCategory)) {
        available.push(candidateFromAsset(asset))
      }
    }
    if (keyword) {
      const isExact = (item: MentionCandidate) => item.title.toLowerCase() === keyword
      available.sort((left, right) => Number(isExact(right)) - Number(isExact(left)))
    }
    return { referenced, available }
  }, [activeCategory, assets, keyword, nodes, ordinal, target.data.composerRefs, target.id])

  const available = numberedRef ? [{
    id: numberedRef.id, title: numberedRef.title, subtitle: '第 ' + ordinal + ' 张参考图',
    mediaKind: numberedRef.mediaKind, previewUrl: numberedRef.previewUrl, ref: numberedRef
  }] : groups.available
  const canCollapse = groups.referenced.length > REFERENCED_COLLAPSE_THRESHOLD
  const showReferenced = !canCollapse || !referencedCollapsed

  return createPortal(
    <div
      ref={rootRef}
      className={'studio-mention-panel studio-mention-panel--' + anchor.placement + (exiting ? ' is-exiting' : '')}
      inert={exiting}
      aria-hidden={exiting}
      role="group"
      aria-label="引用素材"
      style={{ left: anchor.left, top: anchor.top, width: anchor.width }}
      onBlur={(event) => {
        const next = event.relatedTarget
        if (!exiting && next && !event.currentTarget.contains(next) && !getEditorElement()?.contains(next)) onDismiss()
      }}
    >
      <div
        className="studio-pane-context-menu__root studio-mention-panel__menu"
        style={{ maxHeight: anchor.maxHeight }}
      >
        <label className="studio-mention-panel__search">
          <SearchOutlined aria-hidden="true" />
          <input value={query} aria-label="搜索素材" placeholder="搜索素材" onChange={(event) => onQueryChange(event.target.value)} />
        </label>
        <div className="studio-mention-panel__categories" role="group" aria-label="素材类型">
          {CATEGORIES.map(({ key, label, icon: Icon }) => (
            <button key={key} type="button" aria-pressed={!keyword && activeCategory === key} onClick={() => {
              setActiveCategory(key)
              if (keyword) onQueryChange('')
            }}>
              <Icon aria-hidden="true" />
              <span>{label}</span>
            </button>
          ))}
        </div>
        <div ref={listRef} className="studio-mention-panel__results studio-canvas-popover-scroll">
          {groups.referenced.length > 0 ? (
            <>
              <div className="studio-mention-panel__heading">
                <span>已引用</span>
                {canCollapse ? (
                  <button
                    type="button"
                    aria-label={showReferenced ? '折叠已引用' : '展开已引用'}
                    aria-expanded={showReferenced}
                    onClick={() => setReferencedCollapsed(showReferenced)}
                  >
                    {showReferenced ? <UpOutlined /> : <DownOutlined />}
                  </button>
                ) : null}
              </div>
              <StudioCanvasCollapse open={showReferenced}>
                {groups.referenced.map(item => <MentionRow key={item.id} item={item} onSelect={onSelect} />)}
              </StudioCanvasCollapse>
            </>
          ) : null}
          {available.length > 0 ? (
            <>
              {groups.referenced.length > 0 ? <div className="studio-mention-panel__heading">其他素材</div> : null}
              {available.map(item => <MentionRow key={item.id} item={item} onSelect={onSelect} />)}
            </>
          ) : groups.referenced.length === 0 ? (
            <div className="studio-mention-panel__empty" role="status">
              {ordinal !== undefined ? '当前节点没有这张参考图' : keyword ? '未找到匹配素材' : '暂无可用素材'}
            </div>
          ) : null}
        </div>
      </div>
    </div>,
    presentation?.centered ? presentation.getOverlayContainer() ?? document.body : document.body
  )
}
