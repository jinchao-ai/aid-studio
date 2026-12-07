import type { CanvasCurrentResult, CanvasResource, CanvasTaskProjection } from '@/types/canvas-api'
import type { StudioNodeData } from '@/types/studio'
import { projectCanvasCurrentResult } from './canvasCurrentResultResource'

/** A previous selection on the same node is not the result of the completed task. */
export function isCurrentCanvasTaskResult(
  result: CanvasCurrentResult | undefined,
  taskId: string,
  inputVersion: number
): boolean {
  return Boolean(result?.resultUrl)
    && String(result?.taskId) === taskId
    && Number(result?.inputObjectVersion) === inputVersion
}

/** A settled task may update its media preview while edits elsewhere remain unsaved. */
export function canvasTerminalPreview(
  node: StudioNodeData,
  selection: CanvasCurrentResult | undefined,
  resources: ReadonlyMap<string, CanvasResource>,
  taskId: string,
  inputVersion: number,
  currentVersion: number | undefined,
  savedVersion: number | undefined
) {
  if (currentVersion !== inputVersion || savedVersion !== inputVersion
    || !isCurrentCanvasTaskResult(selection, taskId, inputVersion)) return
  const mediaType = node.kind === 'voice' ? 'AUDIO'
    : node.kind === 'image' ? 'IMAGE' : node.kind === 'video' ? 'VIDEO' : null
  const result = projectCanvasCurrentResult(selection, resources, mediaType)
  if (!result?.mediaUrl) return
  return {
    result,
    patch: {
      status: 'success' as const, errorMessage: undefined, canvasLatestTaskStatus: 'SUCCEEDED',
      mediaUrl: result.mediaUrl, canvasCurrentTaskId: taskId,
      canvasCurrentResultId: result.result.resultId == null ? undefined : String(result.result.resultId),
      canvasPrimaryResourceId: result.resourceId,
      canvasResourceIds: [...new Set([...(node.canvasResourceIds ?? []), ...(result.resourceId ? [result.resourceId] : [])])],
      ...(mediaType === 'AUDIO' ? {
        documentContent: undefined, canvasAudioSelectionVersion: Number(result.result.selectionVersion ?? 0)
      } : {})
    }
  }
}

export function needsCanvasTerminalResult(
  task: CanvasTaskProjection | undefined,
  result: CanvasCurrentResult | undefined,
  objectVersion: number
): boolean {
  const mediaType = String(task?.mediaType).toUpperCase()
  return Boolean(task?.taskId)
    && String(task?.status).toUpperCase() === 'SUCCEEDED'
    && ['IMAGE', 'VIDEO', 'AUDIO'].includes(mediaType)
    && !(mediaType === 'AUDIO' && !!task?.textContent && !task?.ossUrl && !task?.originUrl)
    && (task?.inputObjectVersion == null || Number(task.inputObjectVersion) === objectVersion)
    && !isCurrentCanvasTaskResult(result, String(task?.taskId), objectVersion)
}
