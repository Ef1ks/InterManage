import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { router } from 'expo-router'
import { usePreventRemove } from 'expo-router/react-navigation'
import { useMemo, useRef, useState, type ReactNode } from 'react'
import {
  ActivityIndicator,
  Alert,
  Keyboard,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
  type ScrollViewInstance,
} from 'react-native'

import { CameraIcon, CheckIcon, ImageIcon, RotateIcon, TrashIcon } from '@/components/icons'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { PickerField } from '@/components/PickerField'
import { Segmented } from '@/components/report-parts'
import { showSnack, SnackHost } from '@/components/Snackbar'
import { Button, Card, EmptyState, ErrorText, Field, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import {
  CHILLED_MAX,
  DELIVERY_CATEGORIES,
  enqueueDelivery,
  FROZEN_MAX,
  MAX_DELIVERY_PHOTOS,
  takeDeliveryPhotos,
  useScanDeliveryDocument,
  useSuppliers,
  type DeliveryForm,
  type DeliveryPhoto,
} from '@/lib/deliveries'
import { quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import type {
  DeliveryCategory,
  DeliveryKind,
  DeliveryPhotoKind,
  DeliverySupplier,
  DiscrepancyResolution,
} from '@/lib/types'
import { useBottomInset, useKeyboardOpen } from '@/lib/use-bottom-inset'

const PHOTO_LABEL: Record<DeliveryPhotoKind, { title: string; first: string; next: string }> = {
  DOCUMENT: { title: 'Dokument', first: 'Zrób zdjęcie dokumentu', next: 'Kolejna strona' },
  PALLET: { title: 'Paleta', first: 'Zrób zdjęcie palety', next: 'Kolejne zdjęcie' },
  PARCEL: { title: 'Otwarta paczka', first: 'Zrób zdjęcie paczki', next: 'Kolejne zdjęcie' },
}

const PHOTO_KINDS: Record<DeliveryKind, DeliveryPhotoKind[]> = {
  DOCUMENT: ['DOCUMENT', 'PALLET'],
  COURIER: ['PARCEL'],
}

/** Część formularza, do której przewija się ekran, gdy czegoś w niej brakuje. */
type Part = 'photos' | 'supplier' | 'quantities' | 'temperature'
/** `short`: do listy braków nad przyciskiem; `text`: cały komunikat przy polu. */
type Problem = { part: Part; field: string; short: string; text: string }

/** Temperatura z pola: przecinek albo kropka; pusty = brak. `undefined`: nie da się odczytać. */
function temperature(value: string): number | null | undefined {
  const text = value.trim().replace(',', '.').replace('−', '-')
  if (!text) return null
  const number = Number(text)
  if (!Number.isFinite(number) || number < -40 || number > 30) return undefined
  return Math.round(number * 10) / 10
}

/**
 * Przyjęcie dostawy w magazynie: zdjęcie dokumentu (AI odczytuje dostawcę), zdjęcia palety albo otwartej paczki,
 * rozbieżności ilości i temperatura. Dostawa idzie przez kolejkę w telefonie, więc słaby zasięg jej nie gubi. Wyjście
 * z zaczętym formularzem pyta o potwierdzenie, a przycisk wysłania i to, czego brakuje, są cały czas na dole.
 */
export default function NewDeliveryScreen() {
  const { me, store } = useAuth()
  if (!store || !me) return null
  if (!store.testMode) {
    return (
      <View style={{ padding: 20 }}>
        <EmptyState title="Jeszcze niedostępne w tym sklepie">
          Przyjęcie dostaw działa na razie tylko w sklepie w trybie testowym.
        </EmptyState>
      </View>
    )
  }
  return <DeliveryFormScreen key={store.id} storeId={store.id} userId={me.id} />
}

function DeliveryFormScreen({ storeId, userId }: { storeId: string; userId: string }) {
  const t = useTheme()
  const bottomInset = useBottomInset()
  const typing = useKeyboardOpen()
  const scan = useScanDeliveryDocument(storeId)
  const suppliers = useSuppliers(storeId)
  const [kind, setKind] = useState<DeliveryKind>('DOCUMENT')
  const [category, setCategory] = useState<DeliveryCategory>('STANDARD')
  const [photos, setPhotos] = useState<DeliveryPhoto[]>([])
  const [supplier, setSupplier] = useState<DeliverySupplier | null>(null)
  const [recognized, setRecognized] = useState(false)
  const [manualSupplier, setManualSupplier] = useState(false)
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
  const [scanNote, setScanNote] = useState<{ text: string; ok: boolean } | null>(null)
  const [photoError, setPhotoError] = useState<string | null>(null)
  /** Po pierwszej próbie wysłania braki są też przy polach, a nie tylko nad przyciskiem. */
  const [tried, setTried] = useState(false)
  const [sending, setSending] = useState(false)
  /** Wyjście potwierdzone albo dostawa już w kolejce: bez pytania o porzucenie. */
  const [leaving, setLeaving] = useState(false)
  const [scanning, setScanning] = useState(0)
  const scroll = useRef<ScrollViewInstance>(null)
  const positions = useRef<Partial<Record<Part, number>>>({})
  /** Skąd jest dostawca: zdjęcie (`uri`) albo wybór magazyniera (`uri` puste). Kolejne strony już go nie zmieniają. */
  const supplierSource = useRef<{ uri: string | null; documentNumber: string | null } | null>(null)
  const removed = useRef(new Set<string>())

  const started =
    photos.length > 0 ||
    supplier !== null ||
    [supplierName, supplierNip, documentNumber, description, discrepancyNote, chilled, frozen].some((value) =>
      value.trim(),
    )
  // Strzałka w nagłówku, gest i przycisk wstecz Androida: bez pytania przepadały wszystkie zdjęcia.
  const allowLeaving = usePreventRemove(started && !leaving, ({ repeat }) =>
    Alert.alert('Porzucić tę dostawę?', 'Zdjęcia i wpisane dane nie zostaną zapisane.', [
      { text: 'Zostań', style: 'cancel' },
      {
        text: 'Porzuć',
        style: 'destructive',
        onPress: () => {
          setLeaving(true)
          repeat()
        },
      },
    ]),
  )

  const addPhotos = async (photoKind: DeliveryPhotoKind, source: 'camera' | 'library') => {
    setPhotoError(null)
    const free = MAX_DELIVERY_PHOTOS - photos.length
    if (free <= 0) return setPhotoError(`Najwyżej ${MAX_DELIVERY_PHOTOS} zdjęć w jednej dostawie.`)
    let added: DeliveryPhoto[] | null
    try {
      added = await takeDeliveryPhotos(source, photoKind, free)
    } catch {
      return setPhotoError('Nie udało się wczytać zdjęcia. Spróbuj jeszcze raz.')
    }
    if (added === null) {
      return setPhotoError(
        source === 'camera'
          ? 'Brak zgody na aparat. Włącz ją w ustawieniach telefonu.'
          : 'Brak zgody na zdjęcia. Włącz ją w ustawieniach telefonu.',
      )
    }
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
        setScanNote({ text: `Rozpoznany dostawca: ${result.supplier.name}`, ok: true })
      } else if (result.readFailed) {
        setScanNote({ text: 'Nie udało się odczytać dokumentu. Wybierz dostawcę z listy.', ok: false })
      } else if (result.name || result.nip) {
        supplierSource.current = { uri: photo.uri, documentNumber: result.documentNumber }
        setManualSupplier(true)
        setSupplierName(result.name ?? '')
        setSupplierNip(result.nip ?? '')
        setScanNote({ text: 'Dostawcy z dokumentu nie ma na liście sklepu. Sprawdź nazwę i NIP.', ok: false })
      } else {
        setScanNote({ text: 'Nie widać dostawcy na zdjęciu. Wybierz go z listy.', ok: false })
      }
    } catch {
      setScanNote({ text: 'Brak połączenia: zdjęcie pójdzie z dostawą. Wybierz dostawcę z listy.', ok: false })
    } finally {
      setScanning((count) => count - 1)
    }
  }

  const rotatePhoto = (uri: string) =>
    setPhotos((current) =>
      current.map((item) => (item.uri === uri ? { ...item, rotation: ((item.rotation ?? 0) + 90) % 360 } : item)),
    )

  const removePhoto = (photo: DeliveryPhoto) => {
    const index = photos.findIndex((item) => item.uri === photo.uri)
    removed.current.add(photo.uri)
    // Zdjęcie złego dokumentu do powtórki: następne znowu wypełni dostawcę, numer i datę.
    const source = supplierSource.current?.uri === photo.uri ? supplierSource.current : null
    const read = { documentNumber, documentDate }
    if (source) {
      supplierSource.current = null
      setDocumentNumber((current) => (current === source.documentNumber ? '' : current))
      setDocumentDate(null)
    }
    setPhotos((current) => current.filter((item) => item.uri !== photo.uri))
    showSnack('Zdjęcie usunięte', {
      action: {
        label: 'Przywróć',
        run: () => {
          removed.current.delete(photo.uri)
          setPhotos((current) => [...current.slice(0, index), photo, ...current.slice(index)])
          if (!source || supplierSource.current) return
          supplierSource.current = source
          setDocumentNumber((current) => current || read.documentNumber)
          setDocumentDate((current) => current ?? read.documentDate)
        },
      },
    })
  }

  const supplierOptions = useMemo(
    () =>
      (suppliers.data ?? []).map((item) => ({
        value: item.id,
        label: item.name,
        hint: item.nip ? `NIP ${item.nip}` : null,
        search: item.code,
      })),
    [suppliers.data],
  )
  const pickSupplier = (id: string) => {
    const picked = suppliers.data?.find((item) => item.id === id)
    if (!picked) return
    supplierSource.current = { uri: null, documentNumber: null }
    setSupplier(picked)
    setRecognized(false)
  }

  // Po zmianie rodzaju dostawy zrobione już zdjęcia innego rodzaju dalej widać, bo też pójdą z dostawą.
  const sections = (Object.keys(PHOTO_LABEL) as DeliveryPhotoKind[]).filter(
    (photoKind) => PHOTO_KINDS[kind].includes(photoKind) || photos.some((photo) => photo.kind === photoKind),
  )

  const chilledValue = temperature(chilled)
  const frozenValue = temperature(frozen)
  const problems: Problem[] = []
  if (photos.length === 0) {
    problems.push({ part: 'photos', field: 'photos', short: 'zdjęcie', text: 'Dodaj co najmniej jedno zdjęcie.' })
  }
  if (!supplier && !supplierName.trim()) {
    if (kind === 'DOCUMENT') {
      const text = manualSupplier ? 'Wpisz nazwę dostawcy.' : 'Wybierz dostawcę z listy.'
      problems.push({ part: 'supplier', field: 'supplier', short: 'dostawca', text })
    } else if (!description.trim()) {
      const text = 'Wpisz, co przyszło, albo wybierz dostawcę.'
      problems.push({ part: 'supplier', field: 'description', short: 'co przyszło', text })
    }
  }
  if (!supplier && supplierNip.trim() && !/^\d{10}$/.test(supplierNip.replace(/[\s-]/g, ''))) {
    problems.push({ part: 'supplier', field: 'nip', short: 'poprawny NIP', text: 'NIP to 10 cyfr.' })
  }
  if (quantities === 'diff' && !discrepancyNote.trim()) {
    const text = 'Opisz, czego brakuje albo co jest uszkodzone.'
    problems.push({ part: 'quantities', field: 'discrepancy', short: 'opis rozbieżności', text })
  }
  const badTemperature = { part: 'temperature', short: 'poprawna temperatura', text: 'Od −40 do 30 °C.' } as const
  if (chilledValue === undefined) problems.push({ ...badTemperature, field: 'chilled' })
  if (frozenValue === undefined) problems.push({ ...badTemperature, field: 'frozen' })
  const errorOf = (field: string) => (tried ? (problems.find((item) => item.field === field)?.text ?? null) : null)

  const submit = async () => {
    if (problems.length > 0 || chilledValue === undefined || frozenValue === undefined) {
      setTried(true)
      Keyboard.dismiss()
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning).catch(() => undefined)
      const first = problems[0]
      if (first) scroll.current?.scrollTo({ y: Math.max(0, (positions.current[first.part] ?? 0) - 12) })
      return
    }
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
      showSnack('Dostawa przyjęta', { detail: `${label} idzie do potwierdzenia na komputerze.` })
      setLeaving(true)
      allowLeaving()
      // Na listę, także gdy formularz otwarto skądinąd: tam widać, czy dostawa już wyszła z telefonu.
      router.dismissTo('/delivery-intake')
    } finally {
      setSending(false)
    }
  }

  const mainPhoto = PHOTO_KINDS[kind][0]

  return (
    <KeyboardScreen>
      <ScrollView
        ref={scroll}
        contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: 28 }}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
      >
        <Segmented
          options={[
            { value: 'DOCUMENT', label: 'Z dokumentem' },
            { value: 'COURIER', label: 'Kurier bez dokumentu' },
          ]}
          value={kind}
          onChange={setKind}
        />

        <View onLayout={(event) => (positions.current.photos = event.nativeEvent.layout.y)}>
          <Card style={{ gap: 18 }}>
            {sections.map((photoKind) => (
              <PhotoSection
                key={photoKind}
                kind={photoKind}
                photos={photos.filter((photo) => photo.kind === photoKind)}
                main={photoKind === mainPhoto}
                onAdd={(source) => void addPhotos(photoKind, source)}
                onRotate={rotatePhoto}
                onRemove={removePhoto}
              >
                {photoKind !== 'DOCUMENT' ? null : scanning > 0 ? (
                  <View style={styles.inline}>
                    <ActivityIndicator color={t.mutedText} size="small" />
                    <Text style={{ color: t.text, fontSize: 14, flex: 1 }}>
                      Odczytuję dostawcę. Możesz robić kolejne zdjęcia.
                    </Text>
                  </View>
                ) : scanNote ? (
                  <View style={styles.inline}>
                    {scanNote.ok ? <CheckIcon color={t.up} size={18} /> : null}
                    <Text style={{ color: t.text, fontSize: 14, lineHeight: 19, flex: 1 }}>{scanNote.text}</Text>
                  </View>
                ) : null}
              </PhotoSection>
            ))}
            {(photoError ?? errorOf('photos')) ? <ErrorText>{photoError ?? errorOf('photos')}</ErrorText> : null}
          </Card>
        </View>

        <View onLayout={(event) => (positions.current.supplier = event.nativeEvent.layout.y)}>
          <Card>
            <Title>Dostawca{kind === 'COURIER' ? ' (opcjonalnie)' : ''}</Title>
            {manualSupplier && !supplier ? (
              <View style={{ gap: 10 }}>
                <Field
                  label="Nazwa dostawcy"
                  value={supplierName}
                  onChangeText={setSupplierName}
                  error={errorOf('supplier')}
                />
                <Field
                  label="NIP (opcjonalnie)"
                  value={supplierNip}
                  onChangeText={setSupplierNip}
                  keyboardType="number-pad"
                  error={errorOf('nip')}
                />
                <TextLink
                  title="Wybierz z listy dostawców"
                  onPress={() => {
                    setManualSupplier(false)
                    setSupplierName('')
                    setSupplierNip('')
                  }}
                />
              </View>
            ) : (
              <View style={{ gap: 8 }}>
                <PickerField
                  label={supplier && recognized ? 'Rozpoznany z dokumentu' : 'Dostawca z listy sklepu'}
                  placeholder={suppliers.isPending ? 'Wczytuję dostawców…' : 'Wybierz dostawcę'}
                  options={supplierOptions}
                  value={supplier?.id ?? null}
                  onChange={pickSupplier}
                  searchPlaceholder="Nazwa albo NIP"
                  emptyText={
                    suppliers.isError
                      ? 'Nie udało się wczytać listy. Zamknij ją i wpisz dostawcę ręcznie.'
                      : 'Nie ma takiego dostawcy. Zamknij listę i wpisz go ręcznie.'
                  }
                  invalid={errorOf('supplier') !== null}
                />
                {errorOf('supplier') ? <ErrorText>{errorOf('supplier')}</ErrorText> : null}
                <TextLink
                  title="Nie ma go na liście, wpiszę ręcznie"
                  onPress={() => {
                    supplierSource.current = { uri: null, documentNumber: null }
                    setSupplier(null)
                    setRecognized(false)
                    setManualSupplier(true)
                  }}
                />
              </View>
            )}
            {kind === 'DOCUMENT' ? (
              <Field
                label="Numer dokumentu"
                value={documentNumber}
                onChangeText={setDocumentNumber}
                autoCapitalize="characters"
                autoCorrect={false}
              />
            ) : null}
            <Field
              label={kind === 'COURIER' ? 'Co przyszło' : 'Uwagi (opcjonalnie)'}
              value={description}
              onChangeText={setDescription}
              multiline
              error={errorOf('description')}
            />
          </Card>
        </View>

        <View onLayout={(event) => (positions.current.quantities = event.nativeEvent.layout.y)}>
          <Card>
            <Title>Ilości</Title>
            <Segmented
              options={[
                { value: 'match', label: 'Zgodne' },
                { value: 'diff', label: 'Rozbieżność' },
              ]}
              value={quantities}
              onChange={setQuantities}
            />
            {quantities === 'diff' ? (
              <View style={{ gap: 12 }}>
                <Field
                  label="Czego brakuje albo co jest uszkodzone"
                  value={discrepancyNote}
                  onChangeText={setDiscrepancyNote}
                  multiline
                  error={errorOf('discrepancy')}
                />
                <View style={{ gap: 8 }}>
                  <Muted style={{ lineHeight: 18 }}>
                    Zamknięta dostawa musi się zgadzać z fakturą. Co wystawi dostawca?
                  </Muted>
                  <Segmented
                    options={[
                      { value: 'CORRECTION', label: 'Korektę' },
                      { value: 'REDUCED_INVOICE', label: 'Mniejszą fakturę' },
                    ]}
                    value={resolution}
                    onChange={setResolution}
                  />
                </View>
              </View>
            ) : null}
          </Card>
        </View>

        <View onLayout={(event) => (positions.current.temperature = event.nativeEvent.layout.y)}>
          <Card>
            <Title>Temperatura</Title>
            <Muted>Tylko przy towarze chłodzonym i mrożonym.</Muted>
            <View style={{ flexDirection: 'row', gap: 12 }}>
              <TemperatureField
                label="Chłodzony"
                placeholder="np. 4,5"
                value={chilled}
                onChange={setChilled}
                max={CHILLED_MAX}
                error={errorOf('chilled')}
              />
              <TemperatureField
                label="Mrożony"
                placeholder="np. −19"
                value={frozen}
                onChange={setFrozen}
                max={FROZEN_MAX}
                error={errorOf('frozen')}
              />
            </View>
          </Card>
        </View>

        <Card>
          <Title>Kategoria</Title>
          <Segmented options={DELIVERY_CATEGORIES} value={category} onChange={setCategory} />
          {category !== 'STANDARD' ? (
            <Muted style={{ lineHeight: 18 }}>Trafi do osobnej zakładki i nie pójdzie do wprowadzenia z faktury.</Muted>
          ) : null}
        </Card>
      </ScrollView>

      {/* Przy klawiaturze znika, żeby na małym telefonie było widać pole, które się wypełnia. */}
      {typing ? null : (
        <View
          style={[
            styles.bar,
            { backgroundColor: t.background, borderColor: t.border, paddingBottom: Math.max(bottomInset + 10, 14) },
          ]}
        >
          {scanning > 0 ? (
            <Muted>Czekam na odczyt dokumentu, to kilka sekund.</Muted>
          ) : problems.length > 0 && (started || tried) ? (
            <Text
              accessibilityLiveRegion="polite"
              style={{ color: tried ? t.danger : t.mutedText, fontSize: 13, fontWeight: tried ? '600' : '400' }}
            >
              Jeszcze potrzebne: {[...new Set(problems.map((item) => item.short))].join(', ')}
            </Text>
          ) : null}
          {/* Wyróżniony dopiero, gdy jest komplet; wcześniej najważniejsze jest zdjęcie. */}
          <Button
            title="Wyślij dostawę"
            variant={problems.length > 0 ? 'secondary' : 'primary'}
            onPress={() => void submit()}
            loading={sending}
            disabled={scanning > 0}
          />
        </View>
      )}
      <SnackHost bottom={bottomInset + 104} />
    </KeyboardScreen>
  )
}

function Title({ children }: { children: ReactNode }) {
  const t = useTheme()
  return <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>{children}</Text>
}

function TextLink({ title, onPress }: { title: string; onPress: () => void }) {
  const t = useTheme()
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      hitSlop={{ top: 6, bottom: 6 }}
      style={({ pressed }) => ({ alignSelf: 'flex-start', paddingVertical: 8, opacity: pressed ? 0.6 : 1 })}
    >
      <Text style={{ color: t.chartNow, fontSize: 14, fontWeight: '600' }}>{title}</Text>
    </Pressable>
  )
}

/**
 * Temperatura towaru z ostrzeżeniem, gdy jest ponad normę. Klawiatury liczbowe części telefonów nie mają minusa, więc
 * dodatnią wartość towaru mrożonego można zamienić na ujemną jednym dotknięciem.
 */
function TemperatureField({
  label,
  placeholder,
  value,
  onChange,
  max,
  error,
}: {
  label: string
  placeholder: string
  value: string
  onChange: (value: string) => void
  max: number
  error: string | null
}) {
  const t = useTheme()
  const parsed = temperature(value)
  // Norma jest nad polem, bo pod nim zasłania ją klawiatura.
  const norm = `do ${quantity(max)} °C`
  const flip = max < 0 && parsed != null && parsed > 0
  return (
    <View style={{ flex: 1, gap: 6 }}>
      <Field
        label={`${label}, ${norm}`}
        value={value}
        onChangeText={onChange}
        keyboardType={Platform.OS === 'ios' ? 'numbers-and-punctuation' : 'numeric'}
        placeholder={placeholder}
        error={error}
      />
      {error ? null : flip ? (
        <TextLink title={`Zmień na −${quantity(parsed)} °C`} onPress={() => onChange(`-${value.trim()}`)} />
      ) : parsed != null && parsed > max ? (
        <Text accessibilityLiveRegion="polite" style={{ color: t.danger, fontSize: 13, fontWeight: '600' }}>
          Za ciepły towar
        </Text>
      ) : null}
    </View>
  )
}

/** Zdjęcia jednego rodzaju: miniatury, a pod nimi aparat i obok, mniejsza, galeria. */
function PhotoSection({
  kind,
  photos,
  main,
  onAdd,
  onRotate,
  onRemove,
  children,
}: {
  kind: DeliveryPhotoKind
  photos: DeliveryPhoto[]
  /** Pierwszy krok formularza; tylko jego przycisk jest wyróżniony. */
  main: boolean
  onAdd: (source: 'camera' | 'library') => void
  onRotate: (uri: string) => void
  onRemove: (photo: DeliveryPhoto) => void
  children?: ReactNode
}) {
  const t = useTheme()
  const label = PHOTO_LABEL[kind]
  const primary = main && photos.length === 0
  return (
    <View style={{ gap: 10 }}>
      <Title>
        {label.title}
        {photos.length > 0 ? (
          <Text style={{ color: t.mutedText, fontWeight: '500' }}>
            {'  '}
            {photos.length}
          </Text>
        ) : null}
      </Title>
      {photos.length > 0 ? (
        <View style={styles.photos}>
          {photos.map((photo, index) => (
            <PhotoTile
              key={photo.uri}
              photo={photo}
              label={`${label.title} ${index + 1}`}
              onRotate={() => onRotate(photo.uri)}
              onRemove={() => onRemove(photo)}
            />
          ))}
        </View>
      ) : null}
      <View style={{ flexDirection: 'row', gap: 10 }}>
        <View style={{ flex: 1 }}>
          <Button
            title={photos.length > 0 ? label.next : label.first}
            variant={primary ? 'primary' : 'secondary'}
            icon={<CameraIcon color={primary ? t.primaryText : t.text} size={20} />}
            onPress={() => onAdd('camera')}
          />
        </View>
        <Pressable
          onPress={() => onAdd('library')}
          accessibilityRole="button"
          accessibilityLabel={`Wybierz z galerii: ${label.title}`}
          style={({ pressed }) => [styles.gallery, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
        >
          <ImageIcon color={t.text} size={22} />
        </Pressable>
      </View>
      {children}
    </View>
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
  inline: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  photos: { flexDirection: 'row', flexWrap: 'wrap', gap: 10 },
  gallery: { width: 56, minHeight: 50, borderRadius: 12, alignItems: 'center', justifyContent: 'center' },
  tile: { width: 98, gap: 8 },
  thumb: { width: 98, height: 98, borderRadius: 10, overflow: 'hidden' },
  thumbImage: { width: '100%', height: '100%' },
  tileActions: { flexDirection: 'row', gap: 8 },
  tileButton: { flex: 1, height: 44, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
  bar: { gap: 8, paddingHorizontal: 20, paddingTop: 10, borderTopWidth: StyleSheet.hairlineWidth },
})
