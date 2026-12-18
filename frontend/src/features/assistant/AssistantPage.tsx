import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react'
import { useSearchParams } from 'react-router'
import {
  BarcodeIcon,
  CameraIcon,
  ChevronDownIcon,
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
import { CodeLinksDialog, CodeProposals, useCodeLinks } from './code-links'
import { NewArticleProposals, NewArticlesDialog } from './new-articles'
import { useNewArticles } from './new-articles-api'
import { PluProposals } from './plu-codes'

const EXAMPLES = [
  'Ile sprzedało się wódki Ogiński od 1 do 30 listopada?',
  'Ile kupiliśmy mleka Łaciate w tym miesiącu i po jakiej cenie?',
  'Jaka była marża nabiału w poprzednim tygodniu?',
  'Które artykuły z pieczywa sprzedały się najlepiej w ostatnich 7 dniach?',
]

/** Limit zdjęć przy pytaniu jak na serwerze (`AssistantPhotos.LIMIT`). */
const MAX_PHOTOS = 4
/** Skaner wpisuje znaki co kilka–kilkanaście ms, człowiek dużo wolniej. */
const SCANNER_KEY_GAP_MS = 35
/** Najkrótszy kod ze skanera (EAN-8). */
const SCANNER_MIN_LENGTH = 8
/** Bez HEIC: z tą listą iPhone sam oddaje zdjęcie jako JPEG. */
const PHOTO_TYPES = 'image/jpeg,image/png,image/webp'
const NO_PHOTOS: File[] = []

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
  const status = useAssistantStatus(storeId)
  const canSeeArticles = useCanSeeArticleStats()

  const setParam = (name: string, value: string | null) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        if (value) next.set(name, value)
        else next.delete(name)
        return next
      },
      { replace: name === 'artykul' },
    )

  const lastSaleDate = status.data?.lastSaleDate ?? addDays(todayIso(), -1)
  const conversations = status.data?.conversations ?? []

  return (
    <div data-wide-page data-fit-page className="flex min-h-0 flex-1 flex-col">
      <div className="flex h-[calc(100svh-5.5rem)] min-h-0 flex-1 gap-4 lg:h-auto">
        <div className="flex min-h-0 min-w-0 flex-1 overflow-hidden rounded-xl border bg-card">
          <aside className="hidden w-60 shrink-0 flex-col border-r lg:flex">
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
                onClick={() => setParam('rozmowa', null)}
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
                  onSelect={(id) => setParam('rozmowa', id)}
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
            onConversation={(id) => setParam('rozmowa', id)}
            onOpenArticle={(itm8) => setParam('artykul', itm8)}
          />
        </div>
        {articleItm8 && canSeeArticles && (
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
  onConversation,
  onOpenArticle,
}: {
  storeId: string
  conversationId: string | null
  conversations: AssistantConversationSummary[]
  configured: boolean
  lastSaleDate: string | null
  canOpenArticles: boolean
  openArticle: string | null
  onConversation: (id: string | null) => void
  onOpenArticle: (itm8: string) => void
}) {
  const conversation = useAssistantConversation(storeId, conversationId)
  const ask = useAskAssistant(storeId)
  const [text, setText] = useState('')
  const [photos, setPhotos] = useState<File[]>(NO_PHOTOS)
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

  useLayoutEffect(() => {
    const element = scroller.current
    if (element) element.scrollTop = element.scrollHeight
  }, [messages.length, pending])

  useEffect(() => {
    input.current?.focus()
  }, [])

  const addPhotos = async (files: File[]) => {
    const images = files.filter(isPhoto)
    if (images.length < files.length) toast.error('Można dodać tylko zdjęcia JPG, PNG albo WEBP')
    if (images.length === 0 || !configured) return
    if (photos.length + images.length > MAX_PHOTOS) toast.error(`Do pytania można dodać najwyżej ${MAX_PHOTOS} zdjęcia`)
    setPreparing(true)
    try {
      const prepared = await prepareChatFiles(images.slice(0, MAX_PHOTOS))
      setPhotos((current) => [...current, ...prepared].slice(0, MAX_PHOTOS))
    } finally {
      setPreparing(false)
      input.current?.focus()
    }
  }

  const send = (question: string) => {
    const trimmed = question.trim()
    if ((!trimmed && photos.length === 0) || ask.isPending || preparing) return
    const sent = photos
    setPending({ text: trimmed, photos: sent })
    setText('')
    setPhotos(NO_PHOTOS)
    ask.mutate(
      { question: trimmed, conversationId, photos: sent },
      {
        onSuccess: (reply) => {
          setPending(null)
          if (reply.conversation.id !== conversationId) onConversation(reply.conversation.id)
        },
        onError: (error) => {
          setPending(null)
          // To, co osoba zdążyła dopisać w trakcie, zostaje; pytanie wraca przed tym.
          setText((current) => [trimmed, current].filter(Boolean).join('\n'))
          setPhotos((current) => [...sent, ...current].slice(0, MAX_PHOTOS))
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
          Upuść zdjęcie produktu
        </div>
      )}
      <header className="flex items-center gap-2 border-b px-4 py-2.5 lg:hidden">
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
      <div ref={scroller} className="min-h-0 flex-1 overflow-y-auto px-4 py-5 sm:px-6">
        {conversationId && conversation.isPending ? (
          <LoadingPanel className="h-64 rounded-xl" />
        ) : messages.length === 0 && !pending ? (
          <EmptyState configured={configured} lastSaleDate={lastSaleDate} onPick={send} />
        ) : (
          <div className="mx-auto flex max-w-3xl flex-col gap-5">
            {messages.map((message) =>
              message.role === 'USER' ? (
                <UserBubble key={message.id} photos={message.photos.map((id) => assistantPhotoUrl(storeId, id))}>
                  {message.content}
                </UserBubble>
              ) : (
                <AnswerBlock
                  key={message.id}
                  storeId={storeId}
                  message={message}
                  canOpenArticles={canOpenArticles}
                  openArticle={openArticle}
                  onOpenArticle={onOpenArticle}
                />
              ),
            )}
            {pending && (
              <>
                <UserBubble photos={pendingUrls}>{pending.text}</UserBubble>
                <div className="flex items-center gap-2 text-sm text-muted-foreground" role="status">
                  <Spinner iconClassName="size-4" />
                  {pending.photos.length > 0 ? 'Odczytuję zdjęcie i sprawdzam kartotekę…' : 'Sprawdzam dane sklepu…'}
                </div>
              </>
            )}
          </div>
        )}
      </div>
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
                  aria-label={`Usuń zdjęcie ${index + 1}`}
                  title="Usuń zdjęcie"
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
            aria-label="Dodaj zdjęcie produktu"
            title="Dodaj zdjęcie produktu"
            loading={preparing}
            disabled={!configured || photos.length >= MAX_PHOTOS}
            onClick={() => picker.current?.click()}
          >
            <CameraIcon />
          </Button>
          <textarea
            ref={input}
            rows={1}
            value={text}
            maxLength={2000}
            disabled={!configured}
            placeholder="Zapytaj o dane albo opisz produkt"
            aria-label="Pytanie do asystenta"
            onChange={(event) => setText(event.target.value)}
            onPaste={(event) => {
              const files = clipboardFiles(event.clipboardData)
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
            disabled={!configured || preparing || (!text.trim() && photos.length === 0)}
          >
            <SendHorizonalIcon />
          </Button>
        </div>
      </form>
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
          Towar znajdzie też po zdjęciu, nazwie albo kodzie EAN, a kod, który się nie czyta, pomoże dopiąć do artykułu.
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

/** Pytanie osoby: zdjęcia nad tekstem, klik otwiera pełny rozmiar w nowej karcie. */
function UserBubble({ photos = [], children }: { photos?: string[]; children: string }) {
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
      {children && (
        <div className="rounded-2xl rounded-br-md bg-primary px-4 py-2.5 text-[0.9rem] break-words whitespace-pre-wrap text-primary-foreground">
          {children}
        </div>
      )}
    </div>
  )
}

function AnswerBlock({
  storeId,
  message,
  canOpenArticles,
  openArticle,
  onOpenArticle,
}: {
  storeId: string
  message: AssistantMessage
  canOpenArticles: boolean
  openArticle: string | null
  onOpenArticle: (itm8: string) => void
}) {
  return (
    <div className="flex flex-col gap-3">
      <RichText text={message.content} />
      {message.codeProposals.length > 0 && <CodeProposals storeId={storeId} proposals={message.codeProposals} />}
      {message.articleProposals.length > 0 && (
        <NewArticleProposals storeId={storeId} proposals={message.articleProposals} />
      )}
      {message.pluProposals.length > 0 && <PluProposals storeId={storeId} proposals={message.pluProposals} />}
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
