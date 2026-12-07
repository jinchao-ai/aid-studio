'use client'

import { useEffect, type RefObject } from 'react'
import type { Viewport } from '@xyflow/react'

export const STUDIO_CANVAS_MIN_ZOOM = 0.05
export const STUDIO_CANVAS_MAX_ZOOM = 2.2
const WHEEL_SETTLE_MS = 260

type WheelZoomOptions = {
  canvas: RefObject<HTMLDivElement | null>
  enabled: boolean
  getViewport: () => Viewport
  setViewport: (viewport: Viewport) => Promise<boolean>
  canStart: () => boolean
  onIntent: (pressed: boolean) => void
  onStart: () => void
  onPreview: (viewport: Viewport | null) => void
  onCommit: (viewport: Viewport) => void
  onCancel: () => void
}

export function studioWheelZoomAt(
  viewport: Viewport, x: number, y: number, delta: number
): Viewport {
  const zoom = Math.max(STUDIO_CANVAS_MIN_ZOOM, Math.min(STUDIO_CANVAS_MAX_ZOOM, viewport.zoom * 2 ** delta))
  if (zoom === viewport.zoom) return viewport
  const scale = zoom / viewport.zoom
  return { x: x - (x - viewport.x) * scale, y: y - (y - viewport.y) * scale, zoom }
}

/** Use a compositor transform during wheel input and publish one React Flow viewport at rest. */
export function useStudioCanvasWheelZoom({ canvas, enabled, getViewport, setViewport, canStart, onIntent, onStart, onPreview, onCommit, onCancel }: WheelZoomOptions) {
  useEffect(() => {
    const root = canvas.current
    if (!enabled || !root) return
    const sensitivity = /Mac/i.test(navigator.platform) ? 10 : 1
    let gesture: { rect: DOMRect; viewport: Viewport } | null = null
    let frame: number | undefined
    let settle: number | undefined
    let revision = 0
    let presentation: HTMLElement | null = null
    let controlHeld = false
    let reveal: number | undefined

    const clearPresentation = () => {
      if (!presentation) return
      root.classList.remove('is-wheel-zooming')
      presentation.style.removeProperty('--studio-wheel-transform')
      presentation = null
      onPreview(null)
    }

    const paint = () => {
      frame = undefined
      if (!gesture || !presentation) return
      const { x, y, zoom } = gesture.viewport
      presentation.style.setProperty('--studio-wheel-transform', 'translate3d(' + x + 'px,' + y + 'px,0) scale(' + zoom + ')')
      onPreview(gesture.viewport)
    }

    const finish = () => {
      if (settle !== undefined) window.clearTimeout(settle)
      if (frame !== undefined) window.cancelAnimationFrame(frame)
      settle = frame = undefined
      const next = gesture?.viewport
      if (!next) return
      gesture = null
      const committedRevision = ++revision
      const done = (applied: boolean) => {
        if (committedRevision !== revision) return
        reveal = window.requestAnimationFrame(() => {
          reveal = undefined
          if (committedRevision !== revision) return
          clearPresentation()
          if (applied) onCommit(next)
          else onCancel()
        })
      }
      void setViewport(next).then(done, () => done(false))
    }

    const wheel = (event: WheelEvent) => {
      const target = event.target instanceof Element ? event.target : null
      const renderer = target?.closest<HTMLElement>('.react-flow__renderer')
      const layer = presentation ?? renderer?.querySelector<HTMLElement>('.react-flow__viewport')
      if (!event.ctrlKey || !renderer || !layer || target?.closest('.nowheel') || !canStart()) {
        finish()
        return
      }
      event.preventDefault()
      event.stopPropagation()
      if (!Number.isFinite(event.deltaY) || !event.deltaY) return
      const viewport = gesture?.viewport ?? getViewport()
      const rect = gesture?.rect ?? renderer.getBoundingClientRect()
      const rate = event.deltaMode === WheelEvent.DOM_DELTA_LINE ? 0.05 : event.deltaMode ? 1 : 0.002
      const next = studioWheelZoomAt(viewport, event.clientX - rect.left, event.clientY - rect.top, -event.deltaY * rate * sensitivity)
      if (next !== viewport) {
        if (!gesture) {
          revision++
          presentation = layer
          presentation.style.setProperty('--studio-wheel-transform', 'translate3d(' + viewport.x + 'px,' + viewport.y + 'px,0) scale(' + viewport.zoom + ')')
          root.classList.add('is-wheel-zooming')
          onStart()
        }
        gesture = { rect, viewport: next }
        if (frame === undefined) frame = window.requestAnimationFrame(paint)
      }
      if (!gesture) return
      if (settle !== undefined) window.clearTimeout(settle)
      if (!controlHeld) settle = window.setTimeout(finish, WHEEL_SETTLE_MS)
    }

    const pressControl = (event: KeyboardEvent) => {
      if (event.key !== 'Control' || controlHeld) return
      controlHeld = true
      onIntent(true)
      if (settle !== undefined) window.clearTimeout(settle)
      settle = undefined
    }
    const releaseOnBlur = () => {
      if (controlHeld && !gesture && !presentation) onIntent(false)
      controlHeld = false
      finish()
    }
    const releaseControl = (event: KeyboardEvent) => {
      if (event.key === 'Control') releaseOnBlur()
    }
    root.addEventListener('wheel', wheel, { capture: true, passive: false })
    root.addEventListener('pointerdown', finish, true)
    window.addEventListener('blur', releaseOnBlur)
    window.addEventListener('keydown', pressControl, true)
    window.addEventListener('keyup', releaseControl, true)
    return () => {
      root.removeEventListener('wheel', wheel, true)
      root.removeEventListener('pointerdown', finish, true)
      window.removeEventListener('blur', releaseOnBlur)
      window.removeEventListener('keydown', pressControl, true)
      window.removeEventListener('keyup', releaseControl, true)
      revision++
      if (settle !== undefined) window.clearTimeout(settle)
      if (frame !== undefined) window.cancelAnimationFrame(frame)
      if (reveal !== undefined) window.cancelAnimationFrame(reveal)
      if (controlHeld && !gesture && !presentation) onIntent(false)
      if (gesture || presentation) {
        clearPresentation()
        onCancel()
      }
    }
  }, [canvas, enabled, getViewport, setViewport, canStart, onIntent, onStart, onPreview, onCommit, onCancel])
}
