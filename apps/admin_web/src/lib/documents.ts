/** Forma canónica de un documento: sin espacios, puntos ni guiones, en mayúsculas (igual que DocumentNormalizer en Flutter). */
export function normalizeDocument(raw: string): string {
  return raw.trim().replace(/[.\s-]+/g, '').toUpperCase()
}
