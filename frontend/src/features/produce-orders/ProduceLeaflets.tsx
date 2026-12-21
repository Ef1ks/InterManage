import { Fragment, useMemo, useState } from 'react'
import { RefreshCwIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SearchableSelectField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { formatDocumentDate, formatMoney } from '@/features/documents/format'
import {
  isLoadingForms,
  useChangeLeafletKind,
  useLeafletQuantities,
  useProduceLeaflets,
  useRefreshLeaflets,
} from '@/features/produce-orders/api'
import { amount, errorText } from '@/features/produce-orders/format'
import { ReportEmpty, ReportError } from '@/features/sales/report-layout'
import { addDays, formatShortDate } from '@/lib/dates'
import type {
  ProduceLeafletForm,
  ProduceLeafletLine,
  ProduceLeafletQuantity,
  ProduceLeaflets as Leaflets,
} from '@/lib/types'
import { cn } from '@/lib/utils'

const NO_KIND = 'NO_KIND'

/** „4.01”: rozrzut obok dnia dostawy, bez dnia tygodnia. */
const dayMonth = (value: string) => `${Number(value.slice(8, 10))}.${value.slice(5, 7)}`

/** Daty gazetki są obok, więc w nagłówku nie powtarzamy „(OBOWIĄZUJE …)”. */
const shortTitle = (title: string) => title.replace(/\s*\(\s*OBOWI[^)]*\)\s*/i, ' ').trim()

/**
 * Formularze zamówień warzyw z SOWA: ile każdego artykułu zamówić na każdą dostawę. Gazetki osobno od stałej oferty.
 * Artykuły są połączone z rodzajem po nazwie, a ten wybór można poprawić, bo od niego zależy ilość.
 */
export function ProduceLeaflets({ storeId }: { storeId: string }) {
  const leaflets = useProduceLeaflets(storeId)
  const refresh = useRefreshLeaflets(storeId)
  const canEdit = useCan('ORDERS', 'EDIT')
  const data = leaflets.data
  const proposed = useLeafletQuantities(storeId, data != null && data.forms.length > 0)
  const quantities = useMemo(
    () => new Map(proposed.data?.lines.map((line) => [line.lineId, line.deliveries])),
    [proposed.data],
  )

  if (leaflets.isError) return <ReportError error={leaflets.error} onRetry={() => leaflets.refetch()} />
  if (!data) return <LoadingPanel className="h-96 rounded-xl" />

  const loading = isLoadingForms(data)
  const sections = [
    { title: 'Gazetka', forms: data.forms.filter((form) => form.promotional) },
    { title: 'Reszta oferty', forms: data.forms.filter((form) => !form.promotional) },
  ].filter((section) => section.forms.length > 0)
  const warning =
    !data.check.running && data.check.error
      ? `Ostatnie pobieranie się nie udało: ${data.check.error}`
      : proposed.isError
        ? errorText(proposed.error, 'Nie udało się policzyć ilości.')
        : null

  return (
    <>
      <div className="mb-4 flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
        <div className="max-w-prose text-sm text-pretty text-muted-foreground">
          <p>
            Ile zamówić w SOWA na każdą dostawę. Ilość starcza do następnej dostawy z tego samego formularza, a ostatnia
            do końca gazetki albo tygodnia.
          </p>
          <p aria-live="polite">
            {data.check.running
              ? 'Pobieram formularze z SOWA, to trwa kilka minut.'
              : loading
                ? 'Czytam nowe formularze.'
                : data.checkedAt &&
                  `Lista z ${new Date(data.checkedAt).toLocaleString('pl-PL', { dateStyle: 'short', timeStyle: 'short' })}.`}
          </p>
        </div>
        <Button
          variant="outline"
          disabled={loading || refresh.isPending}
          onClick={() =>
            refresh.mutate(undefined, {
              onError: (error) => toast.error(errorText(error, 'Nie udało się odświeżyć formularzy')),
            })
          }
        >
          <RefreshCwIcon className={cn(loading && 'animate-spin')} />
          {loading ? 'Odświeżam' : 'Odśwież'}
        </Button>
      </div>

      {warning && (
        <p className="mb-4 rounded-lg bg-amber-200 px-4 py-3 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          {warning}
        </p>
      )}

      {sections.length === 0 ? (
        <ReportEmpty>
          Nie ma jeszcze formularzy. Pobiera je raz dziennie albo po kliknięciu „Odśwież” komputer sklepu z zapisanym
          logowaniem do SOWA (Ustawienia sklepu → Agent sklepu).
        </ReportEmpty>
      ) : (
        <div className="grid gap-8">
          {sections.map((section) => (
            <section key={section.title} className="min-w-0">
              <h3 className="mb-3 font-semibold">{section.title}</h3>
              <FormsTable
                forms={section.forms}
                quantities={quantities}
                counting={proposed.isLoading}
                storeId={storeId}
                kinds={data.kinds}
                canEdit={canEdit}
              />
            </section>
          ))}
        </div>
      )}
    </>
  )
}

type TableProps = {
  /** Po id artykułu; bez wpisu artykułu nie proponujemy. */
  quantities: ReadonlyMap<string, ProduceLeafletQuantity[]>
  counting: boolean
  storeId: string
  kinds: Leaflets['kinds']
  canEdit: boolean
}

function FormsTable({ forms, ...props }: TableProps & { forms: ProduceLeafletForm[] }) {
  return (
    <Card className="overflow-clip p-0">
      <div className="overflow-x-auto">
        <table className="w-full caption-bottom text-sm">
          <TableHeader>
            <TableRow>
              <TableHead className="min-w-52 pl-4 sm:min-w-64">Artykuł</TableHead>
              <TableHead className="text-right">Zamów na dostawę</TableHead>
              <TableHead className="text-right">Cena</TableHead>
              <TableHead className="min-w-56 pr-4 pl-6">Rodzaj</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {forms.map((form) => (
              <Fragment key={form.id}>
                <TableRow className="bg-muted/50 hover:bg-muted/50">
                  <TableCell colSpan={4} className="px-4 whitespace-normal">
                    <span className="font-medium">{shortTitle(form.title)}</span>
                    <p className="text-xs text-muted-foreground tabular-nums">
                      Formularz {form.number}
                      {form.promotional &&
                        `, gazetka ${formatShortDate(form.validFrom)} – ${formatShortDate(form.validTo)}`}
                      {form.orderUntil && `, zamówienia do ${formatDocumentDate(form.orderUntil)}`}
                    </p>
                  </TableCell>
                </TableRow>
                {form.lines.length === 0 ? (
                  <TableRow>
                    <TableCell colSpan={4} className="pl-4 text-muted-foreground">
                      Artykuły jeszcze nieodczytane
                    </TableCell>
                  </TableRow>
                ) : (
                  form.lines.map((line) => <Row key={line.id} line={line} {...props} />)
                )}
              </Fragment>
            ))}
          </TableBody>
        </table>
      </div>
    </Card>
  )
}

function Row({ line, quantities, counting, storeId, kinds, canEdit }: TableProps & { line: ProduceLeafletLine }) {
  const deliveries = quantities.get(line.id) ?? []
  return (
    <TableRow>
      <TableCell className="pl-4 whitespace-normal">
        <span className="font-medium">{line.name}</span>
        <p className="text-xs text-pretty text-muted-foreground">
          {line.articles.length > 0 ? `U nas: ${line.articles.join(', ')}` : 'Nie mamy jeszcze takiego artykułu'}
        </p>
      </TableCell>
      <TableCell className="text-right whitespace-nowrap tabular-nums">
        {deliveries.length > 0 ? (
          <ul className="grid justify-end gap-0.5">
            {deliveries.map((delivery) => (
              <Delivery key={delivery.day} delivery={delivery} />
            ))}
          </ul>
        ) : (
          <span className="text-muted-foreground">{counting ? 'liczę' : '–'}</span>
        )}
      </TableCell>
      <TableCell className="text-right whitespace-nowrap tabular-nums">
        {line.salePrice == null ? '–' : `${formatMoney(line.salePrice)} zł`}
        {line.cardPrice != null && <div className="font-medium">{formatMoney(line.cardPrice)} zł z kartą</div>}
        {line.basePrice != null && (
          <div className="text-xs text-muted-foreground">zakup {formatMoney(line.basePrice)} zł</div>
        )}
      </TableCell>
      <TableCell className="pr-4 pl-6 whitespace-normal">
        <KindCell line={line} storeId={storeId} kinds={kinds} canEdit={canEdit} />
      </TableCell>
    </TableRow>
  )
}

function Delivery({ delivery }: { delivery: ProduceLeafletQuantity }) {
  return (
    <li
      className="grid grid-cols-[auto_6rem] items-baseline gap-x-3"
      title={
        delivery.lastDay === delivery.day
          ? 'Na jeden dzień'
          : `Ma starczyć od ${formatShortDate(delivery.day)} do ${formatShortDate(delivery.lastDay)}`
      }
    >
      <span className="text-xs text-muted-foreground">
        {formatShortDate(delivery.day)} (rozrzut {dayMonth(addDays(delivery.day, -1))})
      </span>
      {delivery.quantity == null ? (
        <span className="text-xs text-muted-foreground">jest w {delivery.otherForm}</span>
      ) : (
        <span className="font-semibold">
          {delivery.estimate && (
            <span
              title="Nie sprzedawaliśmy jeszcze tego artykułu: ilość jak przeciętnego artykułu tego rodzaju."
              className="font-normal text-muted-foreground"
            >
              ok.{' '}
            </span>
          )}
          {amount(delivery.quantity, delivery.kilograms)}
        </span>
      )}
    </li>
  )
}

function KindCell({
  line,
  storeId,
  kinds,
  canEdit,
}: {
  line: ProduceLeafletLine
  storeId: string
  kinds: Leaflets['kinds']
  canEdit: boolean
}) {
  const change = useChangeLeafletKind(storeId)
  const [editing, setEditing] = useState(false)

  if (editing) {
    return (
      <div className="flex items-center gap-2">
        <SearchableSelectField
          label="Rodzaj"
          options={[
            { value: NO_KIND, label: 'Nie licz ilości' },
            ...kinds.map((kind) => ({ value: kind.id, label: kind.name })),
          ]}
          value={line.kindId ?? NO_KIND}
          onChange={(value) => {
            if (!value) return
            change.mutate(
              { lineId: line.id, kindId: value === NO_KIND ? null : value },
              {
                onSuccess: () => {
                  setEditing(false)
                  toast.success(`Zmieniono rodzaj: ${line.name}`)
                },
                onError: (error) => toast.error(errorText(error, 'Nie udało się zmienić rodzaju')),
              },
            )
          }}
          className="min-w-0 flex-1 sm:w-56"
        />
        <Button variant="ghost" size="sm" onClick={() => setEditing(false)}>
          Anuluj
        </Button>
      </div>
    )
  }
  return (
    <div className="flex items-center justify-between gap-2">
      {line.kindName ?? <span className="text-muted-foreground">bez rodzaju</span>}
      {canEdit && (
        <Button variant="ghost" size="sm" onClick={() => setEditing(true)}>
          Zmień
        </Button>
      )}
    </div>
  )
}
