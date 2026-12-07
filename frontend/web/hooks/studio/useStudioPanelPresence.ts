'use client'

import { useEffect, useRef, useState, useSyncExternalStore } from 'react'

export const STUDIO_PANEL_MOTION_MS = 220

const motionPreference = '(prefers-reduced-motion: reduce)'
const readReducedMotion = () => typeof window !== 'undefined' && Boolean(window.matchMedia?.(motionPreference).matches)
const subscribeReducedMotion = (notify: () => void) => {
  const media = typeof window !== 'undefined' ? window.matchMedia?.(motionPreference) : undefined
  media?.addEventListener('change', notify)
  return () => media?.removeEventListener('change', notify)
}
const serverReducedMotion = () => false

export function useStudioPanelPresence(
  open: boolean,
  options?: { reducedMotion?: boolean; durationMs?: number }
) {
  const systemReducedMotion = useSyncExternalStore(subscribeReducedMotion, readReducedMotion, serverReducedMotion)
  const reducedMotion = options?.reducedMotion ?? systemReducedMotion
  const durationMs = options?.durationMs ?? STUDIO_PANEL_MOTION_MS
  const [held, setHeld] = useState(open)
  const heldRef = useRef(open)

  useEffect(() => {
    if (open) {
      heldRef.current = true
      setHeld(true)
      return
    }
    if (reducedMotion) {
      heldRef.current = false
      setHeld(false)
      return
    }
    if (!heldRef.current) return
    const timer = window.setTimeout(() => {
      heldRef.current = false
      setHeld(false)
    }, durationMs)
    return () => window.clearTimeout(timer)
  }, [durationMs, open, reducedMotion])

  return {
    rendered: open || (held && !reducedMotion),
    exiting: !open && held && !reducedMotion
  }
}

export function useStudioExitingPanelRef(exiting: boolean) {
  const ref = useRef<HTMLElement>(null)
  useEffect(() => {
    if (!exiting) return
    const active = document.activeElement
    if (active instanceof HTMLElement && ref.current?.contains(active)) active.blur()
  }, [exiting])
  return ref
}

export const STUDIO_CANVAS_CHROME_EXIT_MS = 160

/** Retain at most one departing surface without keeping it in the interactive slot. */
export function useStudioPanelReplacement<T>(value: T | null, key: string | null, scope: string, animate: boolean) {
  const reducedMotion = useSyncExternalStore(subscribeReducedMotion, readReducedMotion, serverReducedMotion)
  const enabled = animate && !reducedMotion
  const [snapshot, setSnapshot] = useState(() => ({ key, scope, value, leaving: null as { key: string; value: T } | null }))
  if (snapshot.key !== key || snapshot.scope !== scope) {
    const leaving = enabled && snapshot.scope === scope && snapshot.key !== null && snapshot.value !== null
      ? { key: snapshot.key, value: snapshot.value }
      : null
    setSnapshot({ key, scope, value, leaving })
  }

  useEffect(() => {
    const leaving = snapshot.leaving
    if (!leaving) return
    const remove = () => setSnapshot((current) => current.leaving === leaving ? { ...current, leaving: null } : current)
    let timer = 0
    const frame = window.requestAnimationFrame(() => {
      timer = window.setTimeout(remove, enabled ? STUDIO_CANVAS_CHROME_EXIT_MS : 0)
    })
    return () => {
      window.cancelAnimationFrame(frame)
      window.clearTimeout(timer)
    }
  }, [enabled, snapshot.leaving])

  if (snapshot.scope !== scope) return []
  const departing = enabled && snapshot.leaving && snapshot.leaving.key !== key ? snapshot.leaving : null
  return [
    ...(departing ? [{ ...departing, exiting: true }] : []),
    ...(value !== null && key !== null ? [{ key, value, exiting: false }] : [])
  ]
}
