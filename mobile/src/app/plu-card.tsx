import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { useEffect, useState } from 'react'
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { KeyboardScreen } from '@/components/KeyboardScreen'
import { CheckIcon, ChevronRightIcon, TagIcon } from '@/components/icons'
import { Segmented } from '@/components/report-parts'
import { Badge, Button, Card, ErrorText, Field, Loading, Muted, type BadgeTone } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { pickImages } from '@/lib/chat-images'
import { dateTime } from '@/lib/format'
import {
  ACTIVE,
  PLU_LIMITS,
  type PluCardUpdate,
  STATUS_LABEL,
  TYPE_OPTIONS,
  usePluCard,
  usePluCardActions,
  usePluCards,
  useScaleArticles,
} from '@/lib/plu-cards'
import { useTheme } from '@/lib/theme'
import type { PluCard, PluCardArticle, PluCardStatus, PluProductType } from '@/lib/types'

const TONE: Record<PluCardStatus, BadgeTone> = {
  TO_CONFIRM: 'warn',
  WAITING: 'info',
  RUNNING: 'info',
  FAILED: 'danger',
  LABELS: 'info',
  DONE: 'ok',
  LABELS_FAILED: 'danger',
  CANCELLED: 'neutral',
}

/** Przerwa w pisaniu, po której wyszukiwarka kartoteki pyta serwer. */
const SEARCH_DELAY_MS = 350

const errorText = (e: unknown, fallback: string) => (e instanceof ApiError ? e.message : fallback)

/**
 * Karta PLU ze zdjęcia etykiety: AI odczytuje skład, producenta i przechowywanie i wskazuje artykuł wagowy z kartoteki.
 * Pewny odczyt od razu idzie na komputer sklepu (makro Karty PLU, potem etykiety i ceny na kasy); niepewny czeka na
 * wybór artykułu tutaj.
 */
export default function PluCardScreen() {
  const { me, store } = useAuth()
  const t = useTheme()
  const dockInset = useDockInset()
  const cards = usePluCards(store?.id)
  const { scan } = usePluCardActions(store?.id ?? '')
  const [selected, setSelected] = useState<string | null>(null)
  const [photos, setPhotos] = useState<Record<string, string>>({})
  const [error, setError] = useState<string | null>(null)

  const canEdit = !!me && (me.owner || me.permissions.DATA_ENTRY === 'EDIT')
  if (!store) return <Loading />

  const take = async (source: 'camera' | 'library') => {
    setError(null)
    const picked = await pickImages(source, 1)
    if (picked === null) {
      setError(source === 'camera' ? 'Brak zgody na aparat.' : 'Brak zgody na zdjęcia.')
      return
    }
    const photo = picked[0]
    if (!photo) return
    scan.mutate(photo, {
      onSuccess: (card) => {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
        setPhotos((current) => ({ ...current, [card.id]: photo.uri }))
        setSelected(card.id)
      },
      onError: (e) => setError(errorText(e, 'Nie udało się odczytać etykiety.')),
    })
  }

  if (selected) {
    return (
      <PluCardDetail
        key={selected}
        storeId={store.id}
        id={selected}
        photo={photos[selected] ?? null}
        canEdit={canEdit}
        onBack={() => setSelected(null)}
      />
    )
  }

  return (
    <ScrollView contentContainerStyle={{ padding: 20, gap: 20, paddingBottom: dockInset }}>
      <Card>
        <Text style={{ color: t.text, fontSize: 17, fontWeight: '700' }}>Zdjęcie etykiety</Text>
        <Muted style={{ lineHeight: 19 }}>
          Zrób zdjęcie etykiety sera, wędliny albo sałatki. AI odczyta skład, producenta i przechowywanie, znajdzie
          artykuł w kartotece, a komputer sklepu uzupełni Kartę PLU w Mercalys i wyśle etykiety oraz ceny na kasy.
        </Muted>
        {canEdit ? (
          scan.isPending ? (
            <View style={styles.reading}>
              <ActivityIndicator color={t.text} />
              <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>Czytam etykietę…</Text>
            </View>
          ) : (
            <View style={{ gap: 10, marginTop: 4 }}>
              <Button title="Zrób zdjęcie etykiety" onPress={() => void take('camera')} />
              <Button title="Wybierz z galerii" variant="secondary" onPress={() => void take('library')} />
            </View>
          )
        ) : (
          <Muted>Do zdjęć potrzebne jest uprawnienie do edycji Wprowadzania danych.</Muted>
        )}
        {error ? <ErrorText>{error}</ErrorText> : null}
      </Card>

      <View style={{ gap: 10 }}>
        <Text
          style={{
            color: t.mutedText,
            fontSize: 13,
            fontWeight: '600',
            paddingHorizontal: 4,
          }}
        >
          Ostatnie
        </Text>
        {cards.isPending ? <Loading /> : null}
        {cards.isError ? <ErrorText>Nie udało się wczytać kart PLU.</ErrorText> : null}
        {cards.data?.length === 0 ? <Muted style={{ paddingHorizontal: 4 }}>Jeszcze nic tu nie ma.</Muted> : null}
        {cards.data?.map((card) => (
          <Pressable
            key={card.id}
            onPress={() => setSelected(card.id)}
            accessibilityRole="button"
            style={({ pressed }) => [
              styles.row,
              {
                backgroundColor: t.card,
                borderColor: t.border,
                opacity: pressed ? 0.8 : 1,
              },
            ]}
          >
            <TagIcon color={t.chartNow} size={20} />
            <View style={{ flex: 1, gap: 3 }}>
              <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
                {card.article?.name ?? card.labelName ?? 'Bez nazwy'}
              </Text>
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8 }}>
                <Badge tone={TONE[card.status]}>{STATUS_LABEL[card.status]}</Badge>
                {card.pluCode ? (
                  <Text style={{ color: t.text, fontSize: 13, fontWeight: '700' }}>PLU {card.pluCode}</Text>
                ) : null}
                <Muted>{dateTime(card.createdAt)}</Muted>
              </View>
            </View>
            <ChevronRightIcon color={t.mutedText} size={18} />
          </Pressable>
        ))}
      </View>
    </ScrollView>
  )
}

function PluCardDetail({
  storeId,
  id,
  photo,
  canEdit,
  onBack,
}: {
  storeId: string
  id: string
  photo: string | null
  canEdit: boolean
  onBack: () => void
}) {
  const dockInset = useDockInset()
  const query = usePluCard(storeId, id)
  const { confirm, cancel, restore } = usePluCardActions(storeId)
  const [error, setError] = useState<string | null>(null)
  const [editing, setEditing] = useState(false)

  if (query.isPending) return <Loading />
  if (query.isError || !query.data)
    return (
      <View style={{ padding: 20, gap: 12 }}>
        <ErrorText>Nie udało się wczytać karty PLU.</ErrorText>
        <Button title="Wróć" variant="secondary" onPress={onBack} />
      </View>
    )
  const card = query.data
  // Karta zapisana z błędnym artykułem (AI się pomyliło mimo pewności): popraw i wyślij jeszcze raz.
  const finished = card.status === 'LABELS' || card.status === 'DONE' || card.status === 'LABELS_FAILED'
  const editable = canEdit && (card.status === 'TO_CONFIRM' || card.status === 'FAILED' || (editing && finished))
  const cancellable = canEdit && (card.status === 'TO_CONFIRM' || card.status === 'WAITING')

  const run = (action: typeof cancel, fallback: string) =>
    action.mutate(card.id, {
      onError: (e) => setError(errorText(e, fallback)),
    })

  return (
    <KeyboardScreen>
      <ScrollView
        contentContainerStyle={{
          padding: 20,
          gap: 16,
          paddingBottom: dockInset,
        }}
        keyboardShouldPersistTaps="handled"
      >
        {photo ? <Image source={{ uri: photo }} style={styles.photo} contentFit="cover" /> : null}
        <StatusCard card={card} />
        {error ? <ErrorText>{error}</ErrorText> : null}

        {editable ? (
          <ConfirmForm
            storeId={storeId}
            card={card}
            busy={confirm.isPending}
            onSubmit={(update) => {
              setError(null)
              confirm.mutate(
                { id: card.id, update },
                {
                  onSuccess: () => {
                    setEditing(false)
                    void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
                  },
                  onError: (e) => setError(errorText(e, 'Nie udało się wysłać karty PLU.')),
                },
              )
            }}
          />
        ) : (
          <Summary card={card} />
        )}
        {canEdit && finished && !editing ? (
          <Button title="Zły artykuł? Popraw kartę" variant="ghost" onPress={() => setEditing(true)} />
        ) : null}

        {cancellable ? (
          <Button
            title="Anuluj kartę"
            variant="ghost"
            loading={cancel.isPending}
            onPress={() => run(cancel, 'Nie udało się anulować.')}
          />
        ) : null}
        {canEdit && card.status === 'CANCELLED' ? (
          <Button
            title="Przywróć"
            variant="secondary"
            loading={restore.isPending}
            onPress={() => run(restore, 'Nie udało się przywrócić.')}
          />
        ) : null}
        <Button title="Nowe zdjęcie" variant="secondary" onPress={onBack} />
      </ScrollView>
    </KeyboardScreen>
  )
}

/** Gdzie jest karta: komputer, kolejka, wynik makra. */
function StatusCard({ card }: { card: PluCard }) {
  const t = useTheme()
  const macro = card.macro
  let hint: string | null = null
  if (card.status === 'TO_CONFIRM') {
    hint = card.barcodeMatch
      ? card.candidates.length > 1
        ? 'Kod z etykiety pasuje do kilku artykułów. Wybierz właściwy i wyślij do Mercalys.'
        : 'Artykuł znaleziony po kodzie z etykiety. Sprawdź teksty, potem wyślij do Mercalys.'
      : card.candidates.length
        ? 'Kod z etykiety nic nie znalazł, to propozycje AI. Sprawdź artykuł i teksty, potem wyślij do Mercalys.'
        : 'Nie znalazłem tego produktu w kartotece. Wyszukaj artykuł niżej albo zrób zdjęcie jeszcze raz.'
  } else if (card.status === 'WAITING') {
    hint =
      macro?.waitReason ?? (macro?.queuePosition ? `W kolejce: ${macro.queuePosition}.` : 'Czeka na wolny komputer.')
  } else if (card.status === 'RUNNING') {
    hint = macro?.computer ? `Komputer: ${macro.computer}.` : null
  } else if (card.status === 'FAILED') {
    hint = macro?.message?.trim() || 'Makro zatrzymało się. Popraw dane i wyślij jeszcze raz.'
  } else if (card.status === 'LABELS') {
    hint = 'Karta PLU zapisana. Teraz oczekujące etykiety i wysłanie cen na kasy.'
  } else if (card.status === 'DONE') {
    hint = 'Karta PLU zapisana, etykiety wydrukowane, ceny wysłane na kasy.'
  } else if (card.status === 'LABELS_FAILED') {
    hint = card.labels?.message?.trim() || 'Karta PLU zapisana, ale etykiety albo kasy nie przeszły.'
  }
  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8 }}>
        <Badge tone={TONE[card.status]}>{STATUS_LABEL[card.status]}</Badge>
        {ACTIVE.has(card.status) ? <ActivityIndicator size="small" color={t.mutedText} /> : null}
        {card.status === 'DONE' ? <CheckIcon color={t.okText} size={18} /> : null}
      </View>
      {card.labelName ? <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>{card.labelName}</Text> : null}
      {card.pluCode ? (
        <View style={[styles.plu, { backgroundColor: t.background, borderColor: t.border }]}>
          <Muted>Kod PLU</Muted>
          <Text selectable style={[styles.pluCode, { color: t.text }]}>
            {card.pluCode}
          </Text>
        </View>
      ) : null}
      {hint ? <Muted style={{ lineHeight: 19 }}>{hint}</Muted> : null}
      {card.barcodes.length ? (
        <Muted>
          {card.barcodes.length > 1 ? 'Kody z etykiety' : 'Kod z etykiety'}: {card.barcodes.join(', ')}
        </Muted>
      ) : null}
    </Card>
  )
}

function Summary({ card }: { card: PluCard }) {
  const t = useTheme()
  const type = TYPE_OPTIONS.find((option) => option.value === card.productType)?.label ?? ''
  const line = (label: string, value: string | null) =>
    value ? (
      <View style={{ gap: 2 }}>
        <Muted>{label}</Muted>
        <Text style={{ color: t.text, fontSize: 15, lineHeight: 20 }}>{value}</Text>
      </View>
    ) : null
  return (
    <Card>
      {line('Artykuł', card.article ? `${card.article.name} · ${card.article.ean}` : null)}
      {line('Rodzaj', type)}
      {card.productType === 'OTHER' && card.shelfLifeDays ? line('Termin spożycia', `${card.shelfLifeDays} dni`) : null}
      {line('Zestaw (skład)', card.composition)}
      {line('Producent', card.producer)}
      {line('Przechowywanie', card.storage)}
    </Card>
  )
}

function ConfirmForm({
  storeId,
  card,
  busy,
  onSubmit,
}: {
  storeId: string
  card: PluCard
  busy: boolean
  onSubmit: (update: PluCardUpdate) => void
}) {
  const t = useTheme()
  const [productId, setProductId] = useState(card.article?.id ?? card.candidates[0]?.id ?? null)
  const [productType, setProductType] = useState<PluProductType>(card.productType)
  // Przy „Inne” termin wpisuje się ręcznie; pusty zostawia termin w Mercalys bez zmian.
  const [otherDays, setOtherDays] = useState(
    card.productType === 'OTHER' && card.shelfLifeDays ? String(card.shelfLifeDays) : '',
  )
  const days = otherDays ? Number(otherDays) : null
  const daysInvalid = productType === 'OTHER' && days !== null && (days < 1 || days > 999)
  const [composition, setComposition] = useState(card.composition ?? '')
  const [producer, setProducer] = useState(card.producer ?? '')
  const [storage, setStorage] = useState(card.storage ?? '')
  // Żadna propozycja AI nie pasuje: artykuł z wyszukiwarki dochodzi do listy wyboru.
  // Wyniki pojawiają się w trakcie pisania (po krótkiej przerwie), Enter szuka od razu.
  const [searchText, setSearchText] = useState('')
  const [search, setSearch] = useState('')
  const [picked, setPicked] = useState<PluCardArticle | null>(null)
  useEffect(() => {
    const text = searchText.trim().length >= 2 ? searchText.trim() : ''
    if (text === search) return
    const timer = setTimeout(() => setSearch(text), text ? SEARCH_DELAY_MS : 0)
    return () => clearTimeout(timer)
  }, [searchText, search])
  // Producent z pola (z etykiety albo wpisany): artykuły tej marki są na górze wyników.
  const found = useScaleArticles(storeId, search, producer.trim())

  const choices: PluCardArticle[] = []
  for (const item of [card.article, ...card.candidates, picked]) {
    if (item && !choices.some((choice) => choice.id === item.id)) choices.push(item)
  }

  const counter = (value: string, limit: number) => (
    <Muted style={value.length > limit ? { color: t.warnText } : undefined}>
      {value.length > limit ? `${value.length}/${limit} · reszta zostanie ucięta` : `${value.length}/${limit}`}
    </Muted>
  )

  return (
    <View style={{ gap: 16 }}>
      <View style={{ gap: 8 }}>
        <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600' }}>Artykuł z kartoteki</Text>
        {choices.map((candidate) => {
          const chosen = candidate.id === productId
          return (
            <Pressable
              key={candidate.id}
              onPress={() => setProductId(candidate.id)}
              accessibilityRole="radio"
              accessibilityState={{ selected: chosen }}
              style={[
                styles.row,
                {
                  backgroundColor: t.card,
                  borderColor: chosen ? t.text : t.border,
                  borderWidth: chosen ? 2 : 1,
                },
              ]}
            >
              <View style={{ flex: 1, gap: 2 }}>
                <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{candidate.name}</Text>
                <Muted>
                  {candidate.ean}
                  {candidate.brand ? ` · ${candidate.brand}` : ''}
                </Muted>
              </View>
              {chosen ? <CheckIcon color={t.text} size={20} /> : null}
            </Pressable>
          )
        })}
        <Field
          label="Żadna nie pasuje? Szukaj w kartotece"
          value={searchText}
          onChangeText={setSearchText}
          onSubmitEditing={() => setSearch(searchText.trim())}
          returnKeyType="search"
          autoCapitalize="characters"
          autoCorrect={false}
          placeholder="Nazwa, kod z etykiety albo ITM8"
        />
        {found.isFetching ? <ActivityIndicator color={t.mutedText} /> : null}
        {found.isError ? <ErrorText>Nie udało się wyszukać.</ErrorText> : null}
        {search && !found.isFetching && found.data?.length === 0 ? (
          <Muted>Brak artykułu wagowego (kod 24) dla „{search}”.</Muted>
        ) : null}
        {found.data?.map((item) => (
          <Pressable
            key={item.id}
            onPress={() => {
              setPicked(item)
              setProductId(item.id)
              setSearch('')
              setSearchText('')
            }}
            accessibilityRole="button"
            style={({ pressed }) => [
              styles.row,
              { backgroundColor: t.background, borderColor: t.border, opacity: pressed ? 0.8 : 1 },
            ]}
          >
            <View style={{ flex: 1, gap: 2 }}>
              <Text style={{ color: t.text, fontSize: 15 }}>{item.name}</Text>
              <Muted>
                {item.ean}
                {item.brand ? ` · ${item.brand}` : ''}
              </Muted>
            </View>
          </Pressable>
        ))}
      </View>

      <View style={{ gap: 8 }}>
        <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '600' }}>Rodzaj (termin spożycia)</Text>
        <Segmented options={TYPE_OPTIONS} value={productType} onChange={setProductType} />
        {productType === 'OTHER' ? (
          <>
            <Field
              label="Termin spożycia (dni)"
              value={otherDays}
              onChangeText={(text) => setOtherDays(text.replace(/\D/g, '').slice(0, 3))}
              keyboardType="number-pad"
              placeholder="Puste = bez zmian w Mercalys"
              maxLength={3}
            />
            {daysInvalid ? <ErrorText>Termin to od 1 do 999 dni.</ErrorText> : null}
          </>
        ) : null}
      </View>

      <View style={{ gap: 4 }}>
        <Field label="Zestaw (skład)" value={composition} onChangeText={setComposition} multiline />
        {counter(composition, PLU_LIMITS.composition)}
      </View>
      <View style={{ gap: 4 }}>
        <Field label="Producent" value={producer} onChangeText={setProducer} multiline />
        {counter(producer, PLU_LIMITS.producer)}
      </View>
      <View style={{ gap: 4 }}>
        <Field label="Przechowywanie" value={storage} onChangeText={setStorage} multiline />
        {counter(storage, PLU_LIMITS.storage)}
      </View>
      <Muted style={{ lineHeight: 18 }}>
        Polskie litery i entery zostaną zamienione (waga ich nie drukuje), pusty tekst zostawia pole w Mercalys bez
        zmian.
      </Muted>

      <Button
        title="Wpisz w Mercalys"
        loading={busy}
        disabled={productId === null || daysInvalid}
        onPress={() =>
          productId
            ? onSubmit({
                productId,
                composition,
                producer,
                storage,
                productType,
                shelfLifeDays: productType === 'OTHER' ? days : null,
              })
            : undefined
        }
      />
    </View>
  )
}

const styles = StyleSheet.create({
  reading: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingVertical: 14,
  },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 56,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 10,
  },
  photo: { width: '100%', height: 200, borderRadius: 14 },
  plu: {
    flexDirection: 'row',
    alignItems: 'baseline',
    justifyContent: 'space-between',
    borderRadius: 12,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 10,
  },
  pluCode: { fontSize: 28, fontWeight: '800', fontVariant: ['tabular-nums'], letterSpacing: 0.5 },
})
