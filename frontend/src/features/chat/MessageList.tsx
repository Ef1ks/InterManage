import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react'
import { ArrowDownIcon, ArrowUpIcon, LoaderCircleIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import type { ChatMessage, ChatPerson, ChatThread as Thread } from '@/lib/types'

import { dayLabel, isSameDay } from './format'
import { MessageBubble } from './MessageBubble'
import type { OutboxEntry } from './outbox'
import { statusOf } from './receipts'

type ListProps = {
  /** Tapeta motywu czatu. */
  background: CSSProperties
  /** Trwa doczytywanie starszych wiadomości, żeby przejść do szukanej. */
  searching: boolean
  messages: ChatMessage[]
  meId: string
  thread: Thread
  /** Czat sklepu i grupa: przy cudzych zdjęcie i imię osoby. */
  group: boolean
  hasMore: boolean
  loadingMore: boolean
  onLoadMore: () => void
  typing: ChatPerson[]
  /** Wiadomości z kolejki wysyłki (po id dymka). */
  outbox: Map<string, OutboxEntry>
  /** Zaznaczone wiadomości; `null` = nie ma zaznaczania. */
  selection: ReadonlySet<string> | null
}

/** Kolejne wiadomości tej samej osoby w tym czasie stoją razem, bez powtarzania imienia. */
const RUN_GAP_MS = 5 * 60_000

const messageElementId = (id: string) => `chat-message-${id}`

type ScrollAnchor = { id: string; offset: number }

/** Pierwsza wiadomość widoczna w liście i odległość jej górnej krawędzi od góry listy. */
function firstVisible(element: HTMLElement) {
  const top = element.getBoundingClientRect().top
  for (const item of element.querySelectorAll<HTMLElement>('li[data-at]')) {
    const box = item.getBoundingClientRect()
    if (box.bottom > top + 8) return { item, offset: box.top - top }
  }
  return null
}

/** Stawia zapamiętaną wiadomość z powrotem w tym samym miejscu; {@code false}: nie ma jej już na liście. */
function restoreAnchor(element: HTMLElement, anchor: ScrollAnchor | null) {
  const item = anchor && document.getElementById(anchor.id)
  if (!anchor || !item || !element.contains(item)) return false
  const shift = item.getBoundingClientRect().top - element.getBoundingClientRect().top - anchor.offset
  if (Math.abs(shift) >= 1) element.scrollTop += shift
  return true
}

/** Przewija do wczytanej wiadomości i na chwilę ją podświetla. */
export function flashMessage(messageId: string) {
  const element = document.getElementById(messageElementId(messageId))
  if (!element) return
  const smooth = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
  element.scrollIntoView({ block: 'center', behavior: smooth ? 'smooth' : 'auto' })
  element.classList.remove('chat-message-flash')
  void element.offsetWidth
  element.classList.add('chat-message-flash')
}

export function MessageList({
  messages,
  meId,
  thread,
  group,
  hasMore,
  loadingMore,
  onLoadMore,
  typing,
  outbox,
  selection,
  background,
  searching,
}: ListProps) {
  const scroller = useRef<HTMLDivElement>(null)
  // Data na górze przy przewijaniu (jak w WhatsAppie): dzień pierwszej widocznej wiadomości, znika po chwili spokoju.
  const [floatingDay, setFloatingDay] = useState<string | null>(null)
  const hideDay = useRef<number | undefined>(undefined)
  // Pierwsza widoczna wiadomość i jej odległość od góry listy: po zmianie treści nad nią (doczytane starsze, najstarsza
  // wypadła po odświeżeniu, zdjęcie bez wymiarów) widok wraca do niej, zamiast skakać o różnicę wysokości.
  const anchor = useRef<ScrollAnchor | null>(null)
  const rememberAnchor = (element: HTMLDivElement) => {
    const visible = firstVisible(element)
    anchor.current = visible ? { id: visible.item.id, offset: visible.offset } : null
    return visible?.item
  }
  const showFloatingDay = (visible: HTMLElement | undefined) => {
    if (!visible?.dataset.at) return
    setFloatingDay(dayLabel(visible.dataset.at))
    window.clearTimeout(hideDay.current)
    hideDay.current = window.setTimeout(() => setFloatingDay(null), 1500)
  }
  useEffect(() => () => window.clearTimeout(hideDay.current), [])
  const content = useRef<HTMLDivElement>(null)
  const divider = useRef<HTMLDivElement>(null)
  // Widok trzyma się dołu, dopóki ktoś sam nie przewinie w górę. Samo „daleko od dołu” tego nie zmienia: zdarzenie
  // przewinięcia potrafi przyjść, gdy treść już urosła (zdjęcia, odświeżona rozmowa), a lista jeszcze nie dojechała
  // na dół, i wtedy rozmowa przy wejściu zostawała wyżej.
  const stickToBottom = useRef(true)
  const lastScrollTop = useRef(0)

  // Nieprzeczytane z chwili otwarcia (jak w WhatsAppie): kreska przed pierwszą i przycisk skoku do niej. Stan odczytu
  // zapamiętany przy otwarciu, bo zaraz potem rozmowa oznacza się jako przeczytana.
  const [opened] = useState(() => {
    const readAt = thread.reads.find((entry) => entry.userId === meId)?.lastReadAt ?? null
    const newestAt = messages.filter((message) => !outbox.has(message.id)).at(-1)?.createdAt ?? null
    return { readAt, newestAt, unread: thread.conversation.unread }
  })
  const isUnread = (message: ChatMessage) =>
    !!opened.readAt &&
    !!opened.newestAt &&
    message.authorId !== meId &&
    !message.system &&
    !outbox.has(message.id) &&
    message.createdAt > opened.readAt &&
    message.createdAt <= opened.newestAt
  const firstUnreadIndex = messages.findIndex(isUnread)
  // Pierwsza wczytana może nie być pierwszą nieprzeczytaną: kreska dopiero, gdy wcześniejsze też są wczytane.
  const dividerIndex = firstUnreadIndex > 0 || (firstUnreadIndex === 0 && !hasMore) ? firstUnreadIndex : -1
  const unreadCount = Math.max(opened.unread, messages.filter(isUnread).length)
  // Przycisk „↑ nieprzeczytane” znika, gdy kreska raz pokaże się na ekranie (albo po kliknięciu).
  const [unreadSeen, setUnreadSeen] = useState(false)
  const [seekingUnread, setSeekingUnread] = useState(false)
  // Daleko od dołu: okrągły przycisk „na dół”.
  const [farFromBottom, setFarFromBottom] = useState(false)
  // Płynny skok do kreski nie doczytuje po drodze: dopisanie starszych przesuwa widok i przerywa przewijanie.
  const autoLoadPausedUntil = useRef(0)
  const loadMoreWhenNearTop = (element: HTMLDivElement) => {
    if (Date.now() < autoLoadPausedUntil.current) return
    if (element.scrollTop < 400 && hasMore && !loadingMore && !searching) onLoadMore()
  }

  const checkDivider = () => {
    const element = scroller.current
    const line = divider.current
    if (!element || !line || unreadSeen) return
    if (line.getBoundingClientRect().bottom > element.getBoundingClientRect().top) setUnreadSeen(true)
  }
  const previousFirst = useRef<string | undefined>(undefined)
  const previousLast = useRef<string | undefined>(undefined)
  const previousHeight = useRef(0)
  // Nowe wiadomości, które przyszły, gdy ktoś czytał wyżej: przycisk „Nowe wiadomości” na dole.
  const [unseen, setUnseen] = useState(0)

  const toBottom = (smooth = false) => {
    const element = scroller.current
    if (!element) return
    stickToBottom.current = true
    setUnseen(0)
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    element.scrollTo({ top: element.scrollHeight, behavior: smooth && !reduce ? 'smooth' : 'auto' })
  }

  // Nowe wiadomości: na dół, gdy ktoś był na dole albo to moja wiadomość. Starsze doczytane u góry: widok zostaje
  // w tym samym miejscu.
  useLayoutEffect(() => {
    const element = scroller.current
    if (!element) return
    const firstId = messages[0]?.id
    const last = messages.at(-1)
    const newLast = !!last && previousLast.current !== undefined && last.id !== previousLast.current
    // Pierwsza wiadomość zmienia się też bez doczytania starszych: po nowej wiadomości odświeżone strony liczą się od
    // najnowszej, więc najstarsza wypada. Kto jest na dole, zostaje na dole (przeglądarka sama przycina przewinięcie,
    // a dodatkowe przesunięcie wyrzucało widok w górę).
    if (newLast && last.authorId === meId) {
      toBottom()
    } else if (stickToBottom.current) {
      element.scrollTop = element.scrollHeight
    } else {
      // Ktoś czyta wyżej: ta sama wiadomość zostaje w tym samym miejscu ekranu.
      if (
        !restoreAnchor(element, anchor.current) &&
        previousFirst.current &&
        firstId !== previousFirst.current &&
        !newLast
      ) {
        element.scrollTop += element.scrollHeight - previousHeight.current
      }
      if (newLast) setUnseen((count) => count + 1)
    }
    lastScrollTop.current = element.scrollTop
    previousFirst.current = firstId
    previousLast.current = last?.id
    previousHeight.current = element.scrollHeight
    // toBottom czyta tylko refy i stan przez setter.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [messages, typing.length, meId])

  // Treść rośnie też bez nowej wiadomości (dopisek „Wyświetlona”, „pisze…”, cytat, pole pisania po wysłaniu
  // się zwęża): kto jest na dole, zostaje na dole.
  useEffect(() => {
    const element = scroller.current
    const inner = content.current
    if (!element || !inner || typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(() => {
      if (stickToBottom.current) element.scrollTop = element.scrollHeight
      else restoreAnchor(element, anchor.current)
      lastScrollTop.current = element.scrollTop
      previousHeight.current = element.scrollHeight
    })
    observer.observe(inner)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  // Kreska widoczna od razu po otwarciu (mało nieprzeczytanych): przycisk niepotrzebny.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => checkDivider(), [dividerIndex])

  // Skok do nieprzeczytanych: doczytuje starsze porcje, aż kreska stanie, i przewija do niej.
  useEffect(() => {
    if (!seekingUnread) return
    const element = scroller.current
    const line = divider.current
    if (element && line) {
      setSeekingUnread(false)
      setUnreadSeen(true)
      stickToBottom.current = false
      const top = element.scrollTop + line.getBoundingClientRect().top - element.getBoundingClientRect().top - 8
      const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches
      autoLoadPausedUntil.current = Date.now() + 1200
      element.scrollTo({ top, behavior: reduce ? 'auto' : 'smooth' })
      return
    }
    if (!hasMore || firstUnreadIndex < 0) {
      setSeekingUnread(false)
      return
    }
    if (!loadingMore) onLoadMore()
  }, [seekingUnread, dividerIndex, firstUnreadIndex, hasMore, loadingMore, onLoadMore])

  return (
    <div className="chat-wallpaper relative flex min-h-0 flex-1 flex-col" style={background}>
      <div
        ref={scroller}
        onScroll={(event) => {
          const element = event.currentTarget
          const fromBottom = element.scrollHeight - element.scrollTop - element.clientHeight
          if (fromBottom < 80) stickToBottom.current = true
          else if (element.scrollTop < lastScrollTop.current - 1) stickToBottom.current = false
          lastScrollTop.current = element.scrollTop
          if (stickToBottom.current) setUnseen(0)
          setFarFromBottom(fromBottom > 600)
          previousHeight.current = element.scrollHeight
          showFloatingDay(rememberAnchor(element))
          checkDivider()
          // Starsze wiadomości doczytują się same przy górze (widok zostaje w miejscu, efekt wyżej).
          loadMoreWhenNearTop(element)
        }}
        className="relative min-h-0 flex-1 overflow-x-hidden overflow-y-auto px-3 py-4 [overflow-anchor:none] sm:px-5"
      >
        <div ref={content}>
          {hasMore && (
            <div className="mb-4 flex h-8 items-center justify-center" aria-live="polite">
              {loadingMore ? (
                <span className="flex items-center gap-2 rounded-full bg-card/90 px-3 py-1 text-xs text-muted-foreground shadow-xs">
                  <LoaderCircleIcon className="size-3.5 animate-spin motion-reduce:animate-none" />
                  Wczytuję starsze…
                </span>
              ) : (
                <Button variant="ghost" size="sm" onClick={onLoadMore}>
                  Starsze wiadomości
                </Button>
              )}
            </div>
          )}
          {messages.length === 0 && (
            <p className="mx-auto mt-16 w-fit max-w-full rounded-lg bg-card/95 px-3 py-2 text-center text-sm text-muted-foreground shadow-xs">
              {thread.conversation.self
                ? 'Tu zapiszesz notatki, zdjęcia i pliki tylko dla siebie.'
                : 'Nie ma jeszcze wiadomości. Napisz pierwszą.'}
            </p>
          )}
          <ol className="space-y-0.5">
            {messages.map((message, index) => {
              const previous = messages[index - 1]
              const newDay = !previous || !isSameDay(previous.createdAt, message.createdAt)
              const startsRun =
                newDay ||
                !!previous.system ||
                previous.authorId !== message.authorId ||
                new Date(message.createdAt).getTime() - new Date(previous.createdAt).getTime() > RUN_GAP_MS
              const mine = message.authorId === meId
              return (
                <li
                  key={message.id}
                  id={messageElementId(message.id)}
                  data-at={message.createdAt}
                  className="rounded-lg"
                >
                  {index === dividerIndex && (
                    <div ref={divider} className="my-4 flex items-center gap-3" role="separator">
                      <span className="h-px flex-1 bg-chat-accent/60" />
                      <span className="rounded-full bg-card px-3 py-1 text-xs font-semibold text-chat-accent shadow-xs">
                        {unreadLabel(unreadCount)}
                      </span>
                      <span className="h-px flex-1 bg-chat-accent/60" />
                    </div>
                  )}
                  {newDay && (
                    <div className="my-3 flex justify-center">
                      <span className="rounded-lg bg-card/95 px-3 py-1 text-xs font-medium text-muted-foreground shadow-xs first-letter:uppercase">
                        {dayLabel(message.createdAt)}
                      </span>
                    </div>
                  )}
                  {message.system ? (
                    <p className="mx-auto my-2 w-fit max-w-[85%] rounded-lg bg-card/95 px-3 py-1 text-center text-xs text-muted-foreground shadow-xs">
                      {message.body}
                    </p>
                  ) : (
                    <MessageBubble
                      message={message}
                      mine={mine}
                      startsRun={startsRun}
                      group={group}
                      status={mine ? statusOf(thread, message) : 'SENT'}
                      outbox={outbox.get(message.id)}
                      selected={selection ? selection.has(message.id) : null}
                    />
                  )}
                </li>
              )
            })}
          </ol>
          {typing.length > 0 && <TypingDots />}
        </div>
      </div>
      {floatingDay && (
        <span
          aria-hidden
          className="pointer-events-none absolute top-2 left-1/2 z-10 -translate-x-1/2 rounded-lg bg-card/95 px-3 py-1 text-xs font-medium text-muted-foreground shadow-sm first-letter:uppercase animate-in fade-in-0 duration-150 motion-reduce:animate-none"
        >
          {floatingDay}
        </span>
      )}
      {searching && (
        <span className="absolute top-2 left-1/2 z-10 -translate-x-1/2 rounded-full bg-primary px-3 py-1 text-xs font-medium text-primary-foreground shadow-md">
          Szukam wiadomości…
        </span>
      )}
      {unreadCount > 0 && !unreadSeen && !searching && (
        <Button
          size="sm"
          variant="secondary"
          className="absolute top-2 right-3 z-10 rounded-full shadow-md ring-1 ring-border animate-in fade-in-0 slide-in-from-top-2 duration-200 motion-reduce:animate-none"
          loading={seekingUnread}
          onClick={() => setSeekingUnread(true)}
          title="Przewiń do pierwszej nieprzeczytanej"
        >
          {!seekingUnread && <ArrowUpIcon data-icon="inline-start" />}
          {unreadLabel(unreadCount)}
        </Button>
      )}
      {unseen === 0 && farFromBottom && (
        <Button
          size="icon"
          variant="secondary"
          aria-label="Przewiń na dół"
          title="Przewiń do najnowszych"
          className="absolute right-3 bottom-3 z-10 size-10 rounded-full bg-card text-muted-foreground shadow-md hover:text-foreground animate-in fade-in-0 zoom-in-95 duration-150 motion-reduce:animate-none"
          onClick={() => toBottom(true)}
        >
          <ArrowDownIcon />
        </Button>
      )}
      {unseen > 0 && (
        <Button
          size="sm"
          className="absolute bottom-3 left-1/2 -translate-x-1/2 rounded-full bg-chat-accent text-chat-accent-foreground shadow-md hover:bg-chat-accent-hover animate-in fade-in-0 slide-in-from-bottom-2 duration-200 motion-reduce:animate-none"
          onClick={() => toBottom(true)}
        >
          <ArrowDownIcon data-icon="inline-start" />
          {unseen === 1 ? 'Nowa wiadomość' : `Nowe wiadomości: ${unseen}`}
        </Button>
      )}
    </div>
  )
}

function unreadLabel(count: number): string {
  if (count === 1) return '1 nieprzeczytana wiadomość'
  const tens = count % 100
  const few = count % 10 >= 2 && count % 10 <= 4 && (tens < 12 || tens > 14)
  return `${count} ${few ? 'nieprzeczytane wiadomości' : 'nieprzeczytanych wiadomości'}`
}

function TypingDots() {
  return (
    <div
      className="chat-tail-in mt-3 inline-flex items-center gap-1 rounded-lg rounded-tl-none bg-chat-in px-3 py-3 shadow-xs"
      aria-label="Ktoś pisze"
    >
      {[0, 1, 2].map((dot) => (
        <span
          key={dot}
          className="chat-typing-dot size-1.5 rounded-full bg-muted-foreground"
          style={{ animationDelay: `${dot * 160}ms` }}
        />
      ))}
    </div>
  )
}
