import { useState } from 'react'
import { MonitorIcon, PlusIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { CopyButton } from '@/components/CopyButton'
import { Form, FormActions, SegmentedField, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Switch } from '@/components/ui/switch'
import { useCan } from '@/features/auth/api'
import { ApiError } from '@/lib/api'
import { useSaveStoreLocations, useStoreLocations } from '@/lib/store-locations'
import type { StoreAgent } from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  formatAnydeskId,
  useAddAgent,
  useAgentEnabled,
  useAgentPaused,
  useAgentSlow,
  useAgentPreferred,
  useRemoveAgent,
  useRestoreAgent,
  useStoreAgents,
} from './api'
import { MacroComputers } from './MacroComputers'
import { MarketReports } from './MarketReports'
import { PortalReports } from './PortalReports'
import { RemoteHelpButton } from './RemoteHelpButton'
import { setSystemNotificationsEnabled, systemNotificationsEnabled } from './use-live-events'

const dateTime = new Intl.DateTimeFormat('pl-PL', { dateStyle: 'short', timeStyle: 'medium' })

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Agent sklepu (Ustawienia sklepu, `STORE_AGENT`): wybór „pliki i foldery przez agenta / jak dotąd przez
 * przeglądarkę”, klucze agentów (pokazywane raz), stan online, wersja i komputer, powiadomienia systemowe. Podgląd
 * widzi agentów i wybiera preferowanego, edycja dodaje, usuwa i wyłącza na jakiś czas agentów i przełącza pracę
 * przez agenta.
 */
export function StoreAgentSettings({ storeId }: { storeId: string }) {
  const canEdit = useCan('STORE_AGENT', 'EDIT')
  const agents = useStoreAgents(storeId)
  const add = useAddAgent(storeId)
  const remove = useRemoveAgent(storeId)
  const restore = useRestoreAgent(storeId)
  const enabled = useAgentEnabled(storeId)
  const preferred = useAgentPreferred(storeId)
  const paused = useAgentPaused(storeId)
  const slow = useAgentSlow(storeId)
  const [name, setName] = useState('')
  const [newKey, setNewKey] = useState<{ name: string; key: string } | null>(null)

  if (agents.isPending) return <LoadingPanel className="h-72 rounded-xl" />
  if (agents.isError) {
    return (
      <p className="text-sm text-red-700 dark:text-red-300">
        {errorMessage(agents.error, 'Nie udało się wczytać agentów.')}
      </p>
    )
  }
  const data = agents.data
  const active = data.agents.filter((agent) => !agent.deletedAt)
  const removed = data.agents.filter((agent) => agent.deletedAt)
  const online = active.some((agent) => agent.online && !agent.pausedAt)

  const submit = () => {
    const value = name.trim()
    if (!value) return
    add.mutate(value, {
      onSuccess: (result) => {
        const created = result.agents.find((agent) => agent.key)
        if (created?.key) setNewKey({ name: created.name, key: created.key })
        setName('')
      },
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się dodać agenta.')),
    })
  }

  // Preferowany jest najwyżej jeden, więc „Cofnij” po wyborze oddaje to poprzedniemu.
  const setPreferred = (agent: StoreAgent, value: boolean) => {
    const previous = active.find((other) => other.preferred && other.id !== agent.id)
    const undo = value && previous ? { id: previous.id, preferred: true } : { id: agent.id, preferred: !value }
    preferred.mutate(
      { id: agent.id, preferred: value },
      {
        onSuccess: () =>
          toast.success(
            value
              ? `${agent.name} przejmie pilnowanie folderów, gdy tylko będzie online.`
              : `${agent.name} nie jest już preferowany.`,
            { action: { label: 'Cofnij', onClick: () => preferred.mutate(undo) } },
          ),
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać ustawienia.')),
      },
    )
  }

  const setWorking = (agent: StoreAgent, working: boolean) =>
    paused.mutate(
      { id: agent.id, paused: !working },
      {
        onSuccess: () =>
          toast.success(
            working
              ? `${agent.name} jest włączony i znów przyjmuje pracę.`
              : `${agent.name} jest wyłączony: nie dostanie plików ani makr, dopóki go nie włączysz.`,
            { action: { label: 'Cofnij', onClick: () => paused.mutate({ id: agent.id, paused: working }) } },
          ),
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać ustawienia.')),
      },
    )

  const setSlow = (agent: StoreAgent, value: boolean) =>
    slow.mutate(
      { id: agent.id, slow: value },
      {
        onSuccess: () =>
          toast.success(
            value
              ? `${agent.name}: od następnego makra czekanie na okna i strony trwa do 3 razy dłużej.`
              : `${agent.name}: makra wracają do zwykłych limitów czasu.`,
            { action: { label: 'Cofnij', onClick: () => slow.mutate({ id: agent.id, slow: !value }) } },
          ),
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać ustawienia.')),
      },
    )

  const removeAgent = (agent: StoreAgent) =>
    remove.mutate(agent.id, {
      onSuccess: () =>
        toast.success(`Usunięto agenta ${agent.name}. Jego klucz już nie działa.`, {
          action: { label: 'Przywróć', onClick: () => restore.mutate(agent.id) },
        }),
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się usunąć agenta.')),
    })

  return (
    <div className="grid gap-4">
      <Card className="grid gap-4 p-4">
        <div className="flex items-start justify-between gap-4">
          <div className="grid gap-1">
            <h3 className="font-medium">Praca z folderami sklepu</h3>
            <p className="text-sm text-muted-foreground">
              {data.enabled
                ? 'Przez agenta: gdy agent jest online, zapisuje pliki dla programu sklepu i pilnuje folderów (ceny z kasy, zmiany cen, dziennik ATHOS). Gdy jest offline, wszystko wraca do przeglądarki.'
                : 'Przez przeglądarkę, jak dotąd: każdy komputer zapisuje do folderów wybranych w przeglądarce i sprawdza je co kilka minut.'}
            </p>
          </div>
          <Switch
            aria-label="Praca z folderami przez agenta sklepu"
            checked={data.enabled}
            disabled={enabled.isPending || !canEdit}
            onCheckedChange={(checked) =>
              enabled.mutate(checked, {
                onSuccess: () =>
                  toast.success(
                    checked ? 'Sklep pracuje z folderami przez agenta' : 'Sklep pracuje z folderami przez przeglądarkę',
                  ),
                onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać ustawienia.')),
              })
            }
          />
        </div>
        {data.enabled && !online && (
          <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
            Żaden włączony agent nie jest teraz online, więc pliki zapisuje przeglądarka, jak dotąd.
          </p>
        )}
        <NotificationsToggle />
      </Card>

      <MercalysLanes storeId={storeId} canEdit={canEdit} />

      <MarketReports storeId={storeId} canEdit={canEdit} />

      <PortalReports storeId={storeId} canEdit={canEdit} />

      {newKey && (
        <Card className="grid gap-3 border-emerald-500 p-4">
          <h3 className="font-medium">Klucz agenta „{newKey.name}”</h3>
          <p className="text-sm text-muted-foreground">
            Skopiuj go teraz i wklej w agencie przy pierwszym uruchomieniu. Później nie da się go już zobaczyć (można
            dodać nowego agenta).
          </p>
          <div className="flex items-center gap-2 rounded-lg bg-muted px-3 py-2 font-mono text-sm break-all">
            <span className="flex-1">{newKey.key}</span>
            <CopyButton value={newKey.key} label="Skopiuj klucz" />
          </div>
          <div>
            <Button variant="outline" size="sm" onClick={() => setNewKey(null)}>
              Gotowe
            </Button>
          </div>
        </Card>
      )}

      <Card className="grid gap-3 p-4">
        <div className="grid gap-1">
          <h3 className="font-medium">Agenci</h3>
          {active.length > 0 && (
            <p className="text-sm text-muted-foreground">
              Przełącznik „Włączony” odstawia komputer na jakiś czas: agent na nim działa dalej i nadal można się z nim
              połączyć zdalnie, ale nie zapisuje plików, nie pilnuje folderów i nie dostaje makr. Makro, które już trwa,
              dokończy.
            </p>
          )}
          {active.length > 1 && (
            <p className="text-sm text-muted-foreground">
              Pliki zapisuje każdy włączony komputer. Folderów pilnuje i dane z Mercalys aktualizuje tylko główny agent.
              Gdy przestanie działać, przejmuje to inny komputer, a preferowany odbiera tę rolę od razu, gdy tylko jest
              online. Makra też idą na preferowany, a na inny komputer tylko wtedy, gdy preferowany nie działa, jest
              zablokowany albo zajęty (inny komputer dla wybranych makr ustawisz niżej). Preferowany może być jeden:
              wybierz komputer w biurze, nie kasę.
            </p>
          )}
        </div>
        {data.latestVersion && <VersionSummary agents={active} latest={data.latestVersion} />}
        {active.length === 0 ? (
          <p className="text-sm text-muted-foreground">
            Brak agentów. Dodaj agenta, skopiuj klucz i uruchom program agenta na komputerze w sklepie (z „Do
            pobrania”).
          </p>
        ) : (
          <ul className="grid gap-2">
            {active.map((agent) => (
              <li key={agent.id} className="flex items-start gap-3 rounded-xl border px-3 py-2.5 text-sm">
                <MonitorIcon aria-hidden className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
                <div className="grid min-w-0 flex-1 gap-1">
                  <p className="flex flex-wrap items-center gap-2 font-medium">
                    {agent.name}
                    <Badge
                      className={cn(
                        agent.online
                          ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'
                          : 'bg-muted text-foreground',
                      )}
                    >
                      {agent.online ? 'online' : 'offline'}
                    </Badge>
                    {agent.pausedAt && (
                      <Badge
                        className="bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100"
                        title="Nie zapisuje plików, nie pilnuje folderów i nie dostaje makr"
                      >
                        wyłączony
                      </Badge>
                    )}
                    {agent.leader && agent.online && !agent.pausedAt && (
                      <Badge
                        className="bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100"
                        title="Pilnuje folderów i aktualizuje dane z Mercalys"
                      >
                        główny
                      </Badge>
                    )}
                    {agent.lastVersion && (
                      <span className="text-xs text-muted-foreground">wersja {agent.lastVersion}</span>
                    )}
                    {agent.lastVersion && data.latestVersion && olderVersion(agent.lastVersion, data.latestVersion) && (
                      <Badge
                        className="bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100"
                        title="Nową wersję komputer weźmie przy następnym włączeniu, gdy plik w P:\Production\INTERMANAGE\AGENT jest już podmieniony"
                      >
                        czeka na {data.latestVersion}
                      </Badge>
                    )}
                  </p>
                  <p className="text-xs text-muted-foreground">
                    {agent.machineName ? `Komputer ${agent.machineName}` : 'Jeszcze się nie połączył'}
                    {agent.machineUser && ` · ${agent.machineUser}`}
                    {agent.lastSeenAt && ` · ostatni kontakt ${dateTime.format(new Date(agent.lastSeenAt))}`}
                  </p>
                  {agent.pausedAt && (
                    <p className="text-xs text-muted-foreground">
                      Wyłączony {dateTime.format(new Date(agent.pausedAt))}
                      {agent.pausedBy && ` · ${agent.pausedBy}`}
                    </p>
                  )}
                  {agent.anydeskId && (
                    <p className="flex items-center gap-1 text-xs text-muted-foreground">
                      AnyDesk {formatAnydeskId(agent.anydeskId)}
                      <CopyButton value={agent.anydeskId} label="Skopiuj ID AnyDeska" />
                    </p>
                  )}
                </div>
                {canEdit && agent.online && (
                  <RemoteHelpButton storeId={storeId} agent={agent} refetch={agents.refetch} />
                )}
                <div className="grid shrink-0 gap-1.5 self-center text-xs text-muted-foreground">
                  <label className="flex items-center justify-between gap-2">
                    Włączony
                    <Switch
                      aria-label={`Agent ${agent.name} włączony`}
                      checked={!agent.pausedAt}
                      disabled={paused.isPending || !canEdit}
                      onCheckedChange={(checked) => setWorking(agent, checked)}
                    />
                  </label>
                  <label className="flex items-center justify-between gap-2">
                    Preferowany
                    <Switch
                      aria-label={`Agent ${agent.name} preferowany na głównego`}
                      checked={agent.preferred}
                      disabled={preferred.isPending || !!agent.pausedAt}
                      onCheckedChange={(checked) => setPreferred(agent, checked)}
                    />
                  </label>
                  <label
                    className="flex items-center justify-between gap-2"
                    title="Dla komputera, który się zacina, np. maszyny wirtualnej: makra czekają na okna, strony i pliki do 3 razy dłużej i ruszają też wtedy, gdy zgłasza zablokowany ekran"
                  >
                    Powolny komputer
                    <Switch
                      aria-label={`Agent ${agent.name}: powolny komputer`}
                      checked={agent.slow}
                      disabled={slow.isPending || !canEdit}
                      onCheckedChange={(checked) => setSlow(agent, checked)}
                    />
                  </label>
                </div>
                {canEdit && (
                  <Button
                    variant="ghost"
                    size="icon-sm"
                    aria-label={`Usuń agenta ${agent.name}`}
                    title="Usuń agenta (klucz przestaje działać)"
                    onClick={() => removeAgent(agent)}
                    disabled={remove.isPending}
                  >
                    <Trash2Icon aria-hidden />
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}
        {canEdit && (
          <Form
            onSubmit={(event) => {
              event.preventDefault()
              submit()
            }}
          >
            <TextField
              label="Nazwa nowego agenta, np. Komputer biuro"
              value={name}
              onChange={(event) => setName(event.target.value)}
              maxLength={100}
            />
            <FormActions>
              <Button type="submit" loading={add.isPending} disabled={!name.trim()}>
                <PlusIcon aria-hidden />
                Dodaj agenta
              </Button>
            </FormActions>
          </Form>
        )}
        {canEdit && removed.length > 0 && (
          <div className="grid gap-1 border-t pt-3">
            <p className="text-xs font-medium text-muted-foreground">Usunięci</p>
            {removed.map((agent) => (
              <div key={agent.id} className="flex items-center justify-between gap-2 text-sm text-muted-foreground">
                <span>{agent.name}</span>
                <Button variant="ghost" size="sm" onClick={() => restore.mutate(agent.id)} disabled={restore.isPending}>
                  Przywróć
                </Button>
              </div>
            ))}
          </div>
        )}
      </Card>

      {active.length > 1 && <MacroComputers storeId={storeId} agents={active} />}
    </div>
  )
}

/** Ile komputerów ma już wersję agenta z „Do pobrania”; liczą się te, które się kiedyś połączyły. */
function VersionSummary({ agents, latest }: { agents: StoreAgent[]; latest: string }) {
  const connected = agents.filter((agent) => agent.lastVersion)
  if (connected.length === 0) return null
  const waiting = connected.filter((agent) => agent.lastVersion && olderVersion(agent.lastVersion, latest))
  if (waiting.length === 0) {
    return (
      <p className="rounded-lg bg-emerald-200 px-3 py-2 text-sm text-emerald-950 dark:bg-emerald-900/60 dark:text-emerald-100">
        Wszystkie komputery mają wersję {latest} albo nowszą.
      </p>
    )
  }
  return (
    <div className="grid gap-1 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
      <p className="font-medium">
        Wersję {latest} ma {connected.length - waiting.length} z {connected.length} komputerów
      </p>
      <p>
        Czekają: {waiting.map((agent) => `${agent.name} (${agent.lastVersion})`).join(', ')}. Wystarczy raz podmienić
        plik IntermanageAgent.exe w P:\Production\INTERMANAGE\AGENT (stary najpierw przenazwij), a każdy komputer weźmie
        nowy przy następnym włączeniu.
      </p>
    </div>
  )
}

function NotificationsToggle() {
  const supported = typeof Notification !== 'undefined'
  const [on, setOn] = useState(() => supported && systemNotificationsEnabled() && Notification.permission === 'granted')
  if (!supported) return null
  return (
    <div className="flex items-start justify-between gap-4 border-t pt-3">
      <div className="grid gap-1">
        <h3 className="text-sm font-medium">Powiadomienia systemowe w tej przeglądarce</h3>
        <p className="text-sm text-muted-foreground">
          Gdy karta z aplikacją jest w tle: program sklepu wczytał zmianę cen, agent nie zapisał pliku, agent przestał
          działać.
        </p>
      </div>
      <Switch
        aria-label="Powiadomienia systemowe"
        checked={on}
        onCheckedChange={async (checked) => {
          if (!checked) {
            setSystemNotificationsEnabled(false)
            setOn(false)
            return
          }
          const permission = await Notification.requestPermission()
          if (permission !== 'granted') {
            toast.error('Przeglądarka nie pozwoliła na powiadomienia. Zezwól na nie przy pasku adresu.')
            return
          }
          setSystemNotificationsEnabled(true)
          setOn(true)
        }}
      />
    </div>
  )
}

/** Czy wersja agenta (np. 1.4.0) jest starsza niż wersja z paczki (np. 1.5.0). */
function olderVersion(current: string, latest: string) {
  const parts = (text: string) =>
    text
      .replace(/^v/i, '')
      .split('.')
      .map((part) => Number.parseInt(part, 10) || 0)
  const a = parts(current)
  const b = parts(latest)
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    if ((a[i] ?? 0) !== (b[i] ?? 0)) return (a[i] ?? 0) < (b[i] ?? 0)
  }
  return false
}

/** Ścieżka sklepu z liczbą Mercalys naraz (jak `AgentDataUpdateService.MERCALYS_KEY`); pusta = każdy komputer sam. */
const MERCALYS_KEY = 'import:mercalys'

const LANE_OPTIONS = [
  { value: '', label: 'Jak na komputerze' },
  { value: '1', label: '1' },
  { value: '2', label: '2 naraz' },
  { value: '3', label: '3 naraz' },
]

/**
 * Na ilu Mercalys naraz idzie aktualizacja danych: ustawione tutaj obowiązuje wszystkie komputery sklepu (przy
 * starcie, z menu ikony i zleconą ze strony), bez ustawienia każdy komputer bierze swoje z okna ustawień agenta.
 */
function MercalysLanes({ storeId, canEdit }: { storeId: string; canEdit: boolean }) {
  const locations = useStoreLocations(storeId)
  const save = useSaveStoreLocations(storeId)
  const stored = locations.data?.[MERCALYS_KEY] ?? ''
  const value = ['1', '2', '3'].includes(stored) ? stored : ''
  const change = (next: string, previous = value) =>
    save.mutate(
      { [MERCALYS_KEY]: next },
      {
        onSuccess: () =>
          toast.success(
            next
              ? `Aktualizacja danych na ${next === '1' ? '1 Mercalys' : `${next} Mercalys naraz`} na wszystkich komputerach`
              : 'Każdy komputer bierze liczbę Mercalys ze swoich ustawień',
            { action: { label: 'Cofnij', onClick: () => change(previous, next) } },
          ),
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać ustawienia.')),
      },
    )
  return (
    <Card className="grid gap-3 p-4">
      <div className="grid gap-1">
        <h3 className="font-medium">Aktualizacja danych z Mercalys</h3>
        <p className="text-sm text-muted-foreground">
          Na ilu Mercalys naraz komputer zapisuje raporty. Mercalys długo przygotowuje raport, więc kilka okien skraca
          aktualizację. Wybór tutaj obowiązuje wszystkie komputery sklepu: przy starcie, z menu ikony agenta i zleconą
          ze strony. „Jak na komputerze” zostawia wybór w ustawieniach agenta na każdym komputerze (ze strony wtedy 1).
          Kilka Mercalys naraz wymaga RetiloDo od 0.73; starszy robi raporty po kolei.
        </p>
      </div>
      <SegmentedField
        label="Mercalys naraz"
        options={LANE_OPTIONS.map((option) => ({ ...option, disabled: !canEdit || save.isPending }))}
        value={value}
        onChange={(next) => {
          if (next !== value) change(next)
        }}
      />
    </Card>
  )
}
