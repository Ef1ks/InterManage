import { useState } from 'react'
import { toast } from 'sonner'

import { Form, FormActions, FormNote, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { MARKET_REPORT_TITLES, useMarketStatus, useRunMarket, useSaveMarketAccount } from '@/features/market/api'
import { ApiError } from '@/lib/api'
import type { MarketStatus } from '@/lib/types'

const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })
const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Program kasowy Market (Ustawienia sklepu → Agent sklepu): logowanie sklepu, hasło nie wraca do przeglądarki, stan
 * pobierania i „Pobierz teraz”. Sam automat włącza się w Funkcjach agenta, a starsze dni zleca w Imporcie danych.
 */
export function MarketReports({ storeId, canEdit }: { storeId: string; canEdit: boolean }) {
  const status = useMarketStatus(storeId)
  if (status.isPending) return <LoadingPanel className="h-64 rounded-xl" />
  if (status.isError) {
    return (
      <Card className="p-4 text-sm text-red-700 dark:text-red-300">
        {errorMessage(status.error, 'Nie udało się wczytać ustawień Marketu.')}
      </Card>
    )
  }
  return <MarketReportsCard storeId={storeId} canEdit={canEdit} data={status.data} />
}

function MarketReportsCard({ storeId, canEdit, data }: { storeId: string; canEdit: boolean; data: MarketStatus }) {
  const save = useSaveMarketAccount(storeId)
  const run = useRunMarket(storeId)
  const [login, setLogin] = useState(data.login ?? '')
  const [password, setPassword] = useState('')

  const submit = (event: React.FormEvent) => {
    event.preventDefault()
    if (!login.trim()) {
      toast.error('Podaj login do Marketu')
      return
    }
    if (!data.configured && !password) {
      toast.error('Podaj hasło do Marketu')
      return
    }
    save.mutate(
      { login: login.trim(), password },
      {
        onSuccess: () => {
          setPassword('')
          toast.success('Zapisano logowanie do Marketu')
        },
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać logowania.')),
      },
    )
  }

  return (
    <Card className="grid gap-4 p-4">
      <div className="grid gap-1">
        <h3 className="font-medium">Raporty z programu kasowego Market</h3>
        <p className="text-sm text-pretty text-muted-foreground">
          Komputer sklepu loguje się do Marketu i pobiera sprzedaż godzinową oraz zmiany cen na kasie. Potrzebuje
          RetiloDo {data.minPlayerVersion} i ARetilo {data.minAgentVersion} albo nowszych.
        </p>
      </div>
      {data.configured && !data.enabled && (
        <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          Raporty nie pobierają się same. Włącz „Raporty z Marketu” w Funkcjach agenta.
        </p>
      )}
      {data.pausedToday && (
        <p className="rounded-lg bg-red-200 px-3 py-2 text-sm text-red-950 dark:bg-red-900/60 dark:text-red-100">
          Trzy makra z rzędu nic nie pobrały, więc automat czeka do jutra. Zapisz logowanie jeszcze raz albo kliknij
          „Pobierz teraz”, żeby ruszył wcześniej.
        </p>
      )}

      <Form onSubmit={submit} error={null}>
        <TextField
          label="Login do Marketu"
          value={login}
          onChange={(event) => setLogin(event.target.value)}
          disabled={!canEdit}
          autoComplete="off"
        />
        <TextField
          label={data.configured ? 'Nowe hasło (puste = bez zmian)' : 'Hasło do Marketu'}
          type="password"
          value={password}
          onChange={(event) => setPassword(event.target.value)}
          disabled={!canEdit}
          noSave
        />
        {data.updatedAt && (
          <FormNote>
            Zapisane {dateTime.format(new Date(data.updatedAt))}
            {data.updatedBy ? ` przez ${data.updatedBy}` : ''}. Hasło jest zaszyfrowane i nie wraca do przeglądarki.
          </FormNote>
        )}
        {canEdit && (
          <FormActions>
            <Button
              type="button"
              variant="outline"
              loading={run.isPending}
              disabled={!data.configured}
              onClick={() =>
                run.mutate(undefined, {
                  onSuccess: () => toast.success('Sprzedaż godzinowa: makro zlecone'),
                  onError: (error) => toast.error(errorMessage(error, 'Nie udało się zlecić makra.')),
                })
              }
            >
              Pobierz teraz
            </Button>
            <Button type="submit" loading={save.isPending}>
              Zapisz
            </Button>
          </FormActions>
        )}
      </Form>

      {data.configured && (
        <ul className="divide-y rounded-lg border text-sm">
          {data.reports.map((report) => (
            <li key={report.report} className="flex flex-wrap gap-x-3 gap-y-0.5 px-3 py-2">
              <span className="font-medium">{MARKET_REPORT_TITLES[report.report]}</span>
              <span className="text-muted-foreground tabular-nums">
                {report.report === 'HOURLY_SALES'
                  ? `co godzinę, ${data.minute} min po pełnej godzinie`
                  : 'rano, po innych makrach'}
                {', '}
                {report.lastImportedAt
                  ? `ostatnio ${dateTime.format(new Date(report.lastImportedAt))}`
                  : 'jeszcze nie pobrane'}
              </span>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}
