import type { SkillTextModelOption } from '@/api/aid/skill';

/** Preserve unavailable selections for removal. Once deselected they disappear from the picker. */
export function removableAgentModels(models: SkillTextModelOption[], selectedCodes: string[]): SkillTextModelOption[] {
  const selected = new Set(selectedCodes);
  const known = new Set(models.map((model) => model.modelCode));
  return [
    ...models.filter((model) => model.available || selected.has(model.modelCode)),
    ...selectedCodes.filter((code) => !known.has(code)).map((modelCode) => ({
      modelCode,
      available: false,
      unavailableReason: '模型已从目录移除'
    }))
  ];
}
