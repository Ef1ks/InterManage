import { router, Stack, useLocalSearchParams } from 'expo-router'
import { memo, useCallback, useMemo, useRef, useState } from 'react'
import { FlatList, Pressable, StyleSheet, Text, TextInput, View, type TextInputInstance } from 'react-native'

import { ArticleSearchSheet } from '@/components/ArticleSearchSheet'
import { CodeScanner } from '@/components/CodeScanner'
import { FullSheet } from '@/components/FullSheet'
import { MessagePlusIcon, PlusIcon, ScanIcon, TrashIcon } from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { SearchField } from '@/components/SearchField'
import { showSnack, SnackHost } from '@/components/Snackbar'
import { Button, ErrorState, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import type { ArticleCandidate } from '@/lib/assistant-tasks'
import { useAuth } from '@/lib/auth'
import { date, isOfficialEan, quantity as quantityText, withoutLeadingZeros } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import { useCountDraft, type CountExtra } from '@/lib/transfer-count-draft'
import {
  countKey,
  parseQuantity,
  positions,
  useCountSheet,
  useSubmitCount,
  type CountId,
  type CountItem,
  type CountSheet,
} from '@/lib/transfer-notes'
import { useBottomInset } from '@/lib/use-bottom-inset'

/** „Zatwierdź” pojawia się tuż po „Dalej”: drugie stuknięcie nie zatwierdza bez przeczytania listy. */
const GUARD_MS = 700
/** Okno aparatu musi się zamknąć, zanim pole dostanie kursor. */
const FOCUS_DELAY_MS = 450

const plain = (text: string) =>
  text.normalize('NFD').replace(/\p{M}/gu, '').replace(/ł/g, 'l').replace(/Ł/g, 'L').toLowerCase()

/** Liczenie jednej MM: wszystkie artykuły, szukanie u góry i ilości, które naprawdę przyszły. */
export default function CountSheetScreen() {
  const { store } = useAuth()
  const params = useLocalSearchParams<{ noteId?: string; documentId?: string }>()
  const id = { noteId: params.noteId ?? null, documentId: params.documentId ?? null }
  if (!store) return null
  return <SheetLoader key={countKey(id)} storeId={store.id} id={id} />
}

function SheetLoader({ storeId, id }: { storeId: string; id: CountId }) {
  const sheet = useCountSheet(storeId, id)
  if (sheet.isPending) return <Loading />
  if (!sheet.data) {
    return (
      <View style={{ padding: 20 }}>
        <ErrorState onRetry={() => void sheet.refetch()} busy={sheet.isFetching}>
          {sheet.error instanceof ApiError ? sheet.error.message : 'Nie udało się wczytać artykułów.'}
        </ErrorState>
      </View>
    )
  }
  return <CountForm storeId={storeId} id={id} sheet={sheet.data} />
}

function CountForm({ storeId, id, sheet }: { storeId: string; id: CountId; sheet: CountSheet }) {
  const t = useTheme()
  const bottom = useBottomInset()
  const { task, items } = sheet
  const { draft, change, clear } = useCountDraft(`${countKey(id)}${task.recount ? '-2' : ''}`)
  const submit = useSubmitCount(storeId, id)
  const [query, setQuery] = useState('')
  const [scanning, setScanning] = useState(false)
  const [adding, setAdding] = useState(false)
  const [checking, setChecking] = useState(false)
  const checkingSince = useRef(0)
  const inputs = useRef(new Map<string, TextInputInstance>())

  const texts = useMemo(
    () =>
      new Map(
        items.map((item) => [item.key, plain([item.name, item.brand, item.ean, ...item.codes].join(' '))] as const),
      ),
    [items],
  )
  const words = plain(query).trim().split(/\s+/)
  const visible = items.filter((item) => words.every((word) => texts.get(item.key)?.includes(word)))

  const register = useCallback((key: string, input: TextInputInstance | null) => {
    if (input) inputs.current.set(key, input)
    else inputs.current.delete(key)
  }, [])
  const onQuantity = useCallback(
    (key: string, value: string) =>
      change((current) => ({ ...current, quantities: { ...current.quantities, [key]: value } })),
    [change],
  )
  const onNote = useCallback(
    (key: string, value: string) => change((current) => ({ ...current, notes: { ...current.notes, [key]: value } })),
    [change],
  )
  // Po wpisaniu ilości znalezionego towaru wraca cała lista.
  const onDone = useCallback(() => setQuery(''), [])

  if (!draft) return <Loading />

  const typed = (item: CountItem) => (draft.quantities[item.key] ?? '').trim()
  // Puste pole przyjmuje ilość z dokumentu; brak towaru wpisuje się jako 0.
  const arrived = (item: CountItem) => (typed(item) ? parseQuantity(typed(item)) : item.issued)
  const empty = items.filter((item) => !typed(item)).length
  const different = items
    .filter((item) => arrived(item) !== item.issued)
    .map((item) => ({ item, arrived: arrived(item) ?? 0 }))
  const wrong = items.filter((item) => typed(item) && parseQuantity(typed(item)) === null).length
  const missing = draft.extras.filter(({ quantity }) => !parseQuantity(quantity)).length
  const ready = wrong + missing === 0
  const changes = different.length + draft.extras.length

  const onCode = (scanned: string) => {
    const code = withoutLeadingZeros(scanned)
    const item = items.find(
      ({ ean, codes }) => withoutLeadingZeros(ean) === code || codes.some((one) => withoutLeadingZeros(one) === code),
    )
    if (!item) return 'Tego towaru nie ma na tej MM. Jeśli przyszedł, dodaj go na końcu listy.'
    setScanning(false)
    setQuery(item.ean ?? scanned)
    setTimeout(() => inputs.current.get(item.key)?.focus(), FOCUS_DELAY_MS)
    return item.name ?? 'Znaleziono'
  }

  const addExtra = (article: ArticleCandidate) => {
    setAdding(false)
    // Kod od 2 może być na MM innym towarem niż w tym sklepie, więc musi się zgadzać też nazwa.
    const known = items.find(
      ({ ean, codes, name }) =>
        article.ean !== null &&
        (isOfficialEan(article.ean) || plain(name ?? '') === plain(article.name ?? '')) &&
        (withoutLeadingZeros(ean) === withoutLeadingZeros(article.ean) ||
          codes.some((one) => withoutLeadingZeros(one) === withoutLeadingZeros(article.ean))),
    )
    if (known) {
      setQuery(known.ean ?? known.name ?? '')
      showSnack('Ten towar jest już na liście MM. Wpisz tam ilość.')
      return
    }
    change((current) =>
      current.extras.some((extra) => extra.article.itm8 === article.itm8)
        ? current
        : { ...current, extras: [...current.extras, { article, quantity: '' }] },
    )
  }

  const check = () => {
    checkingSince.current = Date.now()
    setChecking(true)
  }

  const save = () => {
    if (Date.now() - checkingSince.current < GUARD_MS) return
    submit.mutate(
      {
        lines: items.map((item) => ({
          key: item.key,
          quantity: arrived(item),
          note: draft.notes[item.key]?.trim() || undefined,
        })),
        extras: draft.extras.map(({ article, quantity }) => ({
          code: article.itm8,
          quantity: parseQuantity(quantity) ?? 0,
        })),
      },
      {
        onSuccess: ({ confirmed }) => {
          clear()
          setChecking(false)
          router.back()
          showSnack(
            confirmed
              ? `Potwierdzone. ${task.fromStore} zobaczy, że ilości są te same.`
              : 'MM przyjęta. Teraz trzeba ją zatwierdzić na komputerze.',
          )
        },
        onError: () => setChecking(false),
      },
    )
  }

  return (
    <KeyboardScreen>
      <Stack.Screen options={{ title: `Od ${task.fromStore}` }} />
      <View style={[styles.search, { borderColor: t.border }]}>
        <SearchField
          value={query}
          onChangeText={setQuery}
          placeholder="Szukaj: nazwa, marka, EAN"
          accessibilityLabel="Szukaj towaru na tej MM"
          autoCapitalize="none"
          clearButtonMode="while-editing"
          onSubmitEditing={() => {
            if (visible.length > 0) inputs.current.get(visible[0].key)?.focus()
          }}
        >
          <Pressable
            onPress={() => setScanning(true)}
            accessibilityRole="button"
            accessibilityLabel="Skanuj kod aparatem"
            style={({ pressed }) => [styles.scan, { backgroundColor: t.primary, opacity: pressed ? 0.8 : 1 }]}
          >
            <ScanIcon color={t.primaryText} size={22} />
          </Pressable>
        </SearchField>
      </View>
      <FlatList
        style={{ flex: 1 }}
        data={visible}
        keyExtractor={(item) => item.key}
        renderItem={({ item }) => (
          <CountRow
            item={item}
            text={draft.quantities[item.key] ?? ''}
            note={draft.notes[item.key]}
            register={register}
            onQuantity={onQuantity}
            onNote={onNote}
            onDone={onDone}
          />
        )}
        ListHeaderComponent={
          <View style={{ gap: 10, paddingBottom: 6 }}>
            {task.recount && task.reason ? (
              <View style={[styles.reason, { backgroundColor: t.warnBg }]}>
                <Text style={{ color: t.warnText, fontSize: 15, lineHeight: 21 }}>
                  <Text style={{ fontWeight: '700' }}>Przelicz jeszcze raz: </Text>
                  {task.reason}
                </Text>
              </View>
            ) : null}
            <Muted style={styles.intro}>
              {date(task.date)} · {task.number}
              {'\n'}Wpisz tylko to, co przyszło inaczej niż na dokumencie. Puste pole przyjmie ilość z dokumentu, a gdy
              towaru nie ma, wpisz 0.
            </Muted>
          </View>
        }
        ListEmptyComponent={
          <Text style={{ color: t.text, fontSize: 15, lineHeight: 21, paddingVertical: 12 }}>
            Tego towaru nie ma na MM. Jeśli przyszedł, dodaj go niżej.
          </Text>
        }
        ListFooterComponent={
          <View style={{ gap: 12, paddingTop: 20 }}>
            {query ? <Button title="Pokaż całą listę" variant="ghost" onPress={onDone} /> : null}
            <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>Przyszło coś spoza listy?</Text>
            {draft.extras.map((extra) => (
              <ExtraRow
                key={extra.article.itm8}
                extra={extra}
                onQuantity={(quantity) =>
                  change((current) => ({
                    ...current,
                    extras: current.extras.map((one) =>
                      one.article.itm8 === extra.article.itm8 ? { ...one, quantity } : one,
                    ),
                  }))
                }
                onRemove={() =>
                  change((current) => ({
                    ...current,
                    extras: current.extras.filter((one) => one.article.itm8 !== extra.article.itm8),
                  }))
                }
              />
            ))}
            <Button
              title="Dodaj towar spoza listy"
              variant="secondary"
              icon={<PlusIcon color={t.text} size={18} />}
              onPress={() => setAdding(true)}
            />
          </View>
        }
        contentContainerStyle={styles.content}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
      />
      <SnackHost bottom={Math.max(bottom, 12) + 74} />
      <View
        style={[styles.bar, { backgroundColor: t.card, borderColor: t.border, paddingBottom: Math.max(bottom, 12) }]}
      >
        <Text style={[styles.numbers, { flex: 1, color: ready ? t.text : t.danger, fontSize: 15 }]}>
          {wrong > 0
            ? `Popraw ilości: ${wrong}`
            : missing > 0
              ? 'Wpisz ilość towaru spoza listy'
              : changes > 0
                ? `Inaczej niż na dokumencie: ${changes}`
                : positions(items.length)}
        </Text>
        <View style={{ minWidth: 130 }}>
          <Button title={ready && changes === 0 ? 'Wszystko się zgadza' : 'Dalej'} disabled={!ready} onPress={check} />
        </View>
      </View>

      <CodeScanner
        visible={scanning}
        hint="Zeskanuj towar, żeby przejść do jego ilości"
        doneTitle="Zamknij"
        onCode={onCode}
        onClose={() => setScanning(false)}
      />
      <ArticleSearchSheet
        storeId={storeId}
        visible={adding}
        title="Towar spoza listy"
        onPick={addExtra}
        onClose={() => setAdding(false)}
      />
      <FullSheet visible={checking} title="Sprawdź przed zatwierdzeniem" onClose={() => setChecking(false)}>
        <CheckView
          different={different}
          empty={empty}
          busy={submit.isPending}
          onBack={() => setChecking(false)}
          onConfirm={save}
        />
      </FullSheet>
    </KeyboardScreen>
  )
}

const CountRow = memo(function CountRow({
  item,
  text,
  note,
  register,
  onQuantity,
  onNote,
  onDone,
}: {
  item: CountItem
  text: string
  /** Brak = pola uwagi nie otwarto. */
  note: string | undefined
  register: (key: string, input: TextInputInstance | null) => void
  onQuantity: (key: string, value: string) => void
  onNote: (key: string, value: string) => void
  onDone: () => void
}) {
  const t = useTheme()
  const name = item.name ?? item.ean ?? 'Pozycja'
  const quantity = parseQuantity(text)
  const wrong = text.trim() !== '' && quantity === null
  return (
    <View style={[styles.row, { borderColor: t.border }]}>
      <View style={styles.line}>
        <ItemName item={item} issued={item.issued} />
        {note === undefined ? (
          <Pressable
            onPress={() => onNote(item.key, '')}
            accessibilityRole="button"
            accessibilityLabel={`Dodaj uwagę: ${name}`}
            style={({ pressed }) => [styles.icon, { opacity: pressed ? 0.5 : 1 }]}
          >
            <MessagePlusIcon color={t.mutedText} size={20} />
          </Pressable>
        ) : null}
        <TextInput
          ref={(input) => register(item.key, input)}
          value={text}
          onChangeText={(value) => onQuantity(item.key, value)}
          onSubmitEditing={onDone}
          selectTextOnFocus
          keyboardType="decimal-pad"
          returnKeyType="done"
          placeholder={quantityText(item.issued)}
          placeholderTextColor={t.mutedText}
          accessibilityLabel={`Ile przyszło: ${name}`}
          style={[
            styles.quantity,
            {
              color: t.text,
              backgroundColor: t.card,
              borderColor: wrong ? t.danger : quantity ? t.text : t.border,
            },
          ]}
        />
      </View>
      {note === undefined ? null : (
        <TextInput
          value={note}
          onChangeText={(value) => onNote(item.key, value)}
          maxLength={300}
          placeholder="Uwaga, np. uszkodzone opakowanie"
          placeholderTextColor={t.mutedText}
          accessibilityLabel={`Uwaga: ${name}`}
          style={[styles.note, { color: t.text, backgroundColor: t.card, borderColor: t.border }]}
        />
      )}
    </View>
  )
})

/** Marka jest wyraźna: przy mięsie to jego rodzaj. */
function ItemName({
  item,
  issued,
}: {
  item: Pick<CountItem, 'name' | 'brand' | 'ean'> & { unit?: string | null }
  issued?: number
}) {
  const t = useTheme()
  return (
    <View style={{ flex: 1, gap: 2 }}>
      <Text style={{ color: t.text, fontSize: 16, lineHeight: 21, fontWeight: '600' }}>
        {item.name ?? 'Artykuł bez nazwy'}
      </Text>
      {item.brand ? <Text style={{ color: t.text, fontSize: 14, lineHeight: 19 }}>{item.brand}</Text> : null}
      {item.ean ? <Muted style={styles.numbers}>EAN {item.ean}</Muted> : null}
      {issued === undefined ? null : (
        <Text style={[styles.numbers, { color: t.text, fontSize: 15, lineHeight: 20 }]}>
          Na dokumencie:{' '}
          <Text style={{ fontWeight: '700' }}>
            {quantityText(issued)} {item.unit}
          </Text>
        </Text>
      )}
    </View>
  )
}

function ExtraRow({
  extra: { article, quantity },
  onQuantity,
  onRemove,
}: {
  extra: CountExtra
  onQuantity: (quantity: string) => void
  onRemove: () => void
}) {
  const t = useTheme()
  const name = article.name ?? article.itm8
  return (
    <View style={styles.line}>
      <ItemName item={article} />
      <Pressable
        onPress={onRemove}
        accessibilityRole="button"
        accessibilityLabel={`Usuń: ${name}`}
        style={({ pressed }) => [styles.icon, { opacity: pressed ? 0.5 : 1 }]}
      >
        <TrashIcon color={t.mutedText} size={20} />
      </Pressable>
      <TextInput
        value={quantity}
        onChangeText={onQuantity}
        autoFocus={!quantity}
        selectTextOnFocus
        keyboardType="decimal-pad"
        returnKeyType="done"
        placeholder="ile"
        placeholderTextColor={t.mutedText}
        accessibilityLabel={`Ile przyszło: ${name}`}
        style={[
          styles.quantity,
          { color: t.text, backgroundColor: t.card, borderColor: parseQuantity(quantity) ? t.text : t.danger },
        ]}
      />
    </View>
  )
}

/** Ostatnie spojrzenie: co przyszło inaczej niż na dokumencie i ile pozycji przyjmie ilość z dokumentu. */
function CheckView({
  different,
  empty,
  busy,
  onBack,
  onConfirm,
}: {
  different: { item: CountItem; arrived: number }[]
  empty: number
  busy: boolean
  onBack: () => void
  onConfirm: () => void
}) {
  const t = useTheme()
  const bottom = useBottomInset()
  return (
    <>
      <FlatList
        style={{ flex: 1 }}
        data={different}
        keyExtractor={({ item }) => item.key}
        renderItem={({ item: { item, arrived } }) => (
          <View style={[styles.row, { borderColor: t.border }]}>
            <ItemName item={item} issued={item.issued} />
            <Text style={[styles.numbers, { color: t.text, fontSize: 16, fontWeight: '700' }]}>
              Przyszło: {quantityText(arrived)}
            </Text>
          </View>
        )}
        ListHeaderComponent={
          <View style={{ gap: 6, paddingBottom: 8 }}>
            <Text style={{ color: t.text, fontSize: 20, lineHeight: 26, fontWeight: '700' }}>
              {different.length > 0
                ? `Inaczej niż na dokumencie: ${positions(different.length)}`
                : 'Zgadza się z dokumentem'}
            </Text>
            <Text style={{ color: t.text, fontSize: 15, lineHeight: 21 }}>
              {empty > 0
                ? `Z ilością z dokumentu zapisze się bez wpisywania: ${positions(empty)}. Zatwierdź tylko wtedy, gdy ten towar naprawdę przyszedł.`
                : 'Każda pozycja ma wpisaną ilość. Po zatwierdzeniu może ją zmienić tylko biuro.'}
            </Text>
          </View>
        }
        contentContainerStyle={styles.content}
      />
      <View
        style={[styles.check, { backgroundColor: t.card, borderColor: t.border, paddingBottom: Math.max(bottom, 12) }]}
      >
        <Button title="Zatwierdź przyjęcie" loading={busy} onPress={onConfirm} />
        <Button title="Wróć do liczenia" variant="ghost" disabled={busy} onPress={onBack} />
      </View>
    </>
  )
}

const styles = StyleSheet.create({
  search: {
    paddingHorizontal: 20,
    paddingTop: 8,
    paddingBottom: 10,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  scan: { width: 44, height: 44, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
  content: { paddingHorizontal: 20, paddingTop: 12, paddingBottom: 24 },
  intro: { fontSize: 14, lineHeight: 20 },
  reason: { borderRadius: 12, paddingHorizontal: 14, paddingVertical: 10 },
  row: { gap: 8, paddingVertical: 12, borderBottomWidth: StyleSheet.hairlineWidth },
  line: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  numbers: { fontVariant: ['tabular-nums'] },
  icon: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  quantity: {
    width: 92,
    minHeight: 50,
    borderWidth: 1,
    borderRadius: 12,
    paddingHorizontal: 12,
    fontSize: 18,
    fontWeight: '600',
    textAlign: 'right',
    fontVariant: ['tabular-nums'],
  },
  note: { minHeight: 46, borderWidth: 1, borderRadius: 12, paddingHorizontal: 12, fontSize: 15 },
  bar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 20,
    paddingTop: 10,
    borderTopWidth: StyleSheet.hairlineWidth,
  },
  check: { gap: 4, paddingHorizontal: 20, paddingTop: 12, borderTopWidth: StyleSheet.hairlineWidth },
})
