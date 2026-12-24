import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { MessagesSquareIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { hasPermission, useCurrentUser } from '@/features/auth/api'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import type { ChatConversation, ChatPerson } from '@/lib/types'
import { useMediaQuery } from '@/lib/use-media-query'
import { cn } from '@/lib/utils'

import { useChatActions, useChatUnread, useConversations, useThread } from './api'
import { ChatNotificationsPrompt, ChatPreferencesDialog } from './ChatPreferencesDialog'
import { ChatSidebar } from './ChatSidebar'
import { ChatTasksBar } from './ChatTasksBar'
import { ChatThread, type InfoView } from './ChatThread'
import { ConversationInfo } from './ConversationInfo'
import { useLiveTyping } from './conversation-list'
import { GroupDialog } from './GroupDialog'
import { CONVERSATION_PARAM } from './notifications'
import { PeoplePanel } from './PeoplePanel'
import { ProfileDialogHost } from './profile'

/**
 * Czat firmowy: po lewej rozmowy (przypięte na górze, dalej od najświeższej), w środku rozmowa, po prawej osoby sklepu
 * (w pracy i pozostali) albo informacje o rozmowie.
 */
export function ChatPage() {
  const me = useCurrentUser()
  const store = useCurrentStore()
  const storeId = store?.id
  const [params, setParams] = useSearchParams()
  const selected = params.get(CONVERSATION_PARAM)
  const { data: conversations } = useConversations(storeId)
  const [groupDialog, setGroupDialog] = useState<{ group?: ChatConversation; members?: ChatPerson[] } | null>(null)
  const [peopleOpen, setPeopleOpen] = useState(false)
  const [preferencesOpen, setPreferencesOpen] = useState(false)
  // Panel informacji należy do rozmowy: po przejściu do innej się zamyka.
  const [info, setInfo] = useState<{ conversationId: string; view: InfoView } | null>(null)
  const infoOpen = info !== null && info.conversationId === selected
  // Od xl panel stoi w prawej kolumnie (jak w xl-grid-cols), niżej jako okno.
  const wide = useMediaQuery('(min-width: 80rem)')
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

  if (!storeId) return null

  return (
    <div data-wide-page data-fit-page className="flex min-h-0 flex-1 flex-col">
      {/* Na wąskim ekranie otwarta rozmowa zajmuje cały ekran, a zadania są przy liście rozmów. */}
      <div className={cn(selected && 'max-lg:hidden')}>
        <ChatTasksBar storeId={storeId} />
        <ChatNotificationsPrompt />
      </div>
      <div className="grid h-[calc(100svh-5.5rem)] min-h-0 flex-none grid-cols-[minmax(0,1fr)] grid-rows-[minmax(0,1fr)] overflow-hidden rounded-xl border bg-card lg:h-auto lg:flex-1 lg:grid-cols-[21rem_minmax(0,1fr)] xl:grid-cols-[22rem_minmax(0,1fr)_18rem]">
        <aside className={cn('flex min-h-0 flex-col border-r', selected && 'hidden lg:flex')}>
          <ChatSidebar
            storeId={storeId}
            selected={selected}
            typing={typing}
            onSelect={select}
            onNewGroup={canStoreGroup || canCompanyGroup ? () => setGroupDialog({}) : undefined}
            onPreferences={() => setPreferencesOpen(true)}
            onPeople={() => setPeopleOpen(true)}
          />
        </aside>
        <section className={cn('min-h-0', !selected && 'hidden lg:block')}>
          {selected ? (
            <ChatThread
              conversationId={selected}
              meId={me.id}
              typingNow={typing.get(selected) ?? []}
              onBack={() => select(null)}
              onTogglePeople={() => setPeopleOpen(true)}
              onOpenInfo={(view) => setInfo({ conversationId: selected, view })}
              onOpenConversation={select}
            />
          ) : (
            <div className="flex h-full flex-col items-center justify-center gap-2 bg-muted/50 p-6 text-center text-muted-foreground">
              <MessagesSquareIcon className="size-12 opacity-40" strokeWidth={1.5} />
              <p className="text-sm">Wybierz rozmowę z listy albo zacznij nową.</p>
            </div>
          )}
        </section>
        <aside className="hidden min-h-0 border-l xl:block">
          {infoOpen && selected ? (
            <ConversationInfo
              key={`${selected}:${info?.view}`}
              conversationId={selected}
              initialView={info?.view}
              onClose={() => setInfo(null)}
              onManage={(group, members) => setGroupDialog({ group, members })}
              onOpenConversation={(id) => {
                setInfo(null)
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
      <Dialog open={infoOpen && !wide} onOpenChange={(next) => !next && setInfo(null)}>
        <DialogContent className="h-[85svh] p-0 sm:max-w-md" showCloseButton={false}>
          <DialogTitle className="sr-only">Informacje o rozmowie</DialogTitle>
          {selected && (
            <ConversationInfo
              key={`${selected}:${info?.view}`}
              conversationId={selected}
              initialView={info?.view}
              onClose={() => setInfo(null)}
              onManage={(group, members) => setGroupDialog({ group, members })}
              onOpenConversation={(id) => {
                setInfo(null)
                select(id)
              }}
              onJumped={() => setInfo(null)}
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
