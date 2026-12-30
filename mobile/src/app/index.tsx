import { useQueryClient } from '@tanstack/react-query'
import { router } from 'expo-router'
import { useState } from 'react'
import { ActivityIndicator, Pressable, RefreshControl, ScrollView, StyleSheet, View } from 'react-native'

import { KeyboardScreen } from '@/components/KeyboardScreen'
import { ArrowRightIcon } from '@/components/icons'
import { useDockInset } from '@/components/FloatingDock'
import { LeadersCard } from '@/components/LeadersCard'
import { MyScheduleCard } from '@/components/MyScheduleCard'
import { SearchField } from '@/components/SearchField'
import { StoreResultsCard } from '@/components/StoreResultsCard'
import { TasksCard } from '@/components/TasksCard'
import { TodayCard } from '@/components/TodayCard'
import { TimeAnomaliesCard } from '@/components/TimeAnomaliesCard'
import { ToolsGrid } from '@/components/ToolsGrid'
import { EmptyState, ErrorText } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { lookupArticle, rememberProductSearch } from '@/lib/queries'
import { useTheme } from '@/lib/theme'
import { useRefresh } from '@/lib/use-refresh'

/**
 * Ekran główny: wyszukanie artykułu (kilka trafień otwiera `search`; skaner jest w pływającym pasku), narzędzia, to, co czeka na zrobienie (zadania i
 * różnice w czasie pracy), mój grafik, a z dostępem do pulpitu wyniki sklepu. Konto jest w panelu konta.
 */
export default function HomeScreen() {
  const t = useTheme()
  const { me, store, canSeeArticles } = useAuth()
  const [code, setCode] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string | null>(null)
  const dockInset = useDockInset()
  const queryClient = useQueryClient()
  // Tylko to, co widać: karty ekranu i pasek na dole.
  const { refreshing, onRefresh } = useRefresh(() => queryClient.refetchQueries({ type: 'active' }))

  if (!me) return null

  const search = async (text: string) => {
    const wanted = text.trim()
    if (!wanted || !store || busy) return
    setBusy(true)
    setMessage(null)
    try {
      const result = await lookupArticle(store.id, wanted)
      if (result.kind === 'found') {
        setCode('')
        router.push({ pathname: '/article/[itm8]', params: { itm8: result.itm8 } })
      } else if (result.kind === 'several') {
        // Lista ma swój ekran, więc „Wstecz” wraca na czysty ekran główny.
        rememberProductSearch(queryClient, store.id, wanted, result.page)
        setCode('')
        router.push({ pathname: '/search', params: { szukaj: wanted } })
      } else {
        setMessage(`Nie znaleziono artykułu „${wanted}”.`)
      }
    } catch (e) {
      setMessage(e instanceof ApiError ? e.message : 'Nie udało się wyszukać artykułu.')
    } finally {
      setBusy(false)
    }
  }

  const today = (
    <>
      {store ? <TasksCard storeId={store.id} /> : null}
      <TimeAnomaliesCard />
      <MyScheduleCard storeNumber={store?.number} />
    </>
  )
  const leaders = store && me.seesTeam ? <LeadersCard key={store.id} storeId={store.id} /> : null
  const refreshControl = <RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />

  if (!canSeeArticles) {
    return (
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: dockInset }}
        refreshControl={refreshControl}
      >
        <ToolsGrid />
        {leaders}
        {today}
        <EmptyState title="Brak dostępu do artykułów">
          Twoja rola nie ma dostępu do Magazynu ani raportów sprzedaży. Poproś właściciela o uprawnienie.
        </EmptyState>
      </ScrollView>
    )
  }

  const canSearch = code.trim().length > 0

  return (
    <KeyboardScreen>
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: dockInset }}
        keyboardShouldPersistTaps="handled"
        refreshControl={refreshControl}
      >
        <View style={{ gap: 10 }}>
          <SearchField
            value={code}
            onChangeText={(value) => {
              setCode(value)
              setMessage(null)
            }}
            // Tekst z pola, a nie ze stanu: przy szybkim wpisaniu (czytnik kodów) Enter bywa szybszy niż stan.
            onSubmitEditing={(event) => void search(event.nativeEvent.text)}
          >
            <Pressable
              onPress={() => void search(code)}
              disabled={!canSearch || busy}
              accessibilityRole="button"
              accessibilityLabel="Szukaj"
              hitSlop={6}
              style={({ pressed }) => [
                styles.searchButton,
                { backgroundColor: canSearch ? t.primary : t.muted, opacity: pressed ? 0.8 : 1 },
              ]}
            >
              {busy ? (
                <ActivityIndicator color={t.primaryText} size="small" />
              ) : (
                <ArrowRightIcon color={canSearch ? t.primaryText : t.mutedText} size={18} />
              )}
            </Pressable>
          </SearchField>
          {message ? <ErrorText>{message}</ErrorText> : null}
        </View>

        <ToolsGrid />
        {leaders}
        {store && (me.owner || me.permissions.DASHBOARD) ? <TodayCard storeId={store.id} /> : null}
        {today}
        {store && (me.owner || me.permissions.DASHBOARD) ? (
          <StoreResultsCard storeId={store.id} storeNumber={store.number} />
        ) : null}
      </ScrollView>
    </KeyboardScreen>
  )
}

const styles = StyleSheet.create({
  searchButton: { width: 40, height: 40, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
})
