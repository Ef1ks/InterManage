import { useMemo, useState } from 'react'
import { useSearchParams } from 'react-router'
import { MessagesSquareIcon, PlusIcon, SettingsIcon, UsersRoundIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { hasPermission, useCurrentUser } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { ChatConversation, ChatPerson } from '@/lib/types'
import { useMediaQuery } from '@/lib/use-media-query'
import { cn } from '@/lib/utils'

import { useChatActions, useChatUnread, useConversations, useThread } from './api'
import { ChatNotificationsPrompt, ChatPreferencesDialog } from './ChatPreferencesDialog'
import { ChatTasksBar } from './ChatTasksBar'
import { ChatThread } from './ChatThread'
import { ConversationInfo } from './ConversationInfo'
import { conversationTitle } from './format'
import { ConversationSections, useLiveTyping, useMutedChats } from './conversation-list'
import { GroupDialog } from './GroupDialog'
import { CONVERSATION_PARAM } from './notifications'
import { PeoplePanel } from './PeoplePanel'
import { ProfileDialogHost } from './profile'

/**
 * Czat firmowy: po lewej rozmowy (najpierw bieżącego sklepu, niżej niezależne od sklepu i z innych sklepów, w każdej
 * części grupy przed rozmowami z osobami), w środku rozmowa, po prawej osoby sklepu (w pracy i pozostali).
 */
export function ChatPage() {
  const me = useCurrentUser()
  const store = useCurrentStore()
  const storeId = store?.id
  const [params, setParams] = useSearchParams()
  const selected = params.get(CONVERSATION_PARAM)
  const { data: conversations, isPending } = useConversations(storeId)
  const [query, setQuery] = useState('')
  const [groupDialog, setGroupDialog] = useState<{ group?: ChatConversation; members?: ChatPerson[] } | null>(null)
  const [peopleOpen, setPeopleOpen] = useState(false)
  const [preferencesOpen, setPreferencesOpen] = useState(false)
  // Panel informacji należy do rozmowy: po przejściu do innej się zamyka.
  const [infoFor, setInfoFor] = useState<string | null>(null)
  const infoOpen = infoFor !== null && infoFor === selected
  // Od xl panel stoi w prawej kolumnie (jak w xl-grid-cols), niżej jako okno.
  const wide = useMediaQuery('(min-width: 80rem)')
  const muted = useMutedChats()
  const typing = useLiveTyping()
  const { direct } = useChatActions()
  // Panel osób idzie za otwartą rozmową: jej sklep i (poza czatem całego sklepu) tylko jej członkowie.
  const open = useThread(selected).data?.pages[0]
  const panelStoreId = open?.conversation.storeId ?? storeId
  const panelMembers = open && open.conversation.kind !== 'STORE' ? open.members : undefined
  const peopleTitle = open ? 'Osoby w rozmowie' : 'Osoby w sklepie'

  const select = (id: string | null) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        if (id) next.set(CONVERSATION_PARAM, id)
        else next.delete(CONVERSATION_PARAM)
        return next
      },
      { replace: id === null },
    )

  const openDirect = (userId: string) =>
    direct.mutate(
      { userId, storeId },
      {
        onSuccess: (conversation) => {
          select(conversation.id)
          setPeopleOpen(false)
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się otworzyć rozmowy'),
      },
    )

  const canStoreGroup = hasPermission(me, 'CHAT', 'EDIT')
  const canCompanyGroup =
    me.owner || Object.values(me.storePermissions).some((permissions) => permissions.CHAT === 'EDIT')

  const filtered = useMemo(() => {
    const text = query.trim().toLowerCase()
    return (conversations ?? []).filter((conversation) => conversationTitle(conversation).toLowerCase().includes(text))
  }, [conversations, query])

  if (!storeId) return null

  return (
    <div data-wide-page data-fit-page className="flex min-h-0 flex-1 flex-col">
      <ChatTasksBar storeId={storeId} />
      <ChatNotificationsPrompt />
      <div className="grid h-[calc(100svh-5.5rem)] min-h-0 flex-1 overflow-hidden rounded-xl border bg-card lg:h-auto lg:grid-cols-[19rem_minmax(0,1fr)] xl:grid-cols-[19rem_minmax(0,1fr)_17rem]">
        <aside className={cn('flex min-h-0 flex-col border-r', selected && 'hidden lg:flex')}>
          <div className="flex items-center gap-2 px-3 pt-3 pb-2">
            <h1 className="flex-1 text-lg font-semibold">Czat</h1>
            {(canStoreGroup || canCompanyGroup) && (
              <Button variant="outline" size="sm" onClick={() => setGroupDialog({})}>
                <PlusIcon data-icon="inline-start" />
                Grupa
              </Button>
            )}
            <Button
              variant="ghost"
              size="icon-sm"
              aria-label="Ustawienia czatu"
              title="Ustawienia czatu: dźwięk, powiadomienia, odczyty, wyciszone"
              onClick={() => setPreferencesOpen(true)}
            >
              <SettingsIcon />
            </Button>
            <Button
              variant="ghost"
              size="icon-sm"
              className="xl:hidden"
              aria-label="Osoby w sklepie"
              onClick={() => setPeopleOpen(true)}
            >
              <UsersRoundIcon />
            </Button>
          </div>
          <SearchInput value={query} onChange={setQuery} placeholder="Szukaj rozmowy" className="mx-3 mb-2" />
          <div className="min-h-0 flex-1 overflow-y-auto pb-3">
            {isPending ? (
              <LoadingPanel className="mx-3 h-64 rounded-xl" />
            ) : (
              <ConversationSections
                conversations={filtered}
                storeNumber={store?.number}
                meId={me.id}
                selected={selected}
                typing={typing}
                muted={muted}
                onSelect={select}
              />
            )}
          </div>
        </aside>
        <section className={cn('min-h-0', !selected && 'hidden lg:block')}>
          {selected ? (
            <ChatThread
              conversationId={selected}
              meId={me.id}
              typingNow={typing.get(selected) ?? []}
              onBack={() => select(null)}
              onTogglePeople={() => setPeopleOpen(true)}
              onOpenInfo={() => setInfoFor(selected)}
            />
          ) : (
            <div className="flex h-full flex-col items-center justify-center gap-2 p-6 text-center text-muted-foreground">
              <MessagesSquareIcon className="size-10 opacity-40" />
              <p className="text-sm">Wybierz rozmowę albo kliknij osobę po prawej, żeby do niej napisać.</p>
            </div>
          )}
        </section>
        <aside className="hidden min-h-0 border-l xl:block">
          {infoOpen && selected ? (
            <ConversationInfo
              key={selected}
              conversationId={selected}
              onClose={() => setInfoFor(null)}
              onManage={(group, members) => setGroupDialog({ group, members })}
              onOpenConversation={(id) => {
                setInfoFor(null)
                select(id)
              }}
            />
          ) : (
            <PeoplePanel
              storeId={panelStoreId ?? storeId}
              meId={me.id}
              onOpen={openDirect}
              opening={direct.isPending ? (direct.variables?.userId ?? null) : null}
              members={panelMembers}
            />
          )}
        </aside>
      </div>

      <Dialog open={peopleOpen} onOpenChange={setPeopleOpen}>
        <DialogContent className="max-h-[85svh] p-0 sm:max-w-sm">
          <DialogHeader className="px-4 pt-4">
            <DialogTitle>{peopleTitle}</DialogTitle>
          </DialogHeader>
          <div className="max-h-[70svh]">
            <PeoplePanel
              storeId={panelStoreId ?? storeId}
              meId={me.id}
              onOpen={openDirect}
              opening={direct.isPending ? (direct.variables?.userId ?? null) : null}
              members={panelMembers}
            />
          </div>
        </DialogContent>
      </Dialog>

      {/* Poniżej szerokiego ekranu panel informacji jako okno (szeroki ma go w prawej kolumnie). */}
      <Dialog open={infoOpen && !wide} onOpenChange={(next) => !next && setInfoFor(null)}>
        <DialogContent className="h-[85svh] p-0 sm:max-w-md" showCloseButton={false}>
          <DialogTitle className="sr-only">Informacje o rozmowie</DialogTitle>
          {selected && (
            <ConversationInfo
              key={selected}
              conversationId={selected}
              onClose={() => setInfoFor(null)}
              onManage={(group, members) => setGroupDialog({ group, members })}
              onOpenConversation={(id) => {
                setInfoFor(null)
                select(id)
              }}
              onJumped={() => setInfoFor(null)}
            />
          )}
        </DialogContent>
      </Dialog>

      <ProfileDialogHost />

      <ChatPreferencesDialog
        open={preferencesOpen}
        onOpenChange={setPreferencesOpen}
        conversations={conversations ?? []}
      />

      <GroupDialog
        open={groupDialog !== null}
        onOpenChange={(open) => !open && setGroupDialog(null)}
        storeId={storeId}
        meId={me.id}
        group={groupDialog?.group}
        members={groupDialog?.members}
        canStoreGroup={canStoreGroup}
        canCompanyGroup={canCompanyGroup}
        onSaved={(conversation) => select(conversation.id)}
      />
    </div>
  )
}

/** Licznik nieprzeczytanych przy Czacie w menu. */
export function ChatUnreadBadge() {
  const { data } = useChatUnread()
  const count = data?.total ?? 0
  if (count === 0) return null
  return (
    <span
      aria-label={`${count} nieprzeczytanych wiadomości`}
      className="rounded-full bg-primary px-1.5 text-[0.7rem] leading-[1.125rem] font-semibold text-primary-foreground tabular-nums animate-in zoom-in-50 fade-in-0 duration-200 motion-reduce:animate-none"
    >
      {count > 99 ? '99+' : count}
    </span>
  )
}
