import { useState } from 'react'
import {
  DownloadIcon,
  FileTextIcon,
  KeyRoundIcon,
  PlusIcon,
  PrinterIcon,
  ScanBarcodeIcon,
  Trash2Icon,
} from 'lucide-react'
import { toast } from 'sonner'

import { Code128 } from '@/components/Code128'
import { Form, FormActions, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Badge } from '@/components/ui/badge'
import { Button, buttonVariants } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { ApiError } from '@/lib/api'
import { printCode128 } from '@/lib/code128'
import type { StoreCollector } from '@/lib/types'
import { cn } from '@/lib/utils'

import { CollectorLogsDialog } from './CollectorLogsDialog'
import { useAddCollector, useCollectorCode, useCollectors, useRemoveCollector, useRestoreCollector } from './api'

const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })
const time = new Intl.DateTimeFormat('pl-PL', { timeStyle: 'short' })

// Bez „http://” kod jest krótszy, więc szersze kreski i łatwiejszy skan; przeglądarka sama dopisze http.
// Enter na końcu (\r): po zeskanowaniu przeglądarka od razu otwiera adres.
const INSTALLER_ADDRESS = 'intermanage.pl/k'
const INSTALLER_CODE = INSTALLER_ADDRESS + '\r'

const printInstallerCode = () =>
  printCode128(INSTALLER_CODE, 'retilo - instalator kolektora', INSTALLER_ADDRESS, [
    'Na kolektorze włącz DataWedge.',
    'Otwórz przeglądarkę i stuknij w pasek adresu.',
    'Zeskanuj kod. Strona instalatora otworzy się sama.',
    'Wybierz „Pobierz instalator”, potem Otwórz i Zainstaluj.',
  ])

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/** Kolektor z Androidem przedstawia się serwerowi jako „android/1.0.0”, stary samym numerem. */
const ANDROID = 'android/'
const isAndroid = (collector: StoreCollector) => !!collector.lastVersion?.startsWith(ANDROID)

type ShownCode = { id: string; code: string; expiresAt: string; pairedBefore: string | null }

/**
 * Urządzenia sklepu (Kolektory, `INVENTORY:EDIT`): dodanie daje jednorazowy kod do wpisania na kolektorze,
 * lista mówi, czy kolektor ma aktualne dane. Kod znika, gdy kolektor się nim połączy.
 */
export function CollectorSettings({ storeId }: { storeId: string }) {
  const [shown, setShown] = useState<ShownCode | null>(null)
  const collectors = useCollectors(storeId, { waiting: shown !== null })
  const add = useAddCollector(storeId)
  const newCode = useCollectorCode(storeId)
  const remove = useRemoveCollector(storeId)
  const restore = useRestoreCollector(storeId)
  const [name, setName] = useState('')
  const [search, setSearch] = useState('')
  const [logsOf, setLogsOf] = useState<StoreCollector | null>(null)

  if (collectors.isPending) return <LoadingPanel className="h-72 rounded-xl" />
  if (collectors.isError) {
    return (
      <p className="text-sm text-red-700 dark:text-red-300">
        {errorMessage(collectors.error, 'Nie udało się wczytać kolektorów.')}
      </p>
    )
  }
  const active = collectors.data.filter((collector) => !collector.deletedAt)
  const removed = collectors.data.filter((collector) => collector.deletedAt)
  const query = search.trim().toLocaleLowerCase('pl')
  const found = active.filter((collector) => collector.name.toLocaleLowerCase('pl').includes(query))
  const pairing = shown && active.find((collector) => collector.id === shown.id)
  const justPaired = !!pairing && pairing.pairedAt !== shown?.pairedBefore

  const showCode = (result: StoreCollector[], before: StoreCollector[]) => {
    const created = result.find((collector) => collector.pairCode)
    if (!created?.pairCode || !created.pairExpiresAt) return
    setShown({
      id: created.id,
      code: created.pairCode,
      expiresAt: created.pairExpiresAt,
      pairedBefore: before.find((collector) => collector.id === created.id)?.pairedAt ?? null,
    })
  }

  const submit = () => {
    const value = name.trim()
    if (!value) return
    add.mutate(value, {
      onSuccess: (result) => {
        showCode(result, collectors.data)
        setName('')
        // Nowy kolektor ma być widoczny, nawet gdy nie pasuje do wpisanego szukania.
        setSearch('')
      },
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się dodać kolektora.')),
    })
  }

  const requestCode = (collector: StoreCollector) =>
    newCode.mutate(collector.id, {
      onSuccess: (result) => showCode(result, collectors.data),
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się utworzyć kodu.')),
    })

  const removeCollector = (collector: StoreCollector) =>
    remove.mutate(collector.id, {
      onSuccess: () => {
        if (shown?.id === collector.id) setShown(null)
        toast.success(`Usunięto ${collector.name}. Nie pobierze już danych.`, {
          action: {
            label: 'Przywróć',
            onClick: () =>
              restore.mutate(collector.id, {
                onError: (error) => toast.error(errorMessage(error, 'Nie udało się przywrócić kolektora.')),
              }),
          },
        })
      },
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się usunąć kolektora.')),
    })

  return (
    <div className="grid gap-4">
      <CollectorLogsDialog storeId={storeId} collector={logsOf} onClose={() => setLogsOf(null)} />
      <Card className="grid gap-4 p-4 sm:grid-cols-[1fr_auto]">
        <div className="grid content-start gap-3">
          <h3 className="font-medium">Kolektor z Androidem (Zebra)</h3>
          <ol className="grid max-w-prose list-decimal gap-1 pl-5 text-sm text-muted-foreground">
            <li>Połącz kolektor z Wi-Fi i zeskanuj kod aparatem, albo otwórz ten adres w przeglądarce: retilo.app/k</li>
            <li>Otwórz pobrany plik i zgódź się na instalację. Google może przy tym zaproponować skan aplikacji.</li>
            <li>Dodaj kolektor na liście poniżej i wpisz na nim kod, który się pokaże.</li>
          </ol>
          <p className="max-w-prose text-sm text-muted-foreground">
            Nowe wersje kolektor pobiera sam, a instaluje po dotknięciu „Zainstaluj”.
          </p>
          <div>
            <a href="/api/collector/android" download className={buttonVariants({ variant: 'outline' })}>
              <DownloadIcon aria-hidden />
              Pobierz aplikację
            </a>
          </div>
        </div>
        <img
          src="/api/collector/android/qr"
          alt="Kod QR z adresem aplikacji na kolektor z Androidem"
          className="size-40 rounded-lg border"
        />
      </Card>

      <Card className="grid gap-4 p-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="grid max-w-prose min-w-0 flex-1 basis-64 gap-1">
            <h3 className="font-medium">Kolektor z Windows (Motorola)</h3>
            <p className="text-sm text-muted-foreground">
              Na kolektorze otwórz przeglądarkę, wpisz adres{' '}
              <span className="font-mono font-medium text-foreground">http://intermanage.pl/k</span> i uruchom pobrany
              plik. Bez sieci na kolektorze: pobierz instalator na komputerze i skopiuj go na kolektor. Kolejne wersje
              kolektor pobiera sam na podstawce albo przez Wi-Fi.
            </p>
            <p className="text-sm text-muted-foreground">
              Z włączonym DataWedge adresu nie trzeba wpisywać: otwórz przeglądarkę na kolektorze, stuknij w pasek
              adresu i zeskanuj kod poniżej. Strona otworzy się sama. Z ekranu laser czyta słabo, wydrukowany kod czyta
              zawsze.
            </p>
          </div>
          <a href="/api/collector/setup" download className={buttonVariants({ variant: 'outline' })}>
            <DownloadIcon aria-hidden />
            Pobierz instalator
          </a>
        </div>
        <div className="grid justify-items-start gap-2">
          <Code128 value={INSTALLER_CODE} />
          <Button variant="outline" size="sm" onClick={printInstallerCode}>
            <PrinterIcon aria-hidden />
            Drukuj kod
          </Button>
        </div>
      </Card>

      {shown && pairing && (
        <Card className="grid gap-3 p-4" aria-live="polite">
          <h3 className="font-medium">{justPaired ? `${pairing.name} jest połączony` : `Kod dla: ${pairing.name}`}</h3>
          {justPaired ? (
            <p className="rounded-lg bg-emerald-200 px-3 py-2 text-sm text-emerald-950 dark:bg-emerald-900/60 dark:text-emerald-100">
              Zostaw go w zasięgu Wi-Fi (stary kolektor na podstawce), aż pobierze dane sklepu.
            </p>
          ) : (
            <>
              <p className="text-4xl font-semibold tracking-wide tabular-nums">
                {shown.code.slice(0, 4)} {shown.code.slice(4)}
              </p>
              <Code128 value={shown.code} />
              <p className="max-w-prose text-sm text-muted-foreground">
                Uruchom retilo na kolektorze i wpisz ten kod albo go zeskanuj. Kolektor z Androidem musi mieć Wi-Fi, a
                stary z Windows ma stać na podstawce. Kod działa raz, do {time.format(new Date(shown.expiresAt))}.
              </p>
            </>
          )}
          <div>
            <Button variant="outline" size="sm" onClick={() => setShown(null)}>
              Gotowe
            </Button>
          </div>
        </Card>
      )}

      <Card className="grid gap-3 p-4">
        <h3 className="font-medium">Kolektory sklepu</h3>
        {active.length === 0 ? (
          <p className="text-sm text-muted-foreground">
            Brak kolektorów. Dodaj pierwszy, a dostaniesz kod do wpisania na nim.
          </p>
        ) : (
          <>
            <SearchInput value={search} onChange={setSearch} placeholder="Szukaj po nazwie kolektora" />
            {found.length === 0 ? (
              <p className="text-sm text-muted-foreground">Żaden kolektor nie ma w nazwie „{search.trim()}”.</p>
            ) : (
              <ul
                tabIndex={0}
                aria-label="Kolektory sklepu"
                className="grid max-h-96 gap-2 overflow-y-auto overscroll-contain rounded-xl outline-none focus-visible:ring-3 focus-visible:ring-ring/30"
              >
                {found.map((collector) => (
                  <li key={collector.id} className="flex items-start gap-3 rounded-xl border px-3 py-2.5 text-sm">
                    <ScanBarcodeIcon aria-hidden className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
                    <div className="grid min-w-0 flex-1 gap-1">
                      <p className="flex flex-wrap items-center gap-2 font-medium">
                        <span className="break-words">{collector.name}</span>
                        <CollectorState collector={collector} />
                        {collector.newVersion && (
                          <Badge
                            className="bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100"
                            title={
                              isAndroid(collector)
                                ? 'Kolektor pobierze ją sam przez Wi-Fi, potem trzeba dotknąć „Zainstaluj”'
                                : 'Kolektor pobierze ją sam na podstawce albo przez Wi-Fi'
                            }
                          >
                            czeka na wersję {collector.newVersion}
                          </Badge>
                        )}
                      </p>
                      <p className="text-xs text-muted-foreground">
                        {collector.catalogSyncedAt
                          ? `Dane pobrane ${dateTime.format(new Date(collector.catalogSyncedAt))}`
                          : 'Jeszcze nie pobrał danych'}
                        {collector.lastSeenAt &&
                          `, ostatnio w sieci ${dateTime.format(new Date(collector.lastSeenAt))}`}
                        {collector.lastVersion &&
                          `, ${isAndroid(collector) ? 'Android, ' : ''}wersja ${collector.lastVersion.replace(ANDROID, '')}`}
                      </p>
                    </div>
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      aria-label={`Dziennik ${collector.name}`}
                      title="Dzienniki wysłane z kolektora"
                      onClick={() => setLogsOf(collector)}
                    >
                      <FileTextIcon aria-hidden />
                    </Button>
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      aria-label={`Nowy kod dla ${collector.name}`}
                      title="Nowy kod (po wyczyszczeniu kolektora)"
                      onClick={() => requestCode(collector)}
                      disabled={newCode.isPending}
                    >
                      <KeyRoundIcon aria-hidden />
                    </Button>
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      aria-label={`Usuń ${collector.name}`}
                      title="Usuń kolektor (przestaje pobierać dane)"
                      onClick={() => removeCollector(collector)}
                      disabled={remove.isPending}
                    >
                      <Trash2Icon aria-hidden />
                    </Button>
                  </li>
                ))}
              </ul>
            )}
          </>
        )}
        <Form
          onSubmit={(event) => {
            event.preventDefault()
            submit()
          }}
        >
          <TextField
            label="Nazwa nowego kolektora, np. Kolektor 1"
            value={name}
            onChange={(event) => setName(event.target.value)}
            maxLength={100}
          />
          <FormActions>
            <Button type="submit" loading={add.isPending} disabled={!name.trim()}>
              <PlusIcon aria-hidden />
              Dodaj kolektor
            </Button>
          </FormActions>
        </Form>
        {removed.length > 0 && (
          <div className="grid gap-1 border-t pt-3">
            <p className="text-xs font-medium text-muted-foreground">Usunięte</p>
            {removed.map((collector) => (
              <div key={collector.id} className="flex items-center justify-between gap-2 text-sm text-muted-foreground">
                <span className="min-w-0 break-words">{collector.name}</span>
                <Button
                  variant="ghost"
                  size="sm"
                  onClick={() => restore.mutate(collector.id)}
                  disabled={restore.isPending}
                >
                  Przywróć
                </Button>
              </div>
            ))}
          </div>
        )}
      </Card>
    </div>
  )
}

function CollectorState({ collector }: { collector: StoreCollector }) {
  const state = !collector.pairedAt ? 'waiting' : collector.catalogCurrent ? 'current' : 'old'
  return (
    <Badge
      className={cn(
        state === 'waiting' && 'bg-muted text-foreground',
        state === 'current' && 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
        state === 'old' && 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
      )}
    >
      {state === 'waiting' ? 'niepołączony' : state === 'current' ? 'aktualne dane' : 'stare dane'}
    </Badge>
  )
}
