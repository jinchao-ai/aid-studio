import { describe, expect, it } from 'vitest'
import type { UserModelListItem } from '~/types/business-api'
import { parseModelCapability, resolveFixedImageSizeSelection } from './modelCapability'

const imageModel = { modelCode: 'image-model' } as UserModelListItem

describe('fixed image size ratio selection', () => {
  const snapshot = parseModelCapability({
    ...imageModel,
    capability: { sizeOptions: ['1024x1024', '1568x672', '672x1568', '3840x2160'] }
  })
  it('uses the configured ratio spelling and only compatible pixel sizes', () => {
    const result = resolveFixedImageSizeSelection({
      ...snapshot,
      fixedImageSizeRatios: ['1:1', '21:9']
    }, { aspectRatio: '21:9', quality: '3840x2160' })
    expect(result?.aspectRatio).toBe('21:9')
    expect(result?.ratioOptions.map(({ value }) => value)).toEqual(['1:1', '21:9'])
    expect(result?.qualityOptions).toEqual([{ value: '1568x672', label: '1K' }])
  })

  it('keeps an old reduced ratio selection and presents its conventional name', () => {
    const result = resolveFixedImageSizeSelection(snapshot, { aspectRatio: '3:7' })
    expect(result?.aspectRatio).toBe('9:21')
    expect(result?.quality).toBe('672x1568')
  })

  it('preserves a model API ratio spelling even when it differs from the display convention', () => {
    const result = resolveFixedImageSizeSelection({
      ...snapshot,
      fixedImageSizeRatios: ['7:3']
    }, { aspectRatio: '21:9' })
    expect(result?.aspectRatio).toBe('7:3')
    expect(result?.quality).toBe('1568x672')
  })
})
