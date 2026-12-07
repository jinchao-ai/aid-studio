'use client'

import { QuestionCircleOutlined } from '@ant-design/icons'
import { StudioCanvasTooltip } from '@/components/studio/canvas/StudioCanvasTooltip'

export function StudioComposerAdvancedSettings({
  autoLinkEnabled,
  onAutoLinkChange
}: {
  autoLinkEnabled: boolean
  onAutoLinkChange: (next: boolean) => void
}) {
  return (
    <div className="studio-composer-advanced">
      <div className="studio-composer-advanced__title">高级设置</div>
      <div className="studio-composer-advanced__row">
        <div className="studio-composer-advanced__label">
          <span>智能引用 AutoLink</span>
          <StudioCanvasTooltip title="开启后，离开输入框或提交时可自动引用尚未引用的同名图片和视频节点">
            <button type="button" className="studio-composer-advanced__help" aria-label="智能引用说明">
              <QuestionCircleOutlined />
            </button>
          </StudioCanvasTooltip>
        </div>
        <button
          type="button"
          role="switch"
          aria-label="智能引用 AutoLink"
          aria-checked={autoLinkEnabled}
          className={`studio-composer-advanced__switch${autoLinkEnabled ? ' is-on' : ''}`}
          onClick={() => onAutoLinkChange(!autoLinkEnabled)}
        >
          <i />
        </button>
      </div>
    </div>
  )
}
