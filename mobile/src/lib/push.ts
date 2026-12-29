import { useQueryClient } from '@tanstack/react-query'
import Constants from 'expo-constants'
import * as Device from 'expo-device'
import * as Notifications from 'expo-notifications'
import { AndroidImportance } from 'expo-notifications'
import { router, type Href } from 'expo-router'
import { useEffect, useRef } from 'react'
import { Platform } from 'react-native'

import { api } from './api'
import { REQUEST_QUERY_KEY } from './requests'
import type { StoreSummary } from './types'

const ASSISTANT_URL = '/assistant'

/** Rozmowa czatu otwarta teraz na ekranie: jej wiadomości nie pokazują banera (widać je w rozmowie). */
let openChat: string | null = null

export function setOpenChat(conversationId: string | null) {
  openChat = conversationId
}

/** Sklep asystenta: `store` = ekran jest w stosie, `visible` = właśnie go widać (wtedy odpowiedzi nie zapowiada baner). */
const assistant: { store: string | null; visible: boolean } = { store: null, visible: false }

export function setAssistantStore(storeId: string | null) {
  assistant.store = storeId
}

export function setAssistantVisible(visible: boolean) {
  assistant.visible = visible
}

// Powiadomienie przy otwartej aplikacji też pokazuje baner (domyślnie system by je przemilczał).
Notifications.setNotificationHandler({
  handleNotification: async (notification) => {
    const data = notification.request.content.data
    const onScreen =
      (openChat != null && data?.conversationId === openChat) ||
      (data?.url === ASSISTANT_URL && assistant.visible && data.storeId === assistant.store)
    return {
      shouldShowBanner: !onScreen,
      shouldShowList: !onScreen,
      shouldPlaySound: !onScreen,
      shouldSetBadge: false,
    }
  },
})

/** MM między sklepami: różnice dla biura i towar do przeliczenia dla magazyniera; oba dotyczą konkretnego sklepu. */
const TRANSFER_URLS = ['/transfers', '/transfer-count'] as const
const isTransfer = (url: unknown) => TRANSFER_URLS.some((known) => known === url)

/** Ekrany, które może otworzyć dotknięcie powiadomienia (`data.url` z serwera). */
const OPENABLE: Href[] = ['/requests', '/delivery-intake', ...TRANSFER_URLS, '/']
const CHAT_URL = /^\/chat\/[0-9a-f-]{36}$/

function target(url: unknown): Href | null {
  if (typeof url !== 'string') return null
  if (CHAT_URL.test(url)) return url as Href
  return OPENABLE.find((href) => href === url) ?? null
}

/** Odpowiedź asystenta: rozmowa należy do sklepu, więc najpierw ten sklep, potem ona. */
function openAssistant(data: Record<string, unknown>, stores: StoreSummary[], selectStore: (id: string) => void) {
  const store = stores.find(({ id }) => id === data.storeId)
  if (!store) return
  selectStore(store.id)
  const href = {
    pathname: ASSISTANT_URL,
    params: {
      store: store.id,
      ...(typeof data.assistantConversationId === 'string' ? { conversation: data.assistantConversationId } : {}),
    },
  } as const
  // Ekran, który już jest otwarty, nie może stanąć w stosie drugi raz.
  if (assistant.store) router.dismissTo(href)
  else router.push(href)
}

let registeredToken: string | null = null

/** Projekt EAS: bez niego (aplikacja nie jest jeszcze połączona z EAS) token push się nie da wygenerować. */
function projectId(): string | null {
  const extra = Constants.expoConfig?.extra as { eas?: { projectId?: string } } | undefined
  return extra?.eas?.projectId ?? Constants.easConfig?.projectId ?? null
}

/**
 * Zgoda na powiadomienia i token Expo push, wysłany na serwer (`PUT /me/push-token`). Bez projektu EAS, na symulatorze
 * iOS i na emulatorze Androida bez Google Play token się nie wygeneruje: wtedy po cichu nic, a aplikacja działa bez
 * powiadomień (różnice i tak widać na ekranie Wnioski). Emulator Androida z obrazem Google Play dostaje pushe przez FCM.
 */
async function register() {
  if (Platform.OS !== 'android' && Platform.OS !== 'ios') return
  if (Platform.OS === 'ios' && !Device.isDevice) return
  const id = projectId()
  if (!id) return
  if (Platform.OS === 'android') {
    await Notifications.setNotificationChannelAsync('default', {
      name: 'Powiadomienia',
      importance: AndroidImportance.HIGH,
    })
  }
  const current = await Notifications.getPermissionsAsync()
  let granted = current.granted
  if (!granted && current.canAskAgain) granted = (await Notifications.requestPermissionsAsync()).granted
  if (!granted) return
  const { data: token } = await Notifications.getExpoPushTokenAsync({ projectId: id })
  // Do ręcznej wysyłki z https://expo.dev/notifications przy testach.
  if (__DEV__) console.log('[push] token', token)
  await api('/me/push-token', { method: 'PUT', json: { token, platform: Platform.OS } })
  registeredToken = token
}

/** Przy wylogowaniu urządzenie przestaje dostawać powiadomienia tego konta. */
export async function unregisterPush() {
  const token = registeredToken
  registeredToken = null
  if (!token) return
  try {
    await api('/me/push-token/remove', { method: 'POST', json: { token } })
  } catch {
    // Bez internetu serwer wyłączy token sam, gdy urządzenie go odrzuci.
  }
}

/**
 * Powiadomienia zalogowanego konta: rejestracja tokenu, odświeżenie różnic po przyjściu powiadomienia i otwarcie
 * ekranu z `data.url` po dotknięciu (także gdy aplikacja startuje z powiadomienia).
 */
export function usePushNotifications(signedIn: boolean, stores: StoreSummary[], selectStore: (id: string) => void) {
  const queryClient = useQueryClient()
  const response = Notifications.useLastNotificationResponse()
  const opened = useRef<typeof response>(null)

  useEffect(() => {
    if (signedIn) void register().catch(() => undefined)
  }, [signedIn])

  useEffect(() => {
    const subscription = Notifications.addNotificationReceivedListener((notification) => {
      const data = notification.request.content.data
      if (data?.url === ASSISTANT_URL) return
      if (isTransfer(data?.url)) {
        void queryClient.invalidateQueries({ queryKey: ['stores', data?.storeId, 'transfer-notes'] })
        return
      }
      const isChat = data?.conversationId != null
      void queryClient.invalidateQueries({ queryKey: isChat ? ['chat'] : REQUEST_QUERY_KEY })
    })
    return () => subscription.remove()
  }, [queryClient])

  useEffect(() => {
    if (!signedIn || !response || opened.current === response) return
    // Zmiana sklepu też uruchamia ten efekt, a powiadomienie otwiera ekran tylko raz.
    opened.current = response
    const data = response.notification.request.content.data
    if (data?.url === ASSISTANT_URL) {
      openAssistant(data, stores, selectStore)
      return
    }
    if (isTransfer(data?.url) && stores.some(({ id }) => id === data?.storeId)) selectStore(String(data?.storeId))
    const href = target(data?.url)
    if (href) router.push(href)
  }, [response, signedIn, stores, selectStore])
}
