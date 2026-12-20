import { normalizeGender } from './gender'

describe('normalizeGender', () => {
  it('acepta códigos del catálogo y traduce alias en inglés', () => {
    expect(normalizeGender('MASCULINO')).toBe('MASCULINO')
    expect(normalizeGender('femenino')).toBe('FEMENINO')
    expect(normalizeGender('MALE')).toBe('MASCULINO')
    expect(normalizeGender('OTHER')).toBe('TRANSGENERO')
    expect(normalizeGender(null)).toBe('')
    expect(normalizeGender('desconocido')).toBe('')
  })
})
