import { useState } from 'react'
import { toast } from 'sonner'

import { FileDropZone } from '@/components/FileDropZone'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { ApiError } from '@/lib/api'
import type { MeaEmeaImport } from '@/lib/types'

import { useEmeaImport, useEmeaImports } from './api'
import { EmeaFileError, readEmeaOrders, type EmeaReadResult } from './emea-db'

const number = (value: number) => value.toLocaleString('pl-PL')
const date = (iso: string | null) =>
  iso ? new Date(iso).toLocaleDateString('pl-PL', { day: '2-digit', month: '2-digit', year: 'numeric' }) : '—'
/** Data wysyłki z eMEA (czas sklepu, bez strefy). */
const localDate = (value: string) => date(`${value.slice(0, 19)}`)

type Step =
  | { kind: 'pick' }
  | { kind: 'reading'; done: number; total: number }
  | { kind: 'read'; file: File; result: EmeaReadResult }
  | { kind: 'sending'; sent: number; total: number }
  | { kind: 'done'; result: MeaEmeaImport }

/**
 * Jednorazowe przeniesienie historii zamówień z eMEA przy przejściu sklepu na aplikację: plik mea.db z folderu eMEA
 * czyta przeglądarka (kilkaset MB nie idzie na serwer), a do sklepu trafiają same wysłane zamówienia z kartonami.
 * Ponowne wczytanie tego samego pliku niczego nie dubluje.
 */
export function EmeaImportDialog({
  storeId,
  storeName,
  open,
  onOpenChange,
}: {
  storeId: string
  storeName: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const canImport = useCan('DATA_ENTRY', 'EDIT')
  const imports = useEmeaImports(storeId, open)
  const send = useEmeaImport(storeId)
  const [step, setStep] = useState<Step>({ kind: 'pick' })

  const read = async (file: File) => {
    setStep({ kind: 'reading', done: 0, total: 0 })
    try {
      const result = await readEmeaOrders(file, (done, total) => setStep({ kind: 'reading', done, total }))
      setStep({ kind: 'read', file, result })
    } catch (error) {
      setStep({ kind: 'pick' })
      toast.error(error instanceof EmeaFileError ? error.message : 'Nie udało się odczytać pliku eMEA.')
    }
  }

  const upload = (file: File, result: EmeaReadResult) => {
    setStep({ kind: 'sending', sent: 0, total: result.orders.length })
    send.mutate(
      {
        fileName: file.name,
        orders: result.orders,
        onProgress: (sent) => setStep({ kind: 'sending', sent, total: result.orders.length }),
      },
      {
        onSuccess: (done) => setStep({ kind: 'done', result: done }),
        onError: (error) => {
          setStep({ kind: 'read', file, result })
          // Część porcji mogła wejść; ponowienie dopisze resztę bez dubli.
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się przenieść historii.', {
            description: 'Spróbuj jeszcze raz: zamówienia, które już weszły, nie wejdą drugi raz.',
          })
        },
      },
    )
  }

  const close = (next: boolean) => {
    if (step.kind === 'reading' || step.kind === 'sending') return
    onOpenChange(next)
    if (!next) setStep({ kind: 'pick' })
  }

  return (
    <Dialog open={open} onOpenChange={close}>
      <DialogContent className="gap-5 p-6 sm:max-w-xl">
        <DialogHeader>
          <DialogTitle className="text-lg">Historia zamówień z eMEA</DialogTitle>
          <DialogDescription>
            Jednorazowo przy przejściu na aplikację. Wskaż plik <strong>mea.db</strong> z folderu programu eMEA tego
            sklepu. Przeglądarka odczyta z niego wysłane zamówienia (kartony na rozrzuty R1-R4) i przeniesie je do
            sklepu {storeName}: będą przy dokumentach MEA i w karcie artykułu przy poprzednich gazetkach.
          </DialogDescription>
        </DialogHeader>

        {!canImport ? (
          <p className="text-sm text-muted-foreground">
            Historię przenosi osoba z prawem zmian we Wprowadzaniu danych.
          </p>
        ) : step.kind === 'pick' ? (
          <FileDropZone
            className="min-h-28 py-5"
            accept={['.db']}
            onFile={(file) => void read(file)}
            onReject={(fileName) => toast.error(`${fileName} to nie baza eMEA (mea.db)`)}
            title="Przeciągnij plik mea.db"
            hint="albo kliknij, żeby go wybrać. Plik zostaje na tym komputerze."
          />
        ) : step.kind === 'reading' ? (
          <Progress
            label="Czytam bazę eMEA…"
            done={step.done}
            total={step.total}
            detail={step.total > 0 ? `${number(step.done)} z ${number(step.total)} gazetek` : 'Szukam zamówień'}
          />
        ) : step.kind === 'read' ? (
          <ReadSummary result={step.result} />
        ) : step.kind === 'sending' ? (
          <Progress
            label="Przenoszę zamówienia…"
            done={step.sent}
            total={step.total}
            detail={`${number(step.sent)} z ${number(step.total)}`}
          />
        ) : (
          <div className="grid gap-1 rounded-lg border border-emerald-300 bg-emerald-100 px-4 py-3 text-sm text-emerald-950 dark:border-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-100">
            <p className="font-semibold">Gotowe: {number(step.result.orders)} zamówień przeniesionych</p>
            <p>
              {number(step.result.colis)} kartonów, wysyłki od {date(step.result.firstSentAt)} do{' '}
              {date(step.result.lastSentAt)}.
              {step.result.skipped > 0 && ` ${number(step.result.skipped)} było już w aplikacji.`}
              {step.result.invalid > 0 && ` ${number(step.result.invalid)} pominiętych (nieprawidłowy kod pozycji).`}
            </p>
          </div>
        )}

        {(imports.data?.length ?? 0) > 0 && (
          <section className="grid gap-1.5 text-sm">
            <h3 className="font-semibold">Wcześniejsze przeniesienia</h3>
            <ul className="grid gap-1 text-muted-foreground">
              {imports.data!.map((item) => (
                <li key={item.id} className="tabular-nums">
                  {date(item.importedAt)}
                  {item.importedBy ? `, ${item.importedBy}` : ''}: {number(item.orders)} zamówień
                  {item.skipped > 0 ? `, ${number(item.skipped)} już było` : ''}
                  {item.orders > 0 ? ` (wysyłki ${date(item.firstSentAt)}–${date(item.lastSentAt)})` : ''}
                </li>
              ))}
            </ul>
          </section>
        )}

        <DialogFooter>
          {step.kind === 'read' ? (
            <>
              <Button variant="outline" onClick={() => setStep({ kind: 'pick' })}>
                Inny plik
              </Button>
              <Button disabled={step.result.orders.length === 0} onClick={() => upload(step.file, step.result)}>
                Przenieś {number(step.result.orders.length)} zamówień
              </Button>
            </>
          ) : (
            <Button
              variant="outline"
              disabled={step.kind === 'reading' || step.kind === 'sending'}
              onClick={() => close(false)}
            >
              Zamknij
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

function ReadSummary({ result }: { result: EmeaReadResult }) {
  const colis = result.orders.reduce(
    (sum, order) => sum + order.lines.reduce((lines, line) => lines + line.colis.reduce((a, b) => a + b, 0), 0),
    0,
  )
  const dates = result.orders.map((order) => order.sentAt).sort()
  return (
    <div className="grid gap-2 rounded-lg border bg-card px-4 py-3 text-sm">
      <p>
        <span className="text-base font-semibold tabular-nums">{number(result.orders.length)}</span> wysłanych zamówień
        MEA, <span className="font-semibold tabular-nums">{number(colis)}</span> kartonów
        {dates.length > 0 && (
          <>
            , wysyłki od <span className="tabular-nums">{localDate(dates[0])}</span> do{' '}
            <span className="tabular-nums">{localDate(dates[dates.length - 1])}</span>
          </>
        )}
        .
      </p>
      {result.notSent > 0 && (
        <p className="text-muted-foreground">
          {number(result.notSent)} MEA z eMEA nie wysłano do ATHOS, ich nie przenosimy.
        </p>
      )}
      {result.broken.length > 0 && (
        <p className="text-amber-800 dark:text-amber-200">
          Nie udało się odczytać {number(result.broken.length)}:{' '}
          {result.broken
            .slice(0, 5)
            .map((item) => `MEA ${item.number} (${item.reason})`)
            .join(', ')}
          {result.broken.length > 5 ? '…' : ''}
        </p>
      )}
    </div>
  )
}

function Progress({ label, done, total, detail }: { label: string; done: number; total: number; detail: string }) {
  const percent = total > 0 ? Math.round((done / total) * 100) : 0
  return (
    <div className="grid gap-2 text-sm" role="status">
      <div className="flex items-baseline justify-between gap-3">
        <span className="font-medium">{label}</span>
        <span className="text-muted-foreground tabular-nums">{detail}</span>
      </div>
      <div className="h-2 overflow-hidden rounded-full bg-muted">
        <div
          className="h-full origin-left rounded-full bg-primary transition-transform duration-200 motion-reduce:transition-none"
          style={{ transform: `scaleX(${total > 0 ? percent / 100 : 0.05})` }}
        />
      </div>
    </div>
  )
}
