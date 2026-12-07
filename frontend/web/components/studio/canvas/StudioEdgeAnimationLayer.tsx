'use client'

import { createContext, useContext, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { useStoreApi } from '@xyflow/react'
import { useStudioFreeTheme } from '../theme/StudioFreeThemeProvider'
import {
  STUDIO_EDGE_MOTE_WIDTH,
  STUDIO_EDGE_WASH_LAYERS,
  STUDIO_EDGE_WASH_SPACING,
  studioEdgeMotionFrame
} from '@/utils/studio/studioEdgeMotion'

type FlowStore = ReturnType<typeof useStoreApi>
type Bounds = { left: number; right: number; top: number; bottom: number }
type Point = { x: number; y: number }
type EdgePaint = {
  anchor: SVGPathElement
  path: Path2D
  bounds: Bounds
  target: Point
  color: string
  core: string
}
type Plane = {
  canvas: HTMLCanvasElement
  ctx: CanvasRenderingContext2D
  edges: Set<EdgePaint>
  viewport?: { width: number; height: number; ratio: number; transform: readonly number[] }
  visible: EdgePaint[]
  dirty: boolean
}

function pathBounds(path: string): Bounds {
  // The control-point hull contains every point of React Flow's cubic path.
  const coordinates = (path.match(/-?(?:\d*\.?\d+)(?:e[+-]?\d+)?/gi) ?? []).map(Number)
  const xs = coordinates.filter((_, index) => index % 2 === 0)
  const ys = coordinates.filter((_, index) => index % 2 === 1)
  return { left: Math.min(...xs), right: Math.max(...xs), top: Math.min(...ys), bottom: Math.max(...ys) }
}

function refreshColors(edge: EdgePaint) {
  const style = getComputedStyle(edge.anchor)
  edge.color = style.color
  edge.core = style.getPropertyValue('--studio-edge-pulse-core').trim() || '#fff'
}

function createEdgeAnimationLayers(store: FlowStore) {
  // Borrow React Flow's stacking order: equal-z edge planes precede the nodes,
  // including when selection elevates a colored group and its children.
  const hosts = new Map<HTMLElement, Map<string, Plane>>()
  let frame = 0
  let viewportMoving = false
  let motionPreference: MediaQueryList | undefined
  let unsubscribeViewport: (() => void) | undefined

  function place(plane: Plane, viewport: NonNullable<Plane['viewport']>) {
    const { width, height, ratio, transform: [x, y, zoom] } = viewport
    const current = plane.viewport
    if (!plane.dirty && current?.transform === viewport.transform
      && current.width === width && current.height === height && current.ratio === ratio) return
    plane.viewport = viewport
    plane.dirty = false

    let left = width
    let right = 0
    let top = height
    let bottom = 0
    const visible: EdgePaint[] = []
    // Bound both raster allocation and per-frame work by the actual screen.
    // Use the control hull plus the largest glow/ripple, including curves
    // crossing the viewport whose endpoints are both outside it.
    for (const edge of plane.edges) {
      const edgeLeft = edge.bounds.left * zoom + x - 18
      const edgeRight = edge.bounds.right * zoom + x + 18
      const edgeTop = edge.bounds.top * zoom + y - 18
      const edgeBottom = edge.bounds.bottom * zoom + y + 18
      if (edgeRight <= 0 || edgeLeft >= width || edgeBottom <= 0 || edgeTop >= height) continue
      visible.push(edge)
      left = Math.min(left, edgeLeft)
      right = Math.max(right, edgeRight)
      top = Math.min(top, edgeTop)
      bottom = Math.max(bottom, edgeBottom)
    }
    plane.visible = visible
    const { canvas, ctx } = plane
    canvas.hidden = !visible.length
    if (!visible.length) return

    const sx = Math.max(0, Math.floor(left))
    const sy = Math.max(0, Math.floor(top))
    const cssWidth = Math.min(width, Math.ceil(right)) - sx
    const cssHeight = Math.min(height, Math.ceil(bottom)) - sy
    const bufferWidth = Math.ceil(cssWidth * ratio)
    const bufferHeight = Math.ceil(cssHeight * ratio)
    if (canvas.width !== bufferWidth) canvas.width = bufferWidth
    if (canvas.height !== bufferHeight) canvas.height = bufferHeight
    canvas.style.width = `${cssWidth}px`
    canvas.style.height = `${cssHeight}px`
    // Cancel the HTML viewport transform on the backing surface. Bézier
    // geometry is then drawn with the exact live canvas transform.
    canvas.style.transform = `matrix(${1 / zoom}, 0, 0, ${1 / zoom}, ${(sx - x) / zoom}, ${(sy - y) / zoom})`
    ctx.setTransform(zoom * ratio, 0, 0, zoom * ratio, (x - sx) * ratio, (y - sy) * ratio)
    ctx.lineCap = 'round'
  }

  function draw(timestamp: number) {
    frame = 0
    if (!hosts.size || viewportMoving || document.hidden || motionPreference?.matches) return
    const { width, height, transform } = store.getState()
    const zoom = transform[2]
    if (!width || !height || !zoom) return
    const ratio = Math.min(window.devicePixelRatio || 1, 2, 4096 / width, 4096 / height)
    const viewport = { width, height, ratio, transform }
    const motion = studioEdgeMotionFrame(timestamp / 1000)
    let hasVisibleMotion = false
    for (const planes of hosts.values()) {
      for (const plane of planes.values()) {
        place(plane, viewport)
        if (!plane.visible.length) continue
        hasVisibleMotion = true
        const { canvas, ctx } = plane
        ctx.save()
        ctx.resetTransform()
        ctx.clearRect(0, 0, canvas.width, canvas.height)
        ctx.restore()
        for (const edge of plane.visible) {
          for (const band of STUDIO_EDGE_WASH_LAYERS) {
            ctx.strokeStyle = band.name === 'crest' ? edge.core : edge.color
            ctx.lineWidth = band.width / zoom
            ctx.globalAlpha = band.opacity
            ctx.setLineDash([band.length / zoom, (STUDIO_EDGE_WASH_SPACING - band.length) / zoom])
            ctx.lineDashOffset = (band.length - motion.washShift) / zoom
            ctx.stroke(edge.path)
          }

          ctx.strokeStyle = edge.core
          ctx.lineWidth = STUDIO_EDGE_MOTE_WIDTH / zoom
          ctx.setLineDash([.01 / zoom, (STUDIO_EDGE_WASH_SPACING - .01) / zoom])
          for (const mote of motion.motes) {
            ctx.globalAlpha = mote.opacity
            ctx.lineDashOffset = mote.offset / zoom
            ctx.stroke(edge.path)
          }

          if (!motion.ripple.opacity) continue
          ctx.setLineDash([])
          ctx.strokeStyle = edge.color
          ctx.globalAlpha = motion.ripple.opacity
          ctx.lineWidth = 1.2 / zoom
          ctx.beginPath()
          ctx.arc(edge.target.x, edge.target.y, motion.ripple.radius / zoom, 0, Math.PI * 2)
          ctx.stroke()
        }
      }
    }
    if (hasVisibleMotion) schedule()
  }

  function schedule() {
    if (!frame && hosts.size && !viewportMoving && !document.hidden && !motionPreference?.matches) frame = requestAnimationFrame(draw)
  }

  function syncMotionPreference() {
    if (viewportMoving || document.hidden || motionPreference?.matches) {
      cancelAnimationFrame(frame)
      frame = 0
      for (const planes of hosts.values()) for (const plane of planes.values()) {
        plane.canvas.hidden = true
        plane.dirty = true
      }
    } else {
      schedule()
    }
  }

  function acquire(host: HTMLElement, z: string) {
    let planes = hosts.get(host)
    const existing = planes?.get(z)
    if (existing) return existing

    const canvas = host.ownerDocument.createElement('canvas')
    const ctx = canvas.getContext('2d')
    if (!ctx) return
    canvas.className = 'studio-edge-animation-plane'
    canvas.setAttribute('aria-hidden', 'true')
    canvas.style.zIndex = z
    canvas.hidden = true
    if (!hosts.size) {
      motionPreference = window.matchMedia('(prefers-reduced-motion: reduce)')
      motionPreference.addEventListener('change', syncMotionPreference)
      document.addEventListener('visibilitychange', syncMotionPreference)
      unsubscribeViewport = store.subscribe((state, previous) => {
        if (state.transform !== previous.transform || state.width !== previous.width || state.height !== previous.height) schedule()
      })
    }
    if (!planes) {
      planes = new Map()
      hosts.set(host, planes)
    }
    const plane: Plane = { canvas, ctx, edges: new Set(), visible: [], dirty: true }
    planes.set(z, plane)
    host.append(canvas)
    return plane
  }

  function release(host: HTMLElement, plane: Plane, edge: EdgePaint) {
    plane.edges.delete(edge)
    plane.dirty = true
    if (plane.edges.size) return
    // React changes path geometry during a drag by detaching and attaching
    // in the same commit. Keep the backing surface alive across that update.
    queueMicrotask(() => {
      if (plane.edges.size) return
      const planes = hosts.get(host)
      const z = plane.canvas.style.zIndex
      if (planes?.get(z) !== plane) return
      planes.delete(z)
      if (!planes.size) hosts.delete(host)
      plane.canvas.remove()
      if (!hosts.size) {
        cancelAnimationFrame(frame)
        frame = 0
        motionPreference?.removeEventListener('change', syncMotionPreference)
        document.removeEventListener('visibilitychange', syncMotionPreference)
        unsubscribeViewport?.()
        unsubscribeViewport = undefined
      }
    })
  }

  return {
    setViewportMoving(moving: boolean) {
      if (viewportMoving === moving) return
      viewportMoving = moving
      syncMotionPreference()
    },
    refreshColors() {
      for (const planes of hosts.values()) for (const plane of planes.values()) {
        for (const edge of plane.edges) refreshColors(edge)
      }
    },
    register(anchor: SVGPathElement, path: string, target: Point) {
      const origin = anchor.ownerSVGElement
      const host = origin?.parentElement
      if (!origin || !host?.classList.contains('react-flow__edges') || typeof Path2D === 'undefined') return
      const edge = { anchor, path: new Path2D(path), bounds: pathBounds(path), target, color: '', core: '' }
      refreshColors(edge)
      let plane = acquire(host, origin.style.zIndex || '0')
      if (!plane) return
      plane.edges.add(edge)
      plane.dirty = true
      schedule()

      const observer = new MutationObserver(() => {
        const z = origin.style.zIndex || '0'
        if (!plane || plane.canvas.style.zIndex === z) return
        const next = acquire(host, z)
        if (!next) return
        release(host, plane, edge)
        plane = next
        plane.edges.add(edge)
        plane.dirty = true
        schedule()
      })
      observer.observe(origin, { attributes: true, attributeFilter: ['style'] })
      return () => {
        observer.disconnect()
        if (plane) release(host, plane, edge)
      }
    }
  }
}

const StudioEdgeAnimationContext = createContext<ReturnType<typeof createEdgeAnimationLayers> | null>(null)

export function StudioEdgeAnimationProvider({ children }: { children: ReactNode }) {
  const store = useStoreApi()
  const { theme } = useStudioFreeTheme()
  const layers = useMemo(() => createEdgeAnimationLayers(store), [store])
  useLayoutEffect(() => { queueMicrotask(layers.refreshColors) }, [layers, theme])
  return <StudioEdgeAnimationContext.Provider value={layers}>{children}</StudioEdgeAnimationContext.Provider>
}

export function useStudioEdgeAnimationViewport() {
  return useContext(StudioEdgeAnimationContext)?.setViewportMoving
}

export function useStudioEdgeAnimation(path: string, targetX: number, targetY: number, color: string) {
  const layers = useContext(StudioEdgeAnimationContext)
  const track = useRef<SVGPathElement>(null)
  const [supported, setSupported] = useState(true)
  useLayoutEffect(() => {
    if (!track.current || !layers) return
    const detach = layers.register(track.current, path, { x: targetX, y: targetY })
    if (detach) return detach
    setSupported(false)
  }, [layers, path, targetX, targetY, color])
  return layers && supported ? track : null
}
