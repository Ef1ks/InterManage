import { memo, useCallback, useState } from 'react'
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { CodeScanner } from '@/components/CodeScanner'
import { FullSheet } from '@/components/FullSheet'
import { ScanIcon } from '@/components/icons'
import { Button, ErrorText, Field, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { longEnough, useArticleSearch } from '@/lib/assistant-codes'
import type { ArticleCandidate } from '@/lib/assistant-tasks'
import { useTheme } from '@/lib/theme'

/** Wybór artykułu z kartoteki: podobne podpowiedziane przez asystenta, wyszukiwarka i aparat. */
export function ArticleSearchSheet({
  storeId,
  visible,
  title,
  candidates,
  onPick,
  onClose,
}: {
  storeId: string
  visible: boolean
  title: string
  candidates?: ArticleCandidate[]
  onPick: (article: ArticleCandidate) => void
  onClose: () => void
}) {
  return (
    <FullSheet visible={visible} title={title} onClose={onClose}>
      {visible ? <Search storeId={storeId} candidates={candidates ?? []} onPick={onPick} /> : null}
    </FullSheet>
  )
}

function Search({
  storeId,
  candidates,
  onPick,
}: {
  storeId: string
  candidates: ArticleCandidate[]
  onPick: (article: ArticleCandidate) => void
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const [text, setText] = useState('')
  const [scanning, setScanning] = useState(false)
  const found = useArticleSearch(storeId, text)
  const searching = longEnough(text)
  const renderItem = useCallback(
    ({ item }: { item: ArticleCandidate }) => <ArticleRow article={item} onPick={onPick} />,
    [onPick],
  )
  return (
    <View style={{ flex: 1 }}>
      <View style={styles.search}>
        <View style={{ flex: 1 }}>
          <Field
            label="Nazwa, marka, EAN albo ITM8"
            value={text}
            onChangeText={setText}
            autoFocus={candidates.length === 0}
            autoCorrect={false}
            autoCapitalize="none"
            returnKeyType="search"
            clearButtonMode="while-editing"
          />
        </View>
        <Pressable
          onPress={() => setScanning(true)}
          accessibilityRole="button"
          accessibilityLabel="Skanuj kod aparatem"
          style={({ pressed }) => [styles.scan, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
        >
          <ScanIcon color={t.text} size={22} />
        </Pressable>
      </View>
      <FlatList
        data={searching ? (found.data ?? []) : candidates}
        keyExtractor={(item) => item.itm8}
        renderItem={renderItem}
        ListHeaderComponent={
          !searching && candidates.length > 0 ? <Muted style={styles.heading}>Podobne w kartotece</Muted> : undefined
        }
        ListEmptyComponent={
          !searching ? (
            <Muted style={styles.empty}>Wpisz co najmniej 3 znaki albo zeskanuj kod.</Muted>
          ) : found.isError ? (
            <View style={styles.empty}>
              <ErrorText>{found.error instanceof ApiError ? found.error.message : 'Nie udało się wyszukać.'}</ErrorText>
              <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void found.refetch()} />
            </View>
          ) : found.isFetching || !found.isFetched ? (
            <Loading />
          ) : (
            <Muted style={styles.empty}>Nie ma takiego artykułu w kartotece sklepu.</Muted>
          )
        }
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={{ paddingHorizontal: 20, paddingBottom: insets.bottom + 20 }}
      />
      <CodeScanner
        visible={scanning}
        hint="Nakieruj aparat na kod kreskowy"
        doneTitle="Anuluj"
        onCode={(code) => {
          setText(code)
          setScanning(false)
          return 'Szukam'
        }}
        onClose={() => setScanning(false)}
      />
    </View>
  )
}

export const ArticleRow = memo(function ArticleRow({
  article,
  onPick,
}: {
  article: ArticleCandidate
  onPick: (article: ArticleCandidate) => void
}) {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => onPick(article)}
      accessibilityRole="button"
      style={({ pressed }) => [styles.row, { borderColor: t.border, opacity: pressed ? 0.6 : 1 }]}
    >
      <Text style={{ color: t.text, fontSize: 16, fontWeight: '500', lineHeight: 21 }}>
        {[article.name ?? article.itm8, article.brand].filter(Boolean).join(' - ')}
      </Text>
      <Muted style={styles.numbers}>
        {[article.ean ? `EAN ${article.ean}` : null, `ITM8 ${article.itm8}`].filter(Boolean).join(' · ')}
      </Muted>
    </Pressable>
  )
})

const styles = StyleSheet.create({
  search: { flexDirection: 'row', alignItems: 'flex-end', gap: 8, paddingHorizontal: 20, paddingVertical: 12 },
  scan: { width: 50, height: 50, borderRadius: 12, alignItems: 'center', justifyContent: 'center' },
  heading: { paddingTop: 4 },
  empty: { fontSize: 15, lineHeight: 21, paddingTop: 12, gap: 12 },
  row: { gap: 2, minHeight: 56, justifyContent: 'center', paddingVertical: 10, borderBottomWidth: 1 },
  numbers: { fontVariant: ['tabular-nums'] },
})
