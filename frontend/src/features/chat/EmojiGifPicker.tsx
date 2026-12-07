import { useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react'
import { Popover } from '@base-ui/react/popover'
import { EmojiPicker } from 'frimousse'
import { LoaderCircleIcon, SearchIcon, SmileIcon, SmilePlusIcon } from 'lucide-react'
import { toast } from 'sonner'

import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

import { fetchChatGif, useChatGifs, type ChatGif } from './api'

/*
 * Emotki i GIF-y przy polu wiadomości. Emotki z frimousse z polskimi nazwami do szukania; dane emotek leżą u nas
 * (public/emojibase/pl, z pakietu emojibase-data 18), żeby wybór nie zależał od zewnętrznego serwera. GIF-y z GIPHY
 * idą przez nasz serwer (klucz zostaje na serwerze), a wybrany GIF trafia do wiadomości jak zwykłe zdjęcie.
 */

const EMOJIBASE_URL = '/emojibase'
const RECENT_KEY = 'intermanage.chatRecentEmojis'
const RECENT_MAX = 16
const DEFAULT_RECENT = ['👍', '😂', '❤️', '🙏', '👌', '😊', '🎉', '😅']

type Tab = 'emoji' | 'gif'

function readRecent(): string[] {
  try {
    const stored = JSON.parse(localStorage.getItem(RECENT_KEY) ?? '[]')
    return Array.isArray(stored) ? stored.filter((item): item is string => typeof item === 'string') : []
  } catch {
    return []
  }
}

function rememberRecent(emoji: string): string[] {
  const next = [emoji, ...readRecent().filter((item) => item !== emoji)].slice(0, RECENT_MAX)
  try {
    localStorage.setItem(RECENT_KEY, JSON.stringify(next))
  } catch {
    // Bez zapisu (tryb prywatny) lista ostatnich zostaje tylko na tę chwilę.
  }
  return next
}

export function EmojiGifPicker({
  anchor,
  returnFocus,
  onEmoji,
  onGif,
}: {
  /** Pole wiadomości: okienko otwiera się nad nim. */
  anchor: RefObject<HTMLElement | null>
  returnFocus: RefObject<HTMLTextAreaElement | null>
  onEmoji: (emoji: string) => void
  onGif: (file: File) => void
}) {
  const [open, setOpen] = useState(false)
  const [tab, setTab] = useState<Tab>('emoji')

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Trigger
        aria-label="Emotki i GIF-y"
        title="Emotki i GIF-y"
        className="flex size-10 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors duration-150 outline-none hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 data-popup-open:bg-muted data-popup-open:text-foreground"
      >
        <SmileIcon className="size-5" />
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner anchor={anchor} side="top" align="start" sideOffset={8} className="isolate z-50">
          <Popover.Popup
            finalFocus={returnFocus}
            className="flex h-[min(26rem,60svh)] w-[min(22rem,calc(100vw-1.5rem))] origin-(--transform-origin) flex-col overflow-hidden rounded-2xl glass-float text-popover-foreground transition-[opacity,scale] duration-150 ease-out data-ending-style:scale-[0.97] data-ending-style:opacity-0 data-starting-style:scale-[0.97] data-starting-style:opacity-0 motion-reduce:transition-none"
          >
            <div role="tablist" aria-label="Rodzaj" className="flex gap-1 border-b p-1.5">
              {(
                [
                  ['emoji', 'Emotki'],
                  ['gif', 'GIF'],
                ] as const
              ).map(([value, label]) => (
                <button
                  key={value}
                  type="button"
                  role="tab"
                  aria-selected={tab === value}
                  onClick={() => setTab(value)}
                  className={cn(
                    'flex-1 rounded-lg px-3 py-1.5 text-sm font-medium transition-colors duration-150 outline-none focus-visible:ring-3 focus-visible:ring-ring/50',
                    tab === value ? 'bg-muted text-foreground' : 'text-muted-foreground hover:text-foreground',
                  )}
                >
                  {label}
                </button>
              ))}
            </div>
            {tab === 'emoji' ? (
              <EmojiTab onEmoji={onEmoji} />
            ) : (
              <GifTab
                onGif={(file) => {
                  onGif(file)
                  setOpen(false)
                }}
              />
            )}
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}

/** Szybkie reakcje nad pełną listą, jak w Messengerze. */
const QUICK_REACTIONS = ['👍', '❤️', '😂', '😮', '😢', '🙏']

/** Reakcja na wiadomość: szybkie emotki i pod nimi cała lista z wyszukiwarką. */
export function ReactionPicker({
  onEmoji,
  align,
  mine,
}: {
  onEmoji: (emoji: string) => void
  align: 'start' | 'end'
  /** Emotki, którymi już zareagowałem (zaznaczone; klik zdejmuje). */
  mine: string[]
}) {
  const [open, setOpen] = useState(false)
  const pick = (emoji: string) => {
    setOpen(false)
    onEmoji(emoji)
  }

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Trigger
        aria-label="Zareaguj"
        title="Zareaguj emotką"
        className="flex size-8 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors duration-150 outline-none hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 data-popup-open:bg-muted data-popup-open:text-foreground"
      >
        <SmilePlusIcon className="size-4" />
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner side="top" align={align} sideOffset={6} className="isolate z-50">
          <Popover.Popup className="flex h-[min(24rem,60svh)] w-[min(22rem,calc(100vw-1.5rem))] origin-(--transform-origin) flex-col overflow-hidden rounded-2xl glass-float text-popover-foreground transition-[opacity,scale] duration-150 ease-out data-ending-style:scale-[0.97] data-ending-style:opacity-0 data-starting-style:scale-[0.97] data-starting-style:opacity-0 motion-reduce:transition-none">
            <div className="flex justify-between gap-1 border-b p-1.5" aria-label="Szybkie reakcje">
              {QUICK_REACTIONS.map((emoji) => (
                <button
                  key={emoji}
                  type="button"
                  aria-pressed={mine.includes(emoji)}
                  onClick={() => pick(emoji)}
                  className={cn(
                    'flex size-10 items-center justify-center rounded-full text-2xl transition-[background-color,scale] duration-100 hover:scale-110 hover:bg-muted active:scale-95 motion-reduce:transition-none',
                    mine.includes(emoji) && 'bg-sky-200 dark:bg-sky-900/70',
                  )}
                >
                  {emoji}
                </button>
              ))}
            </div>
            <EmojiTab onEmoji={pick} />
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}

function EmojiTab({ onEmoji }: { onEmoji: (emoji: string) => void }) {
  const [recent, setRecent] = useState(() => {
    const stored = readRecent()
    return stored.length > 0 ? stored : DEFAULT_RECENT
  })
  const pick = (emoji: string) => {
    onEmoji(emoji)
    setRecent(rememberRecent(emoji))
  }

  return (
    <EmojiPicker.Root
      locale="pl"
      emojibaseUrl={EMOJIBASE_URL}
      columns={8}
      onEmojiSelect={({ emoji }) => pick(emoji)}
      className="isolate flex min-h-0 flex-1 flex-col"
    >
      <div className="relative px-2 pt-2">
        <SearchIcon className="pointer-events-none absolute top-1/2 left-4.5 mt-1 size-4 -translate-y-1/2 text-muted-foreground" />
        <EmojiPicker.Search
          autoFocus
          placeholder="Szukaj emotki"
          aria-label="Szukaj emotki"
          className="h-9 w-full rounded-lg border border-input bg-background pr-3 pl-8 text-sm outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 dark:bg-input/30"
        />
      </div>
      <div className="flex gap-0.5 overflow-x-auto px-2 pt-2 pb-1" aria-label="Ostatnio używane">
        {recent.slice(0, 8).map((emoji) => (
          <button
            key={emoji}
            type="button"
            onClick={() => pick(emoji)}
            className="flex size-9 shrink-0 items-center justify-center rounded-md text-xl transition-colors duration-100 hover:bg-muted"
          >
            {emoji}
          </button>
        ))}
      </div>
      <EmojiPicker.Viewport className="relative min-h-0 flex-1 outline-none">
        <EmojiPicker.Loading className="absolute inset-0 flex items-center justify-center text-sm text-muted-foreground">
          Wczytuję emotki…
        </EmojiPicker.Loading>
        <EmojiPicker.Empty className="absolute inset-0 flex items-center justify-center px-4 text-center text-sm text-muted-foreground">
          {({ search }) => <>Nie ma emotki „{search}”</>}
        </EmojiPicker.Empty>
        <EmojiPicker.List
          className="pb-1 select-none"
          components={{
            CategoryHeader: ({ category, ...props }) => (
              <div
                className="bg-popover/95 px-3 pt-2.5 pb-1 text-xs font-medium text-muted-foreground backdrop-blur-sm"
                {...props}
              >
                {category.label}
              </div>
            ),
            Row: ({ children, ...props }) => (
              <div className="scroll-my-1 px-1.5" {...props}>
                {children}
              </div>
            ),
            Emoji: ({ emoji, ...props }) => (
              <button
                className="flex size-9 items-center justify-center rounded-md text-xl data-active:bg-muted"
                {...props}
              >
                {emoji.emoji}
              </button>
            ),
          }}
        />
      </EmojiPicker.Viewport>
      <div className="flex h-11 items-center gap-2 border-t px-3">
        <EmojiPicker.ActiveEmoji>
          {({ emoji }) =>
            emoji ? (
              <span className="flex min-w-0 flex-1 items-center gap-2 text-sm">
                <span className="text-xl">{emoji.emoji}</span>
                <span className="truncate text-muted-foreground">{emoji.label}</span>
              </span>
            ) : (
              <span className="min-w-0 flex-1 truncate text-sm text-muted-foreground">Wybierz emotkę</span>
            )
          }
        </EmojiPicker.ActiveEmoji>
        <EmojiPicker.SkinToneSelector
          aria-label="Zmień odcień skóry"
          title="Odcień skóry"
          className="flex size-8 shrink-0 items-center justify-center rounded-md text-lg hover:bg-muted"
        />
      </div>
    </EmojiPicker.Root>
  )
}

function GifTab({ onGif }: { onGif: (file: File) => void }) {
  const [text, setText] = useState('')
  const [query, setQuery] = useState('')
  const [loading, setLoading] = useState<string | null>(null)
  const sentinel = useRef<HTMLDivElement>(null)
  const list = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const timer = window.setTimeout(() => setQuery(text.trim()), 350)
    return () => window.clearTimeout(timer)
  }, [text])

  const gifs = useChatGifs(query, true)
  const pages = gifs.data?.pages ?? []
  const configured = pages[0]?.configured ?? true
  const items = pages.flatMap((page) => page.items)
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = gifs

  // Nowe wyszukiwanie zaczyna od góry. Bez tego lista zostawała przewinięta jak poprzednia, a wyniki z pamięci
  // (kilka doczytanych porcji) stawały od razu daleko w dole.
  useLayoutEffect(() => {
    if (list.current) list.current.scrollTop = 0
  }, [query])

  // Kolejne GIF-y doczytują się przy końcu listy (licząc od samej listy, nie od okna przeglądarki).
  useEffect(() => {
    const element = sentinel.current
    if (!element || !hasNextPage) return
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting) && !isFetchingNextPage) void fetchNextPage()
      },
      { root: list.current, rootMargin: '200px' },
    )
    observer.observe(element)
    return () => observer.disconnect()
  }, [hasNextPage, isFetchingNextPage, fetchNextPage, items.length])

  const pick = async (gif: ChatGif) => {
    if (loading) return
    setLoading(gif.id)
    try {
      onGif(await fetchChatGif(gif))
    } catch (error) {
      toast.error(error instanceof ApiError ? error.message : 'Nie udało się pobrać GIF-a')
    } finally {
      setLoading(null)
    }
  }

  if (!configured) {
    return (
      <p className="flex flex-1 items-center justify-center px-6 text-center text-sm text-muted-foreground">
        Wyszukiwarka GIF-ów nie jest jeszcze włączona na serwerze. Własny plik GIF dołączysz spinaczem albo wklejając go
        (Ctrl+V).
      </p>
    )
  }

  // Dwie kolumny jak tablica: każda dostaje GIF-y na zmianę, a wysokość wynika z proporcji.
  const columns: ChatGif[][] = [[], []]
  items.forEach((gif, index) => columns[index % 2].push(gif))

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="relative px-2 pt-2 pb-2">
        <SearchIcon className="pointer-events-none absolute top-1/2 left-4.5 size-4 -translate-y-1/2 text-muted-foreground" />
        <input
          autoFocus
          type="search"
          value={text}
          onChange={(event) => setText(event.target.value)}
          placeholder="Szukaj GIF-ów (np. brawo, dzięki)"
          aria-label="Szukaj GIF-ów"
          className="h-9 w-full rounded-lg border border-input bg-background pr-3 pl-8 text-sm outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 dark:bg-input/30"
        />
      </div>
      <div
        ref={list}
        className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-2 [overflow-anchor:none]"
        aria-busy={gifs.isFetching}
      >
        {gifs.isError ? (
          <p className="px-4 py-8 text-center text-sm text-muted-foreground">
            {gifs.error instanceof ApiError ? gifs.error.message : 'Nie udało się wczytać GIF-ów'}
          </p>
        ) : gifs.isPending ? (
          <div className="grid grid-cols-2 gap-1.5">
            {Array.from({ length: 6 }, (_, index) => (
              <div key={index} className="loading-shimmer h-24 rounded-lg bg-muted" />
            ))}
          </div>
        ) : items.length === 0 ? (
          <p className="px-4 py-8 text-center text-sm text-muted-foreground">Nie znaleziono GIF-ów „{query}”</p>
        ) : (
          <div className="flex gap-1.5">
            {columns.map((column, index) => (
              <div key={index} className="flex min-w-0 flex-1 flex-col gap-1.5">
                {column.map((gif) => (
                  <button
                    key={gif.id}
                    type="button"
                    title={gif.title || 'GIF'}
                    disabled={loading !== null}
                    onClick={() => void pick(gif)}
                    style={{ aspectRatio: gif.width && gif.height ? `${gif.width} / ${gif.height}` : '4 / 3' }}
                    className="relative block w-full overflow-hidden rounded-lg bg-muted outline-none focus-visible:ring-3 focus-visible:ring-ring/50 disabled:cursor-wait"
                  >
                    <img
                      src={gif.previewUrl}
                      alt={gif.title || 'GIF'}
                      loading="lazy"
                      decoding="async"
                      referrerPolicy="no-referrer"
                      className="size-full object-cover"
                    />
                    {loading === gif.id && (
                      <span className="absolute inset-0 flex items-center justify-center bg-background/60">
                        <LoaderCircleIcon className="size-6 animate-spin" />
                      </span>
                    )}
                  </button>
                ))}
              </div>
            ))}
          </div>
        )}
        <div ref={sentinel} className="h-2" />
        {isFetchingNextPage && <p className="pb-2 text-center text-xs text-muted-foreground">Wczytuję kolejne…</p>}
      </div>
      <p className="border-t px-3 py-1.5 text-right text-[0.65rem] tracking-wide text-muted-foreground uppercase">
        Powered by GIPHY
      </p>
    </div>
  )
}
