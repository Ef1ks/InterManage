import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react'
import { useSearchParams } from 'react-router'
import {
  BarcodeIcon,
  PaperclipIcon,
  ChevronDownIcon,
  FileTextIcon,
  ListPlusIcon,
  MessageSquarePlusIcon,
  PackagePlusIcon,
  PanelRightOpenIcon,
  SendHorizonalIcon,
  SparklesIcon,
  Trash2Icon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Spinner } from '@/components/Spinner'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { useCan } from '@/features/auth/api'
import { clipboardFiles, isChatImage, prepareChatFiles, useObjectUrls } from '@/features/chat/image-files'
import { useCanSeeArticleStats } from '@/features/sales/ArticleStatsButton'
import { ArticleSalesPanel } from '@/features/sales/SalesChartDialog'
import { useCurrentStore } from '@/features/stores/current-store'
import { formatMoney, formatPercent, formatPrice, formatQuantity } from '@/features/documents/format'
import { ApiError } from '@/lib/api'
import { isScannerLineFeed } from '@/lib/use-block-scanner-shortcuts'
import { addDays, formatShortDate, todayIso } from '@/lib/dates'
import { cn } from '@/lib/utils'

import {
  type AssistantArticle,
  type AssistantConversationSummary,
  type AssistantMessage,
  assistantPhotoUrl,
  useAskAssistant,
  useAssistantConversation,
  useAssistantStatus,
  useDeleteAssistantConversation,
  useRestoreAssistantConversation,
} from './api'
import { AnswerTable, ReportTiles } from './answer-data'
import { DeletionTiles } from './article-deletions'
import { CodeLinksDialog, CodeTiles, useCodeLinks } from './code-links'
import { CodeTable } from './CodeTable'
import { NewArticlesDialog, NewArticleTiles } from './new-articles'
import { useNewArticles } from './new-articles-api'
import { pendingQuestions } from './pending-questions'
import { PluTiles } from './plu-codes'
import { PromoTiles } from './promotions'
import { codesFrom, isCodeColumn, MAX_CODES, splitCodes, withCodes } from './question-text'
import { DeclinedQuestions, QuestionDock } from './QuestionDock'
import { ReportPanel } from './ReportPanel'
import { SaleFixTiles } from './sale-fixes'
import { TransferTiles } from './stock-transfers'
import { TransferNotePanel } from './TransferNotePanel'
import { TRANSFER_LIST, TransferNoteTiles } from './transfer-notes'
import { useCanSeeTransferNotes } from './transfer-notes-api'

const EXAMPLES = [
  'Ile sprzedało się wódki Ogiński od 1 do 30 listopada?',
  'Ile kupiliśmy mleka Łaciate w tym miesiącu i po jakiej cenie?',
  'Jaka była marża nabiału w poprzednim tygodniu?',
  'Pokaż raport najlepiej sprzedających się artykułów z pieczywa w ostatnich 7 dniach',
]

/** Limit plików przy pytaniu jak na serwerze (`AssistantPhotos.LIMIT`). */
const MAX_PHOTOS = 10
/** Skaner wpisuje znaki co kilka–kilkanaście ms, człowiek dużo wolniej. */
const SCANNER_KEY_GAP_MS = 35
/** Najkrótszy kod ze skanera (EAN-8). */
const SCANNER_MIN_LENGTH = 8
/** Bez HEIC: z tą listą iPhone sam oddaje zdjęcie jako JPEG. */
const PHOTO_TYPES = 'image/jpeg,image/png,image/webp,application/pdf'
const NO_PHOTOS: File[] = []
const NO_CODES: string[] = []
/** Zamknięta tabela kodów zostaje zamknięta (na wąskim ekranie otwiera ją dopiero przycisk). */
const CODES_CLOSED_KEY = 'intermanage.assistantCodesClosed'

const wideScreen = () => window.matchMedia('(min-width: 1024px)').matches

const codesOpenAtStart = () => wideScreen() && localStorage.getItem(CODES_CLOSED_KEY) === null

const isPhoto = (file: File) => PHOTO_TYPES.split(',').includes(file.type)

/**
 * Asystent AI: rozmowy po lewej, czat w środku, a karta artykułu, o który pytano, po prawej na 1/3 ekranu. Rozmowa
 * i otwarty artykuł są w adresie (`?rozmowa=`, `?artykul=`), więc odświeżenie i link prowadzą w to samo miejsce.
 */
export function AssistantPage() {
  const store = useCurrentStore()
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

  return (
    <div data-wide-page data-fit-page className="flex min-h-0 flex-1 flex-col">
      <div className="flex h-[calc(100svh-5.5rem)] min-h-0 flex-none gap-4 lg:h-auto lg:flex-1">
        <div className="flex min-h-0 min-w-0 flex-1 overflow-hidden rounded-xl border bg-card">
          <aside className={cn('hidden w-60 shrink-0 flex-col border-r', widePanel ? 'min-[120rem]:flex' : 'lg:flex')}>
            <div className="flex items-center gap-2 px-3 pt-3 pb-2">
              <h1 className="flex flex-1 items-center gap-2 text-lg font-semibold">
                <SparklesIcon aria-hidden className="size-4.5 text-muted-foreground" />
                Asystent
              </h1>
              <Button
                variant="ghost"
                size="icon-sm"
                aria-label="Nowa rozmowa"
                title="Nowa rozmowa"
                onClick={() => update({ rozmowa: null, mm: null })}
              >
                <MessageSquarePlusIcon />
              </Button>
            </div>
            <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-3">
              {status.isPending ? (
                <LoadingPanel className="h-48 rounded-lg" />
              ) : (
                <ConversationList
                  storeId={storeId}
                  conversations={conversations}
                  selected={conversationId}
                  onSelect={(id) => update({ rozmowa: id, mm: null })}
                />
              )}
            </div>
            <div className="m-2 grid gap-1">
              <CodeLinksButton storeId={storeId} className="justify-start" />
              <NewArticlesButton storeId={storeId} className="justify-start" />
            </div>
          </aside>
          <ChatPanel
            key={conversationId ?? 'nowa'}
            storeId={storeId}
            conversationId={conversationId}
            conversations={conversations}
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

/** Lista kodów do dopięcia z liczbą czekających; bez podglądu Wprowadzania danych przycisku nie ma. */
function CodeLinksButton({ storeId, className }: { storeId: string; className?: string }) {
  const canView = useCan('DATA_ENTRY')
  const links = useCodeLinks(storeId, canView)
  const [open, setOpen] = useState(false)
  if (!canView) return null
  const waiting = links.data?.filter((link) => link.status === 'WAITING').length ?? 0
  return (
    <>
      <Button variant="ghost" className={className} onClick={() => setOpen(true)}>
        <BarcodeIcon data-icon="inline-start" />
        <span className="max-sm:sr-only">Kody do dopięcia</span>
        {waiting > 0 && (
          <span className="rounded-full bg-amber-200 px-1.5 text-xs font-medium text-amber-950 tabular-nums dark:bg-amber-900/70 dark:text-amber-100">
            {waiting}
          </span>
        )}
      </Button>
      <CodeLinksDialog storeId={storeId} open={open} onOpenChange={setOpen} />
    </>
  )
}

/** Zakładane kartoteki; liczba to te, które czekają na człowieka (błąd albo ręczne wczytanie). */
function NewArticlesButton({ storeId, className }: { storeId: string; className?: string }) {
  const canView = useCan('DATA_ENTRY')
  const articles = useNewArticles(storeId, canView)
  const [open, setOpen] = useState(false)
  if (!canView) return null
  const waiting =
    articles.data?.filter((article) => article.status === 'FAILED' || article.status === 'LOAD_BY_HAND').length ?? 0
  return (
    <>
      <Button variant="ghost" className={className} onClick={() => setOpen(true)}>
        <PackagePlusIcon data-icon="inline-start" />
        <span className="max-sm:sr-only">Nowe kartoteki</span>
        {waiting > 0 && (
          <span className="rounded-full bg-amber-200 px-1.5 text-xs font-medium text-amber-950 tabular-nums dark:bg-amber-900/70 dark:text-amber-100">
            {waiting}
          </span>
        )}
      </Button>
      <NewArticlesDialog storeId={storeId} open={open} onOpenChange={setOpen} />
    </>
  )
}

function ConversationList({
  storeId,
  conversations,
  selected,
  onSelect,
}: {
  storeId: string
  conversations: AssistantConversationSummary[]
  selected: string | null
  onSelect: (id: string | null) => void
}) {
  const remove = useDeleteAssistantConversation(storeId)
  const restore = useRestoreAssistantConversation(storeId)

  if (conversations.length === 0) {
    return <p className="px-2 py-6 text-center text-sm text-muted-foreground">Tu pojawią się Twoje rozmowy.</p>
  }

  const removeConversation = (conversation: AssistantConversationSummary) =>
    remove.mutate(conversation.id, {
      onSuccess: () => {
        if (selected === conversation.id) onSelect(null)
        toast.success('Usunięto rozmowę', {
          description: conversation.title,
          action: { label: 'Przywróć', onClick: () => restore.mutate(conversation.id) },
        })
      },
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się usunąć rozmowy'),
    })

  return (
    <ul className="flex flex-col gap-0.5">
      {conversations.map((conversation) => (
        <li key={conversation.id} className="group/item relative">
          <button
            type="button"
            onClick={() => onSelect(conversation.id)}
            aria-current={selected === conversation.id ? 'page' : undefined}
            className={cn(
              'flex w-full flex-col rounded-lg px-2.5 py-2 pr-9 text-left transition-colors hover:bg-muted',
              selected === conversation.id && 'bg-muted',
            )}
          >
            <span className="line-clamp-2 text-sm leading-snug">{conversation.title}</span>
            <span className="mt-0.5 text-xs text-faint-foreground">{formatWhen(conversation.updatedAt)}</span>
          </button>
          <Button
            variant="ghost"
            size="icon-xs"
            aria-label="Usuń rozmowę"
            title="Usuń rozmowę"
            className="absolute top-2 right-1.5 text-muted-foreground opacity-0 group-hover/item:opacity-100 focus-visible:opacity-100 hover:text-destructive"
            onClick={() => removeConversation(conversation)}
          >
            <Trash2Icon />
          </Button>
        </li>
      ))}
    </ul>
  )
}

function ChatPanel({
  storeId,
  conversationId,
  conversations,
  configured,
  lastSaleDate,
  canOpenArticles,
  openArticle,
  openReport,
  openNote,
  onConversation,
  onOpenArticle,
  onOpenReport,
  onOpenNote,
}: {
  storeId: string
  conversationId: string | null
  conversations: AssistantConversationSummary[]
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
  const [codes, setCodes] = useState<string[]>(NO_CODES)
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
  const input = useRef<HTMLTextAreaElement>(null)
  // Seria szybko wpisanych znaków: tak pisze skaner kodów, który kończy kod Enterem.
  const burst = useRef({ count: 0, last: 0 })
  const messages = conversation.data?.messages ?? []
  /** MM pokazana w kilku odpowiedziach ma kafelek tylko przy najnowszej. */
  const latestNote = new Map(
    messages.flatMap((message) => (message.transferNotes?.notes ?? []).map((note) => [note.id, message.id] as const)),
  )
  // W trakcie pytania poprzedni wybór jest nieaktualny: odpowiedź już poszła.
  const questions = pending ? [] : pendingQuestions(messages)

  useLayoutEffect(() => {
    const element = scroller.current
    if (element) element.scrollTop = element.scrollHeight
  }, [messages.length, pending, questions.length])

  useEffect(() => {
    input.current?.focus()
  }, [])

  const addPhotos = async (files: File[]) => {
    const images = files.filter(isPhoto)
    if (images.length < files.length) toast.error('Można dodać tylko zdjęcia JPG, PNG, WEBP i skany PDF')
    if (images.length === 0 || !configured) return
    if (photos.length + images.length > MAX_PHOTOS) toast.error(`Do pytania można dodać najwyżej ${MAX_PHOTOS} plików`)
    setPreparing(true)
    try {
      const prepared = await prepareChatFiles(images.slice(0, MAX_PHOTOS))
      setPhotos((current) => [...current, ...prepared].slice(0, MAX_PHOTOS))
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

  /** Pytanie z pola tekstu; `clicked`: odpowiedź z przycisku, która nie rusza niewysłanego tekstu, zdjęć i kodów. */
  const send = (typed: string, clicked = false) => {
    const question = typed.trim()
    const sent = clicked ? NO_PHOTOS : photos
    const sentCodes = clicked ? NO_CODES : codes
    if ((!question && sent.length === 0 && sentCodes.length === 0) || ask.isPending || preparing) return
    const trimmed = withCodes(question, sentCodes)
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
        onSuccess: (reply) => {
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
        },
        onError: (error) => {
          setPending(null)
          if (!clicked) {
            // To, co osoba zdążyła dopisać w trakcie, zostaje; pytanie wraca przed tym.
            setText((current) => [question, current].filter(Boolean).join('\n'))
            setCodes((current) => [...new Set([...sentCodes, ...current])].slice(0, MAX_CODES))
            if (sentCodes.length > 0) setCodesOpen(true)
            setPhotos((current) => [...sent, ...current].slice(0, MAX_PHOTOS))
          }
          toast.error(error instanceof ApiError ? error.message : 'Asystent nie odpowiedział')
        },
      },
    )
  }

  const title = conversation.data?.title ?? 'Nowa rozmowa'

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
          Upuść zdjęcie albo skan
        </div>
      )}
      <header
        className={cn(
          'flex items-center gap-2 border-b px-4 py-2.5',
          openReport || openNote ? 'min-[120rem]:hidden' : 'lg:hidden',
        )}
      >
        <DropdownMenu>
          <DropdownMenuTrigger render={<Button variant="ghost" className="-ml-2 min-w-0 flex-1 justify-start" />}>
            <SparklesIcon data-icon="inline-start" />
            <span className="truncate">{title}</span>
            <ChevronDownIcon data-icon="inline-end" />
          </DropdownMenuTrigger>
          <DropdownMenuContent align="start" className="w-72">
            <DropdownMenuItem onClick={() => onConversation(null)}>
              <MessageSquarePlusIcon />
              Nowa rozmowa
            </DropdownMenuItem>
            {conversations.slice(0, 20).map((item) => (
              <DropdownMenuItem key={item.id} onClick={() => onConversation(item.id)}>
                <span className="truncate">{item.title}</span>
              </DropdownMenuItem>
            ))}
          </DropdownMenuContent>
        </DropdownMenu>
        <CodeLinksButton storeId={storeId} className="shrink-0" />
        <NewArticlesButton storeId={storeId} className="-mr-2 shrink-0" />
      </header>
      {/* Tabela kodów stoi z boku czatu, a gdy czat jest wąski (telefon, otwarta karta artykułu), nad polem tekstu. */}
      <div className="@container flex min-h-0 flex-1 flex-col">
        <div
          className={cn(
            'grid min-h-0 flex-1 grid-cols-[minmax(0,1fr)] grid-rows-[minmax(0,1fr)_auto_auto]',
            codesOpen && '@3xl:grid-cols-[minmax(0,1fr)_17rem] @3xl:grid-rows-[minmax(0,1fr)_auto]',
          )}
        >
          <div ref={scroller} className="col-start-1 row-start-1 min-h-0 overflow-y-auto px-4 py-5 sm:px-6">
            {conversationId && conversation.isPending ? (
              <LoadingPanel className="h-64 rounded-xl" />
            ) : messages.length === 0 && !pending ? (
              <EmptyState configured={configured} lastSaleDate={lastSaleDate} onPick={send} />
            ) : (
              <div className="mx-auto flex max-w-3xl flex-col gap-5">
                {messages.map((message) =>
                  message.role === 'USER' ? (
                    <UserBubble
                      key={message.id}
                      photos={message.photos.map((id) => assistantPhotoUrl(storeId, id))}
                      documents={message.documents.map((id) => assistantPhotoUrl(storeId, id))}
                    >
                      {message.content}
                    </UserBubble>
                  ) : (
                    <AnswerBlock
                      key={message.id}
                      storeId={storeId}
                      conversationId={conversationId ?? ''}
                      message={message}
                      asking={questions.some(({ kind, messageId }) => kind === 'CHOICE' && messageId === message.id)}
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
                  ),
                )}
                {pending && (
                  <>
                    <UserBubble
                      photos={pendingUrls}
                      documents={pending.photos.filter((file) => !isChatImage(file)).map(() => '')}
                    >
                      {pending.text}
                    </UserBubble>
                    <div className="flex items-center gap-2 text-sm text-muted-foreground" role="status">
                      <Spinner iconClassName="size-4" />
                      {pending.photos.length > 0 ? 'Odczytuję pliki i sprawdzam kartotekę…' : 'Sprawdzam dane sklepu…'}
                    </div>
                  </>
                )}
              </div>
            )}
          </div>
          {codesOpen && (
            <CodeTable
              storeId={storeId}
              codes={codes}
              onChange={setCodes}
              onClose={() => toggleCodes(false)}
              className="col-start-1 row-start-2 max-h-[34svh] border-t @3xl:col-start-2 @3xl:row-span-2 @3xl:row-start-1 @3xl:max-h-none @3xl:border-t-0 @3xl:border-l"
            />
          )}
          <div className={cn('col-start-1 row-start-3', codesOpen && '@3xl:row-start-2')}>
            {conversationId && (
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
            <form
              className="border-t px-4 py-3 sm:px-6"
              onSubmit={(event) => {
                event.preventDefault()
                send(text)
              }}
            >
              {photos.length > 0 && (
                <ul className="mx-auto mb-2 flex max-w-3xl flex-wrap gap-2">
                  {photos.map((photo, index) => (
                    <li key={`${photo.name}-${index}`} className="relative">
                      {!isChatImage(photo) && (
                        <span className="flex size-18 flex-col items-center justify-center gap-1 rounded-lg border bg-background px-1.5 text-xs dark:bg-input/30">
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
                          className="size-18 rounded-lg border object-cover"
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
              <div className="mx-auto flex max-w-3xl items-end gap-2">
                <input
                  ref={picker}
                  type="file"
                  accept={PHOTO_TYPES}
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
                  className="size-10 rounded-full"
                  aria-label="Dodaj zdjęcie albo skan"
                  title="Dodaj zdjęcie albo skan"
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
                  className="relative size-10 rounded-full"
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
                  maxLength={2000}
                  disabled={!configured}
                  placeholder={
                    addingToNote
                      ? 'EAN albo nazwa i ilość, każdy artykuł w nowym wierszu'
                      : codes.length > 0
                        ? 'Co zrobić z tymi kodami?'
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
                      const next = [...new Set([...codes, ...codesFrom(pasted)])]
                      if (next.length > MAX_CODES) {
                        toast.error(`W tabeli mieści się ${MAX_CODES} kodów, reszta została pominięta`)
                      }
                      setCodes(next.slice(0, MAX_CODES))
                      toggleCodes(true)
                      return
                    }
                    if (files.length === 0) return
                    event.preventDefault()
                    void addPhotos(files)
                  }}
                  onKeyDown={(event) => {
                    if (event.nativeEvent.isComposing) return
                    const now = event.timeStamp
                    if (event.key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey) {
                      const fast = now - burst.current.last < SCANNER_KEY_GAP_MS
                      burst.current = { count: fast ? burst.current.count + 1 : 1, last: now }
                      return
                    }
                    const enter = (event.key === 'Enter' && !event.shiftKey) || isScannerLineFeed(event)
                    if (!enter) return
                    event.preventDefault()
                    const scanned =
                      burst.current.count >= SCANNER_MIN_LENGTH && now - burst.current.last < SCANNER_KEY_GAP_MS * 3
                    burst.current = { count: 0, last: 0 }
                    if (scanned) {
                      // Zeskanowany kod zostaje w polu, pytanie wysyła dopiero osoba.
                      const field = event.currentTarget
                      if (field.selectionStart === field.value.length && !field.value.endsWith(' ')) {
                        setText(field.value + ' ')
                      }
                      return
                    }
                    if (event.key === 'Enter') send(text)
                  }}
                  className="max-h-40 min-h-10 flex-1 resize-none field-sizing-content overflow-y-auto rounded-2xl border border-input bg-background px-4 py-2.5 text-[0.9rem] leading-snug outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 disabled:opacity-50 dark:bg-input/30"
                />
                <Button
                  type="submit"
                  size="icon-lg"
                  className="size-10 rounded-full"
                  aria-label="Wyślij pytanie"
                  loading={ask.isPending}
                  disabled={!configured || preparing || (!text.trim() && photos.length === 0 && codes.length === 0)}
                >
                  <SendHorizonalIcon />
                </Button>
              </div>
            </form>
          </div>
        </div>
      </div>
    </section>
  )
}

function EmptyState({
  configured,
  lastSaleDate,
  onPick,
}: {
  configured: boolean
  lastSaleDate: string | null
  onPick: (question: string) => void
}) {
  return (
    <div className="mx-auto flex h-full max-w-2xl flex-col justify-center gap-6 py-6">
      <div>
        <h2 className="text-xl font-semibold tracking-tight">O co chcesz zapytać?</h2>
        <p className="mt-1.5 text-sm text-muted-foreground">
          Asystent sprawdza sprzedaż, zakupy z przyjęć i marżę w danych sklepu, a przy artykule pokazuje jego kartę.
          Poproszony o listę albo zestawienie, otworzy gotowy raport z filtrami. Towar znajdzie też po zdjęciu, nazwie
          albo kodzie EAN, a kod, który się nie czyta, pomoże dopiąć do artykułu. Ze skanu formularza zamówienia garmażu
          uzupełnionego długopisem przygotuje MM. Możesz też napisać: „wystaw MM na sklep…” i podać towary z ilościami.
          {lastSaleDate && <> Sprzedaż jest wgrana do {formatShortDate(lastSaleDate)}.</>}
        </p>
      </div>
      {configured ? (
        <div className="grid gap-2 sm:grid-cols-2">
          {EXAMPLES.map((example) => (
            <button
              key={example}
              type="button"
              onClick={() => onPick(example)}
              className="rounded-xl border bg-background px-4 py-3 text-left text-sm transition-colors hover:bg-muted dark:bg-input/30"
            >
              {example}
            </button>
          ))}
        </div>
      ) : (
        <p className="rounded-xl bg-warning/15 px-4 py-3 text-sm">
          Asystent nie jest jeszcze skonfigurowany: brakuje klucza do modelu AI na serwerze.
        </p>
      )}
    </div>
  )
}

/**
 * Pytanie osoby: zdjęcia i skany nad tekstem, klik otwiera je w nowej karcie (pusty adres = plik jeszcze się wysyła).
 */
function UserBubble({
  photos = [],
  documents = [],
  children,
}: {
  photos?: string[]
  documents?: string[]
  children: string
}) {
  const { text, codes } = splitCodes(children)
  return (
    <div className="ml-auto flex max-w-[85%] flex-col items-end gap-2">
      {photos.some(Boolean) && (
        <div className="flex flex-wrap justify-end gap-2">
          {photos.filter(Boolean).map((url, index) => (
            <a key={url} href={url} target="_blank" rel="noreferrer" className="rounded-xl">
              <img
                src={url}
                alt={`Zdjęcie ${index + 1} do pytania`}
                className="h-40 w-32 rounded-xl border bg-muted object-cover"
              />
            </a>
          ))}
        </div>
      )}
      {documents.map((url, index) => (
        <a
          key={index}
          href={url || undefined}
          target="_blank"
          rel="noreferrer"
          className="flex items-center gap-2 rounded-xl border bg-background px-3 py-2 text-sm dark:bg-input/30"
        >
          <FileTextIcon aria-hidden className="size-4 text-muted-foreground" />
          Skan PDF{documents.length > 1 && ` ${index + 1}`}
        </a>
      ))}
      {text && (
        <div className="rounded-2xl rounded-br-md bg-primary px-4 py-2.5 text-[0.9rem] break-words whitespace-pre-wrap text-primary-foreground">
          {text}
        </div>
      )}
      {codes.length > 0 && (
        <details className="rounded-xl border bg-background px-3 py-1.5 text-sm dark:bg-input/30">
          <summary className="cursor-pointer select-none">Kody ({codes.length})</summary>
          <ol className="mt-1 list-decimal pb-1 pl-6 tabular-nums">
            {codes.map((code) => (
              <li key={code}>{code}</li>
            ))}
          </ol>
        </details>
      )}
    </div>
  )
}

function AnswerBlock({
  storeId,
  conversationId,
  message,
  asking,
  canOpenArticles,
  openArticle,
  openReport,
  onOpenArticle,
  onOpenReport,
  olderNotes,
  openNote,
  onOpenNote,
}: {
  storeId: string
  conversationId: string
  message: AssistantMessage
  /** Pytanie z wyborem stoi teraz nad polem tekstu, więc w rozmowie go nie powtarzamy. */
  asking: boolean
  canOpenArticles: boolean
  openArticle: string | null
  openReport: string | null
  onOpenArticle: (itm8: string) => void
  onOpenReport?: (path: string) => void
  /** MM z tej odpowiedzi pokazane też w nowszej. */
  olderNotes: ReadonlySet<string>
  openNote: string | null
  onOpenNote?: (value: string) => void
}) {
  return (
    <div className="flex flex-col gap-3">
      {message.content && <RichText text={message.content} />}
      {onOpenReport && <ReportTiles reports={message.reports} openReport={openReport} onOpen={onOpenReport} />}
      {message.tables.map((table) => (
        <AnswerTable key={table.title} table={table} />
      ))}
      {message.choice && !asking && <p className="text-[0.9rem] leading-relaxed">{message.choice.question}</p>}
      {/* Tu tylko to, co już zatwierdzone; pytania czekają nad polem tekstu (QuestionDock). */}
      <CodeTiles storeId={storeId} proposals={message.codeProposals} />
      <NewArticleTiles storeId={storeId} proposals={message.articleProposals} />
      <PluTiles storeId={storeId} proposals={message.pluProposals} />
      <PromoTiles storeId={storeId} proposals={message.promoProposals} />
      <SaleFixTiles storeId={storeId} proposals={message.saleFixProposals} />
      <TransferTiles storeId={storeId} proposals={message.transferProposals} />
      <DeletionTiles storeId={storeId} proposals={message.deleteProposals} />
      {onOpenNote && (
        <TransferNoteTiles
          storeId={storeId}
          transferNotes={message.transferNotes}
          hidden={olderNotes}
          openNote={openNote}
          onOpen={onOpenNote}
        />
      )}
      <DeclinedQuestions storeId={storeId} conversationId={conversationId} message={message} />
      {message.articles.map((article) => (
        // Karta po prawej działa w sklepie rozmowy, więc artykuł z innego sklepu jej nie otwiera.
        <ArticleFacts
          key={`${article.store?.number ?? ''}-${article.itm8}`}
          article={article}
          open={!article.store && openArticle === article.itm8}
          onOpen={canOpenArticles && !article.store ? () => onOpenArticle(article.itm8) : undefined}
        />
      ))}
      {message.toolCalls.length > 0 && (
        <details className="text-xs text-muted-foreground">
          <summary className="cursor-pointer select-none hover:text-foreground">
            Sprawdzone dane ({message.toolCalls.length})
          </summary>
          <ul className="mt-1.5 flex flex-col gap-0.5 pl-4">
            {message.toolCalls.map((call, index) => (
              <li key={index} className="list-disc">
                {call.summary}
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  )
}

/** Odpowiedź modelu: akapity, listy „- ” i **pogrubienie**, bez HTML-a z odpowiedzi. */
function RichText({ text }: { text: string }) {
  const blocks: ReactNode[] = []
  let list: string[] = []
  const flush = () => {
    if (list.length === 0) return
    const items = list
    blocks.push(
      <ul key={blocks.length} className="flex list-disc flex-col gap-1 pl-5">
        {items.map((item, index) => (
          <li key={index}>{inline(item)}</li>
        ))}
      </ul>,
    )
    list = []
  }
  for (const line of text.split('\n')) {
    const item = /^\s*[-*•]\s+(.*)$/.exec(line)
    if (item) {
      list.push(item[1])
      continue
    }
    flush()
    if (line.trim()) blocks.push(<p key={blocks.length}>{inline(line)}</p>)
  }
  flush()
  return <div className="flex flex-col gap-2.5 text-[0.9rem] leading-relaxed">{blocks}</div>
}

function inline(text: string): ReactNode[] {
  return text.split(/(\*\*[^*]+\*\*)/g).map((part, index) =>
    part.startsWith('**') && part.endsWith('**') && part.length > 4 ? (
      <strong key={index} className="font-semibold">
        {part.slice(2, -2)}
      </strong>
    ) : (
      part
    ),
  )
}

/** Najważniejsze dane artykułu przy odpowiedzi i przycisk karty po prawej. */
function ArticleFacts({ article, open, onOpen }: { article: AssistantArticle; open: boolean; onOpen?: () => void }) {
  const promo = article.promoPrice != null
  const { leafletPromotion: leaflet, tillPromotion: till } = article
  return (
    <div className={cn('rounded-xl border bg-background p-4 dark:bg-input/20', open && 'border-ring/60')}>
      <div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
        <div className="min-w-0">
          <p className="font-medium">
            {article.name ?? article.itm8}
            {article.brand && <> - {article.brand}</>}
            {article.active === false && (
              <span className="ml-2 rounded bg-muted px-1.5 py-0.5 text-xs font-normal text-muted-foreground">
                nieaktywny
              </span>
            )}
          </p>
          <p className="mt-0.5 text-xs text-muted-foreground tabular-nums">
            ITM8 {article.itm8}
            {article.ean && <> · EAN {article.ean}</>}
            {article.scaleCode && article.scaleCode !== article.ean && <> · Kod wagi {article.scaleCode}</>}
          </p>
          {article.store && (
            <p className="mt-1.5 w-fit rounded bg-sky-200 px-1.5 py-0.5 text-xs font-medium text-sky-950 dark:bg-sky-900/70 dark:text-sky-100">
              Dane ze sklepu {article.store.number} {article.store.name}
            </p>
          )}
        </div>
        {onOpen && (
          <Button variant={open ? 'secondary' : 'outline'} size="sm" onClick={onOpen}>
            <PanelRightOpenIcon data-icon="inline-start" />
            {open ? 'Karta otwarta' : 'Otwórz kartę'}
          </Button>
        )}
      </div>
      <dl className="mt-3 grid grid-cols-2 gap-x-4 gap-y-2 text-sm sm:grid-cols-4">
        {article.pluCode && <Fact label="Kod PLU">{article.pluCode}</Fact>}
        {article.stock != null && <Fact label="Stan">{formatQuantity(article.stock)}</Fact>}
        {promo ? (
          <Fact label="Cena (promocja)">
            {formatMoney(article.promoPrice)} zł{' '}
            {article.salePrice != null && (
              <span className="text-xs text-muted-foreground line-through">{formatMoney(article.salePrice)}</span>
            )}
          </Fact>
        ) : (
          article.salePrice != null && <Fact label="Cena sprzedaży">{formatMoney(article.salePrice)} zł</Fact>
        )}
        {article.purchasePrice != null && <Fact label="Zakup netto">{formatPrice(article.purchasePrice)} zł</Fact>}
        {article.marginPercent != null && <Fact label="Marża z cen">{formatPercent(article.marginPercent)}</Fact>}
        {article.rotation != null && <Fact label="Rotacja">{formatPrice(article.rotation)}</Fact>}
        {article.caseSize != null && <Fact label="Karton">{formatPrice(article.caseSize)}</Fact>}
        {article.vatPercent != null && <Fact label="VAT">{article.vatPercent}%</Fact>}
      </dl>
      {(article.suppliers.length > 0 || leaflet || till || article.losses.length > 0) && (
        <dl className="mt-3 grid gap-x-4 gap-y-2 border-t pt-3 text-sm sm:grid-cols-2">
          {article.suppliers.length > 0 && (
            <Detail label={article.suppliers.length === 1 ? 'Ostatni dostawca' : 'Ostatni dostawcy'}>
              {article.suppliers.map((supplier) => (
                <span key={`${supplier.code}-${supplier.name}`} className="block">
                  {supplier.name}{' '}
                  <span className="text-xs whitespace-nowrap text-muted-foreground">
                    {numericDate(supplier.lastDelivery)}
                  </span>
                </span>
              ))}
            </Detail>
          )}
          {article.losses.length > 0 && (
            <Detail label="Straty (% sprzedaży brutto)">
              {article.losses.map((loss) => (
                <span key={`${loss.from}-${loss.to}`} className="block">
                  {loss.percent != null && <>{formatPercent(loss.percent)} · </>}
                  {formatMoney(loss.value)} zł{' '}
                  <span className="text-xs whitespace-nowrap text-muted-foreground">
                    {dateRange(loss.from, loss.to)}
                  </span>
                </span>
              ))}
            </Detail>
          )}
          {leaflet && (
            <Detail label="Ostatnia gazetka">
              {dateRange(leaflet.from, leaflet.to)}
              {leaflet.number && (
                <span className="block text-xs text-muted-foreground">
                  MEA {leaflet.number}
                  {leaflet.title && <> · {leaflet.title}</>}
                </span>
              )}
            </Detail>
          )}
          {till && (
            <Detail label="Ostatnia promocja z kasy">
              {formatMoney(till.price)} zł{' '}
              {till.regularPrice != null && till.regularPrice !== till.price && (
                <span className="text-xs text-muted-foreground line-through">{formatMoney(till.regularPrice)}</span>
              )}
              <span className="block text-xs text-muted-foreground">{dateRange(till.from, till.to)}</span>
            </Detail>
          )}
        </dl>
      )}
      {article.nomenclature && <p className="mt-3 text-xs text-muted-foreground">{article.nomenclature}</p>}
    </div>
  )
}

function Detail({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="break-words tabular-nums">{children}</dd>
    </div>
  )
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="truncate tabular-nums">{children}</dd>
    </div>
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

/** Dzień z rokiem (12.11.2026), bo ostatnia dostawa albo promocja bywa sprzed wielu miesięcy. */
const numericDate = (value: string) => value.split('-').reverse().join('.')

const dateRange = (from: string, to: string) =>
  from === to ? numericDate(from) : `${numericDate(from)} – ${numericDate(to)}`

function formatWhen(value: string) {
  const date = new Date(value)
  const today = new Date()
  const sameDay = date.toDateString() === today.toDateString()
  return sameDay
    ? date.toLocaleTimeString('pl-PL', { hour: '2-digit', minute: '2-digit' })
    : date.toLocaleDateString('pl-PL', { day: 'numeric', month: 'short' })
}
