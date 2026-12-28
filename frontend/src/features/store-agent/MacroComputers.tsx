import { toast } from 'sonner'

import { SelectField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Card } from '@/components/ui/card'
import { ApiError } from '@/lib/api'
import type { AgentMacroComputerChoice, AgentMacroJob, StoreAgent } from '@/lib/types'

import { useAgentMacroComputers, useSetAgentMacroComputer } from './api'

const AUTO = 'auto'

/** Nazwy rodzajów makr w kolejności ekranu. */
const KIND_LABELS: Record<AgentMacroJob['kind'], string> = {
  PRICE_CONTROL: 'Zmiany cen z folderu (samo)',
  PENDING_LABELS: 'Oczekujące etykiety i ceny na kasy',
  MARKET_REPORTS: 'Raporty z Marketu (komputer z programem kasowym)',
  SALES_TODAY: 'Sprzedaż za dziś z Mercalys',
  PRODUCT_FILES: 'Wczytanie nowych artykułów (samo)',
  SUPPLIER_ORIGIN: 'Przywrócenie dostawców z bazy po błędzie (samo)',
  CORRECTION: 'Korekty bonów',
  CAD_PRIORITY: 'ITM8 z cadencier',
  PLU_PRIORITY: 'PLU na kodach priorytetowych',
  DATA_UPDATE: 'Aktualizacja danych zlecona ze strony',
  INVOICE_CLOSE: 'Zamknięcie faktur',
  PROMO_ENTRY: 'Promocje z kolektora i asystenta',
  PRO_IMPORT: 'Ceny promocji z gazetki',
  PLU_CARD: 'Karta PLU ze zdjęcia',
  DEPOSIT: 'Kaucje (przyjęcie dostaw i Wprowadzanie danych)',
  PLU_CODES: 'Kody PLU z Wprowadzania danych',
  REGULAR_PRICE: 'Ceny zwykłe artykułów w promocji (Kontrola cen zakupów świeżych, mięso z bazy)',
  PROTOCOL: 'Protokoły (likwidacje, potrzeby sklepu, MM…) z kolektora i ze strony',
  INVENTORY_LOAD: 'Inwentaryzacja do Mercalys (z kolektora i ze strony)',
  MARKDOWN: 'Przeceny z karty artykułu',
  CODE_LINK: 'Dopięcie kodów (asystent, przyjęcie dostaw)',
  SALE_FIX: 'Naprawa kart artykułów z czatu asystenta',
  ARTICLE_DELETE: 'Usunięcie artykułów z czatu asystenta',
  STOCK_TRANSFER: 'Przeniesienie stanów (czat asystenta i Wprowadzanie danych)',
  BASE_CARDS: 'Kaucje i przejście na kasy z dostawy z bazy',
  BASE_RECEIVE: 'Wprowadzenie dostawy z bazy',
  BASE_CLOSE: 'Zakończenie dostawy z bazy',
  ITM8_COLLECT: 'Zbieranie brakujących ITM8',
  ITM8_APPLY: 'Uzupełnianie ITM8',
  MEA_CODES: 'Kody MEA',
}

const KINDS = Object.keys(KIND_LABELS) as AgentMacroJob['kind'][]

/**
 * Komputer dla każdego rodzaju makra: „Automatycznie” zostawia wybór serwerowi (najpierw preferowany, potem wolny),
 * wybrany komputer dostaje każde makro tego rodzaju, także te, które serwer zleca sam, i czeka na niego, gdy jest
 * wyłączony albo zajęty. Komputer wybrany przy zleceniu (kropki przy przycisku) ma pierwszeństwo.
 */
export function MacroComputers({ storeId, agents }: { storeId: string; agents: StoreAgent[] }) {
  const choices = useAgentMacroComputers(storeId)
  const save = useSetAgentMacroComputer(storeId)

  const options = [
    { value: AUTO, label: 'Automatycznie (najpierw preferowany)' },
    ...agents.map((agent) => ({
      value: agent.id,
      label: `${agent.machineName ? `${agent.name} · ${agent.machineName}` : agent.name}${agent.pausedAt ? ' (wyłączony)' : ''}`,
    })),
  ]
  const nameOf = (agentId: string | null) =>
    agentId ? (agents.find((agent) => agent.id === agentId)?.name ?? 'komputer') : 'wybór automatyczny'

  const change = (choice: AgentMacroComputerChoice, previous: string | null) =>
    save.mutate(choice, {
      onSuccess: () =>
        toast.success(`${KIND_LABELS[choice.kind]}: ${nameOf(choice.agentId)}`, {
          action: { label: 'Cofnij', onClick: () => change({ kind: choice.kind, agentId: previous }, choice.agentId) },
        }),
      onError: (error) =>
        toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać wyboru komputera.'),
    })

  return (
    <Card className="grid gap-3 p-4">
      <div className="grid gap-1">
        <h3 className="font-medium">Komputer dla makr</h3>
        <p className="text-sm text-muted-foreground">
          Na którym komputerze ma iść każdy rodzaj makra, także te, które serwer zleca sam. „Automatycznie” wybiera
          preferowany, a gdy nie działa albo jest zajęty, inny wolny. Makro z wybranym komputerem idzie tylko na niego:
          gdy nie działa, jest zablokowany albo zajęty, makro czeka. Gdy wyłączysz go na liście agentów, jego makra
          przejmują inne komputery, a po włączeniu wracają do niego. Przy zleceniu ze strony komputer wybierzesz też pod
          kropkami obok przycisku.
        </p>
      </div>
      {choices.isPending ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : choices.isError ? (
        <p className="text-sm text-red-700 dark:text-red-300">Nie udało się wczytać wyboru komputerów.</p>
      ) : (
        <div className="grid gap-3 sm:grid-cols-2">
          {KINDS.map((kind) => {
            const agentId = choices.data.find((choice) => choice.kind === kind)?.agentId ?? null
            return (
              <SelectField
                key={kind}
                label={KIND_LABELS[kind]}
                options={options}
                value={agentId ?? AUTO}
                disabled={save.isPending}
                onChange={(next) => {
                  const chosen = next === AUTO || next === '' ? null : next
                  if (chosen !== agentId) change({ kind, agentId: chosen }, agentId)
                }}
              />
            )
          })}
        </div>
      )}
    </Card>
  )
}
