import { BlurTargetView } from 'expo-blur'
import { QueryClient, QueryClientProvider, useQueryClient } from '@tanstack/react-query'
import { Stack } from 'expo-router'
import * as NativeSplash from 'expo-splash-screen'
import { StatusBar } from 'expo-status-bar'
import { useCallback, useEffect, useRef, useState, type ComponentRef } from 'react'
import { AppState, View } from 'react-native'
import { SafeAreaProvider } from 'react-native-safe-area-context'

import { AccountButton } from '@/components/Avatar'
import { FloatingDock } from '@/components/FloatingDock'
import { Logo } from '@/components/Logo'
import { SplashAnimation } from '@/components/SplashAnimation'
import { StoreSwitcher } from '@/components/StoreSwitcher'
import { Loading } from '@/components/ui'
import { AuthProvider, useAuth } from '@/lib/auth'
import { usePresenceHeartbeat } from '@/lib/chat'
import { flushOutbox, startOutbox } from '@/lib/chat-outbox'
import { flushDeliveryOutbox, startDeliveryOutbox } from '@/lib/deliveries'
import { useLiveStream } from '@/lib/live'
import { usePushNotifications } from '@/lib/push'
import type { StoreSummary } from '@/lib/types'
import { useTheme } from '@/lib/theme'

// Systemowy ekran startowy zostaje, dopóki nie stanie animacja logo (SplashAnimation go chowa).
void NativeSplash.preventAutoHideAsync().catch(() => undefined)

/** Stała lista, żeby efekt powiadomień nie ruszał przy każdym rysowaniu. */
const NO_STORES: StoreSummary[] = []

export default function RootLayout() {
  const [queryClient] = useState(
    () =>
      new QueryClient({
        defaultOptions: { queries: { staleTime: 5 * 60 * 1000, retry: 1 } },
      }),
  )
  return (
    <SafeAreaProvider>
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <Navigator />
          <SplashAnimation />
        </AuthProvider>
      </QueryClientProvider>
    </SafeAreaProvider>
  )
}

function Navigator() {
  const { me, store, selectStore } = useAuth()
  const t = useTheme()
  const queryClient = useQueryClient()
  // Android rozmywa pod paskiem tylko ten widok, więc ekrany stoją w nim.
  const screens = useRef<ComponentRef<typeof View>>(null)
  usePushNotifications(!!me, me?.stores ?? NO_STORES, selectStore)
  // Obecność do czatu („online”, „ostatnio …”).
  usePresenceHeartbeat(!!me)
  // Kolejka wiadomości czatu (wysyłka bez sieci): wysyła po zalogowaniu i po powrocie aplikacji na ekran.
  const meId = me?.id ?? null
  useEffect(() => {
    startOutbox(queryClient, meId)
    // Kolejka dostaw zgłoszonych w magazynie (słaby zasięg): tak samo jak czat.
    startDeliveryOutbox(queryClient, meId)
    if (!meId) return
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        void flushOutbox()
        void flushDeliveryOutbox()
      }
    })
    return () => subscription.remove()
  }, [queryClient, meId])
  // Strumień na żywo (czat i inne tematy); po każdym połączeniu odświeża czat z przerwy i wysyła kolejkę.
  const onLiveConnected = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ['chat'] })
    void flushOutbox()
    void flushDeliveryOutbox()
  }, [queryClient])
  useLiveStream(me ? store?.id : undefined, queryClient, onLiveConnected)

  if (me === undefined) {
    return (
      <View
        style={{
          flex: 1,
          justifyContent: 'center',
          backgroundColor: t.background,
        }}
      >
        <Loading />
      </View>
    )
  }

  return (
    <>
      <StatusBar style="auto" />
      <BlurTargetView ref={screens} style={{ flex: 1, backgroundColor: t.background }}>
        <Stack
          screenOptions={{
            headerStyle: { backgroundColor: t.background },
            headerTintColor: t.text,
            headerShadowVisible: false,
            contentStyle: { backgroundColor: t.background },
            headerBackTitle: 'Wstecz',
          }}
        >
          <Stack.Protected guard={me != null}>
            <Stack.Screen
              name="index"
              options={{
                title: 'retilo',
                headerTitle: () => <Logo width={80} />,
                headerRight: () => (
                  <View
                    style={{
                      flexDirection: 'row',
                      alignItems: 'center',
                      gap: 10,
                    }}
                  >
                    <StoreSwitcher />
                    <AccountButton />
                  </View>
                ),
              }}
            />
            <Stack.Screen
              name="scan"
              options={{
                title: 'Skanuj EAN',
                headerTransparent: true,
                // Wspólne headerStyle daje tło motywu, a biały napis na nim znikał.
                headerStyle: { backgroundColor: 'rgba(0,0,0,0.35)' },
                headerTintColor: '#fff',
              }}
            />
            <Stack.Screen name="search" options={{ title: 'Szukaj artykułu' }} />
            <Stack.Screen name="article/[itm8]" options={{ title: 'Artykuł' }} />
            <Stack.Screen name="schedule" options={{ title: 'Mój grafik' }} />
            <Stack.Screen name="requests" options={{ title: 'Wnioski' }} />
            <Stack.Screen name="team" options={{ title: 'Aktualnie w pracy' }} />
            <Stack.Screen name="tasks" options={{ title: 'Zadania' }} />
            <Stack.Screen name="chat/index" options={{ title: 'Czat' }} />
            <Stack.Screen name="chat/[id]" options={{ title: 'Rozmowa' }} />
            <Stack.Screen name="chat/info" options={{ title: 'Informacje' }} />
            <Stack.Screen name="chat/group" options={{ title: 'Grupa' }} />
            <Stack.Screen name="chat/contact" options={{ title: 'Wyślij kontakt' }} />
            <Stack.Screen name="chat/new" options={{ title: 'Nowa rozmowa' }} />
            <Stack.Screen name="chat/archived" options={{ title: 'Zarchiwizowane' }} />
            <Stack.Screen name="chat/starred" options={{ title: 'Wiadomości z gwiazdką' }} />
            <Stack.Screen name="chat/forward" options={{ title: 'Przekaż do…' }} />
            <Stack.Screen name="chat/poll" options={{ title: 'Nowa ankieta' }} />
            <Stack.Screen name="chat/message" options={{ title: 'Informacje o wiadomości' }} />
            <Stack.Screen name="store-results" options={{ title: 'Wyniki sklepów' }} />
            <Stack.Screen name="ending-promotions" options={{ title: 'Kończące się promocje' }} />
            <Stack.Screen name="plu-card" options={{ title: 'Karta PLU ze zdjęcia' }} />
            <Stack.Screen name="delivery-intake/index" options={{ title: 'Przyjęcie dostaw' }} />
            <Stack.Screen name="delivery-intake/new" options={{ title: 'Nowa dostawa' }} />
            <Stack.Screen name="transfers" options={{ title: 'MM między sklepami' }} />
            <Stack.Screen name="transfer-count/index" options={{ title: 'Przyjęcie MM' }} />
            <Stack.Screen name="transfer-count/sheet" options={{ title: 'Przelicz towar' }} />
            <Stack.Screen name="assistant" options={{ title: 'Asystent AI' }} />
            <Stack.Screen name="assistant-report" options={{ title: 'Raport' }} />
            <Stack.Screen name="meat/index" options={{ title: 'Zakup mięsa' }} />
            <Stack.Screen name="meat/document" options={{ title: 'Dokument WZ' }} />
            <Stack.Screen name="meat/report" options={{ title: 'Porównanie cen mięsa' }} />
            <Stack.Screen name="bakery/index" options={{ title: 'Weryfikacja piekarni' }} />
            <Stack.Screen name="bakery/supplier" options={{ title: 'Dostawca' }} />
            <Stack.Screen name="bakery/check" options={{ title: 'Weryfikacja' }} />
            <Stack.Screen name="bakery/wz" options={{ title: 'WZ' }} />
            <Stack.Screen name="reports/index" options={{ title: 'Raporty' }} />
            <Stack.Screen name="reports/today" options={{ title: 'Sprzedaż dzisiaj' }} />
            <Stack.Screen name="reports/comparison" options={{ title: 'Porównanie' }} />
            <Stack.Screen name="reports/summary" options={{ title: 'Podsumowanie' }} />
            <Stack.Screen name="reports/counter" options={{ title: 'Raport lady' }} />
            <Stack.Screen name="reports/stock-gaps" options={{ title: 'Braki towaru' }} />
            <Stack.Screen
              name="request-new"
              options={{
                title: 'Nowy wniosek',
                headerShown: false,
                presentation: 'formSheet',
                sheetGrabberVisible: true,
                sheetAllowedDetents: [0.85, 1],
                sheetCornerRadius: 20,
                contentStyle: { backgroundColor: t.background },
              }}
            />
            <Stack.Screen
              name="store-picker"
              options={{
                title: 'Sklep',
                headerShown: false,
                presentation: 'formSheet',
                sheetGrabberVisible: true,
                sheetAllowedDetents: 'fitToContents',
                sheetCornerRadius: 20,
                contentStyle: { backgroundColor: t.background },
              }}
            />
            <Stack.Screen
              name="account"
              options={{
                title: 'Konto',
                headerShown: false,
                presentation: 'formSheet',
                sheetGrabberVisible: true,
                sheetAllowedDetents: [0.7, 1],
                sheetCornerRadius: 20,
                contentStyle: { backgroundColor: t.background },
              }}
            />
          </Stack.Protected>
          <Stack.Protected guard={me == null}>
            <Stack.Screen name="login" options={{ headerShown: false }} />
          </Stack.Protected>
        </Stack>
      </BlurTargetView>
      {me ? <FloatingDock blurTarget={screens} /> : null}
    </>
  )
}
