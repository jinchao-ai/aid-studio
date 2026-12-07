'use client'

import { StudioPromptAssistant } from './StudioPromptAssistant'
import { StudioAudioComposer } from './StudioAudioComposer'
import { useCanvasComposerModel } from '@/hooks/studio/useCanvasComposerModel'
import type { StudioCanvasNode } from '@/types/studio'
import { useStudioUiStore } from '@/stores/studioUi'
import { StudioComposerFrame } from './StudioComposerFrame'
import { StudioModelPicker } from './StudioModelPicker'
import { resolveStudioComposerGenSceneCode } from '@/utils/studio/studioComposerDefaultModel'
import { useCanvasProjectRuntime } from '@/components/studio/free/CanvasProjectRuntimeContext'
import { useStudioCanvasModelsByFunc, useStudioModels } from '@/hooks/studio/useStudioCatalog'
import { StudioTextTools } from './StudioTextTools'
import { StudioComposerChip } from './StudioComposerChip'
import { StudioCanvasDropdownPopover } from '../canvas/StudioCanvasDropdownMenu'
import { StudioCanvasTooltip } from '../canvas/StudioCanvasTooltip'
import { AspectRatioShape } from '@/components/common/aspect-ratio-picker/AspectRatioPickerPopover'
import { isStudioEmptyAspectNode, studioMediaNodeDimensions } from '@/utils/studio/studioNodeLod'
import { parseGenerationAspectRatio } from '@/utils/studio/studioImageNode'

const textLayoutRatios = ['1:1', '16:9', '9:16', '4:3', '3:4'].map(label => ({
  key: label,
  label,
  icon: <AspectRatioShape value={label} />,
  ...studioMediaNodeDimensions(parseGenerationAspectRatio(label)!)
}))

export function StudioSimpleComposer({ node }: { node: StudioCanvasNode }) {
  return node.data.kind === 'voice' ? <StudioAudioComposer node={node} /> : <StudioSimpleTextComposer node={node} />
}

function StudioSimpleTextComposer({ node: original }: { node: StudioCanvasNode }) {
  const canvasRuntime = useCanvasProjectRuntime()
  const describingImage = original.data.kind === 'text' && Boolean(original.data.imageDescribe)
  const ordinaryModels = useStudioModels('text', { enabled: Boolean(canvasRuntime && original.data.kind === 'text' && !describingImage), canvas: Boolean(canvasRuntime) })
  const describeModels = useStudioCanvasModelsByFunc('canvas.text.image_describe', String(canvasRuntime?.project?.projectId || ''), Boolean(canvasRuntime && describingImage))
  const textModels = describingImage ? describeModels : ordinaryModels
  const { node, commit: commitModel } = useCanvasComposerModel(original, textModels.data, { enabled: Boolean(canvasRuntime && original.data.kind === 'text'), loading: textModels.loading, preferredModelCode: textModels.defaultModelCode })
  const updateNodeData = useStudioUiStore((state) => state.updateNodeData)
  const canGenerateText = original.data.kind === 'text' && Boolean(canvasRuntime)
  const studioMode = useStudioUiStore((state) => state.studioMode)
  const showLayoutRatio = studioMode === 'free' && original.data.kind === 'text' && !describingImage
    && isStudioEmptyAspectNode(original.data)
  const activeLayoutRatio = textLayoutRatios.find(({ width, height }) =>
    width === original.data.displayWidth && height === original.data.displayHeight)
  const layoutRatioDisabled = Boolean(canvasRuntime && (!canvasRuntime.canEdit || !canvasRuntime.canMutate
    || canvasRuntime.nodeEditLockOwner(node.id) || canvasRuntime.isNodeBusy(node.id)))
    || original.data.status === 'queued' || original.data.status === 'generating'
  return (
    <StudioComposerFrame
      node={node}
      pricingModel={canGenerateText ? textModels.data.find(model => model.modelCode === node.data.model) : undefined}
      pricingLoading={canGenerateText && textModels.loading}
      topRight={canGenerateText ? <StudioPromptAssistant nodeId={node.id} mediaKind="text" prompt={node.data.prompt} onApply={prompt => updateNodeData(node.id, { prompt })} /> : undefined}
      showCredits={canGenerateText}
      topLeft={canGenerateText && canvasRuntime && !describingImage ? (
        <>
          <StudioTextTools nodeId={node.id} runtime={canvasRuntime} />
        </>
      ) : undefined}
      placeholder="描述你想要生成的文本内容"
      onSubmit={canGenerateText
        ? (prompt) => {
          commitModel()
          return canvasRuntime!.generateNode('text', node.id, prompt)
        }
        : undefined}
      submitDisabledReason={canvasRuntime && !canvasRuntime.canEdit
        ? '当前账号只有查看权限'
        : canvasRuntime && !canvasRuntime.canUseFeature('canvas.generate')
            ? '当前账号没有画布生成权限'
            : canvasRuntime && canvasRuntime.isNodeBusy(node.id)
              ? '该节点正在生成中'
            : canGenerateText && textModels.loading
              ? '正在读取文本模型'
            : canGenerateText && !textModels.data.length
              ? '暂无可用的文本模型'
            : canGenerateText && !textModels.data.some(model => model.modelCode === node.data.model)
              ? '请先选择当前业务可用的文本模型'
          : null}
      bottomLeft={
        <>
          <StudioModelPicker
            value={node.data.model}
            mediaKind={original.data.kind === 'text' ? 'text' : node.data.mediaKind}
            sceneCode={resolveStudioComposerGenSceneCode(node.data)}
            options={canGenerateText ? textModels.data : undefined}
            optionsLoading={canGenerateText && textModels.loading}
            optionsError={canGenerateText ? textModels.error : undefined}
            optionsReload={canGenerateText && !describingImage ? ordinaryModels.reload : undefined}
            syncDefaults={!canvasRuntime}
            preserveInvalidSelection={Boolean(canvasRuntime)}
            selectedModelMeta={{ modelName: node.data.modelName, isFree: node.data.modelIsFree, costCredits: node.data.modelCostCredits }}
            onChange={(model, item) => updateNodeData(node.id, { model, modelName: item.modelName, modelCostCredits: item.costCredits, modelIsFree: item.isFree })}
          />
          {showLayoutRatio && (
            <StudioCanvasTooltip title={layoutRatioDisabled ? '当前节点不可调整布局比例' : '调整空白文本节点的宽高比例'}>
              <span>
                <StudioCanvasDropdownPopover
                  nodePlacement
                  ariaLabel="文本节点比例"
                  activeKey={activeLayoutRatio?.key}
                  items={textLayoutRatios}
                  trigger={<StudioComposerChip label={activeLayoutRatio?.label ?? '布局比例'} aria-label="文本节点比例" disabled={layoutRatioDisabled} />}
                  onSelect={(key) => {
                    const ratio = textLayoutRatios.find(item => item.key === key)
                    const latest = useStudioUiStore.getState().nodes.find(item => item.id === node.id)?.data
                    if (!ratio || !latest || !isStudioEmptyAspectNode(latest) || layoutRatioDisabled
                      || (latest.displayWidth === ratio.width && latest.displayHeight === ratio.height)) return
                    updateNodeData(node.id, { displayWidth: ratio.width, displayHeight: ratio.height })
                  }}
                />
              </span>
            </StudioCanvasTooltip>
          )}
        </>
      }
    />
  )
}
