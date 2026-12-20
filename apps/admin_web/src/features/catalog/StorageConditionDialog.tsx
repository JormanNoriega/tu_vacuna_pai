import { useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { ErrorBanner, Field, Input, Select } from '../../components/ui'
import { formatDateTime } from '../../lib/dates'
import { useSaveStorageCondition, type StorageCondition } from './api'

/**
 * Condición de conservación de un biológico. Los del PAI ordinario usan el rango del depósito;
 * los especiales deben tener su rango y la fuente que lo respalda antes de admitir ingresos.
 */
export function StorageConditionDialog({ condition, defaultRange, canWrite, onClose }: {
  condition: StorageCondition | null
  defaultRange: { min: number; max: number }
  canWrite: boolean
  onClose: () => void
}) {
  return (
    <Dialog open={condition !== null} onClose={onClose} title={condition ? `Conservación · ${condition.vaccineName}` : ''}>
      {condition && <StorageForm key={condition.vaccineId} condition={condition} defaultRange={defaultRange} canWrite={canWrite} onClose={onClose} />}
    </Dialog>
  )
}

function StorageForm({ condition, defaultRange, canWrite, onClose }: {
  condition: StorageCondition
  defaultRange: { min: number; max: number }
  canWrite: boolean
  onClose: () => void
}) {
  const save = useSaveStorageCondition()
  const [mode, setMode] = useState(condition.mode)
  const [defined, setDefined] = useState(condition.mode === 'STANDARD' || condition.defined)
  const [min, setMin] = useState(condition.mode === 'SPECIAL' ? condition.minCelsius?.toString() ?? '' : '')
  const [max, setMax] = useState(condition.mode === 'SPECIAL' ? condition.maxCelsius?.toString() ?? '' : '')
  const [source, setSource] = useState(condition.source ?? '')

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const special = mode === 'SPECIAL'
    try {
      await save.mutateAsync({
        vaccineId: condition.vaccineId,
        body: {
          mode,
          minCelsius: special && defined ? Number(min) : null,
          maxCelsius: special && defined ? Number(max) : null,
          source: special && source.trim() ? source.trim() : null,
        },
      })
      onClose()
    } catch { /* save.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      <p className="text-sm text-muted sm:col-span-2">
        El depósito usa {defaultRange.min} a {defaultRange.max} °C para los biológicos del PAI ordinario. Un biológico con
        condiciones propias del fabricante (congelación, ultracongelación u otro rango) se marca como especial: mientras su
        rango no esté definido, no admite ingresos.
      </p>
      <Field label="Condición">
        <Select value={mode} disabled={!canWrite} onChange={(e) => setMode(e.target.value as 'STANDARD' | 'SPECIAL')}>
          <option value="STANDARD">PAI ordinario ({defaultRange.min} a {defaultRange.max} °C)</option>
          <option value="SPECIAL">Especial</option>
        </Select>
      </Field>
      {mode === 'SPECIAL' && (
        <>
          <Field label="Rango">
            <Select value={defined ? 'yes' : 'no'} disabled={!canWrite} onChange={(e) => setDefined(e.target.value === 'yes')}>
              <option value="yes">Definido</option>
              <option value="no">Pendiente (bloquea ingresos)</option>
            </Select>
          </Field>
          {defined && (
            <>
              <Field label="Mínimo (°C) *"><Input required disabled={!canWrite} type="number" step="0.1" min={-100} max={60} value={min} onChange={(e) => setMin(e.target.value)} /></Field>
              <Field label="Máximo (°C) *"><Input required disabled={!canWrite} type="number" step="0.1" min={-100} max={60} value={max} onChange={(e) => setMax(e.target.value)} /></Field>
              <div className="sm:col-span-2">
                <Field label="Fuente *"><Input required disabled={!canWrite} maxLength={500} value={source} onChange={(e) => setSource(e.target.value)} placeholder="Ficha técnica del fabricante, lineamiento o circular del Ministerio" /></Field>
              </div>
            </>
          )}
        </>
      )}
      {condition.updatedAt && <p className="text-xs text-muted sm:col-span-2">Última modificación: {formatDateTime(condition.updatedAt)}</p>}
      <div className="sm:col-span-2">{save.isError && <ErrorBanner message={save.error.message} />}</div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>{canWrite ? 'Cancelar' : 'Cerrar'}</Button>
        {canWrite && <Button type="submit" disabled={save.isPending}>{save.isPending ? 'Guardando…' : 'Guardar'}</Button>}
      </div>
    </form>
  )
}
