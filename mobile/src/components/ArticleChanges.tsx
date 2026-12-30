import { useState, type ReactNode } from 'react'
import { ScrollView, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { FullSheet } from '@/components/FullSheet'
import { showError, showSnack } from '@/components/Snackbar'
import { Badge, Button, Card, ErrorText, Field, Muted, SectionTitle } from '@/components/ui'
import { ApiError } from '@/lib/api'
import {
  orderWorking,
  useChangePluCard,
  useChangePrice,
  useLiveOrders,
  useOrderStep,
  usePluCardArticle,
  usePriceChangeArticle,
  type OrderTool,
  type PluCardArticle,
  type PluCardFieldName,
  type PriceChangeArticle,
  type SentPluText,
} from '@/lib/article-changes'
import { date, marginPercent, money, percent } from '@/lib/format'
import { parsePrice } from '@/lib/meat'
import { useTheme } from '@/lib/theme'

/** Jak długo po zleceniu karta artykułu pokazuje jego wynik. */
const SHOWN_MS = 24 * 60 * 60 * 1000
const MAX_PRICE = 99_999.99

type Sheet = 'price' | 'plu'

/**
 * „Zmień cenę” i „Zmień Kartę PLU” na karcie artykułu ze stanem ostatnich zleceń. Dla osób z edycją Wprowadzania
 * danych; cenę zmienia Kierownik i wyżej. Starszy serwer nie zna tych zapytań, wtedy karty nie ma.
 */
export function ArticleChanges({ storeId, itm8, plu }: { storeId: string; itm8: string; plu: string | null }) {
  const price = usePriceChangeArticle(storeId, itm8)
  const pluCard = usePluCardArticle(storeId, itm8, !!plu)
  const [sheet, setSheet] = useState<Sheet | null>(null)
  useLiveOrders(storeId)

  const prices = price.data?.allowed ? price.data : null
  const card = pluCard.data ?? null
  const canChangePlu = !!card?.pluCode && !!card.scaleEan
  if (!prices && !card) return null
  const priceOrder = prices?.order ?? null
  const pluOrder = card?.order ?? null
  const close = () => setSheet(null)

  return (
    <Card>
      <SectionTitle>Zmiany w Mercalys</SectionTitle>
      {prices ? (
        <View style={styles.block}>
          <Button
            title="Zmień cenę"
            variant="ghost"
            disabled={orderWorking(priceOrder?.request.status)}
            onPress={() => setSheet('price')}
          />
          {priceOrder ? (
            <OrderState
              storeId={storeId}
              tool="promotion-requests"
              order={priceOrder.request}
              createdAt={priceOrder.createdAt}
              label={priceLabel(priceOrder)}
              note={priceOrder.request.note}
              actions={priceOrder.request.itemCount === 1}
            />
          ) : null}
        </View>
      ) : null}
      {card ? (
        <View style={styles.block}>
          {canChangePlu ? (
            <Button
              title={`Zmień Kartę PLU ${card.pluCode}`}
              variant="ghost"
              disabled={orderWorking(pluOrder?.status)}
              onPress={() => setSheet('plu')}
            />
          ) : null}
          {pluOrder ? (
            <OrderState
              storeId={storeId}
              tool="plu-codes"
              order={pluOrder}
              createdAt={pluOrder.createdAt}
              label={pluOrder.removePlu ? 'Usunięcie PLU' : pluOrder.textsOnly ? 'Karta PLU' : 'Kod PLU'}
              actions
            />
          ) : null}
        </View>
      ) : null}

      {prices ? (
        <FullSheet visible={sheet === 'price'} title="Zmień cenę" onClose={close}>
          <PriceForm storeId={storeId} article={prices} onDone={close} />
        </FullSheet>
      ) : null}
      {card && canChangePlu ? (
        <FullSheet visible={sheet === 'plu'} title={`Karta PLU ${card.pluCode}`} onClose={close}>
          <PluForm storeId={storeId} article={card} onDone={close} />
        </FullSheet>
      ) : null}
    </Card>
  )
}

function priceLabel({ price, newPurchasePrice }: NonNullable<PriceChangeArticle['order']>) {
  return [
    price != null ? `Cena ${money(price)}` : null,
    newPurchasePrice != null ? `${price != null ? 'zakup' : 'Zakup'} ${money(newPurchasePrice)} netto` : null,
  ]
    .filter(Boolean)
    .join(', ')
}

function OrderState({
  storeId,
  tool,
  order,
  createdAt,
  label,
  note,
  actions,
}: {
  storeId: string
  tool: OrderTool
  order: {
    id: string
    status: string
    failure: string | null
    queuePosition: number | null
    computer?: string | null
  }
  createdAt: string
  label: string
  note?: string | null
  /** Zlecenie jest tylko tego artykułu, więc można je ponowić albo anulować stąd. */
  actions: boolean
}) {
  const t = useTheme()
  const { mutate, isPending } = useOrderStep(storeId, tool, order.id)
  // Chwila otwarcia karty: wynik starszy niż doba już się nie pokazuje.
  const [openedAt] = useState(() => Date.now())
  const waiting = order.status === 'WAITING' || order.status === 'LINKING'
  const working = waiting || order.status === 'RUNNING'
  const failed = order.status === 'FAILED'
  if (order.status === 'CANCELLED' || (!working && openedAt - Date.parse(createdAt) > SHOWN_MS)) return null

  const cancel = () =>
    mutate('cancel', {
      onSuccess: () =>
        showSnack('Anulowano zmianę', {
          detail: label,
          action: {
            label: 'Przywróć',
            run: () => mutate('restore', { onError: showError('Nie udało się przywrócić zmiany') }),
          },
        }),
      onError: showError('Nie udało się anulować zmiany'),
    })

  return (
    <View style={styles.block} accessibilityLiveRegion="polite">
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{label}</Text>
      <View style={styles.badge}>
        <Badge tone={failed ? 'danger' : working ? 'info' : 'ok'}>
          {waiting
            ? `Czeka na komputer sklepu${order.queuePosition ? ` (${order.queuePosition}. w kolejce)` : ''}`
            : working
              ? `Zmienia ${order.computer ?? 'komputer sklepu'}`
              : failed
                ? 'Nie zmieniono'
                : 'Gotowe w Mercalys'}
        </Badge>
      </View>
      {failed && order.failure ? <ErrorText>{order.failure}</ErrorText> : null}
      {note ? <Muted>{note}</Muted> : null}
      {actions && (waiting || failed) ? (
        <View style={styles.actions}>
          {failed ? (
            <View style={styles.action}>
              <Button
                title="Ponów"
                loading={isPending}
                onPress={() => mutate('retry', { onError: showError('Nie udało się ponowić zmiany') })}
              />
            </View>
          ) : null}
          <View style={styles.action}>
            <Button title="Anuluj" variant="ghost" disabled={isPending} onPress={cancel} />
          </View>
        </View>
      ) : null}
    </View>
  )
}

/** Cena z pola: `undefined` = błędna, `null` = puste, czyli bez zmiany. */
function priceOf(text: string) {
  if (text.trim() === '') return null
  const value = parsePrice(text)
  return value === null || value > MAX_PRICE || Math.abs(value * 100 - Math.round(value * 100)) > 1e-6
    ? undefined
    : value
}

function FormScreen({ children }: { children: ReactNode }) {
  const insets = useSafeAreaInsets()
  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: insets.bottom + 24 }}
      keyboardShouldPersistTaps="handled"
    >
      {children}
    </ScrollView>
  )
}

function Warning({ children }: { children: string }) {
  const t = useTheme()
  return (
    <View style={[styles.warning, { backgroundColor: t.warnBg }]}>
      <Text style={{ color: t.warnText, fontSize: 14, lineHeight: 19 }}>{children}</Text>
    </View>
  )
}

const messageOf = (error: Error, fallback: string) => (error instanceof ApiError ? error.message : fallback)

function PriceForm({ storeId, article, onDone }: { storeId: string; article: PriceChangeArticle; onDone: () => void }) {
  const change = useChangePrice(storeId, article.itm8)
  const [saleText, setSaleText] = useState('')
  const [purchaseText, setPurchaseText] = useState('')
  const { salePrice, lastPurchasePrice, vatPercent, requiredMargin } = article

  const sale = priceOf(saleText)
  const purchase = priceOf(purchaseText)
  const same = sale != null && sale === salePrice
  const ready = sale !== undefined && purchase !== undefined && (purchase != null || (sale != null && !same))
  const marginNow = marginPercent(salePrice, lastPurchasePrice, vatPercent)
  const margin = marginPercent(sale ?? salePrice, purchase ?? lastPurchasePrice, vatPercent)
  const low = margin != null && (margin < 0 || (requiredMargin != null && margin < requiredMargin))
  const doubtful = ready && (low || margin == null)

  const submit = () => {
    if (!ready) return
    change.mutate(
      { price: same ? null : sale, newPurchasePrice: purchase, confirmed: doubtful },
      {
        onSuccess: () => {
          onDone()
          showSnack('Zmiana ceny zlecona na komputer sklepu')
        },
      },
    )
  }

  return (
    <FormScreen>
      <View style={styles.block}>
        <Field
          label="Nowa cena sprzedaży brutto"
          keyboardType="decimal-pad"
          autoFocus
          value={saleText}
          onChangeText={setSaleText}
          error={sale === undefined ? 'Wpisz cenę, np. 2,49' : null}
        />
        <Muted>{same ? 'Tyle kosztuje teraz' : `Teraz ${money(salePrice)}, puste = bez zmiany`}</Muted>
      </View>
      <View style={styles.block}>
        <Field
          label="Nowa cena zakupu netto"
          keyboardType="decimal-pad"
          value={purchaseText}
          onChangeText={setPurchaseText}
          error={purchase === undefined ? 'Wpisz cenę, np. 1,99' : null}
        />
        <Muted>
          {lastPurchasePrice != null
            ? `${article.lastPurchaseDate ? `Dostawa ${date(article.lastPurchaseDate)}` : 'W kartotece'}: ${money(lastPurchasePrice)}, puste = bez zmiany`
            : 'Puste = bez zmiany'}
        </Muted>
      </View>
      <Muted style={{ fontSize: 15 }}>
        Marża teraz {percent(marginNow)}
        {ready ? `, po zmianie ${percent(margin)}` : ''}
        {requiredMargin != null ? `, wymagana ${percent(requiredMargin)}` : ''}
      </Muted>
      {doubtful ? (
        <Warning>
          {margin == null
            ? 'Nie znamy ceny zakupu, ceny sprzedaży albo stawki VAT, więc marży nie da się policzyć.'
            : margin < 0
              ? 'Przy tych cenach sprzedajesz ze stratą.'
              : 'Marża jest niższa od wymaganej.'}
        </Warning>
      ) : null}
      {change.isError ? <ErrorText>{messageOf(change.error, 'Nie udało się zlecić zmiany ceny')}</ErrorText> : null}
      <Button
        title={doubtful ? 'Tak, na pewno zmień' : 'Zmień cenę'}
        loading={change.isPending}
        disabled={!ready}
        onPress={submit}
      />
      <Muted style={styles.note}>
        Nowa cena obowiązuje od dziś, bez daty końca. Komputer sklepu zmieni ją w Mercalys, wydrukuje oczekujące
        etykiety i wyśle ceny na kasy. Ceny zakupu zablokowanej w Mercalys nie zmieni.
      </Muted>
    </FormScreen>
  )
}

const PLU_FIELDS: { name: PluCardFieldName; label: string; max?: number }[] = [
  { name: 'COMPOSITION', label: 'Skład', max: 500 },
  { name: 'PRODUCER', label: 'Producent', max: 100 },
  { name: 'STORAGE', label: 'Przechowywanie', max: 100 },
  { name: 'SHELF_LIFE', label: 'Termin przydatności (dni)' },
]

function PluForm({ storeId, article, onDone }: { storeId: string; article: PluCardArticle; onDone: () => void }) {
  const change = useChangePluCard(storeId, article.itm8)
  const [texts, setTexts] = useState<Record<PluCardFieldName, string>>({
    COMPOSITION: '',
    PRODUCER: '',
    STORAGE: '',
    SHELF_LIFE: '',
  })
  const [clear, setClear] = useState<PluCardFieldName[]>([])
  const sent: Record<PluCardFieldName, SentPluText | null> = {
    COMPOSITION: article.composition,
    PRODUCER: article.producer,
    STORAGE: article.storage,
    SHELF_LIFE: article.shelfLifeDays,
  }
  const days = texts.SHELF_LIFE.trim()
  const daysWrong = days !== '' && !/^[1-9]\d{0,2}$/.test(days)
  const ready = !daysWrong && (clear.length > 0 || Object.values(texts).some((text) => text.trim() !== ''))

  const setText = (name: PluCardFieldName, text: string) => setTexts((current) => ({ ...current, [name]: text }))
  const setCleared = (name: PluCardFieldName, cleared: boolean) => {
    setClear((current) => (cleared ? [...current, name] : current.filter((other) => other !== name)))
    if (cleared) setText(name, '')
  }

  const submit = () => {
    if (!ready) return
    change.mutate(
      {
        composition: texts.COMPOSITION.trim() || null,
        producer: texts.PRODUCER.trim() || null,
        storage: texts.STORAGE.trim() || null,
        shelfLifeDays: days ? Number(days) : null,
        clear,
      },
      {
        onSuccess: () => {
          onDone()
          showSnack('Zmiana Karty PLU zlecona na komputer sklepu')
        },
      },
    )
  }

  return (
    <FormScreen>
      {PLU_FIELDS.map(({ name, label, max }) => {
        const last = sent[name]
        const length = texts[name].trim().length
        if (clear.includes(name)) {
          return (
            <View key={name} style={styles.block}>
              <Warning>{`${label}: zostanie wyczyszczone w Mercalys`}</Warning>
              <Button title="Cofnij czyszczenie" variant="ghost" onPress={() => setCleared(name, false)} />
            </View>
          )
        }
        return (
          <View key={name} style={styles.block}>
            <Field
              label={label}
              value={texts[name]}
              onChangeText={(text) => setText(name, text)}
              multiline={name === 'COMPOSITION'}
              keyboardType={name === 'SHELF_LIFE' ? 'number-pad' : 'default'}
              error={
                name === 'SHELF_LIFE' && daysWrong
                  ? 'Wpisz liczbę dni od 1 do 999'
                  : max && length > max
                    ? `Waga przyjmie ${max} znaków, reszta zostanie ucięta`
                    : null
              }
            />
            <Muted>
              {last
                ? `Ostatnio z programu, ${date(last.sentAt)}: ${last.value}`
                : 'Z programu nikt tego jeszcze nie wpisywał, tekst może być w Mercalys.'}
            </Muted>
            <View style={styles.actions}>
              {last ? (
                <View style={styles.action}>
                  <Button title="Wstaw" variant="ghost" onPress={() => setText(name, last.value)} />
                </View>
              ) : null}
              <View style={styles.action}>
                <Button title="Wyczyść" variant="ghost" onPress={() => setCleared(name, true)} />
              </View>
            </View>
          </View>
        )
      })}
      {change.isError ? (
        <ErrorText>{messageOf(change.error, 'Nie udało się zlecić zmiany Karty PLU')}</ErrorText>
      ) : null}
      <Button title="Zmień Kartę PLU" loading={change.isPending} disabled={!ready} onPress={submit} />
      <Muted style={styles.note}>
        Puste pole zostaje w Mercalys bez zmian. Waga nie drukuje polskich liter, więc program zamieni je na zwykłe.
        Komputer sklepu zmieni Kartę PLU, wydrukuje oczekujące etykiety i wyśle ceny na kasy.
      </Muted>
    </FormScreen>
  )
}

const styles = StyleSheet.create({
  block: { gap: 8 },
  badge: { alignItems: 'flex-start' },
  actions: { flexDirection: 'row', gap: 8 },
  action: { flex: 1 },
  warning: { borderRadius: 10, paddingHorizontal: 12, paddingVertical: 10 },
  note: { lineHeight: 18 },
})
