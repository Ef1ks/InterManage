import { useState } from 'react'
import { toast } from 'sonner'

import { FormActions, SearchableSelectField, SelectField, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Switch } from '@/components/ui/switch'
import { useCan } from '@/features/auth/api'
import { parseNumber } from '@/features/data-entry/grid-values'
import { useIntakeSettings, useSaveIntakeSettings, useSaveSupplierSetting } from '@/features/delivery-intake/api'
import { useSuppliers } from '@/features/documents/api'
import { ApiError } from '@/lib/api'
import type { IntakeSettings, IntakeSupplierSetting } from '@/lib/types'

/**
 * Ustawienia automatu przyjęć: SLA, próg spadku ceny zakupu, próg marży warzyw i mięsa, a dla dostawców: warzywa
 * i mięso z pracownikiem działu oraz automat bez akceptacji (z trafnością dotychczasowych podglądów).
 */
export function IntakeSettingsView({ storeId }: { storeId: string }) {
  const { data, isPending, isError } = useIntakeSettings(storeId)
  if (isPending) return <LoadingPanel className="h-96 rounded-xl" />
  if (isError || !data) return <p className="text-sm text-destructive">Nie udało się wczytać ustawień.</p>
  return (
    <div className="space-y-8">
      <StoreSettings storeId={storeId} settings={data} />
      <SupplierSettings storeId={storeId} settings={data} />
    </div>
  )
}

function StoreSettings({ storeId, settings }: { storeId: string; settings: IntakeSettings }) {
  const canEdit = useCan('DELIVERY_INTAKE', 'EDIT')
  const save = useSaveIntakeSettings(storeId)
  const [sla, setSla] = useState(String(settings.slaHours))
  const [drop, setDrop] = useState(String(settings.priceDropPercent))
  const [margin, setMargin] = useState(String(settings.freshMarginAlert))
  const [errors, setErrors] = useState<Record<string, string>>({})

  const submit = () => {
    const slaHours = parseNumber(sla)
    const priceDropPercent = parseNumber(drop)
    const freshMarginAlert = parseNumber(margin)
    if (typeof slaHours !== 'number' || typeof priceDropPercent !== 'number' || typeof freshMarginAlert !== 'number') {
      toast.error('Wpisz liczby')
      return
    }
    save.mutate(
      { slaHours: Math.round(slaHours), priceDropPercent, freshMarginAlert },
      {
        onSuccess: () => {
          setErrors({})
          toast.success('Zapisano ustawienia przyjęć')
        },
        onError: (error) => {
          setErrors(error instanceof ApiError ? error.fieldErrors : {})
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać')
        },
      },
    )
  }

  return (
    <section className="space-y-4 rounded-xl border bg-card p-5">
      <h2 className="text-base font-semibold">Sklep</h2>
      <div className="grid gap-4 sm:grid-cols-3">
        <TextField
          label="Powiadomienie po (godziny)"
          inputMode="numeric"
          value={sla}
          disabled={!canEdit}
          error={errors.slaHours}
          hint="Niewprowadzona dostawa daje powiadomienie osobom z edycją przyjęć."
          onChange={(event) => setSla(event.target.value)}
        />
        <TextField
          label="Spadek ceny zakupu do sprawdzenia (%)"
          inputMode="decimal"
          value={drop}
          disabled={!canEdit}
          error={errors.priceDropPercent}
          onChange={(event) => setDrop(event.target.value)}
        />
        <TextField
          label="Próg marży warzyw i mięsa (%)"
          inputMode="decimal"
          value={margin}
          disabled={!canEdit}
          error={errors.freshMarginAlert}
          hint="Dostawca może mieć własny próg."
          onChange={(event) => setMargin(event.target.value)}
        />
      </div>
      {canEdit && (
        <FormActions>
          <Button loading={save.isPending} onClick={submit}>
            Zapisz
          </Button>
        </FormActions>
      )}
    </section>
  )
}

function SupplierSettings({ storeId, settings }: { storeId: string; settings: IntakeSettings }) {
  const canEdit = useCan('DELIVERY_INTAKE', 'EDIT')
  const { data: suppliers } = useSuppliers(storeId)
  const save = useSaveSupplierSetting(storeId)
  const [added, setAdded] = useState<IntakeSupplierSetting[]>([])
  const listed = new Set(settings.suppliers.map((row) => row.supplierId))
  const rows = [...settings.suppliers, ...added.filter((row) => !listed.has(row.supplierId))]
  const options = (suppliers ?? [])
    .filter((supplier) => !rows.some((row) => row.supplierId === supplier.id))
    .map((supplier) => ({ value: supplier.id, label: `${supplier.name}${supplier.code ? ` (${supplier.code})` : ''}` }))
  const people = [{ value: '', label: 'Brak (osoby z edycją przyjęć)' }].concat(
    settings.assignees.map((person) => ({ value: person.id, label: person.name })),
  )

  const update = (row: IntakeSupplierSetting, change: Partial<IntakeSupplierSetting>) => {
    const next = { ...row, ...change }
    save.mutate(
      {
        supplierId: next.supplierId,
        fresh: next.fresh,
        assigneeId: next.assigneeId,
        marginAlert: next.marginAlert,
        autoEntry: next.autoEntry,
      },
      {
        onSuccess: () => toast.success(`Zapisano: ${next.supplierName}`),
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać'),
      },
    )
  }

  const add = (supplierId: string) => {
    const supplier = suppliers?.find((item) => item.id === supplierId)
    if (!supplier) return
    setAdded((current) => [
      ...current,
      {
        supplierId: supplier.id,
        supplierCode: supplier.code,
        supplierName: supplier.name,
        fresh: false,
        assigneeId: null,
        assigneeName: null,
        marginAlert: null,
        autoEntry: false,
        entered: 0,
        withoutEdits: 0,
      },
    ])
  }

  return (
    <section className="space-y-4 rounded-xl border bg-card p-5">
      <div>
        <h2 className="text-base font-semibold">Dostawcy</h2>
        <p className="text-sm text-muted-foreground">
          Automat wprowadza dostawę po potwierdzeniu bez akceptacji podglądu, ale tylko gdy podgląd nie ma żadnej uwagi.
          Włącz go dostawcom, których dostawy wchodziły bez poprawek.
        </p>
      </div>
      {canEdit && (
        <SearchableSelectField
          label="Dodaj dostawcę"
          options={options}
          value=""
          onChange={add}
          className="sm:max-w-md"
        />
      )}
      {rows.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          Żaden dostawca nie ma jeszcze ustawień ani wprowadzonych dostaw.
        </p>
      ) : (
        <div className="overflow-x-auto rounded-lg border">
          <table className="w-full text-sm">
            <thead className="bg-muted/60 text-left text-xs text-muted-foreground">
              <tr>
                <th className="px-3 py-2 font-medium">Dostawca</th>
                <th className="px-3 py-2 font-medium">Trafność</th>
                <th className="px-3 py-2 font-medium">Warzywa i mięso</th>
                <th className="px-3 py-2 font-medium">Pracownik działu</th>
                <th className="px-3 py-2 font-medium">Próg marży</th>
                <th className="px-3 py-2 font-medium">Automat</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <tr key={row.supplierId} className="border-t align-middle">
                  <td className="px-3 py-2">
                    <span className="block font-medium">{row.supplierName}</span>
                    {row.supplierCode && <span className="text-xs text-muted-foreground">kod {row.supplierCode}</span>}
                  </td>
                  <td className="px-3 py-2 text-xs tabular-nums">
                    {row.entered === 0
                      ? 'brak wprowadzonych'
                      : `${row.withoutEdits} z ${row.entered} bez poprawek (${Math.round((row.withoutEdits / row.entered) * 100)}%)`}
                  </td>
                  <td className="px-3 py-2">
                    <Switch
                      checked={row.fresh}
                      disabled={!canEdit || save.isPending}
                      aria-label={`Warzywa i mięso: ${row.supplierName}`}
                      onCheckedChange={(checked) => update(row, { fresh: checked })}
                    />
                  </td>
                  <td className="min-w-56 px-3 py-2">
                    <SelectField
                      label="Pracownik"
                      options={people}
                      value={row.assigneeId ?? ''}
                      disabled={!canEdit || !row.fresh}
                      onChange={(value) => update(row, { assigneeId: value || null })}
                    />
                  </td>
                  <td className="px-3 py-2">
                    <MarginInput
                      value={row.marginAlert}
                      disabled={!canEdit || !row.fresh}
                      label={`Próg marży: ${row.supplierName}`}
                      onSave={(value) => update(row, { marginAlert: value })}
                    />
                  </td>
                  <td className="px-3 py-2">
                    <Switch
                      checked={row.autoEntry}
                      disabled={!canEdit || save.isPending}
                      aria-label={`Automat bez akceptacji: ${row.supplierName}`}
                      onCheckedChange={(checked) => update(row, { autoEntry: checked })}
                    />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

/** Próg marży dostawcy zapisywany po wyjściu z pola; pusty = próg sklepu. */
function MarginInput({
  value,
  disabled,
  label,
  onSave,
}: {
  value: number | null
  disabled: boolean
  label: string
  onSave: (value: number | null) => void
}) {
  const [text, setText] = useState(value === null ? '' : String(value))
  return (
    <input
      inputMode="decimal"
      value={text}
      disabled={disabled}
      placeholder="sklepu"
      aria-label={label}
      onChange={(event) => setText(event.target.value)}
      onBlur={() => {
        const parsed = parseNumber(text)
        if (parsed === undefined) return
        if (parsed !== value) onSave(parsed)
      }}
      className="h-8 w-20 rounded-md border border-input bg-background px-2 text-right tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/40 disabled:opacity-50 dark:bg-input/30"
    />
  )
}
