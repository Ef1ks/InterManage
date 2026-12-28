import * as Clipboard from 'expo-clipboard'
import { memo, useCallback, useMemo, useState } from 'react'
import { Alert, FlatList, Pressable, StyleSheet, Text, TextInput, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { CodeScanner } from '@/components/CodeScanner'
import { FullSheet } from '@/components/FullSheet'
import { TrashIcon } from '@/components/icons'
import { Button, Field, Muted } from '@/components/ui'
import {
  addCodes,
  badPrice,
  badQuantity,
  codeKey,
  type CodeRow,
  codesFrom,
  MAX_CODES,
  useCodeArticles,
} from '@/lib/assistant-codes'
import { money } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/**
 * Kody, których dotyczy pytanie: skanowane po kolei, wklejone z Excela albo wpisane. W pytaniu osoba pisze tylko, co
 * z nimi zrobić. Nazwa i cena z kartoteki pokazują od razu, czy to właściwy towar. Przy kodzie można dopisać ilość,
 * a po odkryciu pola także cenę.
 */
export function CodeTableSheet({
  storeId,
  visible,
  codes,
  canLookUp,
  onChange,
  onClose,
}: {
  storeId: string
  visible: boolean
  codes: CodeRow[]
  /** Nazwy i ceny wymagają podglądu Wprowadzania danych. */
  canLookUp: boolean
  onChange: (codes: CodeRow[]) => void
  onClose: () => void
}) {
  return (
    <FullSheet visible={visible} title={codes.length > 0 ? `Kody (${codes.length})` : 'Kody'} onClose={onClose}>
      {visible ? (
        <CodeTable storeId={storeId} codes={codes} canLookUp={canLookUp} onChange={onChange} onClose={onClose} />
      ) : null}
    </FullSheet>
  )
}

function CodeTable({
  storeId,
  codes,
  canLookUp,
  onChange,
  onClose,
}: {
  storeId: string
  codes: CodeRow[]
  canLookUp: boolean
  onChange: (codes: CodeRow[]) => void
  onClose: () => void
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const [text, setText] = useState('')
  const [scanning, setScanning] = useState(false)
  // Wyczyszczone kody zostają do „Przywróć”, dopóki lista jest pusta.
  const [cleared, setCleared] = useState<CodeRow[]>([])
  const [priceOpen, setPriceOpen] = useState(false)
  // Wpisana cena idzie z pytaniem, więc nie może być schowana.
  const priced = codes.some((row) => row.price.trim() !== '')
  const showPrice = priceOpen || priced
  const eans = useMemo(() => codes.map((row) => row.code), [codes])
  const articles = useCodeArticles(storeId, eans, canLookUp)

  /** Dodaje kody z tekstu; zwraca napis dla skanera. */
  const add = (typed: string): string => {
    const found = codesFrom(typed)
    if (found.length === 0) return 'To nie jest kod EAN ani ITM8'
    const { rows, skipped } = addCodes(codes, found)
    if (skipped > 0 && rows.length === codes.length) return `Lista jest pełna (${MAX_CODES} kodów)`
    onChange(rows)
    if (skipped > 0) return `Na liście mieści się ${MAX_CODES} kodów, reszta została pominięta`
    if (rows.length === codes.length) return found.length > 1 ? 'Te kody już są na liście' : 'Już jest na liście'
    return `Dodano, razem ${rows.length}`
  }
  const addTyped = (typed: string) => {
    if (!typed.trim()) return
    const before = codes.length
    const result = add(typed)
    if (!result.startsWith('Dodano')) Alert.alert(result)
    if (codesFrom(typed).length > 0 && before < MAX_CODES) setText('')
  }
  const paste = async () => {
    const copied = await Clipboard.getStringAsync().catch(() => '')
    if (copied.trim()) addTyped(copied)
    else Alert.alert('Schowek jest pusty', 'Skopiuj najpierw kolumnę kodów, np. z Excela albo z wiadomości.')
  }

  const remove = useCallback((id: number) => onChange(codes.filter((row) => row.id !== id)), [codes, onChange])
  const edit = useCallback(
    (id: number, changes: Partial<CodeRow>) =>
      onChange(codes.map((row) => (row.id === id ? { ...row, ...changes } : row))),
    [codes, onChange],
  )
  const known = articles.isSuccess && !articles.isPlaceholderData
  const renderItem = ({ item }: { item: CodeRow }) => {
    const article = articles.data?.get(codeKey(item.code))
    return (
      <CodeItem
        row={item}
        name={article ? [article.name, article.brand].filter(Boolean).join(' - ') : null}
        price={article?.regularPrice ?? null}
        missing={known && !article}
        showPrice={showPrice}
        onEdit={edit}
        onRemove={remove}
      />
    )
  }

  return (
    <View style={{ flex: 1 }}>
      <View style={styles.add}>
        <View style={styles.buttons}>
          <View style={{ flex: 1 }}>
            <Button title="Skanuj" onPress={() => setScanning(true)} />
          </View>
          <View style={{ flex: 1 }}>
            <Button title="Wklej" variant="secondary" onPress={() => void paste()} />
          </View>
        </View>
        <Field
          label="Albo wpisz EAN lub ITM8"
          value={text}
          onChangeText={setText}
          onSubmitEditing={() => addTyped(text)}
          submitBehavior="submit"
          keyboardType="number-pad"
          returnKeyType="done"
          autoCorrect={false}
        />
        {text.trim() ? <Button title="Dodaj" variant="secondary" onPress={() => addTyped(text)} /> : null}
      </View>
      <FlatList
        data={codes}
        keyExtractor={(row) => String(row.id)}
        renderItem={renderItem}
        automaticallyAdjustKeyboardInsets
        ListHeaderComponent={
          codes.length > 0 && !priced ? (
            <Button
              title={showPrice ? 'Ukryj cenę' : 'Dopisz ceny'}
              variant="ghost"
              onPress={() => setPriceOpen(!priceOpen)}
            />
          ) : undefined
        }
        ListEmptyComponent={
          <Muted style={styles.empty}>
            Zeskanuj towary po kolei albo wklej całą kolumnę z Excela. W pytaniu napisz tylko, co z nimi zrobić.
          </Muted>
        }
        ListFooterComponent={
          codes.length > 1 ? (
            <Button
              title="Wyczyść listę"
              variant="ghost"
              onPress={() => {
                setCleared(codes)
                onChange([])
              }}
            />
          ) : codes.length === 0 && cleared.length > 0 ? (
            <Button
              title={`Przywróć wyczyszczone (${cleared.length})`}
              variant="secondary"
              onPress={() => {
                onChange(cleared)
                setCleared([])
              }}
            />
          ) : undefined
        }
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={{ paddingHorizontal: 20, paddingBottom: 16 }}
      />
      {codes.length > 0 ? (
        <View
          style={[
            styles.bottom,
            { backgroundColor: t.card, borderColor: t.border, paddingBottom: Math.max(insets.bottom, 12) },
          ]}
        >
          <Button title="Gotowe, napisz pytanie" onPress={onClose} />
        </View>
      ) : null}
      <CodeScanner
        visible={scanning}
        hint="Skanuj towary po kolei"
        doneTitle={codes.length > 0 ? `Gotowe (${codes.length})` : 'Gotowe'}
        onCode={add}
        onClose={() => setScanning(false)}
      />
    </View>
  )
}

const CodeItem = memo(function CodeItem({
  row,
  name,
  price,
  missing,
  showPrice,
  onEdit,
  onRemove,
}: {
  row: CodeRow
  name: string | null
  price: number | null
  missing: boolean
  showPrice: boolean
  onEdit: (id: number, changes: Partial<CodeRow>) => void
  onRemove: (id: number) => void
}) {
  const t = useTheme()
  const { id, code } = row
  const input = (bad: boolean) => [
    styles.number,
    { color: t.text, backgroundColor: t.card, borderColor: bad ? t.danger : t.border },
  ]
  return (
    <View style={[styles.row, { borderColor: t.border }]}>
      <Muted style={styles.position}>#{id}</Muted>
      <View style={styles.rowText}>
        <Text selectable style={[styles.code, { color: t.text }]}>
          {code}
        </Text>
        {name ? (
          <Muted style={styles.name}>
            {name}
            {price != null ? ` · ${money(price).replace(' ', '\u00a0')}` : ''}
          </Muted>
        ) : missing ? (
          <Text style={[styles.name, { color: t.danger, fontWeight: '500' }]}>Nie ma w kartotece</Text>
        ) : null}
      </View>
      <View style={styles.numbers}>
        <TextInput
          value={row.quantity}
          onChangeText={(quantity) => onEdit(id, { quantity })}
          placeholder="szt."
          placeholderTextColor={t.mutedText}
          keyboardType="decimal-pad"
          selectTextOnFocus
          accessibilityLabel={`Ilość, kod ${code}`}
          style={input(badQuantity(row))}
        />
        {showPrice ? (
          <TextInput
            value={row.price}
            onChangeText={(next) => onEdit(id, { price: next })}
            placeholder="cena zł"
            placeholderTextColor={t.mutedText}
            keyboardType="decimal-pad"
            selectTextOnFocus
            accessibilityLabel={`Cena w zł, kod ${code}`}
            style={input(badPrice(row))}
          />
        ) : null}
      </View>
      <Pressable
        onPress={() => onRemove(id)}
        accessibilityRole="button"
        accessibilityLabel={`Usuń kod ${code}`}
        style={({ pressed }) => [styles.remove, { opacity: pressed ? 0.5 : 1 }]}
      >
        <TrashIcon color={t.mutedText} size={20} />
      </Pressable>
    </View>
  )
})

const styles = StyleSheet.create({
  add: { gap: 12, paddingHorizontal: 20, paddingVertical: 12 },
  buttons: { flexDirection: 'row', gap: 10 },
  empty: { fontSize: 15, lineHeight: 21, paddingVertical: 8 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 8, borderBottomWidth: StyleSheet.hairlineWidth },
  position: { width: 30, fontVariant: ['tabular-nums'] },
  rowText: { flex: 1, gap: 2, paddingVertical: 10 },
  code: { fontSize: 16, fontWeight: '500', fontVariant: ['tabular-nums'] },
  name: { fontSize: 14, lineHeight: 19 },
  numbers: { gap: 6, paddingVertical: 8 },
  number: {
    width: 84,
    height: 44,
    paddingHorizontal: 10,
    paddingVertical: 0,
    borderWidth: 1,
    borderRadius: 10,
    fontSize: 16,
    textAlign: 'right',
    fontVariant: ['tabular-nums'],
  },
  remove: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  bottom: { paddingHorizontal: 20, paddingTop: 12, borderTopWidth: StyleSheet.hairlineWidth },
})
