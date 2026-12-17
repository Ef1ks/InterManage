import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import { api, fetchNamedFile } from '@/lib/api'
import { useLiveConnected } from '@/lib/live-events'
import { BACKGROUND, BACKGROUND_STALE, livePoll } from '@/lib/poll'
import type {
  ChatConversation,
  ChatInfo,
  ChatMediaItem,
  ChatSearchHit,
  ChatLogoChange,
  ChatMessage,
  ChatPeople,
  ChatPerson,
  ChatProfile,
  ChatSettings,
  ChatSound,
  ChatSoundChange,
  ChatTone,
  ChatTheme,
  ChatThread,
} from '@/lib/types'

import { rememberImageSize } from './image-files'

/*
 * Czat: rozmowy nie należą do jednego sklepu, więc API jest pod /api/chat. Zmiany przychodzą na żywo (temat `chat`
 * w use-live-events), dlatego mutacje nie unieważniają wszystkich zapytań aplikacji, tylko zapytania czatu.
 */

export const chatKey = ['chat'] as const
const NO_GLOBAL_INVALIDATION = { invalidates: false }

/**
 * Najwięcej plików w jednej wiadomości i ich łączny rozmiar (tak samo w API): idą jednym żądaniem, a przy łączu sklepu
 * ok. 200 kB/s 10 MB to ok. 50 s, poniżej limitu Cloudflare.
 */
export const MAX_CHAT_FILES = 10
export const MAX_CHAT_FILE_BYTES = 10 * 1024 * 1024

/** Bez strumienia na żywo (łączy się po odświeżeniu, zerwany) czat odpytuje serwer co kilka sekund. */
const POLL_WITHOUT_LIVE_MS = 3_000

export function useConversations(storeId: string | undefined) {
  const live = useLiveConnected()
  return useQuery({
    queryKey: [...chatKey, 'conversations', storeId ?? null],
    queryFn: () => api<ChatConversation[]>(`/chat/conversations${storeId ? `?storeId=${storeId}` : ''}`),
    // Zapas przy działającym strumieniu; bez niego często.
    refetchInterval: live ? 60_000 : POLL_WITHOUT_LIVE_MS,
  })
}

/** Licznik nieprzeczytanych w menu. */
export function useChatUnread() {
  return useQuery({
    queryKey: [...chatKey, 'unread'],
    queryFn: () => api<{ total: number }>('/chat/unread'),
    // Nowa wiadomość przychodzi na żywo (`chat`).
    refetchInterval: livePoll(2 * 60_000),
    staleTime: BACKGROUND_STALE,
    meta: BACKGROUND,
  })
}

/** Wiadomości rozmowy porcjami: pierwsza strona to najnowsze, kolejne sięgają wstecz. */
export function useThread(conversationId: string | null) {
  const live = useLiveConnected()
  return useInfiniteQuery({
    queryKey: [...chatKey, 'thread', conversationId],
    enabled: conversationId !== null,
    initialPageParam: null as string | null,
    queryFn: ({ pageParam }) =>
      api<ChatThread>(
        `/chat/conversations/${conversationId}/messages${pageParam ? `?before=${encodeURIComponent(pageParam)}` : ''}`,
      ),
    getNextPageParam: (page) => (page.hasMore && page.messages.length > 0 ? page.messages[0].createdAt : null),
    refetchInterval: live ? 60_000 : POLL_WITHOUT_LIVE_MS,
  })
}

export function usePeople(storeId: string | undefined) {
  return useQuery({
    queryKey: [...chatKey, 'people', storeId],
    enabled: !!storeId,
    queryFn: () => api<ChatPeople>(`/stores/${storeId}/chat/people`),
    // Odbicia kart i zmiany grafiku: co minutę wystarczy.
    refetchInterval: 60_000,
  })
}

export function useCandidates(storeId: string | undefined, company: boolean, enabled = true) {
  return useQuery({
    queryKey: [...chatKey, 'candidates', storeId, company],
    enabled: enabled && !!storeId,
    queryFn: () => api<ChatPerson[]>(`/stores/${storeId}/chat/candidates?company=${company}`),
    staleTime: 5 * 60_000,
  })
}

export const attachmentUrl = (id: string) => `/chat/attachments/${id}`
/** Zdjęcie do `<img>` (pełny adres, bo nie idzie przez `api()`); serwer przekierowuje na podpisany adres w R2. */
export const imageViewUrl = (id: string) => `/api/chat/attachments/${id}/view`

export type ChatGif = {
  id: string
  title: string
  previewUrl: string
  previewGifUrl: string
  width: number
  height: number
}
export type ChatGifPage = { configured: boolean; items: ChatGif[]; nextOffset: number | null }

/** GIF-y z GIPHY przez nasz serwer (klucz zostaje na serwerze); bez zapytania popularne. */
export function useChatGifs(query: string, enabled: boolean) {
  return useInfiniteQuery({
    queryKey: [...chatKey, 'gifs', query],
    enabled,
    initialPageParam: 0,
    queryFn: ({ pageParam }) =>
      api<ChatGifPage>(`/chat/gifs?offset=${pageParam}${query ? `&query=${encodeURIComponent(query)}` : ''}`),
    getNextPageParam: (last) => last.nextOffset ?? undefined,
    staleTime: 10 * 60_000,
  })
}

/** Wybrany GIF jako plik do dołączenia do wiadomości. */
export async function fetchChatGif(gif: ChatGif): Promise<File> {
  const { fileName, blob } = await fetchNamedFile(`/chat/gifs/${gif.id}/file`, 'gif.gif')
  return rememberImageSize(new File([blob], fileName, { type: 'image/gif' }), gif.width, gif.height)
}
/** Pobranie zdjęcia zwykłym linkiem: przekierowanie do R2 z nazwą pliku działa bez CORS. */
export const imageDownloadUrl = (id: string) => `/api/chat/attachments/${id}`

export function useChatActions() {
  const queryClient = useQueryClient()
  const refresh = () => void queryClient.invalidateQueries({ queryKey: chatKey })
  const options = { meta: NO_GLOBAL_INVALIDATION, onSuccess: refresh }

  const retract = useMutation({
    ...options,
    mutationFn: (messageId: string) => api<ChatMessage>(`/chat/messages/${messageId}/retract`, { method: 'POST' }),
  })
  const restore = useMutation({
    ...options,
    mutationFn: (messageId: string) => api<ChatMessage>(`/chat/messages/${messageId}/restore`, { method: 'POST' }),
  })
  // Reakcja emotką: ta sama drugi raz ją zdejmuje. Odświeża tylko rozmowę (lista rozmów się nie zmienia).
  const react = useMutation({
    meta: NO_GLOBAL_INVALIDATION,
    mutationFn: ({ messageId, emoji }: { messageId: string; emoji: string }) =>
      api<ChatMessage>(`/chat/messages/${messageId}/reactions`, { method: 'POST', json: { emoji } }),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: [...chatKey, 'thread'] }),
  })
  const createGroup = useMutation({
    ...options,
    mutationFn: (input: { name: string; storeId: string | null; memberIds: string[] }) =>
      api<ChatConversation>('/chat/groups', { method: 'POST', json: input }),
  })
  const rename = useMutation({
    ...options,
    mutationFn: ({ conversationId, name }: { conversationId: string; name: string }) =>
      api<ChatConversation>(`/chat/conversations/${conversationId}/name`, { method: 'PUT', json: { name } }),
  })
  const setLogo = useMutation({
    ...options,
    mutationFn: ({ conversationId, file }: { conversationId: string; file: Blob }) => {
      const formData = new FormData()
      formData.append('file', file, 'logo.webp')
      return api<ChatLogoChange>(`/chat/conversations/${conversationId}/logo`, { method: 'PUT', formData })
    },
  })
  const removeLogo = useMutation({
    ...options,
    mutationFn: (conversationId: string) =>
      api<ChatLogoChange>(`/chat/conversations/${conversationId}/logo`, { method: 'DELETE' }),
  })
  const restoreLogo = useMutation({
    ...options,
    mutationFn: ({ conversationId, logoId }: { conversationId: string; logoId: string }) =>
      api<ChatConversation>(`/chat/conversations/${conversationId}/logo/${logoId}/restore`, { method: 'POST' }),
  })
  const setMembers = useMutation({
    ...options,
    mutationFn: ({ conversationId, userIds }: { conversationId: string; userIds: string[] }) =>
      api<ChatConversation>(`/chat/conversations/${conversationId}/members`, { method: 'PUT', json: { userIds } }),
  })
  const direct = useMutation({
    ...options,
    mutationFn: ({ userId, storeId }: { userId: string; storeId: string | undefined }) =>
      api<ChatConversation>(`/chat/direct${storeId ? `?storeId=${storeId}` : ''}`, {
        method: 'POST',
        json: { userId },
      }),
  })
  // Kontakt (karta osoby) idzie od razu, bez kolejki: bez sieci pokaże błąd, a nic nie ginie, bo to jedno kliknięcie.
  const sendContact = useMutation({
    ...options,
    mutationFn: ({ conversationId, contactId }: { conversationId: string; contactId: string }) =>
      api<ChatMessage>(`/chat/conversations/${conversationId}/messages`, {
        method: 'POST',
        json: { contactId, clientId: crypto.randomUUID() },
      }),
  })
  const read = useMutation({
    ...options,
    mutationFn: (conversationId: string) => api(`/chat/conversations/${conversationId}/read`, { method: 'POST' }),
  })
  return {
    retract,
    restore,
    react,
    createGroup,
    rename,
    setLogo,
    removeLogo,
    restoreLogo,
    setMembers,
    direct,
    sendContact,
    read,
  }
}

const settingsKey = [...chatKey, 'settings'] as const

/** Ustawienia czatu konta: potwierdzenia odczytu, dźwięk, wyciszone osoby i rozmowy. */
export function useChatSettings() {
  return useQuery({
    queryKey: settingsKey,
    queryFn: () => api<ChatSettings>('/chat/settings'),
    staleTime: 5 * 60_000,
  })
}

/** Zmiany ustawień czatu: odpowiedź to całe ustawienia, więc podmieniają je w pamięci bez pobierania. */
export function useChatSettingsActions() {
  const queryClient = useQueryClient()
  const options = {
    meta: NO_GLOBAL_INVALIDATION,
    onSuccess: (settings: ChatSettings) => queryClient.setQueryData(settingsKey, settings),
  }
  const save = useMutation({
    ...options,
    mutationFn: (input: { readReceipts: boolean; sound: ChatSound; tone: ChatTone }) =>
      api<ChatSettings>('/chat/settings', { method: 'PUT', json: input }),
  })
  const uploadSound = useMutation({
    meta: NO_GLOBAL_INVALIDATION,
    mutationFn: (file: File) => {
      const form = new FormData()
      form.append('file', file)
      return api<ChatSoundChange>('/chat/settings/sound', { method: 'PUT', formData: form })
    },
    onSuccess: (change: ChatSoundChange) => queryClient.setQueryData(settingsKey, change.settings),
  })
  const removeSound = useMutation({
    meta: NO_GLOBAL_INVALIDATION,
    mutationFn: () => api<ChatSoundChange>('/chat/settings/sound', { method: 'DELETE' }),
    onSuccess: (change: ChatSoundChange) => queryClient.setQueryData(settingsKey, change.settings),
  })
  const restoreSound = useMutation({
    ...options,
    mutationFn: (soundId: string) => api<ChatSettings>(`/chat/settings/sound/${soundId}/restore`, { method: 'POST' }),
  })
  const muteUser = useMutation({
    ...options,
    mutationFn: ({ userId, muted }: { userId: string; muted: boolean }) =>
      api<ChatSettings>(`/chat/mutes/users/${userId}`, { method: 'PUT', json: { muted } }),
  })
  const muteConversation = useMutation({
    ...options,
    mutationFn: ({ conversationId, muted }: { conversationId: string; muted: boolean }) =>
      api<ChatSettings>(`/chat/mutes/conversations/${conversationId}`, { method: 'PUT', json: { muted } }),
  })
  return { save, uploadSound, removeSound, restoreSound, muteUser, muteConversation }
}

/** Panel informacji o rozmowie; odświeża go wiadomość na żywo o zmianie rozmowy (jak resztę zapytań czatu). */
export function useChatInfo(conversationId: string | null, storeId: string | undefined) {
  return useQuery({
    queryKey: [...chatKey, 'info', conversationId, storeId ?? null],
    enabled: conversationId !== null,
    queryFn: () => api<ChatInfo>(`/chat/conversations/${conversationId}/info${storeId ? `?storeId=${storeId}` : ''}`),
  })
}

export function useChatMedia(conversationId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...chatKey, 'media', conversationId],
    enabled,
    queryFn: () => api<ChatMediaItem[]>(`/chat/conversations/${conversationId}/media`),
  })
}

export function useChatSearch(conversationId: string, query: string) {
  const text = query.trim()
  return useQuery({
    queryKey: [...chatKey, 'search', conversationId, text],
    enabled: text.length >= 2,
    queryFn: () =>
      api<ChatSearchHit[]>(`/chat/conversations/${conversationId}/search?query=${encodeURIComponent(text)}`),
    staleTime: 30_000,
  })
}

export function useDescribeConversation() {
  const queryClient = useQueryClient()
  return useMutation({
    meta: NO_GLOBAL_INVALIDATION,
    mutationFn: ({ conversationId, description }: { conversationId: string; description: string }) =>
      api<ChatInfo>(`/chat/conversations/${conversationId}/description`, { method: 'PUT', json: { description } }),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: [...chatKey, 'info'] }),
  })
}

/** Motyw czatu: zapis od razu, potem odświeżenie rozmowy i panelu (tło idzie z odpowiedzią rozmowy). */
export function useSetChatTheme() {
  const queryClient = useQueryClient()
  return useMutation({
    meta: NO_GLOBAL_INVALIDATION,
    mutationFn: ({ conversationId, theme }: { conversationId: string; theme: ChatTheme }) =>
      api<{ theme: ChatTheme }>(`/chat/conversations/${conversationId}/theme`, { method: 'PUT', json: { theme } }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: [...chatKey, 'thread'] })
      void queryClient.invalidateQueries({ queryKey: [...chatKey, 'info'] })
    },
  })
}

export function useChatProfile(userId: string | null, storeId: string | undefined) {
  return useQuery({
    queryKey: [...chatKey, 'profile', userId, storeId ?? null],
    enabled: userId !== null,
    queryFn: () => api<ChatProfile>(`/chat/profiles/${userId}${storeId ? `?storeId=${storeId}` : ''}`),
  })
}

export function useSaveChatProfile(storeId: string | undefined) {
  const queryClient = useQueryClient()
  return useMutation({
    meta: NO_GLOBAL_INVALIDATION,
    mutationFn: (input: { nickname: string; about: string; phone: string }) =>
      api<ChatProfile>(`/chat/profile${storeId ? `?storeId=${storeId}` : ''}`, { method: 'PUT', json: input }),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: [...chatKey, 'profile'] }),
  })
}

/** „Pisze…”: bez mutacji i odświeżania, samo zgłoszenie (przeglądarka wysyła je najwyżej co kilka sekund). */
export function sendTyping(conversationId: string) {
  void api(`/chat/conversations/${conversationId}/typing`, { method: 'POST' }).catch(() => undefined)
}
