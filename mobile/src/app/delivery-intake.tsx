import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { useRef, useState } from 'react'
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { CheckIcon, InboxIcon, RotateIcon, TrashIcon } from '@/components/icons'
import { Segmented } from '@/components/report-parts'
import { Badge, Button, Card, ErrorText, Field, Loading, Muted, type BadgeTone } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import {
  enqueueDelivery,
  MAX_DELIVERY_PHOTOS,
  removeQueuedDelivery,
  retryDelivery,
  takeDeliveryPhotos,
  useDeliveryOutbox,
  useIntakeDeliveries,
  useScanDeliveryDocument,
  useSuppliers,
  type DeliveryForm,
  type DeliveryPhoto,
} from '@/lib/deliveries'
import { dateTime } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import type {
  DeliveryCategory,
  DeliveryKind,
  DeliveryPhotoKind,
  DeliverySupplier,
  DiscrepancyResolution,
  IntakeDelivery,
} from '@/lib/types'

const STATUS: Record<IntakeDelivery['status'], { label: string; tone: BadgeTone }> = {
  NEW: { label: 'Czeka na potwierdzenie', tone: 'warn' },
  CONFIRMED: { label: 'Potwierdzona', tone: 'ok' },
  CANCELLED: { label: 'Anulowana', tone: 'neutral' },
}

const CATEGORIES: { value: DeliveryCategory; label: string }[] = [
  { value: 'STANDARD', label: 'Zwykła' },
  { value: 'COST', label: 'Kosztowe' },
  { value: 'FREE', label: 'Gratis' },
  { value: 'BASE', label: 'Baza' },
]

const PHOTO_LABEL: Record<DeliveryPhotoKind, { title: string; first: string; next: string }> = {
  DOCUMENT: { title: 'Dokument', first: 'Zdjęcie dokumentu', next: 'Kolejna strona' },
  PALLET: { title: 'Paleta', first: 'Zdjęcie palety', next: 'Kolejne zdjęcie palety' },
  PARCEL: { title: 'Otwarta paczka', first: 'Zdjęcie otwartej paczki', next: 'Kolejne zdjęcie paczki' },
}

const PHOTO_KINDS: Record<'DOCUMENT' | 'COURIER', DeliveryPhotoKind[]> = {
  DOCUMENT: ['DOCUMENT', 'PALLET'],
  COURIER: ['PARCEL'],
}

/**
 * Przyjęcie dostawy w magazynie: zdjęcie dokumentu (AI odczytuje dostawcę), zdjęcia palety albo otwartej paczki,
 * rozbieżności ilości i temperatura. Dostawa idzie przez kolejkę w telefonie, więc słaby zasięg jej nie gubi; druga
 * osoba potwierdza ją na komputerze w Nowych dostawach.
 */
export default function DeliveryIntakeScreen() {
  const { me, store } = useAuth()
  const t = useTheme()
  const dockInset = useDockInset()
  const [formOpen, setFormOpen] = useState(false)
  const [sentNote, setSentNote] = useState<string | null>(null)
  const outbox = useDeliveryOutbox()
  const deliveries = useIntakeDeliveries(store?.id ?? '')

  if (!store || !me) return <Loading />
  if (!store.testMode) {
    return (
      <View style={{ padding: 20 }}>
        <Muted>Przyjęcie dostaw działa na razie tylko w sklepie w trybie testowym.</Muted>
      </View>
    )
  }

  if (formOpen) {
    return (
      <DeliveryFormScreen
        storeId={store.id}
        onCancel={() => setFormOpen(false)}
        onQueued={(label) => {
          setFormOpen(false)
          setSentNote(`Dostawa „${label}” wysłana do potwierdzenia.`)
        }}
        userId={me.id}
      />
    )
  }

  const queued = outbox.filter((entry) => entry.storeId === store.id)

  return (
    <ScrollView contentContainerStyle={{ padding: 20, gap: 20, paddingBottom: dockInset }}>
      <Card>
        <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>Nowa dostawa</Text>
        <Muted style={{ lineHeight: 19 }}>
          Zrób zdjęcie każdej strony dokumentu i palet. AI odczyta dostawcę z dokumentu. Przy kurierze bez dokumentu
          zrób zdjęcie otwartej paczki i wpisz, co przyszło.
        </Muted>
        <View style={{ marginTop: 4 }}>
          <Button
            title="Przyjmij dostawę"
            onPress={() => {
              setSentNote(null)
              setFormOpen(true)
            }}
          />
        </View>
        {sentNote ? (
          <View style={styles.inline}>
            <CheckIcon color={t.okText} size={16} />
            <Text style={{ color: t.text, flex: 1 }}>{sentNote}</Text>
          </View>
        ) : null}
      </Card>

      {queued.length > 0 ? (
        <View style={{ gap: 10 }}>
          <Text style={[styles.heading, { color: t.mutedText }]}>W kolejce telefonu</Text>
          {queued.map((entry) => (
            <View key={entry.id} style={[styles.row, { backgroundColor: t.card, borderColor: t.border }]}>
              <View style={{ flex: 1, gap: 4 }}>
                <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
                  {entry.label}
                </Text>
                {entry.state === 'failed' ? (
                  <ErrorText>{entry.error ?? 'Nie udało się wysłać.'}</ErrorText>
                ) : (
                  <Muted>{entry.state === 'sending' ? 'Wysyłam…' : 'Czeka na sieć, wyśle się sama'}</Muted>
                )}
              </View>
              {entry.state === 'sending' ? <ActivityIndicator color={t.text} /> : null}
              {entry.state === 'failed' ? (
                <View style={{ gap: 6 }}>
                  <Button title="Ponów" variant="secondary" onPress={() => retryDelivery(entry.id)} />
                  <Button title="Usuń" variant="ghost" onPress={() => removeQueuedDelivery(entry.id)} />
                </View>
              ) : null}
            </View>
          ))}
        </View>
      ) : null}

      <View style={{ gap: 10 }}>
        <Text style={[styles.heading, { color: t.mutedText }]}>Ostatnie dostawy</Text>
        {deliveries.isPending ? <Loading /> : null}
        {deliveries.isError ? <ErrorText>Nie udało się wczytać dostaw.</ErrorText> : null}
        {deliveries.data?.length === 0 ? <Muted style={{ paddingHorizontal: 4 }}>Jeszcze nic tu nie ma.</Muted> : null}
        {deliveries.data?.slice(0, 20).map((delivery) => (
          <View key={delivery.id} style={[styles.row, { backgroundColor: t.card, borderColor: t.border }]}>
            <InboxIcon color={t.chartNow} size={20} />
            <View style={{ flex: 1, gap: 4 }}>
              <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
                {delivery.supplier?.name ?? delivery.supplierName ?? 'Kurier'}
              </Text>
              <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 8 }}>
                <Badge tone={STATUS[delivery.status].tone}>{STATUS[delivery.status].label}</Badge>
                {delivery.category && delivery.category !== 'STANDARD' ? (
                  <Badge tone="neutral">{CATEGORIES.find((item) => item.value === delivery.category)?.label}</Badge>
                ) : null}
                {!delivery.quantitiesMatch ? <Badge tone="warn">Rozbieżność</Badge> : null}
                {delivery.temperatureAlert ? <Badge tone="danger">Temperatura</Badge> : null}
              </View>
              <Muted>
                {delivery.createdBy}, {dateTime(delivery.createdAt)}
              </Muted>
            </View>
          </View>
        ))}
      </View>
    </ScrollView>
  )
}

/** Temperatura z pola: przecinek albo kropka; pusty = brak. `undefined`: nie da się odczytać. */
function temperature(value: string): number | null | undefined {
  const text = value.trim().replace(',', '.')
  if (!text) return null
  const number = Number(text)
  if (!Number.isFinite(number) || number < -40 || number > 30) return undefined
  return Math.round(number * 10) / 10
}

const normalize = (value: string) => value.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/ł/g, 'l')

function DeliveryFormScreen({
  storeId,
  userId,
  onCancel,
  onQueued,
}: {
  storeId: string
  userId: string
  onCancel: () => void
  onQueued: (label: string) => void
}) {
  const t = useTheme()
  const dockInset = useDockInset()
  const scan = useScanDeliveryDocument(storeId)
  const suppliers = useSuppliers(storeId)
  const [kind, setKind] = useState<DeliveryKind>('DOCUMENT')
  const [category, setCategory] = useState<DeliveryCategory>('STANDARD')
  const [photos, setPhotos] = useState<DeliveryPhoto[]>([])
  const [supplier, setSupplier] = useState<DeliverySupplier | null>(null)
  const [recognized, setRecognized] = useState(false)
  const [manualSupplier, setManualSupplier] = useState(false)
  const [search, setSearch] = useState('')
  const [supplierName, setSupplierName] = useState('')
  const [supplierNip, setSupplierNip] = useState('')
  const [documentNumber, setDocumentNumber] = useState('')
  const [documentDate, setDocumentDate] = useState<string | null>(null)
  const [description, setDescription] = useState('')
  const [quantities, setQuantities] = useState<'match' | 'diff'>('match')
  const [resolution, setResolution] = useState<DiscrepancyResolution>('CORRECTION')
  const [discrepancyNote, setDiscrepancyNote] = useState('')
  const [chilled, setChilled] = useState('')
  const [frozen, setFrozen] = useState('')
  const [scanNote, setScanNote] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [sending, setSending] = useState(false)
  const [scanning, setScanning] = useState(0)
  /** Skąd jest dostawca: zdjęcie (`uri`) albo wybór magazyniera (`uri` puste). Kolejne strony już go nie zmieniają. */
  const supplierSource = useRef<{ uri: string | null; documentNumber: string | null } | null>(null)
  const removed = useRef(new Set<string>())

  const addPhotos = async (photoKind: DeliveryPhotoKind, source: 'camera' | 'library') => {
    setError(null)
    const free = MAX_DELIVERY_PHOTOS - photos.length
    if (free <= 0) return setError(`Najwyżej ${MAX_DELIVERY_PHOTOS} zdjęć w jednej dostawie.`)
    let added: DeliveryPhoto[] | null
    try {
      added = await takeDeliveryPhotos(source, photoKind, free)
    } catch {
      return setError('Nie udało się wczytać zdjęcia. Spróbuj jeszcze raz.')
    }
    if (added === null) return setError(source === 'camera' ? 'Brak zgody na aparat.' : 'Brak zgody na zdjęcia.')
    const taken = added
    setPhotos((current) => [...current, ...taken])
    if (photoKind !== 'DOCUMENT') return
    for (const photo of taken) await readDocument(photo)
  }

  /**
   * Zdjęcie dokumentu od razu do odczytu: pierwsze czytelne wypełnia dostawcę, każde dostaje obrót, żeby tekst był
   * prosto. W tym czasie można robić następne. Bez sieci zdjęcie zostaje w telefonie i pójdzie z kolejką.
   */
  const readDocument = async (photo: DeliveryPhoto) => {
    if (removed.current.has(photo.uri)) return
    setScanning((count) => count + 1)
    try {
      const result = await scan.mutateAsync(photo)
      if (removed.current.has(photo.uri)) return
      setPhotos((current) =>
        current.map((item) =>
          item.uri === photo.uri
            ? { ...item, photoId: result.photoId, rotation: item.rotation || (result.rotation ?? 0) }
            : item,
        ),
      )
      if (result.documentNumber) setDocumentNumber((current) => current || (result.documentNumber ?? ''))
      if (result.documentDate) setDocumentDate((current) => current ?? result.documentDate)
      if (supplierSource.current) return
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
      if (result.supplier) {
        supplierSource.current = { uri: photo.uri, documentNumber: result.documentNumber }
        setSupplier(result.supplier)
        setRecognized(true)
        setManualSupplier(false)
        setScanNote(`Rozpoznany dostawca: ${result.supplier.name}`)
      } else if (result.readFailed) {
        setScanNote('Nie udało się odczytać dokumentu. Wybierz dostawcę z listy.')
      } else if (result.name || result.nip) {
        supplierSource.current = { uri: photo.uri, documentNumber: result.documentNumber }
        setManualSupplier(true)
        setSupplierName(result.name ?? '')
        setSupplierNip(result.nip ?? '')
        setScanNote('Dostawcy z dokumentu nie ma na liście sklepu. Sprawdź nazwę i NIP.')
      } else {
        setScanNote('Nie widać dostawcy na zdjęciu. Wybierz go z listy.')
      }
    } catch {
      setScanNote('Brak połączenia: zdjęcie pójdzie z dostawą. Wybierz dostawcę z listy.')
    } finally {
      setScanning((count) => count - 1)
    }
  }

  const rotatePhoto = (uri: string) =>
    setPhotos((current) =>
      current.map((item) => (item.uri === uri ? { ...item, rotation: ((item.rotation ?? 0) + 90) % 360 } : item)),
    )

  const removePhoto = (uri: string) => {
    removed.current.add(uri)
    // Zdjęcie złego dokumentu do powtórki: następne znowu wypełni dostawcę, numer i datę.
    const source = supplierSource.current
    if (source?.uri === uri) {
      supplierSource.current = null
      setDocumentNumber((current) => (current === source.documentNumber ? '' : current))
      setDocumentDate(null)
    }
    setPhotos((current) => current.filter((item) => item.uri !== uri))
  }

  const matches = (() => {
    const wanted = normalize(search.trim())
    if (!wanted || !suppliers.data) return []
    return suppliers.data
      .filter((item) => normalize(item.name).includes(wanted) || (item.nip ?? '').includes(wanted))
      .slice(0, 6)
  })()

  // Po zmianie rodzaju dostawy zrobione już zdjęcia innego rodzaju dalej widać, bo też pójdą z dostawą.
  const sections = (Object.keys(PHOTO_LABEL) as DeliveryPhotoKind[]).filter(
    (photoKind) => PHOTO_KINDS[kind].includes(photoKind) || photos.some((photo) => photo.kind === photoKind),
  )

  const submit = async () => {
    setError(null)
    const chilledValue = temperature(chilled)
    const frozenValue = temperature(frozen)
    if (photos.length === 0) return setError('Dodaj zdjęcie dostawy.')
    if (kind === 'DOCUMENT' && !supplier && !supplierName.trim()) {
      return setError('Wybierz dostawcę z listy albo wpisz jego nazwę.')
    }
    if (kind === 'COURIER' && !supplier && !supplierName.trim() && !description.trim()) {
      return setError('Wpisz, co przyszło, albo wybierz dostawcę.')
    }
    if (supplierNip.trim() && !/^\d{10}$/.test(supplierNip.replace(/[\s-]/g, ''))) {
      return setError('NIP to 10 cyfr.')
    }
    if (quantities === 'diff' && !discrepancyNote.trim())
      return setError('Opisz, czego brakuje albo co jest uszkodzone.')
    if (chilledValue === undefined || frozenValue === undefined) return setError('Temperatura od -40 do 30 °C.')
    const form: DeliveryForm = {
      kind,
      category,
      supplierId: supplier?.id ?? null,
      supplierName: supplier ? null : supplierName.trim() || null,
      supplierNip: supplier ? null : supplierNip.replace(/[\s-]/g, '') || null,
      supplierRecognized: recognized && supplier !== null,
      documentNumber: kind === 'DOCUMENT' ? documentNumber.trim() || null : null,
      documentDate: kind === 'DOCUMENT' ? documentDate : null,
      description: description.trim() || null,
      quantitiesMatch: quantities === 'match',
      discrepancyNote: quantities === 'diff' ? discrepancyNote.trim() : null,
      discrepancyResolution: quantities === 'diff' ? resolution : null,
      chilledTemperature: chilledValue,
      frozenTemperature: frozenValue,
    }
    const label = supplier?.name ?? (supplierName.trim() || description.trim() || 'Kurier')
    setSending(true)
    try {
      await enqueueDelivery({ storeId, userId, label, form, photos })
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
      onQueued(label)
    } finally {
      setSending(false)
    }
  }

  return (
    <KeyboardScreen>
      <ScrollView
        contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: dockInset }}
        keyboardShouldPersistTaps="handled"
      >
        <Segmented
          options={[
            { value: 'DOCUMENT', label: 'Z dokumentem' },
            { value: 'COURIER', label: 'Kurier bez dokumentu' },
          ]}
          value={kind}
          onChange={setKind}
        />

        <Card>
          <Text style={[styles.title, { color: t.text }]}>Kategoria</Text>
          <Segmented options={CATEGORIES} value={category} onChange={setCategory} />
          {category !== 'STANDARD' ? (
            <Muted>Trafi do osobnej zakładki i nie pójdzie do wprowadzenia z faktury.</Muted>
          ) : null}
        </Card>

        <Card>
          <Text style={[styles.title, { color: t.text }]}>Zdjęcia</Text>
          {sections.map((photoKind) => {
            const label = PHOTO_LABEL[photoKind]
            const ofKind = photos.filter((photo) => photo.kind === photoKind)
            return (
              <View key={photoKind} style={styles.section}>
                <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
                  {ofKind.length > 0 ? `${label.title} (${ofKind.length})` : label.title}
                </Text>
                {ofKind.length > 0 ? (
                  <View style={styles.photos}>
                    {ofKind.map((photo, index) => (
                      <PhotoTile
                        key={photo.uri}
                        photo={photo}
                        label={`${label.title} ${index + 1}`}
                        onRotate={() => rotatePhoto(photo.uri)}
                        onRemove={() => removePhoto(photo.uri)}
                      />
                    ))}
                  </View>
                ) : null}
                <Button
                  title={ofKind.length > 0 ? label.next : label.first}
                  variant={ofKind.length > 0 ? 'secondary' : 'primary'}
                  onPress={() => void addPhotos(photoKind, 'camera')}
                />
                <Button title="Z galerii" variant="ghost" onPress={() => void addPhotos(photoKind, 'library')} />
              </View>
            )
          })}
          {scanning > 0 ? (
            <View style={styles.inline}>
              <ActivityIndicator color={t.text} />
              <Text style={{ color: t.text, fontWeight: '600' }}>Odczytuję dokument…</Text>
            </View>
          ) : null}
          {scanNote ? <Muted>{scanNote}</Muted> : null}
        </Card>

        <Card>
          <Text style={[styles.title, { color: t.text }]}>Dostawca</Text>
          {supplier ? (
            <View style={styles.inline}>
              <View style={{ flex: 1, gap: 2 }}>
                <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{supplier.name}</Text>
                <Muted>
                  {supplier.nip ? `NIP ${supplier.nip}` : 'Bez NIP-u'}
                  {recognized ? ' · rozpoznany z dokumentu' : ''}
                </Muted>
              </View>
              <Button
                title="Zmień"
                variant="secondary"
                onPress={() => {
                  setSupplier(null)
                  setRecognized(false)
                }}
              />
            </View>
          ) : manualSupplier ? (
            <View style={{ gap: 10 }}>
              <Field label="Nazwa dostawcy" value={supplierName} onChangeText={setSupplierName} />
              <Field
                label="NIP (opcjonalnie)"
                value={supplierNip}
                onChangeText={setSupplierNip}
                keyboardType="number-pad"
              />
              <Button title="Wybierz z listy" variant="ghost" onPress={() => setManualSupplier(false)} />
            </View>
          ) : (
            <View style={{ gap: 8 }}>
              <Field label="Szukaj dostawcy" value={search} onChangeText={setSearch} placeholder="Nazwa albo NIP" />
              {suppliers.isPending ? <Loading /> : null}
              {matches.map((item) => (
                <Pressable
                  key={item.id}
                  accessibilityRole="button"
                  onPress={() => {
                    supplierSource.current = { uri: null, documentNumber: null }
                    setSupplier(item)
                    setRecognized(false)
                    setSearch('')
                  }}
                  style={({ pressed }) => [
                    styles.option,
                    { borderColor: t.border, backgroundColor: pressed ? t.muted : t.card },
                  ]}
                >
                  <Text style={{ color: t.text, fontWeight: '600' }}>{item.name}</Text>
                  {item.nip ? <Muted>NIP {item.nip}</Muted> : null}
                </Pressable>
              ))}
              {search.trim() && suppliers.data && matches.length === 0 ? <Muted>Nie ma takiego dostawcy.</Muted> : null}
              <Button
                title="Dostawcy nie ma na liście"
                variant="ghost"
                onPress={() => {
                  supplierSource.current = { uri: null, documentNumber: null }
                  setManualSupplier(true)
                  setSupplierName(search.trim())
                }}
              />
            </View>
          )}
          {kind === 'DOCUMENT' ? (
            <Field label="Numer dokumentu" value={documentNumber} onChangeText={setDocumentNumber} />
          ) : null}
          <Field
            label={kind === 'COURIER' ? 'Co przyszło' : 'Uwagi (opcjonalnie)'}
            value={description}
            onChangeText={setDescription}
            multiline
          />
        </Card>

        <Card>
          <Text style={[styles.title, { color: t.text }]}>Ilości</Text>
          <Segmented
            options={[
              { value: 'match', label: 'Zgodne z dokumentem' },
              { value: 'diff', label: 'Rozbieżność' },
            ]}
            value={quantities}
            onChange={setQuantities}
          />
          {quantities === 'diff' ? (
            <View style={{ gap: 10 }}>
              <Muted>Zamknięta dostawa musi się zgadzać z fakturą. Co wystawi dostawca?</Muted>
              <Segmented
                options={[
                  { value: 'CORRECTION', label: 'Korektę' },
                  { value: 'REDUCED_INVOICE', label: 'Fakturę z mniejszą ilością' },
                ]}
                value={resolution}
                onChange={setResolution}
              />
              <Field
                label="Czego brakuje albo co jest uszkodzone"
                value={discrepancyNote}
                onChangeText={setDiscrepancyNote}
                multiline
              />
            </View>
          ) : null}
        </Card>

        <Card>
          <Text style={[styles.title, { color: t.text }]}>Temperatura</Text>
          <Muted>Tylko przy towarze chłodzonym i mrożonym. Norma: chłodzony do 8 °C, mrożony do -15 °C.</Muted>
          <Field
            label="Towar chłodzony (°C)"
            value={chilled}
            onChangeText={setChilled}
            keyboardType="numbers-and-punctuation"
            placeholder="np. 4,5"
          />
          <Field
            label="Towar mrożony (°C)"
            value={frozen}
            onChangeText={setFrozen}
            keyboardType="numbers-and-punctuation"
            placeholder="np. -19"
          />
        </Card>

        {error ? <ErrorText>{error}</ErrorText> : null}
        <Button title="Wyślij dostawę" onPress={() => void submit()} loading={sending} disabled={scanning > 0} />
        <Button title="Anuluj" variant="ghost" onPress={onCancel} />
      </ScrollView>
    </KeyboardScreen>
  )
}

/** Miniatura w położeniu, w jakim zobaczy ją druga osoba, z obrotem i usunięciem pod spodem. */
function PhotoTile({
  photo,
  label,
  onRotate,
  onRemove,
}: {
  photo: DeliveryPhoto
  label: string
  onRotate: () => void
  onRemove: () => void
}) {
  const t = useTheme()
  return (
    <View style={styles.tile}>
      <View style={styles.thumb}>
        <Image
          source={{ uri: photo.uri }}
          accessibilityLabel={label}
          style={[styles.thumbImage, { transform: [{ rotate: `${photo.rotation ?? 0}deg` }] }]}
          contentFit="cover"
        />
      </View>
      <View style={styles.tileActions}>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={`Obróć: ${label}`}
          onPress={onRotate}
          style={({ pressed }) => [styles.tileButton, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
        >
          <RotateIcon color={t.text} size={20} />
        </Pressable>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={`Usuń: ${label}`}
          onPress={onRemove}
          style={({ pressed }) => [styles.tileButton, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
        >
          <TrashIcon color={t.text} size={20} />
        </Pressable>
      </View>
    </View>
  )
}

const styles = StyleSheet.create({
  heading: { fontSize: 13, fontWeight: '600', paddingHorizontal: 4 },
  title: { fontSize: 17, fontWeight: '700' },
  inline: { flexDirection: 'row', alignItems: 'center', gap: 10, marginTop: 4 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 12, padding: 14, borderRadius: 14, borderWidth: 1 },
  photos: { flexDirection: 'row', flexWrap: 'wrap', gap: 10 },
  section: { gap: 10, marginTop: 6 },
  tile: { width: 104, gap: 8 },
  thumb: { width: 104, height: 104, borderRadius: 10, overflow: 'hidden' },
  thumbImage: { width: '100%', height: '100%' },
  tileActions: { flexDirection: 'row', gap: 8 },
  tileButton: { flex: 1, height: 44, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
  option: { padding: 12, borderRadius: 12, borderWidth: 1, gap: 2 },
})
