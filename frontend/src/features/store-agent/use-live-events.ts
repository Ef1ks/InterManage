import { useEffect, useRef } from 'react'
import { useNavigate } from 'react-router'
import { useQueryClient, type QueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'

import { markLoadedByHand, resumeLabel, resumeMacro, retryMacro } from '@/features/agent-macros/api'
import { flushOutbox, startOutbox } from '@/features/chat/outbox'
import { hasPermission, useCurrentUser } from '@/features/auth/api'
import { basePath, LOAD_PARAM } from '@/features/base-delivery/paths'
import { formatDocumentDate } from '@/features/documents/format'
import { REPORT_TITLES } from '@/features/imports/import-sources'
import { leafletPath } from '@/features/leaflet/paths'
import { useCurrentStore } from '@/features/stores/current-store'
import { transferPaths } from '@/features/transfers/paths'
import { api, ApiError } from '@/lib/api'
import { emitDraftsChanged, productFilesToast } from '@/lib/draft-events'
import { connectLive, onLiveMessage, type LiveMessage } from '@/lib/live-events'

import { agentsKey, useAgentStatus } from './api'

/*
 * Wiadomości na żywo w układzie aplikacji: jedno połączenie z bieżącym sklepem (lib/live-events), a każda wiadomość
 * odświeża tylko zapytania swojego tematu, nie wszystkie. Do tego krótkie powiadomienia: toast w aplikacji, a gdy
 * karta jest w tle i ktoś włączył je w Ustawieniach sklepu → Agent sklepu, powiadomienie systemowe.
 */

const NOTIFICATIONS_KEY = 'intermanage.agentNotifications'

export function systemNotificationsEnabled(): boolean {
  try {
    return localStorage.getItem(NOTIFICATIONS_KEY) === '1'
  } catch {
    return false
  }
}

export function setSystemNotificationsEnabled(enabled: boolean) {
  try {
    if (enabled) localStorage.setItem(NOTIFICATIONS_KEY, '1')
    else localStorage.removeItem(NOTIFICATIONS_KEY)
  } catch {
    // Bez localStorage ustawienie nie zostaje.
  }
}

function notify(title: string, body: string | undefined, tag: string) {
  if (document.visibilityState === 'visible' || !systemNotificationsEnabled()) return
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return
  try {
    // Ten sam `tag` w kilku kartach: przeglądarka pokazuje jedno powiadomienie.
    new Notification(title, { body, tag, icon: '/favicon.svg' })
  } catch {
    // Niektóre przeglądarki pozwalają na powiadomienia tylko z service workera.
  }
}

type Tone = 'message' | 'success' | 'warning' | 'error'

/** Błąd zostaje na ekranie dłużej (30 s), bo ktoś musi na niego zareagować; potem jest w dzwonku i w „Pracy komputera sklepu” w nagłówku. */
const DURATION: Record<Tone, number> = { message: 6_000, success: 6_000, warning: 15_000, error: 30_000 }

function announce(
  title: string,
  body: string | undefined,
  tag: string,
  tone: Tone = 'message',
  action?: { label: string; onClick: () => void },
) {
  toast[tone](title, { description: body, id: tag, duration: action ? 30_000 : DURATION[tone], action })
  notify(title, body, tag)
}

const text = (value: unknown) => (typeof value === 'string' && value ? value : undefined)

export function useLiveEvents() {
  const me = useCurrentUser()
  const store = useCurrentStore()
  const queryClient = useQueryClient()
  const storeId = store?.id
  const userId = me?.id
  // O pracy agenta dowiadują się osoby, które z niej korzystają, a nie każdy z dostępem do sklepu.
  const hearsAgent = hasPermission(me, 'DATA_TOOLS') || hasPermission(me, 'IMPORTS') || hasPermission(me, 'STORE_AGENT')
  const hearsCollectors = hasPermission(me, 'COLLECTOR_LISTS') || hasPermission(me, 'COLLECTOR_PROMOTIONS')
  // Bony z bazy wprowadza ten, kto wprowadza faktury; faktury przy przyjęciach widzi ten, kto ma dokumenty.
  const hearsBaseDeliveries = hasPermission(me, 'BASE_DELIVERY')
  const hearsDocuments = hasPermission(me, 'DOCUMENTS')
  const hearsTransfers = hasPermission(me, 'TRANSFERS')
  const entersTransfers = hasPermission(me, 'TRANSFERS', 'EDIT')
  // Wznowienie nieudanego makra od kroku, na którym stanęło, prosto z powiadomienia.
  const resumes = hasPermission(me, 'DATA_TOOLS', 'EDIT')
  const navigate = useNavigate()
  const navigateRef = useRef(navigate)
  useEffect(() => {
    navigateRef.current = navigate
  }, [navigate])
  useAgentStatus(storeId)

  useEffect(() => {
    if (!storeId || !userId) return
    return connectLive(storeId, userId)
  }, [storeId, userId])

  // Kolejka wysyłki czatu (bez sieci): działa na każdej stronie, nie tylko w czacie.
  useEffect(() => {
    startOutbox(queryClient, userId ?? null)
  }, [queryClient, userId])

  useEffect(
    () =>
      onLiveMessage((messageStore, message: LiveMessage) => {
        const invalidate = (...key: string[]) =>
          void queryClient.invalidateQueries({ queryKey: ['stores', messageStore, ...key] })
        switch (message.topic) {
          case 'product-code-links':
            // Makro dopięcia kodu ruszyło albo skończyło: lista kodów i pytanie pod odpowiedzią asystenta.
            invalidate('product-code-links')
            invalidate('assistant')
            break
          case 'plu-codes':
            // Kod PLU z asystenta albo karty artykułu: dopięty kod 24, makro ruszyło albo skończyło.
            invalidate('assistant')
            invalidate('plu-codes')
            break
          case 'promotion-requests':
            // Promocje i zmiany cen: makro zlecone, skończone albo anulowane.
            invalidate('assistant')
            invalidate('promotion-requests')
            break
          case 'sale-fixes':
            // Naprawa kart z asystenta: makro zlecone, skończone albo anulowane.
            invalidate('assistant')
            break
          case 'transfer-notes':
            // MM między sklepami: nowa, przeliczona, przyjęta, z różnicą albo z dokumentem z raportu.
            invalidate('transfer-notes')
            invalidate('incoming-transfers')
            invalidate('assistant')
            // Nowa MM i ponowne liczenie są dla magazyniera, przyjęcie na komputerze i różnice dla biura.
            if (message.action === 'notice' && (message.audience === 'COUNTING' ? hearsTransfers : entersTransfers)) {
              announce(
                text(message.title) ?? 'MM między sklepami',
                text(message.body),
                `transfer-notes:${String(message.id)}`,
                'message',
                { label: 'Pokaż MM', onClick: () => navigateRef.current(transferPaths.panel) },
              )
            }
            break
          case 'stock-transfers':
            // Przeniesienie stanów z asystenta: makro zlecone, skończone, anulowane albo sprawdzone przez osobę.
            invalidate('assistant')
            break
          case 'store-protocols':
            // Protokół z asystenta: makro zlecone, skończone albo anulowane.
            invalidate('assistant')
            break
          case 'article-deletions':
            // Usunięcie artykułów z asystenta: makro zlecone, skończone, anulowane, kody poszły do dopięcia.
            invalidate('assistant')
            break
          case 'new-articles':
            // Zakładana kartoteka ruszyła dalej: lista i propozycja pod odpowiedzią asystenta.
            invalidate('new-articles')
            // Po raporcie kartoteki kalkulacja nowego wyrobu dostaje założony artykuł.
            invalidate('price-calculations')
            invalidate('assistant')
            break
          case 'file-queue':
            invalidate('file-queue')
            if (message.action === 'failed' && message.by === 'agent') {
              announce(
                `Agent nie zapisał pliku ${String(message.fileName ?? '')}`,
                text(message.error),
                `file-queue:${String(message.id)}`,
                'error',
              )
            }
            break
          case 'collector-lists':
            invalidate('collector-lists')
            // Inwentaryzacja i zamówienie z kolektora robią plik dla programu sklepu (licznik w menu).
            invalidate('collector-files')
            invalidate('inventories')
            if (message.action === 'received' && hearsCollectors) {
              const { title, body, tone } = collectorList(message)
              announce(title, body, `collector-list:${String(message.id)}`, tone)
            }
            if (message.action === 'promotion' && hearsCollectors) {
              announce(
                `Promocje z kolektora: ${text(message.collector) ?? ''}`,
                message.macro
                  ? `Artykułów: ${String(message.lines)}. Komputer sklepu ustawi je w Mercalys, potem cenówki.`
                  : `Artykułów: ${String(message.lines)}. Wstaw je w Kolektory, Promocje z kolektorów.`,
                `collector-promotion:${String(message.id)}`,
                'success',
              )
            }
            break
          case 'price-files':
            invalidate('price-files')
            break
          case 'produce':
            // Nowa dostawa w Kontroli cen zakupów świeżych (zapisany plik XML faktury, dostawa z bazy) albo zmiana cen
            // na innym komputerze: tabela od razu, bez czekania na odświeżenie co minutę.
            invalidate('produce')
            break
          case 'deliveries':
            // Zmiana dostawy w Nowych dostawach (zgłoszenie z telefonu, faktura z automatu, podgląd, zapis przez
            // komputer sklepu): status od razu, bez czekania na odświeżenie.
            invalidate('deliveries')
            break
          case 'base-delivery':
            invalidate('base-deliveries')
            if (message.action === 'fetched' && hearsBaseDeliveries) {
              const id = String(message.id)
              const date = text(message.deliveryDate)
              announce(
                `Nowy dokument z bazy: bon ${String(message.number ?? '')}`,
                `${date ? `Dostawa ${formatDocumentDate(date)}, ` : ''}${String(message.lines)} linii na ${String(message.carriers)} nośnikach. Pobrany z portalu, czeka na wczytanie.`,
                `base-delivery:${id}`,
                'success',
                {
                  label: 'Wczytaj',
                  onClick: () => navigateRef.current(`${basePath}?${LOAD_PARAM}=${encodeURIComponent(id)}`),
                },
              )
            }
            break
          case 'documents':
            invalidate('documents')
            invalidate('ksef')
            // Przyjęcie PZ z tą fakturą zmienia stan dostawy („już wprowadzona”).
            invalidate('deliveries')
            if (message.action === 'auto-linked' && hearsDocuments) {
              const count = Number(message.count) || 0
              const delivery = message.type === 'PZ'
              announce(
                delivery
                  ? `Przypięto automatycznie faktury do przyjęć: ${count}`
                  : `Przypięto automatycznie faktury korygujące do korekt: ${count}`,
                'Ten sam dostawca i kwota co do grosza. Odpiąć można w dokumencie.',
                `auto-linked:${String(message.type)}`,
              )
            }
            break
          case 'leaflet':
            // Plik „UTRZYMYWANIE CEN” z portalu wczytany do Opracowania gazetki: lista, licznik w menu i powiadomienie
            // dla tych, którzy gazetkę opracowują (edycja wprowadzania danych).
            invalidate('leaflets')
            if (message.action === 'portal' && resumes) {
              const id = String(message.id)
              const number = `${String(message.week)}/${String(message.year)}`
              announce(
                message.update === true
                  ? `Aktualizacja gazetki ${number} z portalu`
                  : `Nowa gazetka ${number} z portalu`,
                'Utrzymywanie cen wczytane do Opracowania gazetki.',
                `leaflet:${id}`,
                'success',
                {
                  label: 'Otwórz',
                  onClick: () => navigateRef.current(`${leafletPath}?gazetka=${encodeURIComponent(id)}`),
                },
              )
            }
            break
          case 'price-control':
            invalidate('data-entry', 'price-control-files')
            invalidate('data-entry', 'price-control-pending')
            if (message.action === 'loaded') {
              const supplier = typeof message.supplier === 'string' ? ` ${message.supplier}` : ''
              announce(`Program sklepu wczytał zmianę cen${supplier}`, undefined, `price-control:${String(message.id)}`)
            }
            break
          case 'staff-time':
            // Odbicie z kiosku, przerwa albo decyzja: karty Czasu pracy, „W pracy teraz” i liczniki do reakcji.
            // Powiadomienie z nazwiskiem pokazuje tylko strona Czasu pracy (TimePage).
            void queryClient.invalidateQueries({ queryKey: ['staff-time', messageStore] })
            break
          case 'chat':
            // Powiadomienia o nowych wiadomościach daje features/chat/notifications (toast, dźwięk, systemowe).
            invalidateChat(queryClient, message)
            break
          case 'live':
            // Strumień połączył się ponownie: czat z przerwy i wiadomości czekające w kolejce wysyłki.
            void queryClient.invalidateQueries({ queryKey: ['chat'] })
            void flushOutbox(true)
            break
          case 'agent-macro':
            invalidate('agent-macros', 'recent')
            if (message.kind === 'INVENTORY_LOAD') {
              invalidate('inventories')
              invalidate('collector-files')
            }
            if (message.kind === 'PRODUCT_FILES' && message.status === 'DRAFTS') {
              invalidate()
              emitDraftsChanged(messageStore, eansOf(message))
            }
            if (message.kind === 'PRODUCT_FILES' && message.userId === userId) {
              notifyProductFiles(messageStore, message)
            } else if (message.kind === 'PRICE_CONTROL' && message.userId === userId) {
              notifyPriceControl(messageStore, message)
            } else if (hearsAgent) {
              notifyMacro(messageStore, message, resumes)
            }
            break
          case 'inventory':
            invalidate('inventories')
            invalidate('collector-files')
            break
          case 'cad-priority':
            invalidate('cadencier-priorities')
            break
          case 'market-reports':
            invalidate('market')
            invalidate('reports', 'market')
            break
          case 'today-sales':
            invalidate('reports', 'market')
            break
          case 'mea-codes':
            invalidate('mea-codes')
            break
          case 'plu-priority':
            invalidate('plu-priorities')
            break
          case 'athos':
            invalidate('mea')
            break
          case 'imports':
            // Wgrany raport zmienia dane całego sklepu (raporty, kartoteka, dokumenty), w toku tylko listę agenta.
            if (message.action === 'imported') invalidate()
            else invalidate('imports', 'agent-files')
            if (hearsAgent && message.action === 'imported') notifyImported(messageStore, message)
            if (hearsAgent && message.action === 'failed') {
              announce(
                `Agent nie wgrał raportu ${String(message.fileName ?? '')}`,
                text(message.error),
                `imports:${String(message.id)}`,
                'error',
              )
            }
            break
          case 'agent':
            void queryClient.invalidateQueries({ queryKey: agentsKey(messageStore) })
            if (message.action === 'update-finished') invalidate('agent-macros', 'recent')
            if (hearsAgent) notifyAgent(messageStore, message)
            break
        }
      }),
    [
      queryClient,
      userId,
      hearsAgent,
      hearsCollectors,
      hearsBaseDeliveries,
      hearsDocuments,
      hearsTransfers,
      entersTransfers,
      resumes,
    ],
  )
}

/** Agent albo odtwarzacz przestał działać, wrócił, albo skończyła się aktualizacja danych z Mercalys. */
function notifyAgent(storeId: string, message: LiveMessage) {
  const computer = text(message.computer) ?? 'komputer sklepu'
  switch (message.action) {
    case 'offline':
      announce(
        'Agent sklepu przestał działać',
        'Zapis plików i pilnowanie folderów wróciły do przeglądarki.',
        `agent:${storeId}`,
        'error',
      )
      break
    case 'online':
      announce('Agent sklepu znów działa', undefined, `agent:${storeId}`, 'success')
      break
    case 'computer-offline':
      announce(
        `Agent przestał działać: ${computer}`,
        'Pozostałe komputery sklepu pracują dalej. Wyłączony komputer też tak wygląda.',
        `agent-computer:${String(message.agentId)}`,
        'warning',
      )
      break
    case 'player-stopped':
      announce(
        `RetiloDo nie działa: ${computer}`,
        'Makra nie ruszą na tym komputerze, dopóki ktoś nie uruchomi RetiloDo (albo makra wyłączono w ustawieniach agenta).',
        `agent-player:${String(message.agentId)}`,
        'warning',
      )
      break
    case 'update-finished': {
      const tag = `agent-update:${storeId}`
      if (message.ok === false) {
        announce(`Aktualizacja danych nie doszła do końca: ${computer}`, text(message.message), tag, 'error')
      } else {
        const title = message.ok === true ? 'Dane z Mercalys zaktualizowane' : 'Koniec aktualizacji danych z Mercalys'
        announce(`${title}: ${computer}`, text(message.message), tag, message.ok === true ? 'success' : 'message')
      }
      break
    }
  }
}

/** Lista z kolektora: co z niej powstało i co dzieje się dalej, a nie samo „przyszła”. */
function collectorList(message: LiveMessage): { title: string; body: string; tone: Tone } {
  const name = text(message.name) ?? text(message.collector) ?? ''
  const lines = `Pozycji: ${String(message.lines)}.`
  const output = text(message.output)
  if (!output) {
    return {
      title: `Dane z kolektora: ${name}`,
      body: `${lines} Wybierz, co z nich zrobić, w Kolektory, Dane z kolektorów.`,
      tone: 'success',
    }
  }
  const label = text(message.label) ?? ''
  const other = output === 'INVENTORY' || output === 'ORDER' || output === 'TRANSFER'
  const title = `${other ? label : `Protokół „${label}”`} z kolektora: ${name}`
  const error = text(message.error)
  if (error) {
    return { title, body: `${lines} Wymaga dokończenia: ${error}`, tone: 'warning' }
  }
  const macro = text(message.macro)
  if (macro && macro !== 'ok') {
    return { title, body: `${lines} Makro nie ruszyło: ${macro}`, tone: 'warning' }
  }
  return { title, body: `${lines} ${collectorNext(output, macro === 'ok', text(message.inventory))}`, tone: 'success' }
}

function collectorNext(output: string, macro: boolean, inventory: string | undefined) {
  if (!macro && output !== 'TRANSFER') return 'Komputer sklepu zapisze plik, a wczytasz go w Mercalys.'
  if (output === 'INVENTORY') {
    return `Komputer sklepu wczyta ją do inwentury${inventory ? ` ${inventory}` : ''}.`
  }
  return `Komputer sklepu wprowadzi ${output === 'TRANSFER' ? 'ją' : 'go'} w Mercalys.`
}

/** Makra, które zleca kolektor: nikt nie ma ich okna na ekranie, więc powiadomienie mówi też o starcie. */
const COLLECTOR_MACROS = ['INVENTORY_LOAD', 'PROTOCOL', 'PROMO_ENTRY']

/** Koniec makra na komputerze sklepu; osoba, która zapisała plik makra serwera, ma własne powiadomienie z ponowieniem. */
function notifyMacro(storeId: string, message: LiveMessage, resumes: boolean) {
  const title = text(message.title) ?? 'Makro'
  const tag = `agent-macro:${String(message.id)}`
  const computer = text(message.computer)
  const fromCollector = !message.userId && COLLECTOR_MACROS.includes(String(message.kind))
  switch (message.status) {
    case 'RUNNING':
      if (fromCollector) announce(`W trakcie: ${title}`, computer, tag)
      break
    case 'DONE':
      announce(`Zakończone: ${title}`, computer, tag, 'success')
      break
    case 'FAILED':
      announce(
        `Błąd makra: ${title}`,
        [computer, text(message.message)].filter(Boolean).join('\n'),
        tag,
        'error',
        resumes ? resumeAction(storeId, message) : undefined,
      )
      break
    case 'NO_COMPUTER':
      // Zmiana cen i ITM8 z cadencier ponawiają się same, więc nie ma na co reagować.
      if (message.kind === 'PRODUCT_FILES' || fromCollector) {
        announce(`Makro nie ruszyło: ${title}`, text(message.message), tag, 'warning')
      }
      break
    case 'QUEUED':
      if (text(message.postponed)) announce(`Makro odłożone: ${title}`, text(message.postponed), tag)
      break
  }
}

/** „Wznów” albo „Wznów od kroku N z M” w powiadomieniu o błędzie makra, które serwer pozwala wznowić. */
function resumeAction(storeId: string, message: LiveMessage) {
  if (message.resumable !== true) return undefined
  const from = Number(message.resumeFrom) || 1
  const total = Number(message.stepsTotal) || 0
  return {
    label: resumeLabel({ stepsDone: from - 1, stepsTotal: total }),
    onClick: () => {
      resumeMacro(storeId, String(message.id))
        .then(() => toast.success('Makro wznowione', { description: text(message.title) }))
        .catch((error: unknown) =>
          toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem'),
        )
    },
  }
}

/** Raporty wgrywane jeden po drugim (codzienna aktualizacja) to jedno powiadomienie z listą. */
const IMPORTED_TOGETHER_MS = 10 * 60_000
const imported = new Map<string, { at: number; names: string[] }>()

function notifyImported(storeId: string, message: LiveMessage) {
  const kind = String(message.kind)
  const name = kind in REPORT_TITLES ? REPORT_TITLES[kind as keyof typeof REPORT_TITLES] : kind
  const last = imported.get(storeId)
  const names = last && Date.now() - last.at < IMPORTED_TOGETHER_MS ? last.names : []
  const all = names.includes(name) ? names : [...names, name]
  imported.set(storeId, { at: Date.now(), names: all })
  announce(
    all.length === 1 ? 'Agent wgrał raport' : `Agent wgrał raporty: ${all.length}`,
    all.join(', '),
    `agent-imports:${storeId}`,
    'success',
  )
}

/**
 * Czat odświeża tylko to, co się zmieniło: odczyt samą rozmowę (znaczniki „wyświetlona”), bo w czacie sklepu jedna
 * wiadomość daje odczyt od każdego, nowa albo cofnięta wiadomość listę, licznik i rozmowę, zmiana grupy cały czat.
 * „Pisze…” czyta sama strona czatu.
 */
function invalidateChat(queryClient: QueryClient, message: LiveMessage) {
  const thread = ['chat', 'thread', String(message.conversationId)]
  switch (message.type) {
    case 'typing':
      return
    case 'read':
    case 'reaction':
    case 'poll':
    case 'pinned':
      void queryClient.invalidateQueries({ queryKey: thread })
      return
    // Moja gwiazdka albo układ listy z innej karty lub z telefonu.
    case 'star':
      void queryClient.invalidateQueries({ queryKey: thread })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'starred'] })
      return
    case 'state':
      void queryClient.invalidateQueries({ queryKey: ['chat', 'conversations'] })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'unread'] })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'settings'] })
      return
    case 'conversation':
      void queryClient.invalidateQueries({ queryKey: ['chat'] })
      return
    default:
      void queryClient.invalidateQueries({ queryKey: thread })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'conversations'] })
      void queryClient.invalidateQueries({ queryKey: ['chat', 'unread'] })
  }
}

/**
 * Makro, które po zapisie pliku nowych artykułów zleca sam serwer: nie ma swojego okna, więc wynik jest w powiadomieniu
 * osoby, która zapisała plik (jedno na sklep, od czekania do wyniku). Po udanym artykuły są już w bazie (`DRAFTS`),
 * nieudane da się ponowić albo potwierdzić, że wczytano je ręcznie.
 */
function notifyProductFiles(storeId: string, message: LiveMessage) {
  const id = productFilesToast(storeId)
  const macroId = String(message.id)
  const description = typeof message.message === 'string' && message.message ? message.message : undefined
  const showError = (error: unknown) => {
    toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem')
  }
  switch (message.status) {
    case 'NO_SUPPLIER':
      toast.warning('Nowe artykuły trzeba wczytać ręcznie', {
        id,
        description: 'Dokument nie ma numeru dostawcy z programu sklepu.',
        duration: 20_000,
      })
      break
    case 'RUNNING':
      // Toast „loading” w sonnerze nie znika sam; postęp i tak widać w kolejce makr w nagłówku.
      toast.message('Komputer sklepu wczytuje nowe artykuły', { id, duration: 6_000 })
      break
    case 'DONE':
      toast.success('Nowe artykuły wczytane na komputerze sklepu', { id, description, duration: 10_000 })
      notify('Nowe artykuły wczytane na komputerze sklepu', description, id)
      break
    case 'DRAFTS': {
      const ids = Array.isArray(message.draftIds) ? message.draftIds.map(String) : []
      if (ids.length === 0) break
      toast.success(`Komputer sklepu wczytał nowe artykuły: ${ids.length}`, {
        id,
        description: 'Są już w bazie. Resztę danych dopisze kolejny raport kartoteki.',
        duration: 15_000,
        action: {
          label: 'Cofnij',
          onClick: () => {
            api(`/stores/${storeId}/data-entry/product-drafts/undo`, { method: 'POST', json: { ids } })
              .then(() => {
                emitDraftsChanged(storeId, eansOf(message))
                toast('Cofnięto dodanie artykułów')
              })
              .catch(showError)
          },
        },
      })
      break
    }
    case 'FAILED':
    case 'NO_COMPUTER': {
      const title = 'Nowe artykuły nie wczytały się na komputerze sklepu'
      toast.error(title, {
        id,
        description,
        duration: DURATION.error,
        // Makro stanęło na którymś pliku: wcześniejsze są już w Mercalys, więc od tego pliku, a nie od początku.
        action: resumeAction(storeId, message) ?? {
          label: 'Spróbuj ponownie',
          onClick: () => {
            retryMacro(storeId, macroId).catch(showError)
          },
        },
        cancel: {
          label: 'Wczytane ręcznie',
          onClick: () => {
            markLoadedByHand(storeId, macroId).catch(showError)
          },
        },
      })
      notify(title, description, id)
      break
    }
  }
}

/** Zmiana cen, którą po pojawieniu się w folderze wprowadza komputer sklepu; wynik widzi osoba, która ją zapisała. */
function notifyPriceControl(storeId: string, message: LiveMessage) {
  const id = `price-control-macro:${storeId}`
  const description = typeof message.message === 'string' && message.message ? message.message : undefined
  switch (message.status) {
    case 'RUNNING':
      toast.loading('Komputer sklepu zmienia ceny…', { id, duration: 600_000 })
      break
    case 'DONE':
      toast.success('Ceny zmienione na komputerze sklepu', { id, description, duration: 10_000 })
      notify('Ceny zmienione na komputerze sklepu', description, id)
      break
    case 'NO_COMPUTER':
      toast.message('Zmiana cen poczeka', {
        id,
        description: 'Ktoś pracuje na komputerze sklepu. Spróbujemy znów za 10 minut.',
        duration: 8_000,
      })
      break
    case 'FAILED': {
      const title = 'Ceny nie zmieniły się na komputerze sklepu'
      toast.error(title, {
        id,
        description,
        duration: DURATION.error,
        action: {
          label: 'Spróbuj ponownie',
          onClick: () => {
            retryMacro(storeId, String(message.id)).catch((error: unknown) => {
              toast.error(error instanceof ApiError ? error.message : 'Brak połączenia z serwerem')
            })
          },
        },
      })
      notify(title, description, id)
      break
    }
  }
}

const eansOf = (message: LiveMessage) => (Array.isArray(message.eans) ? message.eans.map(String) : [])
