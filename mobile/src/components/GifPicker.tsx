import { memo, useCallback, useEffect, useMemo, useState } from 'react'
import {
  ActivityIndicator,
  Alert,
  FlatList,
  Modal,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
  useWindowDimensions,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { Image } from 'expo-image'

import { ApiError } from '@/lib/api'
import type { PickedImage } from '@/lib/chat-images'
import { downloadGif, useChatGifs, type ChatGif } from '@/lib/chat-gifs'
import { useTheme, type Theme } from '@/lib/theme'

const COLUMNS = 2
const GAP = 6
const PADDING = 10

/** Wybór GIF-a z GIPHY (przez nasz serwer). Wybrany trafia do wiadomości jak zdjęcie. */
export function GifPicker({
  visible,
  onClose,
  onPick,
}: {
  visible: boolean
  onClose: () => void
  onPick: (image: PickedImage) => void
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { width } = useWindowDimensions()
  const [text, setText] = useState('')
  const [query, setQuery] = useState('')
  const [loading, setLoading] = useState<string | null>(null)

  useEffect(() => {
    const timer = setTimeout(() => setQuery(text.trim()), 350)
    return () => clearTimeout(timer)
  }, [text])

  const gifs = useChatGifs(query, visible)
  const pages = gifs.data?.pages
  const items = useMemo(() => pages?.flatMap((page) => page.items) ?? [], [pages])
  const configured = pages?.[0]?.configured ?? true
  const tile = (width - PADDING * 2 - GAP * (COLUMNS - 1)) / COLUMNS

  const pick = useCallback(
    (gif: ChatGif) => {
      if (loading) return
      setLoading(gif.id)
      downloadGif(gif)
        .then((image) => {
          onPick(image)
          onClose()
        })
        .catch((error) =>
          Alert.alert('Nie udało się pobrać GIF-a', error instanceof ApiError ? error.message : 'Spróbuj inny.'),
        )
        .finally(() => setLoading(null))
    },
    [loading, onClose, onPick],
  )

  const renderItem = useCallback(
    ({ item }: { item: ChatGif }) => (
      <GifTile gif={item} size={tile} busy={loading === item.id} theme={t} onPick={pick} />
    ),
    [tile, loading, t, pick],
  )

  const { hasNextPage, isFetchingNextPage, fetchNextPage } = gifs
  const onEndReached = useCallback(() => {
    if (hasNextPage && !isFetchingNextPage) void fetchNextPage()
  }, [hasNextPage, isFetchingNextPage, fetchNextPage])

  return (
    <Modal
      visible={visible}
      animationType="slide"
      presentationStyle="pageSheet"
      onRequestClose={onClose}
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View
        style={{
          flex: 1,
          backgroundColor: t.background,
          // Na Androidzie okno zajmuje cały ekran, też pod paskiem stanu; na iPhonie karta zaczyna się niżej.
          paddingTop: Platform.OS === 'android' ? insets.top : 0,
          paddingBottom: insets.bottom,
        }}
      >
        <View style={[styles.header, { borderColor: t.border }]}>
          <Text style={[styles.title, { color: t.text }]}>GIF</Text>
          <Pressable
            onPress={onClose}
            accessibilityRole="button"
            accessibilityLabel="Zamknij"
            hitSlop={8}
            style={({ pressed }) => ({ opacity: pressed ? 0.6 : 1 })}
          >
            <Text style={{ color: t.text, fontSize: 16, fontWeight: '600' }}>Zamknij</Text>
          </Pressable>
        </View>
        {configured ? (
          <>
            <TextInput
              value={text}
              onChangeText={setText}
              placeholder="Szukaj GIF-ów (np. brawo, dzięki)"
              placeholderTextColor={t.mutedText}
              autoCorrect={false}
              returnKeyType="search"
              clearButtonMode="while-editing"
              style={[styles.search, { backgroundColor: t.card, borderColor: t.border, color: t.text }]}
            />
            {gifs.isError ? (
              <Text style={[styles.note, { color: t.mutedText }]}>
                {gifs.error instanceof ApiError ? gifs.error.message : 'Nie udało się wczytać GIF-ów'}
              </Text>
            ) : gifs.isPending ? (
              <ActivityIndicator style={{ marginTop: 32 }} color={t.mutedText} />
            ) : (
              <FlatList
                data={items}
                keyExtractor={(gif) => gif.id}
                numColumns={COLUMNS}
                renderItem={renderItem}
                columnWrapperStyle={{ gap: GAP }}
                contentContainerStyle={{ gap: GAP, paddingHorizontal: PADDING, paddingBottom: 12 }}
                keyboardShouldPersistTaps="handled"
                keyboardDismissMode="on-drag"
                onEndReached={onEndReached}
                onEndReachedThreshold={0.6}
                ListEmptyComponent={
                  <Text style={[styles.note, { color: t.mutedText }]}>Nie znaleziono GIF-ów „{query}”</Text>
                }
                ListFooterComponent={
                  isFetchingNextPage ? (
                    <ActivityIndicator style={{ marginVertical: 12 }} color={t.mutedText} />
                  ) : undefined
                }
              />
            )}
            <Text style={[styles.attribution, { color: t.mutedText, borderColor: t.border }]}>POWERED BY GIPHY</Text>
          </>
        ) : (
          <Text style={[styles.note, { color: t.mutedText }]}>
            Wyszukiwarka GIF-ów nie jest jeszcze włączona na serwerze.
          </Text>
        )}
      </View>
    </Modal>
  )
}

const GifTile = memo(function GifTile({
  gif,
  size,
  busy,
  theme: t,
  onPick,
}: {
  gif: ChatGif
  size: number
  busy: boolean
  theme: Theme
  onPick: (gif: ChatGif) => void
}) {
  // Kafelki tej samej szerokości; wysokość z proporcji, w granicach, żeby siatka nie miała dziur.
  const ratio = gif.width && gif.height ? Math.min(Math.max(gif.width / gif.height, 0.75), 1.6) : 4 / 3
  return (
    <Pressable
      onPress={() => onPick(gif)}
      accessibilityRole="button"
      accessibilityLabel={gif.title || 'GIF'}
      style={({ pressed }) => [
        styles.tile,
        { width: size, height: size / ratio, backgroundColor: t.muted, opacity: pressed ? 0.8 : 1 },
      ]}
    >
      <Image
        source={{ uri: gif.previewUrl }}
        contentFit="cover"
        cachePolicy="memory-disk"
        recyclingKey={gif.id}
        style={StyleSheet.absoluteFill}
      />
      {busy ? (
        <View style={[StyleSheet.absoluteFill, styles.busy]}>
          <ActivityIndicator color="#fff" />
        </View>
      ) : null}
    </Pressable>
  )
})

const styles = StyleSheet.create({
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    paddingVertical: 14,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  title: { fontSize: 17, fontWeight: '700' },
  search: {
    margin: PADDING,
    height: 42,
    borderRadius: 12,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 12,
    fontSize: 16,
  },
  note: { textAlign: 'center', marginTop: 32, marginHorizontal: 24, fontSize: 14 },
  tile: { borderRadius: 10, overflow: 'hidden' },
  busy: { alignItems: 'center', justifyContent: 'center', backgroundColor: 'rgba(0,0,0,0.4)' },
  attribution: {
    textAlign: 'center',
    fontSize: 10,
    letterSpacing: 1,
    paddingTop: 6,
    borderTopWidth: StyleSheet.hairlineWidth,
  },
})
