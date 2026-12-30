import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { router, Stack, useLocalSearchParams } from 'expo-router'
import { memo, useCallback, useMemo, useState } from 'react'
import { Alert, Pressable, ScrollView, StyleSheet, Text, useWindowDimensions, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { TrashIcon } from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { useRemoveMeatScan } from '@/components/meat-scans'
import { PhotoViewer } from '@/components/PhotoViewer'
import { PickerField, type PickerOption } from '@/components/PickerField'
import { showError, showSnack } from '@/components/Snackbar'
import { Badge, Button, Card, ErrorText, Field, Loading, Muted } from '@/components/ui'
import { ApiError, imageSource } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { useSuppliers } from '@/lib/deliveries'
import { addDays, date, money } from '@/lib/format'
import {
  parsePrice,
  priceText,
  scanImagePath,
  useMeatActions,
  useMeatArticles,
  useMeatDelivery,
  useMeatScanResult,
  type MeatArticle,
  type MeatDelivery,
  type MeatLineMatch,
  type MeatScanResult,
} from '@/lib/meat'
import { useTheme } from '@/lib/theme'
import { todayIso, WEEKDAYS, weekdayIndex } from '@/lib/week'

/** „Bez artykułu”: pozycja to sam zakup (surowiec), w porównaniu tylko z ceną zakupu. */
const NO_ARTICLE = 'bez-artykulu'

type EditorLine = {
  key: string
  documentName: string
  documentCode: string | null
  /** Dopisana ręcznie: zapisuje się nazwa artykułu, a pole nazwy jest tylko przy „sam zakup”. */
  manual: boolean
  price: string
  /** Id artykułu, {@link NO_ARTICLE} albo null = jeszcze nie wybrano. */
  articleId: string | null
  /** Artykuł z odczytu albo zapisu; mógł już wypaść z listy do wyboru. */
  known: MeatArticle | null
  match: MeatLineMatch | null
  handwrittenCorrection: boolean
  note: string | null
}

type Draft = {
  supplierId: string | null
  documentNumber: string
  deliveryDate: string
  lines: EditorLine[]
}

let lineNumber = 0
const nextKey = () => `nowa-${++lineNumber}`

const emptyLine = (): EditorLine => ({
  key: nextKey(),
  documentName: '',
  documentCode: null,
  manual: true,
  price: '',
  articleId: null,
  known: null,
  match: null,
  handwrittenCorrection: false,
  note: null,
})

const fromScan = (scan: MeatScanResult): Draft => ({
  supplierId: scan.supplier?.id ?? null,
  documentNumber: scan.documentNumber ?? '',
  deliveryDate: scan.deliveryDate,
  lines: scan.lines.map((line) => ({
    key: nextKey(),
    documentName: line.documentName,
    documentCode: line.documentCode,
    manual: false,
    price: priceText(line.unitPrice),
    articleId: line.noArticle ? NO_ARTICLE : (line.article?.id ?? null),
    known: line.article,
    match: line.match === 'NONE' ? null : line.match,
    handwrittenCorrection: line.handwrittenCorrection,
    note: line.note,
  })),
})

const fromDelivery = (delivery: MeatDelivery): Draft => ({
  supplierId: delivery.supplier.id,
  documentNumber: delivery.documentNumber,
  deliveryDate: delivery.deliveryDate,
  lines: delivery.lines.map((line) => ({
    key: line.id,
    documentName: line.documentName,
    documentCode: line.documentCode,
    manual: line.article != null && line.documentCode == null && line.documentName === line.article.name,
    price: priceText(line.unitPrice),
    articleId: line.article?.id ?? NO_ARTICLE,
    known: line.article,
    match: null,
    handwrittenCorrection: line.handwrittenCorrection,
    note: line.note,
  })),
})

/** Pole nazwy: pozycja z dokumentu zawsze, ręczna tylko bez artykułu. */
const showsName = (line: EditorLine) => !line.manual || line.articleId === NO_ARTICLE

/**
 * Dokument WZ: nowy ze zdjęcia (`scan`, odczyt z kolejki na serwerze), wpisany ręcznie albo zapisany (`id`). Ten sam zapis
 * co w przeglądarce, więc przypisania artykułów i znaki dostawcy uczą się tak samo.
 */
export default function MeatDocumentScreen() {
  const { store } = useAuth()
  const params = useLocalSearchParams<{ id?: string; scan?: string }>()
  const storeId = store?.id ?? ''
  const delivery = useMeatDelivery(storeId, store && params.id ? params.id : undefined)
  const scan = useMeatScanResult(storeId, params.id ? undefined : params.scan)

  if (!store) return <Loading />
  if (params.id) {
    if (delivery.isPending) return <Loading />
    if (delivery.isError) {
      return (
        <View style={{ padding: 20, gap: 12 }}>
          <ErrorText>
            {delivery.error instanceof ApiError ? delivery.error.message : 'Nie udało się wczytać dokumentu.'}
          </ErrorText>
          <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void delivery.refetch()} />
        </View>
      )
    }
    return <Editor key={delivery.data.id} storeId={storeId} scan={null} saved={delivery.data} />
  }
  if (params.scan) {
    if (scan.isPending) return <Loading />
    if (scan.isError) {
      return (
        <View style={{ padding: 20, gap: 12 }}>
          <ErrorText>
            {scan.error instanceof ApiError ? scan.error.message : 'Nie udało się wczytać odczytu zdjęcia.'}
          </ErrorText>
          <Button title="Wróć" variant="secondary" onPress={() => router.back()} />
        </View>
      )
    }
    return <Editor key={params.scan} storeId={storeId} scan={scan.data} saved={null} />
  }
  return <Editor storeId={storeId} scan={null} saved={null} />
}

function Editor({
  storeId,
  scan,
  saved,
}: {
  storeId: string
  scan: MeatScanResult | null
  saved: MeatDelivery | null
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { me } = useAuth()
  const [draft, setDraft] = useState<Draft>(() =>
    saved
      ? fromDelivery(saved)
      : scan
        ? fromScan(scan)
        : { supplierId: null, documentNumber: '', deliveryDate: todayIso(), lines: [emptyLine()] },
  )
  const [showErrors, setShowErrors] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const suppliers = useSuppliers(storeId)
  const articles = useMeatArticles(storeId)
  const { save, remove, restore } = useMeatActions(storeId)
  const scanRemoval = useRemoveMeatScan(storeId)

  const canEdit = !!me && (me.owner || me.permissions.MEAT_PURCHASES === 'EDIT')
  const deleted = saved?.deletedAt != null
  const readOnly = !canEdit || deleted

  const supplierOptions = useMemo<PickerOption[]>(() => {
    const list = suppliers.data ?? []
    const known = saved?.supplier ?? scan?.supplier
    return (known && !list.some((item) => item.id === known.id) ? [known, ...list] : list).map((item) => ({
      value: item.id,
      label: item.name,
      hint: [item.code && `kod ${item.code}`, item.nip && `NIP ${item.nip}`].filter(Boolean).join(' · '),
    }))
  }, [suppliers.data, saved, scan])

  const articleOptions = useMemo<PickerOption[]>(
    () => [
      { value: NO_ARTICLE, label: 'Bez artykułu: sam zakup', hint: 'Np. surowiec, słonina, kości' },
      ...(articles.data ?? []).map(articleOption),
    ],
    [articles.data],
  )

  const edit = useCallback((change: (current: Draft) => Draft) => {
    setError(null)
    setDraft(change)
  }, [])
  const updateLine = useCallback(
    (key: string, change: Partial<EditorLine>) =>
      edit((current) => ({
        ...current,
        lines: current.lines.map((line) => (line.key === key ? { ...line, ...change } : line)),
      })),
    [edit],
  )
  const removeLine = useCallback(
    (key: string) => edit((current) => ({ ...current, lines: current.lines.filter((line) => line.key !== key) })),
    [edit],
  )

  const lineName = (line: EditorLine) =>
    line.documentName.trim() ||
    (line.manual ? (articleOptions.find((option) => option.value === line.articleId)?.label ?? '') : '')

  const undecided = draft.lines.filter((line) => line.articleId === null).length
  const missing =
    !draft.supplierId ||
    !draft.documentNumber.trim() ||
    draft.lines.length === 0 ||
    draft.lines.some(
      (line) =>
        parsePrice(line.price) === null ||
        (showsName(line) ? !line.documentName.trim() : line.articleId === null || !lineName(line)),
    )

  const submit = () => {
    if (missing) {
      setShowErrors(true)
      setError('Uzupełnij pola zaznaczone na czerwono.')
      return
    }
    save.mutate(
      {
        id: saved?.id ?? null,
        form: {
          scanId: saved ? null : (scan?.scanId ?? null),
          ksefInvoiceId: null,
          supplierId: draft.supplierId!,
          documentNumber: draft.documentNumber.trim(),
          deliveryDate: draft.deliveryDate,
          vetNumber: scan?.readVetNumber ?? null,
          bdo: scan?.readBdo ?? null,
          nip: scan?.readNip ?? null,
          lines: draft.lines.map((line) => ({
            documentName: lineName(line),
            documentCode: line.documentCode,
            unitPrice: parsePrice(line.price)!,
            productId: line.articleId === NO_ARTICLE ? null : line.articleId,
            handwrittenCorrection: line.handwrittenCorrection,
            note: line.note,
          })),
        },
      },
      {
        onSuccess: () => {
          void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
          router.back()
        },
        onError: (e) => setError(e instanceof ApiError ? e.message : 'Nie udało się zapisać dokumentu.'),
      },
    )
  }

  const fail = (e: Error) => Alert.alert('Nie udało się', e instanceof ApiError ? e.message : undefined)

  const scanId = saved?.scanId ?? scan?.scanId ?? null
  const pageTypes = (saved ? saved.scanPageTypes : scan?.pageTypes) ?? []
  const today = todayIso()

  const removeDocument = () => {
    if (saved) {
      remove.mutate(saved.id, {
        onSuccess: () => {
          showSnack(`Usunięto WZ ${saved.documentNumber}`, {
            action: {
              label: 'Przywróć',
              run: () => void restore.mutateAsync(saved.id).catch(showError('Nie udało się przywrócić')),
            },
          })
          router.back()
        },
        onError: fail,
      })
    } else if (scan?.scanId) {
      scanRemoval.remove(scan.scanId, () => router.back())
    }
  }
  const removable = !readOnly && (saved !== null || scan?.scanId != null)
  const removing = remove.isPending || scanRemoval.pending

  return (
    <KeyboardScreen>
      <Stack.Screen
        options={{
          title: saved ? `WZ ${saved.documentNumber}` : 'Nowy dokument WZ',
          headerRight: removable
            ? () => (
                <Pressable
                  onPress={removeDocument}
                  disabled={removing}
                  hitSlop={8}
                  accessibilityRole="button"
                  accessibilityLabel={saved ? 'Usuń dokument' : 'Usuń odczyt'}
                  style={({ pressed }) => [styles.headerButton, { opacity: removing || pressed ? 0.5 : 1 }]}
                >
                  <TrashIcon color={t.danger} size={20} />
                  <Text style={{ color: t.danger, fontSize: 16, fontWeight: '600' }}>Usuń</Text>
                </Pressable>
              )
            : undefined,
        }}
      />
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: insets.bottom + 24 }}
        keyboardShouldPersistTaps="handled"
      >
        {deleted && saved ? (
          <Card style={{ backgroundColor: t.warnBg, borderColor: t.warnBg }}>
            <Text style={{ color: t.warnText, fontSize: 15, fontWeight: '600' }}>
              Dokument usunięty, nie liczy się w porównaniu cen.
            </Text>
            {canEdit ? (
              <Button
                title="Przywróć"
                loading={restore.isPending}
                onPress={() => restore.mutate(saved.id, { onError: fail })}
              />
            ) : null}
          </Card>
        ) : null}
        {saved ? (
          <Muted style={{ lineHeight: 19 }}>
            {[
              saved.batchNumber && `Partia ${saved.batchNumber}`,
              saved.ksefInvoiceId && 'z faktury KSeF',
              saved.createdBy && `wprowadza: ${saved.createdBy}`,
            ]
              .filter(Boolean)
              .join(' · ')}
          </Muted>
        ) : null}
        {scanId ? <ScanPreview storeId={storeId} scanId={scanId} pageTypes={pageTypes} /> : null}

        {scan?.duplicateId ? (
          <Card style={{ backgroundColor: t.warnBg, borderColor: t.warnBg }}>
            <Text style={{ color: t.warnText, fontSize: 15, fontWeight: '600' }}>
              Ten dokument tego dostawcy jest już wprowadzony.
            </Text>
            <Button
              title="Otwórz zapisany"
              variant="secondary"
              onPress={() => router.replace({ pathname: '/meat/document', params: { id: scan.duplicateId! } })}
            />
          </Card>
        ) : null}

        <Card>
          <PickerField
            label="Dostawca mięsa"
            placeholder="Wybierz zakład (nie SCA PR)"
            options={supplierOptions}
            value={draft.supplierId}
            onChange={(supplierId) => edit((current) => ({ ...current, supplierId }))}
            searchPlaceholder="Nazwa, kod albo NIP"
            emptyText="Nie ma takiego dostawcy na liście sklepu."
            invalid={showErrors && !draft.supplierId}
            disabled={readOnly}
          />
          {scan ? <SupplierNote scan={scan} supplierId={draft.supplierId} /> : null}
          <Field
            label="Numer dokumentu"
            value={draft.documentNumber}
            onChangeText={(documentNumber) => edit((current) => ({ ...current, documentNumber }))}
            editable={!readOnly}
            autoCapitalize="characters"
            autoCorrect={false}
            maxLength={100}
            style={showErrors && !draft.documentNumber.trim() ? { borderColor: t.danger } : undefined}
          />
          <DayStepper
            value={draft.deliveryDate}
            max={today}
            disabled={readOnly}
            onChange={(deliveryDate) => edit((current) => ({ ...current, deliveryDate }))}
          />
        </Card>

        <View style={styles.linesHeader}>
          <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>Pozycje · {draft.lines.length}</Text>
          {undecided > 0 ? <Badge tone="warn">bez artykułu: {undecided}</Badge> : null}
        </View>
        {articles.isError ? <ErrorText>Nie udało się wczytać listy artykułów.</ErrorText> : null}
        {draft.lines.map((line) => (
          <LineCard
            key={line.key}
            line={line}
            options={articleOptions}
            showErrors={showErrors}
            readOnly={readOnly}
            removable={draft.lines.length > 1}
            onChange={updateLine}
            onRemove={removeLine}
          />
        ))}
        {readOnly ? null : (
          <>
            <Button
              title="Dodaj pozycję"
              variant="secondary"
              onPress={() => edit((current) => ({ ...current, lines: [...current.lines, emptyLine()] }))}
            />
            {undecided > 0 ? (
              <Muted>Pozycja z dokumentu bez wybranego artykułu zapisze się jako sam zakup.</Muted>
            ) : null}
            {error ? <ErrorText>{error}</ErrorText> : null}
            <Button title={saved ? 'Zapisz zmiany' : 'Zapisz dokument'} loading={save.isPending} onPress={submit} />
            {removable ? (
              <Button
                title={saved ? 'Usuń dokument' : 'Usuń odczyt'}
                variant="ghost"
                icon={<TrashIcon color={t.danger} size={20} />}
                loading={removing}
                onPress={removeDocument}
              />
            ) : null}
          </>
        )}
      </ScrollView>
    </KeyboardScreen>
  )
}

const articleOption = (article: MeatArticle): PickerOption => ({
  value: article.id,
  label: article.name ?? article.itm8,
  hint: [article.brand, article.salePrice != null && money(article.salePrice)].filter(Boolean).join(' · '),
  search: `${article.ean} ${article.itm8}`,
})

/** Skąd dostawca: z dokumentu po NIP-ie, zapamiętany albo tylko propozycja AI. */
function SupplierNote({ scan, supplierId }: { scan: MeatScanResult; supplierId: string | null }) {
  const t = useTheme()
  const read = [scan.readSupplierName, scan.readNip && `NIP ${scan.readNip}`].filter(Boolean).join(' · ')
  if (!supplierId) {
    return (
      <Text style={{ color: t.danger, fontSize: 13, lineHeight: 18 }}>
        Nie rozpoznano dostawcy{read ? ` (na dokumencie: ${read})` : ''}. Wybierz go raz, kolejne WZ rozpoznają się
        same.
      </Text>
    )
  }
  if (supplierId === scan.supplier?.id && scan.supplierMatch === 'MODEL') {
    return <Badge tone="warn">Propozycja AI, sprawdź dostawcę</Badge>
  }
  return read ? <Muted>Na dokumencie: {read}</Muted> : null
}

function DayStepper({
  value,
  max,
  disabled,
  onChange,
}: {
  value: string
  max: string
  disabled: boolean
  onChange: (value: string) => void
}) {
  const t = useTheme()
  const step = (label: string, sign: string, days: number, off: boolean) => (
    <Pressable
      onPress={() => {
        void Haptics.selectionAsync().catch(() => undefined)
        onChange(addDays(value, days))
      }}
      disabled={off}
      accessibilityRole="button"
      accessibilityLabel={label}
      style={({ pressed }) => [styles.step, { backgroundColor: t.muted, opacity: off ? 0.35 : pressed ? 0.7 : 1 }]}
    >
      <Text style={{ color: t.text, fontSize: 22, fontWeight: '600' }}>{sign}</Text>
    </Pressable>
  )
  return (
    <View style={{ gap: 6 }}>
      <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '500' }}>Data dostawy (wysyłki)</Text>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 10 }}>
        {step('Dzień wcześniej', '‹', -1, disabled)}
        <View style={{ flex: 1, alignItems: 'center' }}>
          <Text style={{ color: t.text, fontSize: 16, fontWeight: '600', fontVariant: ['tabular-nums'] }}>
            {date(value)}
          </Text>
          <Muted>{WEEKDAYS[weekdayIndex(value)]}</Muted>
        </View>
        {step('Dzień później', '›', 1, disabled || value >= max)}
      </View>
    </View>
  )
}

const LineCard = memo(function LineCard({
  line,
  options,
  showErrors,
  readOnly,
  removable,
  onChange,
  onRemove,
}: {
  line: EditorLine
  options: PickerOption[]
  showErrors: boolean
  readOnly: boolean
  removable: boolean
  onChange: (key: string, change: Partial<EditorLine>) => void
  onRemove: (key: string) => void
}) {
  const t = useTheme()
  const shown = useMemo(
    () =>
      line.known && !options.some((option) => option.value === line.known!.id)
        ? [articleOption(line.known), ...options]
        : options,
    [line.known, options],
  )
  const named = showsName(line)
  return (
    <Card>
      {named ? (
        <Field
          label={line.manual ? 'Co to za zakup?' : 'Nazwa z dokumentu'}
          value={line.documentName}
          onChangeText={(documentName) => onChange(line.key, { documentName })}
          editable={!readOnly}
          maxLength={300}
          style={showErrors && !line.documentName.trim() ? { borderColor: t.danger } : undefined}
        />
      ) : null}
      <PickerField
        label="Artykuł z kartoteki"
        placeholder="Wybierz artykuł"
        options={shown}
        value={line.articleId}
        onChange={(articleId) => onChange(line.key, { articleId, match: null })}
        searchPlaceholder="Nazwa, marka, EAN albo ITM8"
        emptyText="Nie ma takiego mięsa w kartotece."
        invalid={showErrors && line.manual && line.articleId === null}
        disabled={readOnly}
      />
      <Field
        label="Cena netto, zł za kg"
        value={line.price}
        onChangeText={(price) => onChange(line.key, { price })}
        editable={!readOnly}
        keyboardType="decimal-pad"
        style={[
          { fontVariant: ['tabular-nums'], fontWeight: '600' },
          showErrors && parsePrice(line.price) === null ? { borderColor: t.danger } : null,
        ]}
      />
      {line.match || line.handwrittenCorrection || line.documentCode ? (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 6 }}>
          {line.match === 'LINK' ? <Badge tone="ok">Zapamiętane u dostawcy</Badge> : null}
          {line.match === 'MODEL' ? <Badge tone="info">Propozycja AI</Badge> : null}
          {line.handwrittenCorrection ? <Badge tone="warn">Poprawka odręczna</Badge> : null}
          {line.documentCode ? <Badge>kod {line.documentCode}</Badge> : null}
        </View>
      ) : null}
      {line.note ? <Muted>{line.note}</Muted> : null}
      {removable && !readOnly ? (
        <Pressable
          onPress={() => onRemove(line.key)}
          accessibilityRole="button"
          hitSlop={8}
          style={({ pressed }) => ({ alignSelf: 'flex-end', paddingVertical: 4, opacity: pressed ? 0.6 : 1 })}
        >
          <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>Usuń pozycję</Text>
        </Pressable>
      ) : null}
    </Card>
  )
})

/** Zdjęcia dokumentu nad pozycjami, żeby porównać ceny; dotknięcie powiększa. PDF tylko w przeglądarce. */
function ScanPreview({ storeId, scanId, pageTypes }: { storeId: string; scanId: string; pageTypes: string[] }) {
  const t = useTheme()
  const { width } = useWindowDimensions()
  const [open, setOpen] = useState<number | null>(null)
  const images = useMemo(
    () =>
      pageTypes.flatMap((type, index) =>
        type === 'application/pdf'
          ? []
          : [{ page: index + 1, source: imageSource(scanImagePath(storeId, scanId, index + 1)) }],
      ),
    [storeId, scanId, pageTypes],
  )
  const pdf = images.length < pageTypes.length
  const several = pageTypes.length > 1
  const shown = images.find((image) => image.page === open)
  const label = (page: number) => (several ? `Zdjęcie WZ, strona ${page} z ${pageTypes.length}` : 'Zdjęcie WZ')
  // Przy kilku stronach brzeg następnej wystaje, więc widać, że można przesunąć.
  const pageWidth = width - 40 - (images.length > 1 ? 48 : 0)
  return (
    <>
      {images.length > 0 ? (
        <ScrollView
          horizontal
          scrollEnabled={images.length > 1}
          showsHorizontalScrollIndicator={false}
          snapToInterval={pageWidth + 10}
          decelerationRate="fast"
          contentContainerStyle={{ gap: 10 }}
        >
          {images.map(({ page, source }) => (
            <Pressable
              key={page}
              onPress={() => setOpen(page)}
              accessibilityRole="imagebutton"
              accessibilityLabel={`Powiększ: ${label(page)}`}
            >
              <Image
                source={source}
                style={[styles.photo, { width: pageWidth, backgroundColor: t.muted }]}
                contentFit="cover"
              />
              {several ? (
                <View style={styles.pageNumber}>
                  <Text style={styles.pageNumberText}>
                    {page} / {pageTypes.length}
                  </Text>
                </View>
              ) : null}
            </Pressable>
          ))}
        </ScrollView>
      ) : null}
      {pdf ? <Muted>Skan tego dokumentu to PDF. Obejrzysz go w aplikacji w przeglądarce.</Muted> : null}
      <PhotoViewer
        source={shown?.source ?? null}
        title={shown ? label(shown.page) : 'Zdjęcie WZ'}
        onClose={() => setOpen(null)}
      />
    </>
  )
}

const styles = StyleSheet.create({
  linesHeader: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 10 },
  step: { width: 50, height: 50, borderRadius: 12, alignItems: 'center', justifyContent: 'center' },
  photo: { height: 220, borderRadius: 14 },
  headerButton: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  pageNumber: {
    position: 'absolute',
    right: 10,
    bottom: 10,
    borderRadius: 999,
    paddingHorizontal: 10,
    paddingVertical: 4,
    backgroundColor: 'rgba(0, 0, 0, 0.65)',
  },
  pageNumberText: { color: '#ffffff', fontSize: 13, fontWeight: '600', fontVariant: ['tabular-nums'] },
})
