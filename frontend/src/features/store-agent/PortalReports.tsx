import { useState } from 'react'
import { toast } from 'sonner'

import { Form, FormActions, FormNote, SwitchField, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { ApiError } from '@/lib/api'
import type { PortalSettings, PortalTask, PortalTaskKind, PortalTaskStatus } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useCheckPortal, usePortalSettings, useSavePortalSettings } from './api'

const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'short' })

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

const KINDS: { kind: PortalTaskKind; label: string }[] = [
  { kind: 'INCIDENTS', label: 'Wykaz incydentów' },
  { kind: 'LOYALTY', label: 'Wierność' },
  { kind: 'PRICE_MAINTENANCE', label: 'Utrzymywanie cen' },
  { kind: 'PRODUCE_LEAFLETS', label: 'Formularze warzyw' },
]

const KIND_LABEL = Object.fromEntries(KINDS.map(({ kind, label }) => [kind, label])) as Record<PortalTaskKind, string>

const STATUS: Record<PortalTaskStatus, { label: string; className: string }> = {
  WAITING: { label: 'Czeka', className: 'bg-amber-200 text-amber-950 dark:bg-amber-900/60 dark:text-amber-100' },
  RUNNING: { label: 'Trwa', className: 'bg-sky-200 text-sky-950 dark:bg-sky-900/60 dark:text-sky-100' },
  DONE: { label: 'Gotowe', className: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/60 dark:text-emerald-100' },
  FAILED: { label: 'Błąd', className: 'bg-red-200 text-red-950 dark:bg-red-900/60 dark:text-red-100' },
}

/**
 * Raporty ze stron WWW portalu Grupy Muszkieterów (Ustawienia sklepu → Agent sklepu): portal wpuszcza konto sklepu
 * tylko z sieci sklepu, więc pobiera je główny agent. Logowanie sklepu (hasło nie wraca do przeglądarki), „Sprawdź
 * teraz” i ostatnie sprawdzenia.
 */
export function PortalReports({ storeId, canEdit }: { storeId: string; canEdit: boolean }) {
  const settings = usePortalSettings(storeId)

  if (settings.isPending) return <LoadingPanel className="h-64 rounded-xl" />
  if (settings.isError) {
    return (
      <Card className="p-4 text-sm text-red-700 dark:text-red-300">
        {errorMessage(settings.error, 'Nie udało się wczytać ustawień portalu.')}
      </Card>
    )
  }
  return <PortalReportsCard storeId={storeId} canEdit={canEdit} data={settings.data} />
}

function PortalReportsCard({ storeId, canEdit, data }: { storeId: string; canEdit: boolean; data: PortalSettings }) {
  const save = useSavePortalSettings(storeId)
  const check = useCheckPortal(storeId)
  const [login, setLogin] = useState(data.login ?? '')
  const [password, setPassword] = useState('')
  const [sowaLogin, setSowaLogin] = useState(data.sowaLogin ?? '')
  const [sowaPassword, setSowaPassword] = useState('')
  const [enabled, setEnabled] = useState(data.configured ? data.enabled : true)

  const submit = (event: React.FormEvent) => {
    event.preventDefault()
    if (!login.trim()) {
      toast.error('Podaj login do portalu')
      return
    }
    if (!data.configured && !password) {
      toast.error('Podaj hasło do portalu')
      return
    }
    if (sowaLogin.trim() && !data.sowaLogin && !sowaPassword) {
      toast.error('Podaj hasło do SOWA')
      return
    }
    save.mutate(
      { login: login.trim(), password, enabled, sowaLogin: sowaLogin.trim(), sowaPassword },
      {
        onSuccess: () => {
          setPassword('')
          setSowaPassword('')
          toast.success(enabled ? 'Zapisano logowanie do portalu' : 'Zapisano, pobieranie z portalu wyłączone')
        },
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać logowania.')),
      },
    )
  }

  const checkNow = (kind: PortalTaskKind) =>
    check.mutate(kind, {
      onSuccess: () => toast.success(`${KIND_LABEL[kind]}: główny agent sprawdzi portal za chwilę`),
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się zlecić sprawdzenia.')),
    })

  const ready = data.configured && data.enabled

  return (
    <Card className="grid gap-4 p-4">
      <div className="grid gap-1">
        <h3 className="font-medium">Raporty z portalu Grupy Muszkieterów</h3>
        <p className="text-sm text-muted-foreground">
          Portal wpuszcza konto sklepu tylko z sieci sklepu, więc raporty pobiera główny agent: wykaz incydentów po
          każdym zakończeniu dostawy z bazy i plik utrzymywania cen gazetki od poniedziałku do czwartku co ok. 2 godziny
          dla całej sieci (wczytuje się do Opracowania gazetki w każdym sklepie z logowaniem). Wierność liczymy sami w
          Raportach sprzedaży; raport z portalu można pobrać przyciskiem, żeby porównać wyniki. Z kontem SOWA agent
          pobiera też raz dziennie warzywa z nadchodzących gazetek do Zamówienia warzyw, wspólne dla wszystkich sklepów.
        </p>
      </div>
      {!data.agentReady && (
        <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
          Wymaga agenta od wersji {data.minAgentVersion} na komputerze sklepu. Do tego czasu sprawdzenia czekają.
        </p>
      )}

      <Form onSubmit={submit} error={null}>
        <TextField
          label="Login do portalu"
          value={login}
          onChange={(event) => setLogin(event.target.value)}
          disabled={!canEdit}
          autoComplete="off"
        />
        <TextField
          label={data.configured ? 'Nowe hasło (puste = bez zmian)' : 'Hasło do portalu'}
          type="password"
          value={password}
          onChange={(event) => setPassword(event.target.value)}
          disabled={!canEdit}
          noSave
        />
        <TextField
          label="Login do SOWA (nieobowiązkowy)"
          value={sowaLogin}
          onChange={(event) => setSowaLogin(event.target.value)}
          disabled={!canEdit}
          autoComplete="off"
        />
        {sowaLogin.trim() !== '' && (
          <TextField
            label={data.sowaLogin ? 'Nowe hasło do SOWA (puste = bez zmian)' : 'Hasło do SOWA'}
            type="password"
            value={sowaPassword}
            onChange={(event) => setSowaPassword(event.target.value)}
            disabled={!canEdit}
            noSave
          />
        )}
        {data.sowaLogin && !data.sowaAgentReady && (
          <FormNote>
            Formularze warzyw wymagają agenta od wersji {data.minSowaAgentVersion} na komputerze sklepu.
          </FormNote>
        )}
        <SwitchField
          label="Pobieraj raporty z portalu"
          description="Wyłączone: agent nie loguje się do portalu, a raporty wgrywa się ręcznie, jak dotąd."
          checked={enabled}
          onCheckedChange={setEnabled}
          disabled={!canEdit}
        />
        {data.updatedAt && (
          <FormNote>
            Zapisane {dateTime.format(new Date(data.updatedAt))}
            {data.updatedBy ? ` przez ${data.updatedBy}` : ''}. Hasło jest zaszyfrowane i nie wraca do przeglądarki.
          </FormNote>
        )}
        {canEdit && (
          <FormActions>
            <Button type="submit" loading={save.isPending}>
              Zapisz
            </Button>
          </FormActions>
        )}
      </Form>

      {canEdit && (
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-sm text-muted-foreground">Sprawdź teraz:</span>
          {KINDS.map(({ kind, label }) => (
            <Button
              key={kind}
              variant="outline"
              size="sm"
              disabled={!ready || check.isPending || (kind === 'PRODUCE_LEAFLETS' && !data.sowaLogin)}
              onClick={() => checkNow(kind)}
            >
              {label}
            </Button>
          ))}
        </div>
      )}

      {data.tasks.length > 0 && (
        <div className="grid gap-2">
          <h4 className="text-sm font-medium">Ostatnie sprawdzenia</h4>
          <ul className="divide-y rounded-lg border">
            {data.tasks.map((task) => (
              <TaskRow key={task.id} task={task} />
            ))}
          </ul>
        </div>
      )}
    </Card>
  )
}

function TaskRow({ task }: { task: PortalTask }) {
  const status = STATUS[task.status]
  const at = task.finishedAt ?? task.startedAt ?? task.dueAt
  return (
    <li className="grid gap-1 px-3 py-2 text-sm sm:grid-cols-[10rem_6rem_8rem_1fr] sm:items-baseline sm:gap-3">
      <span className="font-medium">{KIND_LABEL[task.kind]}</span>
      <span className={cn('w-fit rounded-md px-2 py-0.5 text-xs font-medium', status.className)}>{status.label}</span>
      <span className="text-muted-foreground tabular-nums">{dateTime.format(new Date(at))}</span>
      <span className="text-muted-foreground">
        {task.status === 'WAITING' || task.status === 'RUNNING' ? task.reason : task.message}
      </span>
    </li>
  )
}
