'use client'

import { isValidElement, type ReactElement, type ReactNode } from 'react'
import { Tooltip, type TooltipProps } from 'antd'

export interface StudioCanvasTooltipProps extends TooltipProps {
  /** Position relative to an interactive child that already owns its hit box. */
  anchorToChild?: boolean
}

// rc-trigger opens focus tooltips with flushSync. Native focus/blur can be
// dispatched by modal focus restoration during a React commit.
const focusTiming = { focusDelay: 0.001, blurDelay: 0.001 }

const popupContainer = (trigger: HTMLElement) =>
  trigger.closest<HTMLElement>('[data-studio-free-theme-scope]') ?? document.body

function wrapTrigger(children: ReactNode): ReactElement {
  if (
    isValidElement(children) &&
    typeof children.type === 'string' &&
    children.type === 'span'
  ) {
    return children as ReactElement
  }
  return <span className="studio-canvas-tooltip-trigger">{children}</span>
}

/** Keep tooltips in a local theme when present. The wrapper also supports disabled buttons. */
export function StudioCanvasTooltip({
  children,
  anchorToChild = false,
  classNames,
  rootClassName,
  mouseEnterDelay = 0.12,
  mouseLeaveDelay = 0.08,
  arrow = false,
  placement = 'bottom',
  getPopupContainer = popupContainer,
  ...props
}: StudioCanvasTooltipProps) {
  const mergedRootClassName = [
    'studio-canvas-tooltip',
    rootClassName
  ].filter(Boolean).join(' ')

  return (
    <Tooltip
      {...props}
      {...focusTiming}
      mouseEnterDelay={mouseEnterDelay}
      mouseLeaveDelay={mouseLeaveDelay}
      arrow={arrow}
      placement={placement}
      getPopupContainer={getPopupContainer}
      classNames={classNames}
      rootClassName={mergedRootClassName}
    >
      {anchorToChild && isValidElement(children) ? children : wrapTrigger(children)}
    </Tooltip>
  )
}

export default StudioCanvasTooltip
