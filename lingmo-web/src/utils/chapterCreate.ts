/** 新建章节时 AI 产物只作为建议：用户已填字段不被静默覆盖。 */
export interface DraftFields {
  title: string
  synopsis: string
  body: string
}

export function mergeGeneratedDraft(
  current: DraftFields,
  generated: Partial<DraftFields>,
): { form: DraftFields; suggestions: DraftFields } {
  const suggestions: DraftFields = {
    title: generated.title ?? '',
    synopsis: generated.synopsis ?? '',
    body: generated.body ?? '',
  }
  return {
    form: {
      title: current.title.trim() ? current.title : suggestions.title || current.title,
      synopsis: current.synopsis.trim() ? current.synopsis : suggestions.synopsis,
      body: current.body.trim() ? current.body : suggestions.body,
    },
    suggestions,
  }
}
