import { router, Stack, useLocalSearchParams } from 'expo-router'
import { memo, useCallback, useMemo, useState } from 'react'
import { FlatList, Pressable, StyleSheet, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { cellText, openReportInBrowser, TableRow } from '@/components/assistant-data'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { plain } from '@/components/PickerField'
import { Button, ErrorText, Field, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useReportView, type AssistantColumn, type AssistantReportView, type AssistantTable } from '@/lib/assistant'
import { useAuth } from '@/lib/auth'
import { quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

type Row = AssistantTable['rows'][number]

/** Raport z odpowiedzi asystenta: te same filtry co w przeglądarce, liczby liczone teraz. */
export default function AssistantReportScreen() {
  const { store } = useAuth()
  const { conversation, message, index, title } = useLocalSearchParams<{
    conversation: string
    message: string
    index: string
    title?: string
  }>()
  const storeId = store?.id ?? ''
  const report = useReportView(storeId, conversation, message, Number(index))
  return (
    <KeyboardScreen>
      <Stack.Screen options={{ title: title || 'Raport' }} />
      {report.data ? (
        <Report storeId={storeId} report={report.data} />
      ) : report.isError ? (
        <View style={styles.message}>
          <ErrorText>
            {report.error instanceof ApiError ? report.error.message : 'Nie udało się wczytać raportu.'}
          </ErrorText>
          <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void report.refetch()} />
        </View>
      ) : (
        <View style={styles.message}>
          <Loading />
        </View>
      )}
    </KeyboardScreen>
  )
}

function Report({ storeId, report }: { storeId: string; report: AssistantReportView }) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { canSeeArticles } = useAuth()
  const [search, setSearch] = useState('')
  const { details, path, table, rowCount } = report
  const { columns, rows, total } = table
  // Słowa w dowolnej kolejności, bez polskich znaków, w każdej kolumnie tekstowej i w numerze artykułu.
  const texts = useMemo(
    () =>
      rows.map(({ itm8, cells }) =>
        plain([itm8, ...cells.map((value, index) => cellText(columns[index], value))].filter(Boolean).join(' ')),
      ),
    [rows, columns],
  )
  const shown = useMemo(() => {
    const words = plain(search).split(/\s+/).filter(Boolean)
    return words.length === 0 ? rows : rows.filter((_, index) => words.every((word) => texts[index].includes(word)))
  }, [rows, texts, search])
  const searching = search.trim() !== ''
  // Przy uciętej liście przycisk jest na górze: pod kilkuset wierszami nikt by go nie znalazł.
  const cut = rowCount > rows.length
  const browser = (
    <Button title="Otwórz w przeglądarce" variant="secondary" onPress={() => openReportInBrowser(path, storeId)} />
  )
  const renderItem = useCallback(
    ({ item }: { item: Row }) => <ReportRow row={item} columns={columns} canOpen={canSeeArticles} />,
    [columns, canSeeArticles],
  )
  return (
    <FlatList
      data={shown}
      // Wiersze nie mają własnego numeru, a ich kolejność w raporcie się nie zmienia.
      keyExtractor={(row) => String(rows.indexOf(row))}
      renderItem={renderItem}
      initialNumToRender={12}
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode="on-drag"
      contentContainerStyle={{ paddingHorizontal: 20, paddingTop: 16, paddingBottom: insets.bottom + 24 }}
      ListHeaderComponent={
        <View style={styles.header}>
          {details ? <Muted style={styles.details}>{details}</Muted> : null}
          {rows.length > 8 ? (
            <Field
              label="Szukaj w raporcie"
              value={search}
              onChangeText={setSearch}
              autoCorrect={false}
              autoCapitalize="none"
              clearButtonMode="while-editing"
              returnKeyType="search"
            />
          ) : null}
          <Muted style={styles.count}>
            {searching
              ? `Pasuje ${quantity(shown.length)} z ${quantity(rows.length)}`
              : cut
                ? `Pierwsze ${quantity(rows.length)} z ${quantity(rowCount)}. Cały raport jest w przeglądarce.`
                : `Pozycji: ${quantity(rowCount)}`}
          </Muted>
          {cut ? browser : null}
          {total && !searching ? (
            <View style={[styles.total, { backgroundColor: t.card, borderColor: t.border }]}>
              <TableRow columns={[{ ...columns[0], kind: 'TEXT' }, ...columns.slice(1)]} cells={total} />
            </View>
          ) : null}
        </View>
      }
      ListEmptyComponent={
        <Muted style={styles.empty}>
          {searching ? 'Nic nie pasuje do wyszukiwania.' : 'Nic nie pasuje do filtrów tego raportu.'}
        </Muted>
      }
      ListFooterComponent={cut ? undefined : <View style={styles.footer}>{browser}</View>}
    />
  )
}

const ReportRow = memo(function ReportRow({
  row: { itm8, cells },
  columns,
  canOpen,
}: {
  row: Row
  columns: AssistantColumn[]
  canOpen: boolean
}) {
  const t = useTheme()
  const content = <TableRow columns={columns} cells={cells} />
  if (!itm8 || !canOpen) return <View style={[styles.row, { borderColor: t.border }]}>{content}</View>
  return (
    <Pressable
      onPress={() => router.push({ pathname: '/article/[itm8]', params: { itm8 } })}
      accessibilityRole="button"
      accessibilityHint="Otwiera kartę artykułu"
      style={({ pressed }) => [styles.row, { borderColor: t.border, opacity: pressed ? 0.6 : 1 }]}
    >
      {content}
    </Pressable>
  )
})

const styles = StyleSheet.create({
  message: { flex: 1, padding: 20, gap: 12 },
  header: { gap: 12, paddingBottom: 4 },
  details: { fontSize: 15, lineHeight: 21 },
  count: { fontVariant: ['tabular-nums'] },
  total: { borderWidth: 1, borderRadius: 14, paddingHorizontal: 14, paddingVertical: 12, gap: 4 },
  row: { paddingVertical: 12, gap: 4, borderBottomWidth: StyleSheet.hairlineWidth },
  empty: { fontSize: 15, lineHeight: 21, paddingTop: 12 },
  footer: { paddingTop: 20 },
})
