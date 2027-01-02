import { useEffect } from 'react'
import { AppState } from 'react-native'
import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from '@tanstack/react-query'

import { api, filePart } from './api'
import { newClientId } from './chat-outbox'
import { isLiveConnected } from './live'
import type {
  ChatConversation,
  ChatInfo,
  ChatLogoChange,
  ChatMediaItem,
  ChatMessage,
  ChatPeople,
  ChatPerson,
  ChatSearchHit,
  ChatSettings,
  ChatStarred,
  ChatTheme,
  ChatThread,
} from './types'

/*
 * Czat w telefonie. Zmiany przychodzą strumieniem na żywo (lib/live.ts, ten sam co w przeglądarce), a odpytywanie
 * zostaje na zapas: rzadko, gdy strumień działa, i co kilka sekund, gdy go nie ma. Wysyłka idzie przez kolejkę
 * (lib/chat-outbox.ts), więc działa też bez sieci. Nowe wiadomości poza aplikacją przychodzą pushem (lib/push.ts).
 */

const KEY = ['chat'] as const

/** Przy działającym strumieniu tylko zapas; bez niego „pisze…” i odczyt przychodzą z odpytywania. */
const pollEvery = (connected: number, offline: number) => () => (isLiveConnected() ? connected : offline)

const settingsKey = [...KEY, 'settings'] as const
const conversationsKey = (storeId: string | undefined) => [...KEY, 'conversations', storeId ?? null]

/** Zmieniona wiadomość (treść, głos w ankiecie, reakcja) od razu w rozmowie, bez czekania na odświeżenie. */
function replaceMessage(queryClient: QueryClient, message: ChatMessage) {
  queryClient.setQueriesData<InfiniteData<ChatThread, string | null>>({ queryKey: [...KEY, 'thread'] }, (data) => {
    if (!data?.pages.some((page) => page.messages.some((item) => item.id === message.id))) return data
    return {
      ...data,
      pages: data.pages.map((page) => ({
        ...page,
        messages: page.messages.map((item) => (item.id === message.id ? message : item)),
      })),
    }
  })
}

/** „Oznacz jako zrobione” przy sprawie z rozmowy „Retilo” i cofnięcie. */
export function useFinishNotice() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ messageId, done }: { messageId: string; done: boolean }) =>
      api<ChatMessage>(`/chat/messages/${messageId}/notice`, { method: 'PUT', json: { done } }),
    onSuccess: (message) => replaceMessage(queryClient, message),
  })
}

/** „Spróbuj ponownie” przy makrze, które stanęło; wiadomość pokazuje potem, że makro czeka albo działa. */
export function useRetryNotice() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ storeId, path }: { storeId: string; path: string }) =>
      api<unknown>(`/stores/${storeId}/${path}`, { method: 'POST' }),
    // Też po odmowie: ktoś mógł ponowić albo dokończyć sprawę wcześniej.
    onSettled: () => queryClient.invalidateQueries({ queryKey: [...KEY, 'thread'] }),
  })
}

export function useConversations(storeId: string | undefined) {
  return useQuery({
    queryKey: conversationsKey(storeId),
    queryFn: () => api<ChatConversation[]>(`/chat/conversations${storeId ? `?storeId=${storeId}` : ''}`),
    staleTime: 10_000,
    refetchInterval: pollEvery(60_000, 15_000),
  })
}

export function useChatUnread(enabled: boolean) {
  return useQuery({
    queryKey: [...KEY, 'unread'],
    queryFn: () => api<{ total: number }>('/chat/unread'),
    enabled,
    staleTime: 15_000,
    refetchInterval: 60_000,
  })
}

export function useThread(conversationId: string) {
  return useInfiniteQuery({
    queryKey: [...KEY, 'thread', conversationId],
    initialPageParam: null as string | null,
    queryFn: ({ pageParam }) =>
      api<ChatThread>(
        `/chat/conversations/${conversationId}/messages${pageParam ? `?before=${encodeURIComponent(pageParam)}` : ''}`,
      ),
    getNextPageParam: (page) => (page.hasMore && page.messages.length > 0 ? page.messages[0].createdAt : null),
    staleTime: 0,
    refetchInterval: pollEvery(60_000, 2_500),
  })
}

/** Panel informacji o rozmowie (i ostatnia aktywność drugiej osoby w nagłówku rozmowy). */
export function useChatInfo(conversationId: string, storeId: string | undefined, enabled = true) {
  return useQuery({
    queryKey: [...KEY, 'info', conversationId, storeId ?? null],
    enabled: enabled && !!conversationId,
    queryFn: () => api<ChatInfo>(`/chat/conversations/${conversationId}/info${storeId ? `?storeId=${storeId}` : ''}`),
    staleTime: 30_000,
    refetchInterval: 60_000,
  })
}

export function useChatMedia(conversationId: string) {
  return useQuery({
    queryKey: [...KEY, 'media', conversationId],
    queryFn: () => api<ChatMediaItem[]>(`/chat/conversations/${conversationId}/media`),
  })
}

export function useChatSearch(conversationId: string, query: string) {
  const text = query.trim()
  return useQuery({
    queryKey: [...KEY, 'search', conversationId, text],
    enabled: text.length >= 2,
    queryFn: () =>
      api<ChatSearchHit[]>(`/chat/conversations/${conversationId}/search?query=${encodeURIComponent(text)}`),
    staleTime: 30_000,
  })
}

/** Szukanie we wszystkich moich rozmowach (lista rozmów): od 2 znaków. */
export function useChatSearchAll(query: string) {
  const text = query.trim()
  return useQuery({
    queryKey: [...KEY, 'search', 'all', text],
    enabled: text.length >= 2,
    queryFn: () => api<ChatSearchHit[]>(`/chat/search?query=${encodeURIComponent(text)}`),
    staleTime: 30_000,
  })
}

/** Moje wiadomości z gwiazdką, od najnowszej. */
export function useStarredMessages() {
  return useQuery({ queryKey: [...KEY, 'starred'], queryFn: () => api<ChatStarred[]>('/chat/starred') })
}

/** Dłuższego odliczania telefon nie przyjmuje (32 bity milisekund). */
const MAX_TIMER_MS = 2_000_000_000

/** Wyciszone osoby i rozmowy. Wyciszenie na czas kończy się samo: ustawienia odświeżają się w tej chwili. */
export function useChatSettings() {
  return useQuery({
    queryKey: settingsKey,
    queryFn: () => api<ChatSettings>('/chat/settings'),
    staleTime: 5 * 60_000,
    refetchInterval: (query) => {
      const at = query.state.data?.nextUnmuteAt
      if (!at) return false
      return Math.min(Math.max(new Date(at).getTime() - Date.now(), 0) + 1_000, MAX_TIMER_MS)
    },
  })
}

/** Osoby do grupy: ze sklepu albo (company) ze wszystkich moich sklepów, bez mnie. */
export function useCandidates(storeId: string | undefined, company: boolean) {
  return useQuery({
    queryKey: [...KEY, 'candidates', storeId, company],
    enabled: !!storeId,
    queryFn: () => api<ChatPerson[]>(`/stores/${storeId}/chat/candidates?company=${company}`),
    staleTime: 5 * 60_000,
  })
}

export function usePeople(storeId: string | undefined) {
  return useQuery({
    queryKey: [...KEY, 'people', storeId],
    enabled: !!storeId,
    queryFn: () => api<ChatPeople>(`/stores/${storeId}/chat/people`),
    staleTime: 30_000,
    refetchInterval: 60_000,
  })
}

export function useChatActions() {
  const queryClient = useQueryClient()
  const onSuccess = () => queryClient.invalidateQueries({ queryKey: KEY })
  // Wyciszenie: odpowiedź to całe ustawienia, więc podmieniają je w pamięci bez pobierania.
  const onSettings = (settings: ChatSettings) => {
    queryClient.setQueryData(settingsKey, settings)
    void queryClient.invalidateQueries({ queryKey: [...KEY, 'unread'] })
    void queryClient.invalidateQueries({ queryKey: [...KEY, 'info'] })
  }
  return {
    retract: useMutation({
      mutationFn: (messageId: string) => api<ChatMessage>(`/chat/messages/${messageId}/retract`, { method: 'POST' }),
      onSuccess,
    }),
    restore: useMutation({
      mutationFn: (messageId: string) => api<ChatMessage>(`/chat/messages/${messageId}/restore`, { method: 'POST' }),
      onSuccess,
    }),
    // Przełącza moją reakcję (druga taka sama ją zdejmuje); zmienia tylko rozmowę.
    react: useMutation({
      mutationFn: ({ messageId, emoji }: { messageId: string; emoji: string }) =>
        api<ChatMessage>(`/chat/messages/${messageId}/reactions`, { method: 'POST', json: { emoji } }),
      onSuccess: (message) => {
        replaceMessage(queryClient, message)
        void queryClient.invalidateQueries({ queryKey: [...KEY, 'thread'] })
      },
    }),
    edit: useMutation({
      mutationFn: ({ messageId, body, mentions }: { messageId: string; body: string; mentions: string[] }) =>
        api<ChatMessage>(`/chat/messages/${messageId}`, { method: 'PUT', json: { body, mentions } }),
      onSuccess: (message) => {
        replaceMessage(queryClient, message)
        void onSuccess()
      },
    }),
    forward: useMutation({
      mutationFn: (input: { messageIds: string[]; conversationIds: string[] }) =>
        api<unknown>('/chat/forward', { method: 'POST', json: input }),
      onSuccess,
    }),
    star: useMutation({
      mutationFn: (input: { messageIds: string[]; starred: boolean }) =>
        api<unknown>('/chat/starred', { method: 'PUT', json: input }),
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: [...KEY, 'thread'] })
        void queryClient.invalidateQueries({ queryKey: [...KEY, 'starred'] })
      },
    }),
    // „Usuń u mnie”: wiadomość znika tylko u mnie i da się ją przywrócić.
    hide: useMutation({
      mutationFn: (messageIds: string[]) => api<unknown>('/chat/hidden', { method: 'POST', json: { messageIds } }),
      onSuccess,
    }),
    unhide: useMutation({
      mutationFn: (messageIds: string[]) =>
        api<unknown>('/chat/hidden/restore', { method: 'POST', json: { messageIds } }),
      onSuccess,
    }),
    pin: useMutation({
      mutationFn: ({ messageId, hours }: { messageId: string; hours: number }) =>
        api<unknown>(`/chat/messages/${messageId}/pin`, { method: 'PUT', json: { hours } }),
      onSuccess,
    }),
    unpin: useMutation({
      mutationFn: (messageId: string) => api<unknown>(`/chat/messages/${messageId}/pin`, { method: 'DELETE' }),
      onSuccess,
    }),
    createPoll: useMutation({
      mutationFn: ({
        conversationId,
        ...input
      }: {
        conversationId: string
        question: string
        options: string[]
        multiple: boolean
        clientId: string
      }) => api<ChatMessage>(`/chat/conversations/${conversationId}/polls`, { method: 'POST', json: input }),
      onSuccess,
    }),
    vote: useMutation({
      mutationFn: ({ messageId, optionIds }: { messageId: string; optionIds: string[] }) =>
        api<ChatMessage>(`/chat/messages/${messageId}/votes`, { method: 'POST', json: { optionIds } }),
      onSuccess: (message) => replaceMessage(queryClient, message),
    }),
    // Układ listy (przypięta, archiwum, nieprzeczytana): odpowiedź to cała rozmowa, więc lista zmienia się od razu.
    setState: useMutation({
      mutationFn: ({
        conversationId,
        storeId,
        ...input
      }: {
        conversationId: string
        storeId: string | undefined
        pinned?: boolean
        archived?: boolean
        markedUnread?: boolean
      }) =>
        api<ChatConversation>(`/chat/conversations/${conversationId}/state${storeId ? `?storeId=${storeId}` : ''}`, {
          method: 'PUT',
          json: input,
        }),
      onSuccess: (conversation, { storeId }) => {
        queryClient.setQueryData<ChatConversation[]>(conversationsKey(storeId), (list) =>
          list?.map((item) => (item.id === conversation.id ? conversation : item)),
        )
        void queryClient.invalidateQueries({ queryKey: [...KEY, 'conversations'] })
        void queryClient.invalidateQueries({ queryKey: [...KEY, 'unread'] })
        void queryClient.invalidateQueries({ queryKey: settingsKey })
      },
    }),
    setPosting: useMutation({
      mutationFn: ({ conversationId, adminsOnly }: { conversationId: string; adminsOnly: boolean }) =>
        api<ChatConversation>(`/chat/conversations/${conversationId}/posting`, {
          method: 'PUT',
          json: { adminsOnly },
        }),
      onSuccess,
    }),
    leave: useMutation({
      mutationFn: (conversationId: string) =>
        api<unknown>(`/chat/conversations/${conversationId}/leave`, { method: 'POST' }),
      onSuccess,
    }),
    rejoin: useMutation({
      mutationFn: (conversationId: string) =>
        api<ChatConversation>(`/chat/conversations/${conversationId}/rejoin`, { method: 'POST' }),
      onSuccess,
    }),
    // Kontakt (karta osoby) idzie od razu, bez kolejki wysyłki.
    sendContact: useMutation({
      mutationFn: ({ conversationId, contactId }: { conversationId: string; contactId: string }) =>
        api<ChatMessage>(`/chat/conversations/${conversationId}/messages`, {
          method: 'POST',
          json: { contactId, clientId: newClientId() },
        }),
      onSuccess,
    }),
    direct: useMutation({
      mutationFn: ({ userId, storeId }: { userId: string; storeId: string | undefined }) =>
        api<ChatConversation>(`/chat/direct${storeId ? `?storeId=${storeId}` : ''}`, {
          method: 'POST',
          json: { userId },
        }),
      onSuccess,
    }),
    createGroup: useMutation({
      mutationFn: (input: { name: string; storeId: string | null; memberIds: string[] }) =>
        api<ChatConversation>('/chat/groups', { method: 'POST', json: input }),
      onSuccess,
    }),
    rename: useMutation({
      mutationFn: ({ conversationId, name }: { conversationId: string; name: string }) =>
        api<ChatConversation>(`/chat/conversations/${conversationId}/name`, { method: 'PUT', json: { name } }),
      onSuccess,
    }),
    setMembers: useMutation({
      mutationFn: ({ conversationId, userIds }: { conversationId: string; userIds: string[] }) =>
        api<ChatConversation>(`/chat/conversations/${conversationId}/members`, { method: 'PUT', json: { userIds } }),
      onSuccess,
    }),
    setLogo: useMutation({
      mutationFn: ({ conversationId, uri }: { conversationId: string; uri: string }) => {
        const form = new FormData()
        form.append('file', filePart(uri, 'logo.jpg', 'image/jpeg'))
        return api<ChatLogoChange>(`/chat/conversations/${conversationId}/logo`, {
          method: 'PUT',
          form,
          timeoutMs: 60_000,
        })
      },
      onSuccess,
    }),
    removeLogo: useMutation({
      mutationFn: (conversationId: string) =>
        api<ChatLogoChange>(`/chat/conversations/${conversationId}/logo`, { method: 'DELETE' }),
      onSuccess,
    }),
    restoreLogo: useMutation({
      mutationFn: ({ conversationId, logoId }: { conversationId: string; logoId: string }) =>
        api<ChatConversation>(`/chat/conversations/${conversationId}/logo/${logoId}/restore`, { method: 'POST' }),
      onSuccess,
    }),
    setTheme: useMutation({
      mutationFn: ({ conversationId, theme }: { conversationId: string; theme: ChatTheme }) =>
        api<{ theme: ChatTheme }>(`/chat/conversations/${conversationId}/theme`, { method: 'PUT', json: { theme } }),
      onSuccess,
    }),
    describe: useMutation({
      mutationFn: ({ conversationId, description }: { conversationId: string; description: string }) =>
        api<ChatInfo>(`/chat/conversations/${conversationId}/description`, { method: 'PUT', json: { description } }),
      onSuccess,
    }),
    muteUser: useMutation({
      mutationFn: ({ userId, muted, hours }: { userId: string; muted: boolean; hours?: number | null }) =>
        api<ChatSettings>(`/chat/mutes/users/${userId}`, { method: 'PUT', json: { muted, hours: hours ?? null } }),
      onSuccess: onSettings,
    }),
    muteConversation: useMutation({
      mutationFn: ({
        conversationId,
        muted,
        hours,
      }: {
        conversationId: string
        muted: boolean
        hours?: number | null
      }) =>
        api<ChatSettings>(`/chat/mutes/conversations/${conversationId}`, {
          method: 'PUT',
          json: { muted, hours: hours ?? null },
        }),
      onSuccess: onSettings,
    }),
    read: useMutation({
      mutationFn: (conversationId: string) =>
        api<void>(`/chat/conversations/${conversationId}/read`, { method: 'POST' }),
      // Sama rozmowa odpytuje się i tak; tu tylko liczniki nieprzeczytanych.
      onSuccess: () => {
        void queryClient.invalidateQueries({ queryKey: [...KEY, 'conversations'] })
        void queryClient.invalidateQueries({ queryKey: [...KEY, 'unread'] })
      },
    }),
  }
}

/** Podgląd zdjęcia: serwer przekierowuje na adres w R2 albo oddaje obraz z bazy. */
export function chatImagePath(attachmentId: string) {
  return `/api/chat/attachments/${attachmentId}/view`
}

export function sendTyping(conversationId: string) {
  void api<void>(`/chat/conversations/${conversationId}/typing`, { method: 'POST' }).catch(() => undefined)
}

/** Obecność do czatu: co minutę, gdy aplikacja jest na ekranie. */
export function usePresenceHeartbeat(enabled: boolean) {
  useEffect(() => {
    if (!enabled) return
    const beat = () => {
      if (AppState.currentState !== 'active') return
      void api<void>('/chat/presence', { method: 'POST' }).catch(() => undefined)
    }
    beat()
    const timer = setInterval(beat, 60_000)
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') beat()
    })
    return () => {
      clearInterval(timer)
      subscription.remove()
    }
  }, [enabled])
}
