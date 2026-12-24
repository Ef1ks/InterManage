import { useState } from 'react'
import { BarcodeIcon, MessageSquarePlusIcon, PackagePlusIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { listTime } from '@/features/chat/format'
import { ApiError } from '@/lib/api'
import { cn } from '@/lib/utils'

import {
  type AssistantConversationSummary,
  useDeleteAssistantConversation,
  useRestoreAssistantConversation,
} from './api'
import { CodeLinksDialog, useCodeLinks } from './code-links'
import { NewArticlesDialog } from './new-articles'
import { useNewArticles } from './new-articles-api'

/** Od tylu rozmów lista ma szukanie po tytule. */
const SEARCH_FROM = 8

/** Lewa strona asystenta jak w czacie: tytuł, nowa rozmowa i lista. Na wąskim ekranie ta sama w oknie. */
export function AssistantSidebar({
  storeId,
  conversations,
  loading,
  selected,
  onSelect,
}: {
  storeId: string
  conversations: AssistantConversationSummary[]
  loading: boolean
  selected: string | null
  onSelect: (id: string | null) => void
}) {
  const [query, setQuery] = useState('')
  const text = query.trim().toLocaleLowerCase('pl')
  const shown = text ? conversations.filter(({ title }) => title.toLocaleLowerCase('pl').includes(text)) : conversations
  return (
    <div className="flex h-full min-h-0 flex-col">
      <header className="flex items-center gap-0.5 py-2 pr-2 pl-4">
        <h1 className="flex-1 text-xl font-bold">Asystent AI</h1>
        <Button
          variant="ghost"
          size="icon"
          aria-label="Nowa rozmowa"
          title="Nowa rozmowa"
          onClick={() => onSelect(null)}
        >
          <MessageSquarePlusIcon />
        </Button>
      </header>
      {conversations.length >= SEARCH_FROM && (
        <SearchInput value={query} onChange={setQuery} placeholder="Szukaj rozmowy" className="mx-3 mb-2" />
      )}
      <div className="min-h-0 flex-1 overflow-y-auto pb-2">
        {loading ? (
          <LoadingPanel className="mx-3 h-48 rounded-lg" />
        ) : (
          <ConversationList
            storeId={storeId}
            conversations={shown}
            empty={text ? 'Nie ma rozmowy z takim tytułem.' : 'Tu pojawią się Twoje rozmowy.'}
            selected={selected}
            onSelect={onSelect}
          />
        )}
      </div>
      <div className="grid gap-1 border-t p-2 empty:hidden">
        <CodeLinksButton storeId={storeId} className="justify-start" />
        <NewArticlesButton storeId={storeId} className="justify-start" />
      </div>
    </div>
  )
}

/** Lista kodów do dopięcia z liczbą czekających; bez podglądu Wprowadzania danych przycisku nie ma. */
export function CodeLinksButton({
  storeId,
  iconOnly = false,
  className,
}: {
  storeId: string
  iconOnly?: boolean
  className?: string
}) {
  const canView = useCan('DATA_ENTRY')
  const links = useCodeLinks(storeId, canView)
  const [open, setOpen] = useState(false)
  if (!canView) return null
  const waiting = links.data?.filter((link) => link.status === 'WAITING').length ?? 0
  return (
    <>
      <Button variant="ghost" className={className} onClick={() => setOpen(true)}>
        <BarcodeIcon data-icon="inline-start" />
        <span className={cn(iconOnly && 'sr-only')}>Kody do dopięcia</span>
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
export function NewArticlesButton({
  storeId,
  iconOnly = false,
  className,
}: {
  storeId: string
  iconOnly?: boolean
  className?: string
}) {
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
        <span className={cn(iconOnly && 'sr-only')}>Nowe kartoteki</span>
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
  empty,
  selected,
  onSelect,
}: {
  storeId: string
  conversations: AssistantConversationSummary[]
  /** Tekst pustej listy. */
  empty: string
  selected: string | null
  onSelect: (id: string | null) => void
}) {
  const remove = useDeleteAssistantConversation(storeId)
  const restore = useRestoreAssistantConversation(storeId)

  if (conversations.length === 0) {
    return <p className="px-4 py-6 text-center text-sm text-muted-foreground">{empty}</p>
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
    <ul>
      {conversations.map((conversation) => (
        <li key={conversation.id} className="group/item relative">
          <button
            type="button"
            onClick={() => onSelect(conversation.id)}
            aria-current={selected === conversation.id ? 'page' : undefined}
            className={cn(
              'flex w-full items-baseline gap-2 py-2.5 pr-10 pl-4 text-left outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset',
              selected === conversation.id ? 'bg-accent' : 'hover:bg-muted',
            )}
          >
            <span className="line-clamp-2 min-w-0 flex-1 text-[0.9rem] leading-snug font-medium">
              {conversation.title}
            </span>
            <span className="shrink-0 text-[0.7rem] text-muted-foreground tabular-nums">
              {listTime(conversation.updatedAt)}
            </span>
          </button>
          <Button
            variant="ghost"
            size="icon-xs"
            aria-label="Usuń rozmowę"
            title="Usuń rozmowę"
            className="absolute top-2 right-2 text-muted-foreground opacity-0 group-hover/item:opacity-100 hover:text-destructive focus-visible:opacity-100 [@media(hover:none)]:opacity-100"
            onClick={() => removeConversation(conversation)}
          >
            <Trash2Icon />
          </Button>
        </li>
      ))}
    </ul>
  )
}
