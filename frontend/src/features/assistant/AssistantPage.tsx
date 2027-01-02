import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router'
import {
  ArrowDownIcon,
  FileTextIcon,
  ListPlusIcon,
  MenuIcon,
  MessageSquarePlusIcon,
  PaperclipIcon,
  SendHorizonalIcon,
  SparklesIcon,
  XIcon,
  ZapIcon,
} from 'lucide-react'
import { useTheme } from 'next-themes'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { useCan } from '@/features/auth/api'
import { isSameDay } from '@/features/chat/format'
import { clipboardFiles, isChatImage, prepareChatFiles, useObjectUrls } from '@/features/chat/image-files'
import { chatThemeStyle } from '@/features/chat/themes'
import { ChatSendButton } from '@/features/chat/voice'
import { useCanSeeArticleStats } from '@/features/sales/ArticleStatsButton'
import { ArticleSalesPanel } from '@/features/sales/SalesChartDialog'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import { addDays, formatShortDate, todayIso } from '@/lib/dates'
import { useChangeEffect } from '@/lib/use-change-effect'
import { cn } from '@/lib/utils'

import {
  type AssistantReply,
  assistantPhotoUrl,
  type QuickCommand,
  type QuickQuestion,
  type QuickRequest,
  useAskAssistant,
  useAssistantConversation,
  useAssistantStatus,
  useQuickCommand,
} from './api'
import { AssistantSidebar, CodeLinksButton, NewArticlesButton } from './AssistantSidebar'
import { CodeTable } from './CodeTable'
import { AnswerBlock, DayPill, Thinking, UserBubble } from './messages'
import { pendingQuestions } from './pending-questions'
import {
  addCodes,
  badPrice,
  badQuantity,
  type CodeRow,
  codesFrom,
  isCodeColumn,
  MAX_CODES,
  restoreCodes,
  withCodes,
  withoutMarkers,
} from './question-text'
import { QuestionDock } from './QuestionDock'
import { missingField, QUICK_COMMANDS, QUICK_GROUPS, quickDraft, type QuickDraft, quickRequest } from './quick-commands'
import { QuickForm } from './QuickForm'
import { QuickPanel } from './QuickPanel'
import { ReportPanel } from './ReportPanel'
import { type Suggestion, suggestions } from './suggestions'
import { TransferNotePanel } from './TransferNotePanel'
import { TRANSFER_LIST } from './transfer-notes'
import { useCanSeeTransferNotes } from './transfer-notes-api'
import { scannedCode, useScanBurst } from './use-scan-burst'

/** Limit plików przy pytaniu jak na serwerze (`AssistantPhotos.LIMIT`). */
const MAX_PHOTOS = 10
/** Cały plik na serwerze może mieć tyle (`ScanFiles.MAX_FILE_BYTES`); zdjęcia przeglądarka wcześniej zmniejsza. */
const MAX_FILE_BYTES = 15 * 1024 * 1024
const NO_PHOTOS: File[] = []
const NO_CODES: CodeRow[] = []
const NO_COMMANDS: QuickCommand[] = []
/** Treść pytania razem z kodami (`AssistantService.QUESTION_LENGTH`): dłuższej serwer nie przyjmie. */
const MAX_QUESTION = 3500
/** Odstęp nad pytaniem, gdy długa odpowiedź zaczyna się od góry okna. */
const TOP_GAP = 12
/** Zamknięta tabela kodów zostaje zamknięta (na wąskim ekranie otwiera ją dopiero przycisk). */
const CODES_CLOSED_KEY = 'intermanage.assistantCodesClosed'

/** Parametry adresu, które mają sens tylko w sklepie rozmowy. */
const STORE_PARAMS = ['rozmowa', 'artykul', 'raport', 'mm']

function without(params: URLSearchParams, names: string[]) {
  const next = new URLSearchParams(params)
  names.forEach((name) => next.delete(name))
  return next
}

const wideScreen = () => window.matchMedia('(min-width: 1024px)').matches

const codesOpenAtStart = () => wideScreen() && localStorage.getItem(CODES_CLOSED_KEY) === null

const ROUND_BUTTON = "size-10 rounded-full text-muted-foreground [&_svg:not([class*='size-'])]:size-5"

const isPdf = (file: File) => file.type === 'application/pdf'

/**
 * Asystent AI: rozmowy po lewej, czat w środku, a karta artykułu, o który pytano, po prawej na 1/3 ekranu. Rozmowa
 * i otwarty artykuł są w adresie (`?rozmowa=`, `?artykul=`), więc odświeżenie i link prowadzą w to samo miejsce.
 */
export function AssistantPage() {
  const store = useCurrentStore()
  const [, setParams] = useSearchParams()
  const lastStore = useRef<string | null>(null)
  // Rozmowa, raport, MM i artykuł z adresu należą do sklepu: po jego zmianie zostałaby rozmowa, której tam nie ma.
  useChangeEffect(() => {
    const changed = lastStore.current !== null && lastStore.current !== store?.id
    lastStore.current = store?.id ?? null
    if (changed) setParams((current) => without(current, STORE_PARAMS), { replace: true })
  }, [store?.id])
  if (!store) return null
  return <AssistantView key={store.id} storeId={store.id} />
}

function AssistantView({ storeId }: { storeId: string }) {
  const [params, setParams] = useSearchParams()
  const conversationId = params.get('rozmowa')
  const articleItm8 = params.get('artykul')
  const reportUrl = params.get('raport')
  const status = useAssistantStatus(storeId)
  const canSeeArticles = useCanSeeArticleStats()
  const canSeeReports = useCan('SALES')
  const reportOpen = reportUrl !== null && canSeeReports
  const canSeeNotes = useCanSeeTransferNotes()
  const openNote = canSeeNotes && !reportOpen ? params.get('mm') : null
  const widePanel = reportOpen || openNote !== null

  const update = (changes: Record<string, string | null>) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        Object.entries(changes).forEach(([name, value]) => {
          if (value) next.set(name, value)
          else next.delete(name)
        })
        return next
      },
      { replace: !('rozmowa' in changes) },
    )
  const setParam = (name: string, value: string | null) => update({ [name]: value })

  const lastSaleDate = status.data?.lastSaleDate ?? addDays(todayIso(), -1)
  const conversations = status.data?.conversations ?? []
  // Poza ChatPanel, bo nowa rozmowa montuje go od nowa, a seria tego samego polecenia ma trwać.
  const [quick, setQuick] = useState<QuickDraft | null>(null)
  const [lastQuick, setLastQuick] = useState<QuickCommand | null>(null)
  const [listOpen, setListOpen] = useState(false)

  const openConversation = (id: string | null) => {
    setListOpen(false)
    setQuick(null)
    setLastQuick(null)
    update({ rozmowa: id, mm: null })
  }
  const sidebar = (
    <AssistantSidebar
      storeId={storeId}
      conversations={conversations}
      loading={status.isPending}
      selected={conversationId}
      onSelect={openConversation}
    />
  )

  return (
    <div data-wide-page data-fit-page className="flex min-h-0 flex-1 flex-col">
      <div className="flex h-[calc(100svh-5.5rem)] min-h-0 flex-none gap-4 lg:h-auto lg:flex-1">
        <div className="flex min-h-0 min-w-0 flex-1 overflow-hidden rounded-xl border bg-card">
          <aside className={cn('hidden w-72 shrink-0 border-r', widePanel ? 'min-[120rem]:block' : 'lg:block')}>
            {sidebar}
          </aside>
          <Dialog open={listOpen} onOpenChange={setListOpen}>
            <DialogContent className="h-[85svh] p-0 pt-8 sm:max-w-sm">
              <DialogTitle className="sr-only">Rozmowy z asystentem</DialogTitle>
              {sidebar}
            </DialogContent>
          </Dialog>
          <ChatPanel
            key={conversationId ?? 'nowa'}
            storeId={storeId}
            conversationId={conversationId}
            onOpenList={() => setListOpen(true)}
            onNewConversation={() => openConversation(null)}
            commands={status.data?.quickCommands ?? NO_COMMANDS}
            quick={quick}
            onQuick={setQuick}
            lastQuick={lastQuick}
            onLastQuick={setLastQuick}
            statusLoaded={!status.isPending}
            configured={status.data?.configured ?? true}
            lastSaleDate={status.data?.lastSaleDate ?? null}
            canOpenArticles={canSeeArticles}
            openArticle={articleItm8}
            openReport={reportOpen ? reportUrl : null}
            openNote={openNote}
            onConversation={(id, panel) =>
              update({
                rozmowa: id,
                // Szkic MM z innej rozmowy nie zostaje przy nowej.
                mm: panel?.note ?? null,
                ...((panel?.report || panel?.note) && { raport: panel.report ?? null, artykul: null }),
              })
            }
            onMissing={() => setParams((current) => without(current, STORE_PARAMS), { replace: true })}
            onOpenArticle={(itm8) => update({ artykul: itm8, raport: null, mm: null })}
            onOpenReport={canSeeReports ? (path) => update({ raport: path, artykul: null, mm: null }) : undefined}
            onOpenNote={canSeeNotes ? (value) => update({ mm: value, raport: null, artykul: null }) : undefined}
          />
        </div>
        {reportOpen && (
          <ReportPanel
            storeId={storeId}
            url={reportUrl}
            onChange={(url) => setParam('raport', url)}
            onClose={() => setParam('raport', null)}
          />
        )}
        {openNote && (
          <TransferNotePanel
            storeId={storeId}
            value={openNote}
            onOpen={(value) => setParam('mm', value)}
            onClose={() => setParam('mm', null)}
          />
        )}
        {articleItm8 && !widePanel && canSeeArticles && (
          <ArticlePanel
            storeId={storeId}
            itm8={articleItm8}
            lastSaleDate={lastSaleDate}
            onClose={() => setParam('artykul', null)}
          />
        )}
      </div>
    </div>
  )
}

function ChatPanel({
  storeId,
  conversationId,
  onOpenList,
  onNewConversation,
  commands,
  quick,
  onQuick,
  lastQuick,
  onLastQuick,
  statusLoaded,
  configured,
  lastSaleDate,
  canOpenArticles,
  openArticle,
  openReport,
  openNote,
  onConversation,
  onMissing,
  onOpenArticle,
  onOpenReport,
  onOpenNote,
}: {
  storeId: string
  conversationId: string | null
  /** Lista rozmów w oknie (na wąskim ekranie nie ma jej z boku). */
  onOpenList: () => void
  onNewConversation: () => void
  commands: QuickCommand[]
  /** Otwarte szybkie polecenie; zastępuje pole tekstu. */
  quick: QuickDraft | null
  onQuick: (draft: QuickDraft | null) => void
  lastQuick: QuickCommand | null
  onLastQuick: (command: QuickCommand) => void
  statusLoaded: boolean
  configured: boolean
  lastSaleDate: string | null
  canOpenArticles: boolean
  openArticle: string | null
  /** Raport otwarty obok; czat jest wtedy wąski, więc lista rozmów przechodzi do jego nagłówka. */
  openReport: string | null
  /** MM otwarta obok (id albo lista). */
  openNote: string | null
  /** `panel`: raport albo MM, które mają się otworzyć razem z rozmową. */
  onConversation: (id: string | null, panel?: { report?: string; note?: string }) => void
  /** Rozmowy z adresu nie ma w tym sklepie. */
  onMissing: () => void
  onOpenArticle: (itm8: string) => void
  /** Puste = osoba bez dostępu do Raportów. */
  onOpenReport?: (path: string) => void
  /** Puste = osoba bez Wprowadzania danych i Zamówienia garmażu. */
  onOpenNote?: (value: string) => void
}) {
  const conversation = useAssistantConversation(storeId, conversationId)
  const ask = useAskAssistant(storeId)
  const [text, setText] = useState('')
  const [photos, setPhotos] = useState<File[]>(NO_PHOTOS)
  const [codes, setCodes] = useState<CodeRow[]>(NO_CODES)
  const [codesOpen, setCodesOpen] = useState(() => openReport === null && openNote === null && codesOpenAtStart())
  // „Tak, dopisz artykuły” przy MM: pole podpowiada, co wpisać.
  const [addingToNote, setAddingToNote] = useState(false)
  const [preparing, setPreparing] = useState(false)
  const [dragging, setDragging] = useState(false)
  // Pytanie widać od razu, zanim przyjdzie odpowiedź.
  const [pending, setPending] = useState<{ text: string; photos: File[] } | null>(null)
  const photoUrls = useObjectUrls(photos, isChatImage)
  const pendingUrls = useObjectUrls(pending?.photos ?? NO_PHOTOS, isChatImage)
  const picker = useRef<HTMLInputElement>(null)
  const scroller = useRef<HTMLDivElement>(null)
  const content = useRef<HTMLDivElement>(null)
  // Widok trzyma się ostatniego pytania, dopóki osoba sama nie przewinie.
  const follow = useRef(true)
  const [farFromBottom, setFarFromBottom] = useState(false)
  const runQuick = useQuickCommand(storeId)
  const [quickQuestion, setQuickQuestion] = useState<QuickQuestion | null>(null)
  const [quickError, setQuickError] = useState<string | null>(null)
  const { resolvedTheme } = useTheme()
  const input = useRef<HTMLTextAreaElement>(null)
  const scanBurst = useScanBurst()
  const messages = conversation.data?.messages ?? []
  // Link albo „Wstecz” do rozmowy z innego sklepu lub usuniętej: pisanie w niej kończyłoby się błędem.
  const missing = conversation.error instanceof ApiError && conversation.error.status === 404
  const leaveMissing = useEffectEvent(() => {
    toast.info('Tej rozmowy nie ma w tym sklepie, zaczynasz nową')
    onMissing()
  })
  useEffect(() => {
    if (missing) leaveMissing()
  }, [missing])
  /** MM pokazana w kilku odpowiedziach ma kafelek tylko przy najnowszej. */
  const latestNote = new Map(
    messages.flatMap((message) => (message.transferNotes?.notes ?? []).map((note) => [note.id, message.id] as const)),
  )
  // W trakcie pytania poprzedni wybór jest nieaktualny: odpowiedź już poszła.
  const questions = pending ? [] : pendingQuestions(messages)

  const nextSteps = pending || questions.length > 0 ? [] : suggestions(messages, { commands, lastQuick, configured })

  /** Ostatnie pytanie przy górnej krawędzi; gdy reszta mieści się w oknie, wychodzi z tego sam dół rozmowy. */
  const place = () => {
    const element = scroller.current
    const asked = element?.querySelectorAll<HTMLElement>('[data-asked]')
    const last = asked?.[asked.length - 1]
    if (!element || !last) return
    element.scrollTop += last.getBoundingClientRect().top - element.getBoundingClientRect().top - TOP_GAP
  }
  useLayoutEffect(() => {
    follow.current = true
    place()
  }, [messages.length, pending])
  useEffect(() => {
    // Zdjęcia, tabela kodów i pytanie nad polem tekstu zmieniają wysokość już po przewinięciu.
    const observer = new ResizeObserver(() => {
      if (follow.current) place()
    })
    if (scroller.current) observer.observe(scroller.current)
    if (content.current) observer.observe(content.current)
    return () => observer.disconnect()
  }, [])
  const stopFollowing = () => {
    follow.current = false
  }

  const quickOpen = quick !== null
  useEffect(() => {
    // Na dotyku fokus otwierałby klawiaturę i zasłaniał polecenia.
    if (!quickOpen && window.matchMedia('(hover: hover)').matches) input.current?.focus()
  }, [quickOpen])

  const addPhotos = async (files: File[]) => {
    if (files.length === 0 || !configured) return
    if (photos.length + files.length > MAX_PHOTOS) toast.error(`Do pytania można dodać najwyżej ${MAX_PHOTOS} plików`)
    setPreparing(true)
    try {
      const prepared = await prepareChatFiles(files.slice(0, MAX_PHOTOS))
      const fitting = prepared.filter((file) => file.size <= MAX_FILE_BYTES)
      if (fitting.length < prepared.length) toast.error('Plik może mieć najwyżej 15 MB')
      setPhotos((current) => [...current, ...fitting].slice(0, MAX_PHOTOS))
    } finally {
      setPreparing(false)
      input.current?.focus()
    }
  }

  /** Raport obok zwęża czat: pusta tabela kodów chowa się, żeby było widać odpowiedź. */
  const showReport = (path: string) => {
    if (codes.length === 0) setCodesOpen(false)
    onOpenReport?.(path)
  }

  /** MM obok zwęża czat tak samo jak raport. */
  const showNote = (value: string) => {
    if (codes.length === 0) setCodesOpen(false)
    onOpenNote?.(value)
  }

  const toggleCodes = (open: boolean) => {
    setCodesOpen(open)
    if (open) localStorage.removeItem(CODES_CLOSED_KEY)
    else localStorage.setItem(CODES_CLOSED_KEY, '1')
  }

  /** Zmiana w tabeli; numery usuniętych kodów znikają też z pytania. */
  const changeCodes = (next: CodeRow[]) => {
    const removed = codes.filter((row) => !next.some((other) => other.id === row.id)).map((row) => row.id)
    setText((current) => withoutMarkers(current, removed))
    setCodes(next)
  }

  /** Kod ze skanera przechodzi z pola do tabeli, a w pytaniu zostaje jego numer, np. „#2”. */
  const moveScanned = (field: HTMLTextAreaElement, length: number) => {
    const caret = field.selectionStart
    const code = scannedCode(field.value.slice(0, caret), length)
    const before = field.value.slice(0, caret - code.length)
    const after = field.value.slice(caret)
    const [found] = /^\d+$/.test(code) ? codesFrom(code) : []
    const { rows, skipped } = found ? addCodes(codes, [found]) : { rows: codes, skipped: 0 }
    const row = rows.find((one) => one.code === found?.code)
    if (skipped > 0) toast.error(`W tabeli mieści się ${MAX_CODES} kodów, ten został w pytaniu`)
    // Kod spoza tabeli (pełna, albo to nie EAN) zostaje w polu jako tekst.
    const start = `${before}${before && !/\s$/.test(before) ? ' ' : ''}${row ? `#${row.id}` : code} `
    setText(start + after.trimStart())
    requestAnimationFrame(() => field.setSelectionRange(start.length, start.length))
    if (!row) return
    setCodes(rows)
    toggleCodes(true)
  }

  const openQuick = (command: QuickCommand, code = '') => {
    setQuickQuestion(null)
    setQuickError(null)
    onQuick(quickDraft(command, code))
  }
  const closeQuick = () => {
    setQuickQuestion(null)
    setQuickError(null)
    onQuick(null)
  }

  /** Wykonanie polecenia; `answer`: kliknięta odpowiedź na pytanie serwera. */
  const execute = (draft: QuickDraft, answer?: Partial<QuickRequest>) => {
    if (runQuick.isPending) return
    const missing = missingField(draft)
    setQuickError(missing?.message ?? null)
    if (missing) return
    runQuick.mutate(
      { ...quickRequest(draft), ...answer, conversationId },
      {
        onSuccess: ({ reply, question }) => {
          setQuickQuestion(question)
          if (!reply) return
          onLastQuick(draft.command)
          // Propozycja czeka na „Tak” w miejscu formularza, a po samym sprawdzeniu czeka on na następny kod.
          const proposal = pendingQuestions([reply.question, reply.answer]).length > 0
          onQuick(proposal ? null : quickDraft(draft.command))
          if (reply.conversation.id !== conversationId) onConversation(reply.conversation.id)
        },
        onError: (error) =>
          setQuickError(
            error instanceof ApiError ? error.message : 'Nie udało się wykonać polecenia. Spróbuj ponownie',
          ),
      },
    )
  }

  const pickSuggestion = (suggestion: Suggestion) => {
    if (suggestion.kind === 'message') {
      send(suggestion.text, true)
      return
    }
    const draft = quickDraft(suggestion.command, suggestion.code)
    setQuickQuestion(null)
    setQuickError(null)
    onQuick(draft)
    if (!missingField(draft)) execute(draft)
  }

  const answered = (reply: AssistantReply) => {
    setPending(null)
    // Raport otwiera się sam tylko obok rozmowy; na telefonie zasłoniłby odpowiedź, więc czeka w kafelku.
    const report = onOpenReport && wideScreen() ? reply.answer.reports[0]?.path : undefined
    const { transferNotes } = reply.answer
    const note =
      onOpenNote && wideScreen() && transferNotes
        ? transferNotes.list
          ? TRANSFER_LIST
          : transferNotes.notes[0]?.id
        : undefined
    if (reply.conversation.id !== conversationId) {
      onConversation(reply.conversation.id, note ? { note } : { report })
    } else if (note) showNote(note)
    else if (report) showReport(report)
  }

  // Błąd przychodzi po czasie: wtedy liczy się to, co jest w polach teraz, a nie przy wysyłaniu.
  const latest = useRef({ codes, text })
  useEffect(() => {
    latest.current = { codes, text }
  }, [codes, text])

  /** Pytanie z pola tekstu; `clicked`: odpowiedź z przycisku, która nie rusza niewysłanego tekstu, zdjęć i kodów. */
  const send = (typed: string, clicked = false) => {
    const question = typed.trim()
    const sent = clicked ? NO_PHOTOS : photos
    const sentCodes = clicked ? NO_CODES : codes
    if ((!question && sent.length === 0 && sentCodes.length === 0) || ask.isPending || preparing) return
    const wrong = sentCodes.find((row) => badQuantity(row) || badPrice(row))
    if (wrong) {
      toggleCodes(true)
      toast.error(`Popraw ${badQuantity(wrong) ? 'ilość' : 'cenę'} przy kodzie #${wrong.id}`)
      return
    }
    const trimmed = withCodes(question, sentCodes)
    if (trimmed.length > MAX_QUESTION) {
      toast.error(`Pytanie jest za długie (${trimmed.length} z ${MAX_QUESTION} znaków). Skróć je albo podziel na dwa`)
      return
    }
    setPending({ text: trimmed, photos: sent })
    setAddingToNote(false)
    if (!clicked) {
      setText('')
      setPhotos(NO_PHOTOS)
      setCodes(NO_CODES)
    }
    if (sentCodes.length > 0 && !wideScreen()) setCodesOpen(false)
    ask.mutate(
      { question: trimmed, conversationId, photos: sent },
      {
        onSuccess: answered,
        onError: (error) => {
          setPending(null)
          if (!clicked) {
            // To, co osoba zdążyła dopisać w trakcie, zostaje; pytanie wraca przed tym.
            const restored = restoreCodes(sentCodes, latest.current.codes, latest.current.text)
            setText([question, restored.text].filter(Boolean).join('\n'))
            setCodes(restored.rows)
            if (sentCodes.length > 0) setCodesOpen(true)
            setPhotos((current) => [...sent, ...current].slice(0, MAX_PHOTOS))
          }
          toast.error(error instanceof ApiError ? error.message : 'Asystent nie odpowiedział')
        },
      },
    )
  }

  const title = conversation.data?.title ?? 'Nowa rozmowa'
  const panelBeside = openReport !== null || openNote !== null

  return (
    <section
      className="relative flex min-h-0 min-w-0 flex-1 flex-col"
      onDragOver={(event) => {
        if (!event.dataTransfer.types.includes('Files')) return
        event.preventDefault()
        setDragging(true)
      }}
      onDragLeave={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setDragging(false)
      }}
      onDrop={(event) => {
        if (event.dataTransfer.files.length === 0) return
        event.preventDefault()
        setDragging(false)
        void addPhotos(Array.from(event.dataTransfer.files))
      }}
    >
      {dragging && (
        <div className="pointer-events-none absolute inset-2 z-10 flex items-center justify-center rounded-lg border-2 border-dashed border-ring bg-card/90 font-medium">
          Upuść pliki
        </div>
      )}
      <header className="flex items-center gap-1 border-b bg-card px-2 py-1.5 sm:px-3">
        <Button
          variant="ghost"
          size="icon"
          className={panelBeside ? 'min-[120rem]:hidden' : 'lg:hidden'}
          aria-label="Lista rozmów"
          title="Lista rozmów"
          onClick={onOpenList}
        >
          <MenuIcon />
        </Button>
        <span
          aria-hidden
          className="mx-1 flex size-10 shrink-0 items-center justify-center rounded-full bg-primary text-primary-foreground max-sm:hidden"
        >
          <SparklesIcon className="size-5" />
        </span>
        <div className="min-w-0 flex-1 px-1">
          <h2 className="truncate text-[0.95rem] font-semibold">{title}</h2>
          <p className="truncate text-xs text-muted-foreground">
            {pending || runQuick.isPending ? (
              <span className="text-chat-accent">sprawdza dane…</span>
            ) : lastSaleDate ? (
              `Sprzedaż wgrana do ${formatShortDate(lastSaleDate)}`
            ) : (
              'Asystent AI'
            )}
          </p>
        </div>
        <div className={cn('flex shrink-0', panelBeside ? 'min-[120rem]:hidden' : 'lg:hidden')}>
          <CodeLinksButton storeId={storeId} iconOnly className="px-2" />
          <NewArticlesButton storeId={storeId} iconOnly className="px-2" />
          <Button
            variant="ghost"
            size="icon"
            aria-label="Nowa rozmowa"
            title="Nowa rozmowa"
            onClick={onNewConversation}
          >
            <MessageSquarePlusIcon />
          </Button>
        </div>
      </header>
      {/* Tabela kodów stoi z boku czatu, a gdy czat jest wąski (telefon, otwarta karta artykułu), nad polem tekstu. */}
      <div className="@container flex min-h-0 flex-1 flex-col">
        <div
          className={cn(
            'grid min-h-0 flex-1 grid-cols-[minmax(0,1fr)] grid-rows-[minmax(0,1fr)_auto_auto]',
            codesOpen && '@3xl:grid-cols-[minmax(0,1fr)_17rem] @3xl:grid-rows-[minmax(0,1fr)_auto]',
          )}
        >
          <div
            className="chat-wallpaper relative col-start-1 row-start-1 flex min-h-0 flex-col"
            style={chatThemeStyle(undefined, resolvedTheme === 'dark')}
          >
            <div
              ref={scroller}
              className="relative min-h-0 flex-1 overflow-x-hidden overflow-y-auto px-3 py-4 [overflow-anchor:none] sm:px-5"
              onWheel={stopFollowing}
              onTouchMove={stopFollowing}
              onPointerDown={stopFollowing}
              onKeyDown={stopFollowing}
              onScroll={(event) => {
                const element = event.currentTarget
                setFarFromBottom(element.scrollHeight - element.scrollTop - element.clientHeight > 600)
              }}
            >
              <div ref={content} className="flex min-h-full flex-col">
                {conversationId && conversation.isPending ? (
                  <LoadingPanel className="h-64 rounded-lg" />
                ) : conversation.isError && !missing && messages.length === 0 ? (
                  <div className="m-auto flex max-w-sm flex-col items-center gap-3 rounded-lg bg-chat-in p-5 text-center shadow-xs">
                    <p className="font-medium">Nie udało się wczytać rozmowy</p>
                    <Button variant="outline" loading={conversation.isFetching} onClick={() => conversation.refetch()}>
                      Spróbuj ponownie
                    </Button>
                  </div>
                ) : messages.length === 0 && !pending ? (
                  <div className="my-auto">
                    {statusLoaded && (
                      <QuickPanel
                        commands={commands}
                        configured={configured}
                        onCommand={(command) => openQuick(command)}
                        onExample={(example) => {
                          closeQuick()
                          setText(example)
                          requestAnimationFrame(() => input.current?.focus())
                        }}
                      />
                    )}
                  </div>
                ) : (
                  <div className="flex flex-col gap-2.5">
                    {messages.map((message, index) => {
                      const day =
                        index === 0 || !isSameDay(messages[index - 1].createdAt, message.createdAt) ? (
                          <DayPill at={message.createdAt} />
                        ) : null
                      return message.role === 'USER' ? (
                        <div key={message.id} data-asked className="flex flex-col gap-2.5">
                          {day}
                          <UserBubble
                            time={message.createdAt}
                            photos={message.photos.map((id) => assistantPhotoUrl(storeId, id))}
                            documents={message.documents.map((id) => assistantPhotoUrl(storeId, id))}
                            files={message.files.map(({ id, name }) => ({ url: assistantPhotoUrl(storeId, id), name }))}
                          >
                            {message.content}
                          </UserBubble>
                        </div>
                      ) : (
                        <div key={message.id} className="flex flex-col gap-2.5">
                          {day}
                          <AnswerBlock
                            storeId={storeId}
                            conversationId={conversationId ?? ''}
                            message={message}
                            asking={questions.some(
                              ({ kind, messageId }) => kind === 'CHOICE' && messageId === message.id,
                            )}
                            canOpenArticles={canOpenArticles}
                            openArticle={openArticle}
                            openReport={openReport}
                            onOpenArticle={onOpenArticle}
                            onOpenReport={onOpenReport && showReport}
                            olderNotes={
                              new Set(
                                message.transferNotes?.notes
                                  .filter(({ id }) => latestNote.get(id) !== message.id)
                                  .map(({ id }) => id),
                              )
                            }
                            openNote={openNote}
                            onOpenNote={onOpenNote && showNote}
                          />
                        </div>
                      )
                    })}
                    {pending && (
                      <>
                        <div data-asked>
                          <UserBubble
                            photos={pendingUrls}
                            documents={pending.photos.filter(isPdf).map(() => '')}
                            files={pending.photos
                              .filter((file) => !isChatImage(file) && !isPdf(file))
                              .map(({ name }) => ({ url: '', name }))}
                          >
                            {pending.text}
                          </UserBubble>
                        </div>
                        <Thinking>
                          {pending.photos.length > 0
                            ? 'Odczytuję pliki i sprawdzam kartotekę'
                            : 'Sprawdzam dane sklepu'}
                        </Thinking>
                      </>
                    )}
                  </div>
                )}
              </div>
            </div>
            {farFromBottom && (
              <Button
                size="icon"
                variant="secondary"
                aria-label="Przewiń na dół"
                title="Przewiń na dół"
                className="absolute right-3 bottom-3 z-10 size-10 rounded-full bg-card text-muted-foreground shadow-md hover:text-foreground"
                onClick={() => {
                  stopFollowing()
                  scroller.current?.scrollTo({
                    top: scroller.current.scrollHeight,
                    behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth',
                  })
                }}
              >
                <ArrowDownIcon />
              </Button>
            )}
          </div>
          {codesOpen && (
            <CodeTable
              storeId={storeId}
              codes={codes}
              onChange={changeCodes}
              onClose={() => toggleCodes(false)}
              className="col-start-1 row-start-2 max-h-[34svh] border-t @3xl:col-start-2 @3xl:row-span-2 @3xl:row-start-1 @3xl:max-h-none @3xl:border-t-0 @3xl:border-l"
            />
          )}
          <div className={cn('col-start-1 row-start-3', codesOpen && '@3xl:row-start-2')}>
            {quick && (
              <QuickForm
                storeId={storeId}
                draft={quick}
                question={quickQuestion}
                error={quickError}
                running={runQuick.isPending}
                onChange={(changes) => {
                  setQuickError(null)
                  // Inny kod to inne pytanie; samo wskazanie artykułu odpowiada na obecne.
                  if ('code' in changes) setQuickQuestion(null)
                  onQuick({ ...quick, ...changes })
                }}
                onRun={(answer) => execute(quick, answer)}
                onClose={closeQuick}
              />
            )}
            {conversationId && !quick && (
              // W wąskim czacie tabela z kodami zajmuje miejsce pytania do czasu wysłania.
              <div className={cn(codesOpen && codes.length > 0 && '@max-3xl:hidden')}>
                <QuestionDock
                  storeId={storeId}
                  conversationId={conversationId}
                  questions={questions}
                  onAnswer={(answer) => send(answer, true)}
                  onOpenNote={showNote}
                  onAddToNote={() => {
                    setAddingToNote(true)
                    input.current?.focus()
                  }}
                />
              </div>
            )}
            {nextSteps.length > 0 && !quick && (
              <div role="group" aria-label="Podpowiedzi" className="flex flex-wrap gap-1.5 bg-muted px-2 pt-2 sm:px-3">
                {nextSteps.map((suggestion) => (
                  <button
                    key={suggestion.label}
                    type="button"
                    disabled={ask.isPending || runQuick.isPending}
                    onClick={() => pickSuggestion(suggestion)}
                    className="flex min-h-8 items-center gap-1.5 rounded-full bg-card px-3 py-1 text-sm transition-colors outline-none hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50"
                  >
                    {suggestion.kind === 'quick' && <ZapIcon aria-hidden className="size-3.5 text-chat-accent" />}
                    {suggestion.label}
                  </button>
                ))}
              </div>
            )}
            <form
              hidden={quickOpen}
              className="bg-muted px-2 py-1.5 sm:px-3"
              onSubmit={(event) => {
                event.preventDefault()
                send(text)
              }}
            >
              {photos.length > 0 && (
                <ul className="mb-1.5 flex flex-wrap gap-2 pt-1.5">
                  {photos.map((photo, index) => (
                    <li key={`${photo.name}-${index}`} className="relative">
                      {!isChatImage(photo) && (
                        <span className="flex size-18 flex-col items-center justify-center gap-1 rounded-lg bg-card px-1.5 text-xs">
                          <FileTextIcon aria-hidden className="size-5 text-muted-foreground" />
                          <span className="w-full truncate text-center" title={photo.name}>
                            {photo.name}
                          </span>
                        </span>
                      )}
                      {photoUrls[index] && (
                        <img
                          src={photoUrls[index]}
                          alt={`Zdjęcie ${index + 1}`}
                          className="size-18 rounded-lg object-cover"
                        />
                      )}
                      <Button
                        type="button"
                        variant="secondary"
                        size="icon-xs"
                        className="absolute -top-1.5 -right-1.5 rounded-full border shadow-sm"
                        aria-label={`Usuń plik ${index + 1}`}
                        title="Usuń plik"
                        onClick={() => setPhotos((current) => current.filter((item) => item !== photo))}
                      >
                        <XIcon />
                      </Button>
                    </li>
                  ))}
                </ul>
              )}
              <div className="flex items-end gap-1">
                {commands.length > 0 && (
                  <DropdownMenu>
                    <DropdownMenuTrigger
                      render={
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon-lg"
                          className={ROUND_BUTTON}
                          aria-label="Szybkie polecenia"
                          title="Szybkie polecenia"
                        />
                      }
                    >
                      <ZapIcon />
                    </DropdownMenuTrigger>
                    <DropdownMenuContent side="top" align="start" sideOffset={8} className="w-64">
                      {QUICK_GROUPS.map(({ label, commands: group }) => {
                        const allowed = group.filter((command) => commands.includes(command))
                        if (allowed.length === 0) return null
                        return (
                          <DropdownMenuGroup key={label}>
                            <DropdownMenuLabel>{label}</DropdownMenuLabel>
                            {allowed.map((command) => {
                              const { icon: Icon, label: name } = QUICK_COMMANDS[command]
                              return (
                                <DropdownMenuItem
                                  key={command}
                                  className="gap-2.5 py-1.5"
                                  onClick={() => openQuick(command)}
                                >
                                  <Icon className="text-chat-accent" />
                                  {name}
                                </DropdownMenuItem>
                              )
                            })}
                          </DropdownMenuGroup>
                        )
                      })}
                    </DropdownMenuContent>
                  </DropdownMenu>
                )}
                <input
                  ref={picker}
                  type="file"
                  multiple
                  hidden
                  onChange={(event) => {
                    const files = Array.from(event.target.files ?? [])
                    // Ten sam plik można wybrać jeszcze raz.
                    event.target.value = ''
                    void addPhotos(files)
                  }}
                />
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-lg"
                  className={ROUND_BUTTON}
                  aria-label="Dodaj pliki"
                  title="Dodaj zdjęcia, PDF, Excel albo inne pliki"
                  loading={preparing}
                  disabled={!configured || photos.length >= MAX_PHOTOS}
                  onClick={() => picker.current?.click()}
                >
                  <PaperclipIcon />
                </Button>
                <Button
                  type="button"
                  variant={codesOpen ? 'secondary' : 'ghost'}
                  size="icon-lg"
                  className={cn(ROUND_BUTTON, 'relative')}
                  aria-label="Tabela kodów EAN"
                  title="Tabela kodów EAN"
                  aria-pressed={codesOpen}
                  disabled={!configured}
                  onClick={() => toggleCodes(!codesOpen)}
                >
                  <ListPlusIcon />
                  {!codesOpen && codes.length > 0 && (
                    <span className="absolute -top-1 -right-1 rounded-full bg-primary px-1.5 text-xs text-primary-foreground tabular-nums">
                      {codes.length}
                    </span>
                  )}
                </Button>
                <textarea
                  ref={input}
                  rows={1}
                  value={text}
                  disabled={!configured}
                  placeholder={
                    addingToNote
                      ? 'EAN albo nazwa i ilość, każdy artykuł w nowym wierszu'
                      : codes.length > 0
                        ? 'Co zrobić z tymi kodami? Np. #1 po 5,99'
                        : 'Zapytaj o dane albo opisz produkt'
                  }
                  aria-label="Pytanie do asystenta"
                  onChange={(event) => setText(event.target.value)}
                  onPaste={(event) => {
                    const files = clipboardFiles(event.clipboardData)
                    const pasted = event.clipboardData.getData('text')
                    if (isCodeColumn(pasted)) {
                      // Kolumna kodów z Excela: do tabeli, a w polu zostaje miejsce na to, co z nimi zrobić.
                      event.preventDefault()
                      const { rows, skipped } = addCodes(codes, codesFrom(pasted))
                      if (skipped > 0) {
                        toast.error(`W tabeli mieści się ${MAX_CODES} kodów, reszta została pominięta`)
                      }
                      setCodes(rows)
                      toggleCodes(true)
                      return
                    }
                    if (files.length === 0) return
                    event.preventDefault()
                    void addPhotos(files)
                  }}
                  onKeyDown={(event) => {
                    const typed = scanBurst(event)
                    if (!typed) return
                    event.preventDefault()
                    if (typed.kind === 'scan') moveScanned(event.currentTarget, typed.length)
                    else if (event.key === 'Enter') send(text)
                  }}
                  className="max-h-40 min-h-10 min-w-0 flex-1 resize-none field-sizing-content overflow-y-auto rounded-lg bg-card px-3.5 py-2.5 text-[0.9rem] leading-snug outline-none placeholder:text-muted-foreground focus-visible:ring-1 focus-visible:ring-ring/40 disabled:opacity-50"
                />
                <ChatSendButton
                  label="Wyślij pytanie"
                  loading={ask.isPending}
                  disabled={!configured || preparing || (!text.trim() && photos.length === 0 && codes.length === 0)}
                  onClick={() => send(text)}
                >
                  <SendHorizonalIcon />
                </ChatSendButton>
              </div>
            </form>
          </div>
        </div>
      </div>
    </section>
  )
}

/** Karta artykułu (kartoteka, wykres, dostawy, protokoły) po prawej na 1/3 ekranu; na telefonie na całym. */
function ArticlePanel({
  storeId,
  itm8,
  lastSaleDate,
  onClose,
}: {
  storeId: string
  itm8: string
  lastSaleDate: string
  onClose: () => void
}) {
  return (
    <aside className="fixed inset-0 z-40 flex flex-col overflow-hidden bg-background lg:static lg:z-auto lg:w-1/3 lg:shrink-0 lg:rounded-xl lg:border lg:bg-card">
      <div className="flex items-center justify-between gap-2 border-b px-4 py-2.5">
        <p className="text-sm font-medium">Karta artykułu</p>
        <Button variant="ghost" size="icon-sm" aria-label="Zamknij kartę artykułu" title="Zamknij" onClick={onClose}>
          <XIcon />
        </Button>
      </div>
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 py-4 sm:px-5">
        <ArticleSalesPanel
          key={itm8}
          storeId={storeId}
          target={{ kind: 'article', itm8, name: null, ean: null, brand: null }}
          lastSaleDate={lastSaleDate}
        />
      </div>
    </aside>
  )
}
