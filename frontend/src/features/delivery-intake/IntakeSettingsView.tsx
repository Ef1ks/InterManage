import { useState } from 'react'
import { toast } from 'sonner'

import { FormActions, SearchableSelectField, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Switch } from '@/components/ui/switch'
import { useCan } from '@/features/auth/api'
import { parseNumber } from '@/features/data-entry/grid-values'
import { useIntakeSettings, useSaveIntakeSettings, useSaveSupplierSetting } from '@/features/delivery-intake/api'
import { WhatsAppSettings } from '@/features/delivery-intake/WhatsAppSettings'
import { useSuppliers } from '@/features/documents/api'
import { ApiError } from '@/lib/api'
import type { IntakeSettings, IntakeSupplierSetting } from '@/lib/types'

/**
 * Ustawienia automatu przyjęć: SLA i próg spadku ceny zakupu, a dla dostawców: automat bez akceptacji (z trafnością
 * dotychczasowych podglądów) i dostawy z samych faktur KSeF (piekarnia) z cenami w Kontroli cen zakupów świeżych.
 */
export function IntakeSettingsView({ storeId }: { storeId: string }) {
  const canEdit = useCan('DELIVERY_INTAKE', 'EDIT')
  const { data, isPending, isError } = useIntakeSettings(storeId)
  if (isPending) return <LoadingPanel className="h-96 rounded-xl" />
  if (isError || !data) return <p className="text-sm text-destructive">Nie udało się wczytać ustawień.</p>
  return (
    <div className="space-y-8">
      <StoreSettings storeId={storeId} settings={data} />
      {canEdit && <WhatsAppSettings storeId={storeId} />}
      <SupplierSettings storeId={storeId} settings={data} />
    </div>
  )
}

function StoreSettings({ storeId, settings }: { storeId: string; settings: IntakeSettings }) {
  const canEdit = useCan('DELIVERY_INTAKE', 'EDIT')
  const save = useSaveIntakeSettings(storeId)
  const [sla, setSla] = useState(String(settings.slaHours))
  const [drop, setDrop] = useState(String(settings.priceDropPercent))
  const [errors, setErrors] = useState<Record<string, string>>({})

  const submit = () => {
    const slaHours = parseNumber(sla)
    const priceDropPercent = parseNumber(drop)
    if (typeof slaHours !== 'number' || typeof priceDropPercent !== 'number') {
      toast.error('Wpisz liczby')
      return
    }
    save.mutate(
      { slaHours: Math.round(slaHours), priceDropPercent },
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
      <div className="grid gap-4 sm:grid-cols-2">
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

  const update = (
    row: IntakeSupplierSetting,
    change: Partial<Pick<IntakeSupplierSetting, 'autoEntry' | 'invoiceDeliveries'>>,
  ) => {
    save.mutate(
      {
        supplierId: row.supplierId,
        autoEntry: change.autoEntry,
        invoiceDeliveries: change.invoiceDeliveries,
      },
      {
        onSuccess: () =>
          toast.success(
            change.invoiceDeliveries
              ? `${row.supplierName}: faktury z KSeF trafią do potwierdzenia, ceny do Kontroli cen zakupów świeżych`
              : `Zapisano: ${row.supplierName}`,
          ),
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
        supplierNip: supplier.nip,
        autoEntry: false,
        invoiceDeliveries: false,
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
        <p className="mt-1 text-sm text-muted-foreground">
          Z faktur: dostawca przywozi towar na WZ, a fakturę za całość wystawia do KSeF (np. piekarnia). Jego faktura
          sama trafia do potwierdzenia bez zgłoszenia z telefonu, a po wprowadzeniu artykuły zostają w obecnej cenie i
          czekają na ceny w Kontroli cen zakupów świeżych.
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
                <th className="px-3 py-2 font-medium">Automat</th>
                <th className="px-3 py-2 font-medium">Z faktur</th>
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
                      checked={row.autoEntry}
                      disabled={!canEdit || save.isPending}
                      aria-label={`Automat bez akceptacji: ${row.supplierName}`}
                      onCheckedChange={(checked) => update(row, { autoEntry: checked })}
                    />
                  </td>
                  <td className="px-3 py-2">
                    <Switch
                      checked={row.invoiceDeliveries}
                      disabled={!canEdit || save.isPending || (!row.invoiceDeliveries && !row.supplierNip)}
                      aria-label={`Dostawy z faktur KSeF: ${row.supplierName}`}
                      onCheckedChange={(checked) => update(row, { invoiceDeliveries: checked })}
                    />
                    {!row.supplierNip && (
                      <span className="mt-1 block text-xs text-muted-foreground">bez NIP-u na liście dostawców</span>
                    )}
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
