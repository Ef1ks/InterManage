import { router, useLocalSearchParams } from 'expo-router'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { ActivityIndicator, FlatList, Pressable, StyleSheet, View, type TextInputInstance } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { CloseIcon } from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { ProductRow } from '@/components/ProductChoices'
import { SearchField } from '@/components/SearchField'
import { Skeleton, SkeletonList } from '@/components/Skeleton'
import { EmptyState, ErrorState, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { longEnough } from '@/lib/assistant-codes'
import { useAuth } from '@/lib/auth'
import { plural, quantity } from '@/lib/format'
import { useProductSearch } from '@/lib/queries'
import { useTheme } from '@/lib/theme'
import type { ProductListItem } from '@/lib/types'
import { useLasting } from '@/lib/use-refresh'

/** Przerwa w pisaniu, po której lista pyta serwer. */
const SEARCH_DELAY_MS = 350

const openArticle = (itm8: string) => router.push({ pathname: '/article/[itm8]', params: { itm8 } })

/**
 * Artykuły pasujące do hasła z ekranu głównego (`szukaj`). Osobny ekran, żeby „Wstecz” wracało na czysty ekran główny,
 * a z karty artykułu do tej samej listy. Hasło można tu poprawić, lista zmienia się w trakcie pisania.
 */
export default function SearchScreen() {
  const params = useLocalSearchParams<{ szukaj?: string }>()
  const { store } = useAuth()
  if (!store) return null
  return <Results storeId={store.id} initial={typeof params.szukaj === 'string' ? params.szukaj : ''} />
}

function Results({ storeId, initial }: { storeId: string; initial: string }) {
  const t = useTheme()
  const dockInset = useDockInset()
  const field = useRef<TextInputInstance>(null)
  const list = useRef<FlatList<ProductListItem>>(null)
  const [text, setText] = useState(initial)
  const [query, setQuery] = useState(initial.trim())
  const wanted = text.trim()

  useEffect(() => {
    if (!longEnough(text)) return
    const timer = setTimeout(() => setQuery(text.trim()), SEARCH_DELAY_MS)
    return () => clearTimeout(timer)
  }, [text])

  // Krótsze hasło (np. początek ITM8) szuka dopiero po zatwierdzeniu, inaczej każda litera ciągnęłaby pół kartoteki.
  const ready = wanted !== '' && (longEnough(text) || wanted === query)
  const found = useProductSearch(storeId, ready ? query : '')
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = found
  const items = useMemo(
    () => (ready ? (found.data?.pages.flatMap((page) => page.items) ?? []) : []),
    [ready, found.data],
  )
  const total = found.data?.pages[0]?.total ?? 0
  const stale = useLasting(found.isPlaceholderData || (ready && wanted !== query))

  // Nowe hasło = nowa lista, od początku.
  useEffect(() => {
    list.current?.scrollToOffset({ offset: 0, animated: false })
  }, [query])

  const submit = (value: string) => {
    setText(value)
    setQuery(value.trim())
  }

  const renderItem = useCallback(
    ({ item }: { item: ProductListItem }) => <ProductRow item={item} onPick={openArticle} />,
    [],
  )

  return (
    <KeyboardScreen>
      <View style={styles.field}>
        <SearchField
          ref={field}
          value={text}
          onChangeText={setText}
          onSubmitEditing={(event) => submit(event.nativeEvent.text)}
        >
          {stale ? <ActivityIndicator color={t.mutedText} size="small" /> : null}
          {text ? (
            <Pressable
              onPress={() => {
                setText('')
                field.current?.focus()
              }}
              accessibilityRole="button"
              accessibilityLabel="Wyczyść"
              hitSlop={4}
              style={({ pressed }) => [styles.clear, { opacity: pressed ? 0.5 : 1 }]}
            >
              <CloseIcon color={t.mutedText} size={18} />
            </Pressable>
          ) : null}
        </SearchField>
      </View>
      <FlatList
        ref={list}
        data={items}
        keyExtractor={(item) => item.itm8}
        renderItem={renderItem}
        style={{ opacity: stale ? 0.5 : 1 }}
        initialNumToRender={10}
        windowSize={9}
        ListHeaderComponent={
          items.length > 0 ? (
            <Muted style={styles.count}>
              {quantity(total)} {plural(total, 'artykuł', 'artykuły', 'artykułów')}
            </Muted>
          ) : undefined
        }
        ListEmptyComponent={
          !ready ? (
            <Muted style={styles.hint}>Wpisz co najmniej 3 znaki: nazwę, markę, EAN albo ITM8.</Muted>
          ) : found.isError ? (
            <ErrorState onRetry={() => void found.refetch()} busy={found.isFetching}>
              {found.error instanceof ApiError ? found.error.message : 'Nie udało się wyszukać artykułu.'}
            </ErrorState>
          ) : found.isPending ? (
            <Skeleton>
              <SkeletonList rows={7} />
            </Skeleton>
          ) : (
            <EmptyState title={`Nie znaleziono „${query}”`}>
              Sprawdź pisownię albo wpisz krótsze hasło, np. samą markę.
            </EmptyState>
          )
        }
        ListFooterComponent={isFetchingNextPage ? <Loading /> : undefined}
        onEndReached={() => {
          if (hasNextPage && !isFetchingNextPage) void fetchNextPage()
        }}
        onEndReachedThreshold={0.6}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
        contentContainerStyle={[styles.list, { paddingBottom: dockInset }]}
      />
    </KeyboardScreen>
  )
}

const styles = StyleSheet.create({
  field: { paddingHorizontal: 20, paddingTop: 8, paddingBottom: 12 },
  clear: { width: 40, height: 40, alignItems: 'center', justifyContent: 'center' },
  list: { paddingHorizontal: 20, gap: 8 },
  count: { paddingHorizontal: 4 },
  hint: { fontSize: 15, lineHeight: 21, paddingHorizontal: 4 },
})
