export type LotAction = 'write-off' | 'quarantine' | 'release'

export const lotActionTitle: Record<LotAction, string> = {
  'write-off': 'Dar de baja',
  quarantine: 'Pasar a cuarentena',
  release: 'Liberar de cuarentena',
}
