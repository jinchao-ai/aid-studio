import type { UserModelListItem } from '@/types/business-api'
import type { StudioNodeData } from '@/types/studio'
import { audioInitialParameters } from '@/utils/audioModelContract'
import type { AudioFileReference } from '@/types/audio-model'

export type CanvasAudioFunction = 'canvas.audio.generate' | 'canvas.audio.separation' | 'canvas.video.soundtrack'

export function firstCanvasMusicModel(models: UserModelListItem[], preferredModelCode?: string) {
  const candidates = models.flatMap(model => {
    const capability = model.availableCapabilities?.find(item => item.audio && item.generateMode === 'text_to_music')
    return capability ? [{ model, capability }] : []
  })
  return candidates.find(item => item.model.modelCode === preferredModelCode) ?? candidates[0]
}

/** Project this only after the legacy model leaves the active business directory. */
export function seedAudioDraftUpgrade(node: StudioNodeData, models: UserModelListItem[]): Partial<StudioNodeData> | undefined {
  if (node.model !== 'seed-audio-1.0' || models.some(model => model.modelCode === node.model)) return
  const model = models.find(item => item.modelCode === 'doubao-seed-audio-1-5-261128')
  if (!model) return
  const options = node.generationOptions ?? {}
  const stored = options.audioParameters ?? {}
  const references = Array.isArray(stored.references) ? stored.references : []
  const files: AudioFileReference[] = []
  const audio: string[] = []
  let image: string | undefined
  let audioCount = 0
  const addAudio = (file?: AudioFileReference, value?: string) => {
    if (file) files.push({ field: `reference_audio.${audioCount}`, resourceId: file.resourceId })
    if (value) audio[audioCount] = value
    audioCount++
  }
  for (const [index, ref] of references.entries()) {
    if (!ref || typeof ref !== 'object') continue
    const audioFile = options.audioFiles?.find(file => file.field === `references.${index}.audio_url`)
    const imageFile = options.audioFiles?.find(file => file.field === `references.${index}.image_url`)
    if (audioFile) addAudio(audioFile)
    else if (typeof ref.speaker === 'string' && ref.speaker) addAudio(undefined, `speaker://${ref.speaker}`)
    else if (typeof ref.audio_url === 'string' && ref.audio_url) addAudio(undefined, ref.audio_url)
    if (imageFile) files.push({ field: 'reference_image', resourceId: imageFile.resourceId })
    else if (typeof ref.image_url === 'string') image = ref.image_url
  }
  const hasImage = !!image || files.some(file => file.field === 'reference_image')
  // The current API has distinct single-image and audio-reference modes.
  // Keep an unsupported legacy combination visible for the owner to resolve.
  if ((hasImage && audioCount) || files.filter(file => file.field === 'reference_image').length > 1
      || references.some(ref => ref?.audio_data || ref?.image_data)) return
  const code = hasImage ? 'seed_audio_image_reference' : audioCount ? 'seed_audio_audio_reference' : 'seed_audio_text'
  const cap = model.availableCapabilities?.find(item => item.code === code)
  if (!cap?.audio) return
  const oldAudio = stored.audio_config && typeof stored.audio_config === 'object' ? stored.audio_config as Record<string, unknown> : {}
  const { format, enable_subtitle, ...audioConfig } = oldAudio
  if (format === 'ogg_opus') audioConfig.sample_rate = 48000
  if (audioConfig.sample_rate === 40000) delete audioConfig.sample_rate
  const next: Record<string, unknown> = {
    ...audioInitialParameters(cap.audio),
    ...(Object.keys(audioConfig).length ? { audio_config: audioConfig } : {}),
    ...(stored.watermark && typeof stored.watermark === 'object'
      ? { watermark: (stored.watermark as Record<string, unknown>).aigc_watermark === true } : {}),
    ...(typeof format === 'string' ? { output_format: format } : {}),
    ...(enable_subtitle ? { include: ['subtitles.srt'] } : {}),
    ...(audio.some(Boolean) ? { reference_audio: Array.from(audio, item => item ?? null) } : {}),
    ...(image ? { reference_image: image } : {})
  }
  return {
    model: model.modelCode, modelName: model.modelName, modelCostCredits: model.costCredits, modelIsFree: model.isFree,
    prompt: node.prompt || (typeof stored.text_prompt === 'string' ? stored.text_prompt : ''),
    generationOptions: { ...options, audioCapability: code, audioParameters: next, audioFiles: files,
      audioResourceIds: [...new Set(files.map(file => file.resourceId))] }
  }
}
