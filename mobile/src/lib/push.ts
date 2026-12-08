import { useQueryClient } from '@tanstack/react-query'
import Constants from 'expo-constants'
import * as Device from 'expo-device'
import * as Notifications from 'expo-notifications'
import { AndroidImportance } from 'expo-notifications'
import { router, type Href } from 'expo-router'
import { useEffect } from 'react'
import { Platform } from 'react-native'

import { api } from './api'
import { REQUEST_QUERY_KEY } from './requests'

/** Rozmowa czatu otwarta teraz na ekranie: jej wiadomości nie pokazują banera (widać je w rozmowie). */
let openChat: string | null = null

export function setOpenChat(conversationId: string | null) {
  openChat = conversationId
}

// Powiadomienie przy otwartej aplikacji też pokazuje baner (domyślnie system by je przemilczał).
Notifications.setNotificationHandler({
  handleNotification: async (notification) => {
    const onScreen = openChat != null && notification.request.content.data?.conversationId === openChat
    return {
      shouldShowBanner: !onScreen,
      shouldShowList: !onScreen,
      shouldPlaySound: !onScreen,
      shouldSetBadge: false,
    }
  },
})

/** Ekrany, które może otworzyć dotknięcie powiadomienia (`data.url` z serwera). */
const OPENABLE: Href[] = ['/requests', '/delivery-intake', '/']
const CHAT_URL = /^\/chat\/[0-9a-f-]{36}$/

function target(url: unknown): Href | null {
  if (typeof url !== 'string') return null
  if (CHAT_URL.test(url)) return url as Href
  return OPENABLE.find((href) => href === url) ?? null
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
export function usePushNotifications(signedIn: boolean) {
  const queryClient = useQueryClient()
  const response = Notifications.useLastNotificationResponse()

  useEffect(() => {
    if (signedIn) void register().catch(() => undefined)
  }, [signedIn])

  useEffect(() => {
    const subscription = Notifications.addNotificationReceivedListener((notification) => {
      const isChat = notification.request.content.data?.conversationId != null
      void queryClient.invalidateQueries({ queryKey: isChat ? ['chat'] : REQUEST_QUERY_KEY })
    })
    return () => subscription.remove()
  }, [queryClient])

  useEffect(() => {
    if (!signedIn || !response) return
    const href = target(response.notification.request.content.data?.url)
    if (href) router.push(href)
  }, [response, signedIn])
}
