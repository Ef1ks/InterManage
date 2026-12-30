import * as Sharing from 'expo-sharing'
import { memo, useCallback, useEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from 'react'
import {
  ActivityIndicator,
  Alert,
  FlatList,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { FullSheet } from '@/components/FullSheet'
import { ChevronRightIcon, TrashIcon } from '@/components/icons'
import { PickerField } from '@/components/PickerField'
import {
  CopiesField,
  TRANSFER_LIST,
  TransferDirection,
  TransferNoteStatus,
  TransferWarning,
  useCanEditNote,
  useTransferContext,
} from '@/components/transfer-notes'
import { Badge, Button, ErrorText, Field, Loading, Muted } from '@/components/ui'
import { ApiError, downloadToCache } from '@/lib/api'
import { date } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import {
  needsTarget,
  openIssues,
  parseQuantity,
  positions,
  quantityText,
  sourceKey,
  transferApi,
  transferFilePath,
  transferTitle,
  useTransferChange,
  useTransferNote,
  useTransferSource,
  useTransferSources,
  useTransferTargets,
  type LineChange,
  type TransferFile,
  type TransferNote,
  type TransferNoteLine,
  type TransferSource,
  type TransferSourceLine,
} from '@/lib/transfer-notes'
import { useBottomInset } from '@/lib/use-bottom-inset'

const BAD_QUANTITY = 'Wpisz ilość, np. 2 albo 1,25.'

const describeError = (error: Error) => (error instanceof ApiError ? error.message : 'Spróbuj ponownie.')

/** Zapisuje ilości wpisane, a jeszcze niewysłane; `false` = coś zostało niezapisane. */
type Flush = () => Promise<boolean>

/** Szkic i utworzona MM albo lista MM do wycofania, na całym ekranie. `value`: id MM, `TRANSFER_LIST` albo nic. */
export function TransferNoteSheet({ value, onClose }: { value: string | null; onClose: () => void }) {
  const { open } = useTransferContext()
  const flush = useRef<Flush | null>(null)
  const closing = useRef(false)
  // „Zamknij” z otwartą klawiaturą nie zdejmuje fokusu z pola, więc wpisana ilość zapisuje się tutaj.
  const close = async () => {
    if (closing.current) return
    closing.current = true
    const saved = (await flush.current?.()) ?? true
    closing.current = false
    if (saved) {
      onClose()
      return
    }
    Alert.alert('Nie wszystkie ilości są zapisane', undefined, [
      { text: 'Zostań', style: 'cancel' },
      { text: 'Zamknij bez zapisu', style: 'destructive', onPress: onClose },
    ])
  }
  const list = value === TRANSFER_LIST
  return (
    <FullSheet
      visible={value !== null}
      title={list ? 'Wycofaj albo popraw MM' : 'MM z innym sklepem'}
      onClose={() => void close()}
    >
      {value === null ? null : list ? (
        <SourcePicker onCreated={(note) => open(note.id)} />
      ) : (
        <NoteView key={value} id={value} flush={flush} />
      )}
    </FullSheet>
  )
}

function LoadError({ error, onRetry }: { error: Error; onRetry: () => void }) {
  return (
    <View style={{ padding: 20, gap: 12 }}>
      <ErrorText>{describeError(error)}</ErrorText>
      <Button title="Spróbuj ponownie" variant="secondary" onPress={onRetry} />
    </View>
  )
}

/** Przyciski na dole okna, nad klawiaturą. */
function BottomBar({ children }: { children: ReactNode }) {
  const t = useTheme()
  const bottom = useBottomInset()
  return (
    <View
      style={[styles.bottom, { backgroundColor: t.card, borderColor: t.border, paddingBottom: Math.max(bottom, 12) }]}
    >
      {children}
    </View>
  )
}

function SmallButton({ title, disabled, onPress }: { title: string; disabled?: boolean; onPress: () => void }) {
  const t = useTheme()
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      style={({ pressed }) => [styles.small, { backgroundColor: t.muted, opacity: disabled ? 0.5 : pressed ? 0.8 : 1 }]}
    >
      <Text style={{ color: t.text, fontSize: 14, fontWeight: '600' }}>{title}</Text>
    </Pressable>
  )
}

// ---------------------------------------------------------------- MM

function NoteView({ id, flush }: { id: string; flush: RefObject<Flush | null> }) {
  const { storeId } = useTransferContext()
  const note = useTransferNote(storeId, id)
  if (note.isPending) return <Loading />
  if (!note.data) return <LoadError error={note.error} onRetry={() => void note.refetch()} />
  return note.data.status === 'DRAFT' ? <DraftView note={note.data} flush={flush} /> : <CreatedView note={note.data} />
}

function NoteHeader({ note, children }: { note: TransferNote; children?: ReactNode }) {
  const t = useTheme()
  return (
    <View style={{ gap: 12, paddingBottom: 12 }}>
      <View style={{ gap: 6 }}>
        {note.kind === 'REVERSAL' ? (
          <Text style={{ color: t.text, fontSize: 20, fontWeight: '700' }}>{transferTitle(note)}</Text>
        ) : (
          <TransferDirection note={note} />
        )}
        <TransferNoteStatus note={note} />
        {note.kind === 'REVERSAL' && note.targetName ? <Muted>Sklep: {note.targetName}</Muted> : null}
        {note.kind === 'RECEIPT' && note.sourceNumber ? (
          <Muted>Numer w sklepie, który wydał towar: {note.sourceNumber}</Muted>
        ) : null}
      </View>
      {children}
    </View>
  )
}

function DraftView({ note, flush }: { note: TransferNote; flush: RefObject<Flush | null> }) {
  const t = useTheme()
  const { storeId, copies } = useTransferContext()
  const canEdit = useCanEditNote(note)
  const { run, isPending } = useTransferChange(storeId)
  const [approving, setApproving] = useState(false)
  /** Wpisane, a jeszcze niezapisane ilości. */
  const [edited, setEdited] = useState<Record<string, string>>({})
  const { unknown, ready } = openIssues(note)
  const reversal = note.kind === 'REVERSAL'
  const receipt = note.kind === 'RECEIPT'
  const linked = note.sourceNoteId !== null || note.sourceDocumentId !== null

  const save = async (line: TransferNoteLine, text: string) => {
    // Osoba mogła w trakcie zapisu wpisać coś nowego: tego nie gubimy.
    const done = () =>
      setEdited(({ [line.id]: current, ...rest }) =>
        current === undefined || current === text ? rest : { ...rest, [line.id]: current },
      )
    if (!text.trim()) {
      done()
      return true
    }
    const quantity = parseQuantity(text, reversal)
    if (quantity === null) {
      Alert.alert(BAD_QUANTITY, line.name ?? line.readName ?? undefined)
      return false
    }
    if (quantity !== line.quantity && !(await run(() => transferApi.change(storeId, note.id, line.id, { quantity })))) {
      return false
    }
    done()
    return true
  }
  const saveAll = async () => {
    for (const line of note.lines) {
      const text = edited[line.id]
      if (text !== undefined && !line.removed && !(await save(line, text))) return false
    }
    return true
  }

  // Wiersze i okno wołają zawsze najnowsze funkcje, a same się przez to nie przerysowują.
  const latest = useRef({ save, saveAll, run })
  useEffect(() => {
    latest.current = { save, saveAll, run }
  })
  useEffect(() => {
    flush.current = () => latest.current.saveAll()
    return () => {
      flush.current = null
    }
  }, [flush])

  const onType = useCallback(
    (lineId: string, text: string) => setEdited((current) => ({ ...current, [lineId]: text })),
    [],
  )
  const onSave = useCallback((line: TransferNoteLine, text: string) => void latest.current.save(line, text), [])
  const onChange = useCallback(
    (lineId: string, change: LineChange) =>
      void latest.current.run(() => transferApi.change(storeId, note.id, lineId, change)),
    [storeId, note.id],
  )

  const approve = async () => {
    setApproving(true)
    // Ilość z pola, z którego osoba jeszcze nie wyszła, też musi trafić na MM.
    if (await saveAll()) await run(() => transferApi.approve(storeId, note.id, copies))
    setApproving(false)
  }

  return (
    <>
      <FlatList
        style={{ flex: 1 }}
        data={note.lines}
        keyExtractor={(line) => line.id}
        renderItem={({ item }) => (
          <DraftLine
            line={item}
            receipt={receipt}
            text={edited[item.id]}
            reversal={reversal}
            canEdit={canEdit && !approving && !note.withdrawal}
            onType={onType}
            onSave={onSave}
            onChange={onChange}
          />
        )}
        ListHeaderComponent={
          <NoteHeader note={note}>
            {reversal || (receipt && linked) ? null : <TargetField note={note} />}
            {receipt && linked ? (
              <Muted style={{ fontSize: 14, lineHeight: 19 }}>
                Przyjęcie zatwierdza się na komputerze, może to zrobić osoba, która przeliczyła towar.
              </Muted>
            ) : null}
            {note.warnings.map((warning) => (
              <TransferWarning key={warning}>{warning}</TransferWarning>
            ))}
            {reversal ? (
              <Muted style={{ fontSize: 14, lineHeight: 19 }}>
                {note.withdrawal
                  ? 'Cały towar wraca na stan tego sklepu, a MM znika z listy do przeliczenia w drugim sklepie. Pojedyncze ilości poprawisz dopiero po przyjęciu.'
                  : 'Ilość ze znakiem minus wraca na stan tego sklepu, z plusem dodatkowo z niego schodzi.'}
              </Muted>
            ) : null}
          </NoteHeader>
        }
        ListEmptyComponent={<Muted style={{ fontSize: 15 }}>Szkic nie ma jeszcze pozycji.</Muted>}
        ListFooterComponent={canEdit && !reversal ? <AddLine noteId={note.id} /> : undefined}
        contentContainerStyle={styles.content}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="interactive"
      />
      {canEdit ? (
        <BottomBar>
          {needsTarget(note) ? (
            <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>
              {receipt ? 'Wybierz sklep, od którego przyszedł towar.' : 'Wybierz sklep, dla którego jest MM.'}
            </Text>
          ) : null}
          {unknown.length > 0 ? (
            <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>
              Wybierz artykuł albo {receipt ? 'pomiń' : 'usuń'}: {positions(unknown.length)}.
            </Text>
          ) : null}
          <CopiesField />
          <View style={styles.actions}>
            <Button
              title="Odrzuć"
              variant="ghost"
              disabled={isPending || approving}
              onPress={() => void run(() => transferApi.step(storeId, note.id, 'cancel'))}
            />
            <View style={{ flex: 1 }}>
              <Button
                title={`${note.withdrawal ? 'Wycofaj MM' : 'Utwórz MM'} (${positions(ready.length)})`}
                loading={approving}
                disabled={
                  needsTarget(note) || unknown.length > 0 || (ready.length === 0 && Object.keys(edited).length === 0)
                }
                onPress={() => void approve()}
              />
            </View>
          </View>
        </BottomBar>
      ) : null}
    </>
  )
}

/** Zamówienie albo sam sklep. Zamówienie wypełnia też ilości „zamówiono” i zostaje zrealizowane razem z MM. */
function TargetField({ note }: { note: TransferNote }) {
  const { storeId } = useTransferContext()
  const canEdit = useCanEditNote(note)
  const receipt = note.kind === 'RECEIPT'
  const targets = useTransferTargets(storeId)
  const { run, isPending } = useTransferChange(storeId)
  const options = useMemo(() => {
    const orders = receipt ? [] : (targets.data?.orders ?? [])
    const known = note.order && !orders.some(({ id }) => id === note.order?.id) ? [note.order, ...orders] : orders
    return [
      ...known.map((order) => ({
        value: `order:${order.id}`,
        label: `${order.storeNumber} ${order.storeName}`,
        hint: `Zamówienie na ${date(order.deliveryDate)}${order.fulfilled ? ' (zrealizowane)' : ''}`,
      })),
      ...(targets.data?.stores ?? []).map((store) => ({
        value: `store:${store.id}`,
        label: `${store.number} ${store.name}`,
        hint: receipt ? undefined : 'Bez zamówienia',
      })),
    ]
  }, [targets.data, note.order, receipt])
  const value = note.order ? `order:${note.order.id}` : note.targetStoreId ? `store:${note.targetStoreId}` : null
  return (
    <View style={{ gap: 6 }}>
      <PickerField
        label={receipt ? 'Od którego sklepu' : 'Dla kogo (zamówienie albo sklep)'}
        placeholder={targets.isPending ? 'Wczytuję…' : receipt ? 'Wybierz sklep' : 'Wybierz zamówienie albo sklep'}
        options={options}
        value={value}
        disabled={!canEdit || isPending || targets.isPending}
        searchPlaceholder="Szukaj: numer albo nazwa sklepu"
        onChange={(next) => {
          if (next === value) return
          const [kind, id] = next.split(':')
          void run(() =>
            transferApi.target(storeId, note.id, {
              orderId: kind === 'order' ? id : null,
              storeId: kind === 'store' ? id : null,
            }),
          )
        }}
      />
      {targets.isError ? <ErrorText>{describeError(targets.error)}</ErrorText> : null}
      {note.order ? null : (
        <Muted style={{ lineHeight: 18 }}>
          {receipt
            ? 'Tylko sklepy z tym samym NIP-em. Z innym NIP-em potrzebna jest faktura.'
            : note.targetName && !note.targetStoreId
              ? `Na kartce: ${note.targetName}. Nie znaleziono pasującego zamówienia.`
              : 'Bez wybranego zamówienia żadne nie zostanie oznaczone jako zrealizowane.'}
        </Muted>
      )}
    </View>
  )
}

const DraftLine = memo(function DraftLine({
  line,
  receipt,
  reversal,
  text,
  canEdit,
  onType,
  onSave,
  onChange,
}: {
  line: TransferNoteLine
  receipt: boolean
  reversal: boolean
  /** Niezapisany wpis; brak = ilość z MM. */
  text: string | undefined
  canEdit: boolean
  onType: (lineId: string, text: string) => void
  onSave: (line: TransferNoteLine, text: string) => void
  onChange: (lineId: string, change: LineChange) => void
}) {
  const t = useTheme()
  const [code, setCode] = useState('')
  const signed = reversal || line.source === 'CORRECTION'
  const name = line.name ?? line.readName ?? line.ean ?? 'Pozycja'

  if (line.removed) {
    return (
      <View style={[styles.line, styles.lineTop, { borderColor: t.border }]}>
        <Text
          numberOfLines={1}
          style={{ color: t.mutedText, flex: 1, fontSize: 15, textDecorationLine: 'line-through' }}
        >
          {name}
        </Text>
        {canEdit ? <SmallButton title="Przywróć" onPress={() => onChange(line.id, { removed: false })} /> : null}
      </View>
    )
  }

  const details = [
    line.ean ? `EAN ${line.ean}` : null,
    line.sourceEan && line.sourceEan !== line.ean ? `w tamtym sklepie EAN ${line.sourceEan}` : null,
    line.orderedQuantity !== null
      ? `${signed ? 'Na MM' : receipt ? 'Do przyjęcia' : 'Zamówiono'}: ${quantityText(line.orderedQuantity)}`
      : null,
  ].filter(Boolean)
  const fraction =
    line.itm8 !== null &&
    !!line.unit?.toLowerCase().startsWith('szt') &&
    line.quantity !== null &&
    !Number.isInteger(line.quantity)
  return (
    <View style={[styles.line, { borderColor: t.border }]}>
      <View style={styles.lineTop}>
        <View style={{ flex: 1, gap: 3 }}>
          <Text style={{ color: line.itm8 ? t.text : t.danger, fontSize: 15, fontWeight: '600' }}>{name}</Text>
          {details.length > 0 ? <Muted style={styles.numbers}>{details.join(' · ')}</Muted> : null}
          {line.source === 'HANDWRITTEN' ? (
            <Badge tone="info">
              {line.itm8 && line.readName && line.readName !== line.name ? `dopisane: „${line.readName}”` : 'dopisane'}
            </Badge>
          ) : null}
        </View>
        <TextInput
          value={text ?? (line.quantity === null ? '' : quantityText(line.quantity))}
          onChangeText={(next) => onType(line.id, next)}
          onBlur={() => {
            if (text !== undefined) onSave(line, text)
          }}
          editable={canEdit}
          selectTextOnFocus
          keyboardType={signed ? (Platform.OS === 'ios' ? 'numbers-and-punctuation' : 'default') : 'decimal-pad'}
          returnKeyType="done"
          placeholder="brak"
          placeholderTextColor={t.mutedText}
          accessibilityLabel={`Ilość: ${name}`}
          style={[
            styles.quantity,
            {
              color: t.text,
              backgroundColor: t.card,
              borderColor: line.quantity === null && text === undefined ? t.warnText : t.border,
            },
          ]}
        />
        {canEdit ? (
          <Pressable
            onPress={() => onChange(line.id, { removed: true })}
            accessibilityRole="button"
            accessibilityLabel={`${receipt ? 'Pomiń' : 'Usuń z MM'}: ${name}`}
            style={({ pressed }) => [styles.remove, { opacity: pressed ? 0.5 : 1 }]}
          >
            <TrashIcon color={t.mutedText} size={20} />
          </Pressable>
        ) : null}
      </View>
      {line.readNote ? <TransferWarning>{line.readNote}</TransferWarning> : null}
      {fraction ? <TransferWarning>Towar na sztuki, a ilość jest z przecinkiem</TransferWarning> : null}
      {!line.itm8 && canEdit ? (
        <View style={{ gap: 8 }}>
          <Text style={{ color: t.text, fontSize: 14, fontWeight: '600' }}>
            {line.candidates.length === 1
              ? 'Czy to ten artykuł?'
              : line.candidates.length > 1
                ? 'Który to artykuł?'
                : 'Nie ma podobnego artykułu, wpisz kod.'}
          </Text>
          {line.candidates.map((candidate) => (
            <Pressable
              key={candidate.itm8}
              onPress={() => onChange(line.id, { code: candidate.itm8 })}
              accessibilityRole="button"
              style={({ pressed }) => [
                styles.candidate,
                { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.7 : 1 },
              ]}
            >
              <Text style={{ color: t.text, fontSize: 15, fontWeight: '500' }}>
                {[candidate.name, candidate.brand].filter(Boolean).join(' - ')}
              </Text>
              <Muted style={styles.numbers}>EAN {candidate.ean ?? 'brak'}</Muted>
            </Pressable>
          ))}
          <View style={styles.addRow}>
            <View style={{ flex: 1 }}>
              <Field
                label="Inny artykuł: EAN albo ITM8"
                value={code}
                onChangeText={setCode}
                keyboardType="number-pad"
                maxLength={20}
              />
            </View>
            <Button
              title="Wybierz"
              variant="secondary"
              disabled={!code.trim()}
              onPress={() => onChange(line.id, { code: code.trim() })}
            />
          </View>
          {receipt ? (
            <SmallButton
              title={line.sourceItm8 ? 'Pomiń, przyjmę później' : 'Pomiń'}
              onPress={() => onChange(line.id, { removed: true })}
            />
          ) : null}
        </View>
      ) : null}
    </View>
  )
})

function AddLine({ noteId }: { noteId: string }) {
  const t = useTheme()
  const { storeId } = useTransferContext()
  const { run, isPending } = useTransferChange(storeId)
  const [code, setCode] = useState('')
  const [quantity, setQuantity] = useState('')
  const parsed = parseQuantity(quantity)
  const add = async () => {
    if (!parsed || !(await run(() => transferApi.add(storeId, noteId, code.trim(), parsed)))) return
    setCode('')
    setQuantity('')
  }
  return (
    <View style={{ gap: 10, paddingTop: 20 }}>
      <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>Dodaj artykuł</Text>
      <View style={styles.addRow}>
        <View style={{ flex: 1 }}>
          <Field label="EAN albo ITM8" value={code} onChangeText={setCode} keyboardType="number-pad" maxLength={20} />
        </View>
        <View style={{ width: 96 }}>
          <Field label="Ilość" value={quantity} onChangeText={setQuantity} keyboardType="decimal-pad" />
        </View>
      </View>
      <Button
        title="Dodaj"
        variant="secondary"
        loading={isPending}
        disabled={!code.trim() || !parsed}
        onPress={() => void add()}
      />
    </View>
  )
}

const FILES: { format: TransferFile; label: string }[] = [
  { format: 'pdf', label: 'PDF i wydruk' },
  { format: 'xml', label: 'XML dla sklepu' },
  { format: 'xlsx', label: 'Excel' },
  { format: 'proto', label: 'Protokół' },
]

function CreatedView({ note }: { note: TransferNote }) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { storeId } = useTransferContext()
  const canEdit = useCanEditNote(note)
  const receipt = note.kind === 'RECEIPT'
  const { run, isPending } = useTransferChange(storeId)
  const [sharing, setSharing] = useState<TransferFile | null>(null)
  const { status } = note
  const step = (name: 'retry' | 'restore' | 'cancel') => void run(() => transferApi.step(storeId, note.id, name))
  const share = async (format: TransferFile) => {
    setSharing(format)
    try {
      const file = await downloadToCache(transferFilePath(storeId, note.id, format), `MM.${format}`)
      await Sharing.shareAsync(file.uri, { mimeType: file.type, dialogTitle: 'Wydrukuj, wyślij albo zapisz plik MM' })
    } catch (error) {
      Alert.alert('Nie udało się pobrać pliku', error instanceof ApiError ? error.message : 'Spróbuj ponownie.')
    } finally {
      setSharing(null)
    }
  }

  return (
    <FlatList
      style={{ flex: 1 }}
      data={openIssues(note).ready}
      keyExtractor={(line) => line.id}
      renderItem={({ item }) => (
        <View style={[styles.line, styles.lineTop, { borderColor: t.border }]}>
          <View style={{ flex: 1, gap: 2 }}>
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '500' }}>{item.name}</Text>
            <Muted style={styles.numbers}>EAN {item.ean ?? 'brak'}</Muted>
          </View>
          <Text style={[styles.numbers, { color: t.text, fontSize: 15, fontWeight: '600' }]}>
            {item.quantity === null ? '' : quantityText(item.quantity)}
          </Text>
        </View>
      )}
      ListHeaderComponent={
        <NoteHeader note={note}>
          {note.documentNumber ? (
            <Text style={{ color: t.text, fontSize: 15 }}>Numer w Mercalys: {note.documentNumber}</Text>
          ) : null}
          {note.order ? (
            <Text style={{ color: t.text, fontSize: 15 }}>
              Zamówienie na {date(note.order.deliveryDate)}: {note.order.fulfilled ? 'zrealizowane' : 'otwarte'}
            </Text>
          ) : null}
          {note.orderMessage ? <TransferWarning>{note.orderMessage}</TransferWarning> : null}
          {status === 'FAILED' ? (
            <>
              {note.failure ? <ErrorText>{note.failure}</ErrorText> : null}
              <Text style={{ color: t.text, fontSize: 14, lineHeight: 19 }}>
                Zanim naciśniesz „Ponów”, sprawdź w Mercalys, czy {receipt ? 'to przyjęcie' : 'ta MM'} już nie{' '}
                {receipt ? 'powstało' : 'powstała'}.
              </Text>
              {canEdit ? <Button title="Ponów" loading={isPending} onPress={() => step('retry')} /> : null}
            </>
          ) : null}
          {canEdit && status === 'CANCELLED' ? (
            <Button title="Przywróć" variant="secondary" loading={isPending} onPress={() => step('restore')} />
          ) : null}
          {canEdit && (status === 'FAILED' || status === 'WAITING') ? (
            <Button
              title={receipt ? 'Anuluj przyjęcie' : 'Anuluj MM'}
              variant="ghost"
              disabled={isPending}
              onPress={() => step('cancel')}
            />
          ) : null}
          {note.approvedAt ? (
            <View style={{ gap: 8 }}>
              <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>Pliki MM</Text>
              <View style={styles.files}>
                {FILES.filter(({ format }) => !receipt || format !== 'xml').map(({ format, label }) =>
                  sharing === format ? (
                    <View key={format} style={[styles.small, { backgroundColor: t.muted }]}>
                      <ActivityIndicator size="small" color={t.text} accessibilityLabel={`Pobieram: ${label}`} />
                    </View>
                  ) : (
                    <SmallButton
                      key={format}
                      title={label}
                      disabled={sharing !== null}
                      onPress={() => void share(format)}
                    />
                  ),
                )}
              </View>
              <Muted style={{ lineHeight: 18 }}>
                {note.kind === 'ISSUE'
                  ? 'Drugi sklep już widzi tę MM i przeliczy towar. Stan i różnice są w „MM między sklepami”. '
                  : ''}
                Protokół jest tylko do ręcznego wczytania: komputer sklepu wczytuje go sam.
              </Muted>
            </View>
          ) : null}
        </NoteHeader>
      }
      contentContainerStyle={[styles.content, { paddingBottom: insets.bottom + 20 }]}
    />
  )
}

// ---------------------------------------------------------------- Wycofanie i poprawa

function SourcePicker({ onCreated }: { onCreated: (note: TransferNote) => void }) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { storeId } = useTransferContext()
  const sources = useTransferSources(storeId)
  const [query, setQuery] = useState('')
  const [selected, setSelected] = useState<TransferSource | null>(null)
  if (selected) {
    return <CorrectionView source={selected} onBack={() => setSelected(null)} onCreated={onCreated} />
  }
  if (sources.isPending) return <Loading />
  if (!sources.data) return <LoadError error={sources.error} onRetry={() => void sources.refetch()} />
  const words = query.toLowerCase().trim().split(/\s+/)
  const visible = sources.data.filter((source) => {
    const text = `${source.number} ${source.targetName ?? ''} ${date(source.date)}`.toLowerCase()
    return words.every((word) => text.includes(word))
  })
  return (
    <FlatList
      style={{ flex: 1 }}
      data={visible}
      keyExtractor={sourceKey}
      renderItem={({ item }) => (
        <Pressable
          onPress={() => setSelected(item)}
          accessibilityRole="button"
          style={({ pressed }) => [styles.line, styles.lineTop, { borderColor: t.border, opacity: pressed ? 0.6 : 1 }]}
        >
          <View style={{ flex: 1, gap: 2 }}>
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
              {item.targetName ?? 'Sklep nieznany'}
            </Text>
            <Muted style={styles.numbers}>
              {date(item.date)} · {item.number} · {positions(item.lineCount)}
            </Muted>
          </View>
          <ChevronRightIcon color={t.mutedText} size={18} />
        </Pressable>
      )}
      ListHeaderComponent={
        sources.data.length > 0 ? (
          <Field label="Szukaj: numer, sklep albo data" value={query} onChangeText={setQuery} autoCorrect={false} />
        ) : undefined
      }
      ListEmptyComponent={
        <Muted style={{ fontSize: 15, paddingTop: 16 }}>
          {sources.data.length > 0 ? 'Żadna MM nie pasuje.' : 'W ostatnich 60 dniach nie ma MM, którą można wycofać.'}
        </Muted>
      }
      contentContainerStyle={[styles.content, { paddingBottom: insets.bottom + 20 }]}
      keyboardShouldPersistTaps="handled"
    />
  )
}

function CorrectionView({
  source,
  onBack,
  onCreated,
}: {
  source: TransferSource
  onBack: () => void
  onCreated: (note: TransferNote) => void
}) {
  const t = useTheme()
  const { storeId, canEdit } = useTransferContext()
  const details = useTransferSource(storeId, source)
  const { run, isPending } = useTransferChange(storeId)
  /** Ile ma zostać na MM; brak wpisu = bez zmian. */
  const [left, setLeft] = useState<Record<string, string>>({})
  const onType = useCallback((itm8: string, text: string) => setLeft((current) => ({ ...current, [itm8]: text })), [])

  const lines = details.data?.lines ?? []
  const changes = lines.flatMap((line) => {
    const text = left[line.itm8]
    if (text === undefined) return []
    const quantity = parseQuantity(text)
    return quantity === line.quantity ? [] : [{ itm8: line.itm8, quantity }]
  })
  const invalid = changes.some(({ quantity }) => quantity === null)
  const all = lines.length > 0 && lines.every((line) => parseQuantity(left[line.itm8] ?? '') === 0)
  const create = async () => {
    const note = await run(() =>
      transferApi.correct(storeId, {
        noteId: source.noteId,
        documentId: source.noteId ? null : source.documentId,
        lines: changes.map(({ itm8, quantity }) => ({ itm8, quantity: quantity ?? 0 })),
      }),
    )
    if (note) onCreated(note)
  }

  if (details.isPending) return <Loading />
  if (!details.data) return <LoadError error={details.error} onRetry={() => void details.refetch()} />
  return (
    <>
      <FlatList
        style={{ flex: 1 }}
        data={lines}
        keyExtractor={(line) => line.itm8}
        renderItem={({ item }) => (
          <CorrectionLine line={item} text={left[item.itm8]} canEdit={canEdit && !isPending} onType={onType} />
        )}
        ListHeaderComponent={
          <View style={{ gap: 12, paddingBottom: 12 }}>
            <View style={{ alignItems: 'flex-start' }}>
              <SmallButton title="Lista MM" disabled={isPending} onPress={onBack} />
            </View>
            <View style={{ gap: 4 }}>
              <Text style={{ color: t.text, fontSize: 20, fontWeight: '700' }}>
                {source.targetName ?? 'Sklep nieznany'}
              </Text>
              <Muted style={styles.numbers}>
                {source.number} · {date(source.date)}
              </Muted>
            </View>
            {canEdit && lines.length > 0 ? (
              <>
                <Text style={{ color: t.text, fontSize: 15, lineHeight: 21 }}>
                  Wpisz, ile ma zostać na MM. Zero wycofuje pozycję.
                </Text>
                <Button
                  title={all ? 'Przywróć ilości' : 'Wycofaj całą MM'}
                  variant="secondary"
                  disabled={isPending}
                  onPress={() => setLeft(all ? {} : Object.fromEntries(lines.map((line) => [line.itm8, '0'])))}
                />
              </>
            ) : null}
          </View>
        }
        ListEmptyComponent={<Muted style={{ fontSize: 15 }}>Ta MM jest już cała wycofana.</Muted>}
        contentContainerStyle={styles.content}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="interactive"
      />
      {canEdit && lines.length > 0 ? (
        <BottomBar>
          <Text style={{ color: invalid ? t.danger : t.mutedText, fontSize: 14 }}>
            {invalid ? 'Popraw ilości w czerwonych polach.' : `Zmienia się: ${positions(changes.length)}`}
          </Text>
          <Button
            title="Przygotuj MM ze zmianą"
            loading={isPending}
            disabled={changes.length === 0 || invalid}
            onPress={() => void create()}
          />
        </BottomBar>
      ) : null}
    </>
  )
}

const CorrectionLine = memo(function CorrectionLine({
  line,
  text,
  canEdit,
  onType,
}: {
  line: TransferSourceLine
  text: string | undefined
  canEdit: boolean
  onType: (itm8: string, text: string) => void
}) {
  const t = useTheme()
  const shown = text ?? quantityText(line.quantity)
  const quantity = parseQuantity(shown)
  const difference = quantity === null ? null : Math.round((quantity - line.quantity) * 1000) / 1000
  return (
    <View style={[styles.line, styles.lineTop, { borderColor: t.border }]}>
      <View style={{ flex: 1, gap: 2 }}>
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{line.name ?? line.itm8}</Text>
        <Muted style={styles.numbers}>Na MM: {quantityText(line.quantity)}</Muted>
        {difference ? (
          <Text style={[styles.numbers, { color: difference < 0 ? t.danger : t.up, fontSize: 14, fontWeight: '700' }]}>
            Zmiana: {difference > 0 ? '+' : ''}
            {quantityText(difference)}
          </Text>
        ) : null}
      </View>
      <TextInput
        value={shown}
        onChangeText={(next) => onType(line.itm8, next)}
        editable={canEdit}
        selectTextOnFocus
        keyboardType="decimal-pad"
        accessibilityLabel={`Ma zostać: ${line.name ?? line.itm8}`}
        style={[
          styles.quantity,
          { color: t.text, backgroundColor: t.card, borderColor: quantity === null ? t.danger : t.border },
        ]}
      />
    </View>
  )
})

const styles = StyleSheet.create({
  content: { padding: 20 },
  bottom: { gap: 10, paddingHorizontal: 20, paddingTop: 12, borderTopWidth: StyleSheet.hairlineWidth },
  actions: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  small: {
    minHeight: 44,
    minWidth: 64,
    borderRadius: 10,
    paddingHorizontal: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  line: { gap: 8, paddingVertical: 12, borderBottomWidth: StyleSheet.hairlineWidth },
  lineTop: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  numbers: { fontVariant: ['tabular-nums'] },
  quantity: {
    width: 82,
    minHeight: 46,
    borderWidth: 1,
    borderRadius: 10,
    paddingHorizontal: 10,
    fontSize: 16,
    textAlign: 'right',
    fontVariant: ['tabular-nums'],
  },
  remove: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  candidate: { minHeight: 48, borderWidth: 1, borderRadius: 10, paddingHorizontal: 12, paddingVertical: 9, gap: 2 },
  addRow: { flexDirection: 'row', alignItems: 'flex-end', gap: 8 },
  files: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
})
