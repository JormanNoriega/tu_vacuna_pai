/** Códigos del catálogo de referencia `gender` (los que persiste la API desde V42). */
export type GenderCode = 'MASCULINO' | 'FEMENINO' | 'TRANSGENERO' | 'INDETERMINADO'

const aliases: Record<string, GenderCode> = {
  MALE: 'MASCULINO', FEMALE: 'FEMENINO', TRANSGENDER: 'TRANSGENERO', OTHER: 'TRANSGENERO', INDETERMINATE: 'INDETERMINADO',
}

export const genderLabel: Record<GenderCode, string> = {
  MASCULINO: 'Masculino', FEMENINO: 'Femenino', TRANSGENERO: 'Transgénero', INDETERMINADO: 'Indeterminado',
}

/** Lleva el género guardado (o un alias en inglés de datos anteriores) al código del catálogo. */
export function normalizeGender(raw?: string | null): GenderCode | '' {
  const v = raw?.trim().toUpperCase()
  if (!v) return ''
  if (v in genderLabel) return v as GenderCode
  return aliases[v] ?? ''
}
