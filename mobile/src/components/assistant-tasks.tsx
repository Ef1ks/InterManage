import { StyleSheet, Text, View } from 'react-native'

import {
  ArticleName,
  Failure,
  QuestionCard,
  Rows,
  Status,
  TaskActions,
  useProposals,
  waitingLabel,
  Warning,
} from '@/components/assistant-parts'
import { Button, Card, Muted, type BadgeTone } from '@/components/ui'
import {
  blocksSale,
  byRequest,
  deletionWorking,
  isPriceChange,
  taskApi,
  taskWorking,
  type DeleteProposal,
  type DeletionDraft,
  type DeletionRequest,
  type PromoProposal,
  type PromotionDraft,
  type PromotionRequest,
  type SaleFixDraft,
  type SaleFixProposal,
  type SaleFixRequest,
} from '@/lib/assistant-tasks'
import { date, money, percent, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/** „3 ceny”, „5 cen”. */
function counted(count: number, one: string, few: string, many: string) {
  const tens = count % 100
  const ones = count % 10
  const word = count === 1 ? one : ones >= 2 && ones <= 4 && (tens < 12 || tens > 14) ? few : many
  return `${count} ${word}`
}

const capital = (text: string) => text.charAt(0).toUpperCase() + text.slice(1)

// ---------------------------------------------------------------- Promocje i ceny

/** „założyć promocję”, „zmienić 3 ceny”, „założyć 2 promocje i zmienić cenę”. */
function promoQuestion(proposals: PromoProposal[]) {
  const changes = proposals.filter(({ promotion }) => isPriceChange(promotion)).length
  const promos = proposals.length - changes
  return [
    promos > 0 ? `założyć ${promos > 1 ? counted(promos, 'promocję', 'promocje', 'promocji') : 'promocję'}` : null,
    changes > 0 ? `zmienić ${changes > 1 ? counted(changes, 'cenę', 'ceny', 'cen') : 'cenę'}` : null,
  ]
    .filter(Boolean)
    .join(' i ')
}

function promoWarning({
  warning,
  marginPercent,
  requiredMargin,
  lastPurchasePrice,
  newPurchasePrice,
  dateTo,
}: PromotionDraft) {
  switch (warning) {
    case 'LOW_MARGIN':
      return [
        `${(marginPercent ?? 0) < 0 ? 'Sprzedaż ze stratą: marża' : 'Marża tylko'} ${percent(marginPercent)}`,
        requiredMargin != null ? `, wymagana ${percent(requiredMargin)}` : '',
        ` (${newPurchasePrice != null ? 'nowy' : 'ostatni'} zakup ${money(newPurchasePrice ?? lastPurchasePrice)} netto)`,
      ].join('')
    case 'UNKNOWN_MARGIN':
      return newPurchasePrice != null
        ? 'Nie znamy ceny sprzedaży albo stawki VAT, marży nie da się policzyć'
        : 'Nie znamy ceny zakupu albo stawki VAT, marży nie da się policzyć'
    case 'NOT_CHEAPER':
      return dateTo == null ? null : 'Cena nie jest niższa od zwykłej'
    default:
      return null
  }
}

function PromoRow({ promotion }: { promotion: PromotionDraft }) {
  const t = useTheme()
  const warning = promoWarning(promotion)
  const { dateFrom, dateTo, price, newPurchasePrice, regularPrice, lastPurchasePrice, marginPercent } = promotion
  const unchanged = price == null ? 'Cena sprzedaży bez zmian' : 'Nowa cena od dziś'
  return (
    <>
      <ArticleName article={promotion} />
      {newPurchasePrice != null ? (
        <View style={styles.price}>
          <Muted>Zakup netto</Muted>
          <Text style={[styles.newPrice, { color: t.text }]}>{money(newPurchasePrice)}</Text>
          {lastPurchasePrice != null ? (
            <Text style={[styles.oldPrice, { color: t.mutedText }]}>{money(lastPurchasePrice)}</Text>
          ) : null}
        </View>
      ) : null}
      {price != null ? (
        <View style={styles.price}>
          {newPurchasePrice != null ? <Muted>Sprzedaż</Muted> : null}
          <Text style={[styles.newPrice, { color: t.text }]}>{money(price)}</Text>
          {regularPrice != null ? (
            <Text style={[styles.oldPrice, { color: t.mutedText }]}>{money(regularPrice)}</Text>
          ) : null}
        </View>
      ) : null}
      <Muted style={styles.numbers}>
        {dateTo == null ? unchanged : `${dateFrom ? `${date(dateFrom)} – ` : 'Od dziś do '}${date(dateTo)}`}
        {marginPercent != null && !warning ? ` · marża ${percent(marginPercent)}` : ''}
      </Muted>
      {warning ? <Warning>{warning}</Warning> : null}
    </>
  )
}

/** Artykuły z ostrzeżeniem (za niska marża) zmieniają pytanie w „na pewno?”. */
export function PromoQuestion({ messageId, proposals }: { messageId: string; proposals: PromoProposal[] }) {
  const { storeId, canEdit, busy, run } = useProposals()
  const doubtful = proposals.filter(({ promotion }) => promotion.warning)
  const safe = proposals.filter(({ promotion }) => !promotion.warning)
  const lowMargin = doubtful.some(({ promotion }) => promotion.warning === 'LOW_MARGIN')
  const onlyPrices = proposals.every(({ promotion }) => isPriceChange(promotion))
  const purchases = proposals.some(({ promotion }) => promotion.newPurchasePrice != null)
  const sales = proposals.some(({ promotion }) => isPriceChange(promotion) && promotion.price != null)
  const question = promoQuestion(proposals)
  const key = `promocje:${proposals[0].id}`
  const safeKey = `${key}:pewne`
  return (
    <QuestionCard
      messageId={messageId}
      kind="PROMOTIONS"
      title={
        doubtful.length > 0
          ? `${lowMargin ? 'Marża wychodzi za niska' : 'Sprawdź cenę'}. Na pewno ${question}?`
          : `${capital(question)}?`
      }
      confirm={
        canEdit
          ? {
              id: key,
              title:
                doubtful.length > 0
                  ? 'Tak, na pewno'
                  : onlyPrices
                    ? 'Tak, zmień'
                    : proposals.length > 1
                      ? 'Tak, załóż wszystkie'
                      : 'Tak, załóż',
              onPress: () => run(key, () => taskApi.createPromotions(storeId, proposals, doubtful.length > 0)),
            }
          : null
      }
      extra={
        canEdit && doubtful.length > 0 && safe.length > 0 ? (
          <Button
            title={`Tylko bez ostrzeżeń (${safe.length})`}
            variant="secondary"
            loading={busy === safeKey}
            disabled={busy !== null && busy !== safeKey}
            onPress={() => run(safeKey, () => taskApi.createPromotions(storeId, safe, false))}
          />
        ) : null
      }
      note={
        !canEdit
          ? `${onlyPrices ? 'Ceny zmienia' : 'Promocje zakłada'} Kierownik z edycją Wprowadzania danych.`
          : onlyPrices
            ? `Komputer sklepu ${[
                purchases ? 'zmieni cenę zakupu na karcie (zablokowanej nie ruszy)' : null,
                sales ? 'wpisze nowe ceny od dziś, bez promocji' : null,
              ]
                .filter(Boolean)
                .join(', ')}, wydrukuje oczekujące etykiety, a na końcu wyśle ceny na kasy.`
            : `Komputer sklepu założy promocje w Mercalys, zapisze cenówki, a potem wydrukuje oczekujące etykiety i wyśle ceny na kasy.${sales ? ' Nowe ceny wpisze od dziś.' : ''}${purchases ? ' Cenę zakupu zmieni na karcie, a zablokowanej nie ruszy.' : ''}`
      }
    >
      {/* Wątpliwe na górze: o nie pytamy. */}
      <Rows>
        {[...doubtful, ...safe].map(({ id, promotion }) => (
          <PromoRow key={id} promotion={promotion} />
        ))}
      </Rows>
    </QuestionCard>
  )
}

function promoStatus(
  { status, queuePosition, note }: PromotionRequest,
  prices: boolean,
): { tone: BadgeTone; label: string } {
  switch (status) {
    case 'DONE':
      if (note) return { tone: 'warn', label: 'Nie zmieniono wszystkich cen' }
      return { tone: 'ok', label: prices ? 'Ceny zmienione w Mercalys' : 'Założone w Mercalys' }
    case 'FAILED':
      return { tone: 'danger', label: prices ? 'Nie zmieniono wszystkich cen' : 'Nie założono wszystkiego' }
    case 'CANCELLED':
      return { tone: 'neutral', label: 'Anulowane' }
    case 'RUNNING':
      return { tone: 'info', label: prices ? 'Komputer sklepu zmienia ceny' : 'Komputer sklepu zakłada promocje' }
    default:
      return { tone: 'warn', label: waitingLabel(queuePosition) }
  }
}

/** Zatwierdzone promocje i zmiany cen: kafelek na zlecenie, ze stanem. */
export function PromoTiles({ proposals }: { proposals: PromoProposal[] }) {
  const { canEdit } = useProposals()
  return byRequest<PromotionRequest, PromoProposal>(proposals).map(({ request, proposals: own }) => {
    const { tone, label } = promoStatus(
      request,
      own.every(({ promotion }) => isPriceChange(promotion)),
    )
    return (
      <Card key={request.id}>
        <Status tone={tone} working={taskWorking(request)}>
          {label}
        </Status>
        {request.status === 'FAILED' && request.failure ? <Failure>{request.failure}</Failure> : null}
        {canEdit ? (
          <TaskActions
            tool="promotion-requests"
            request={request}
            retryTitle={request.resumable ? 'Dokończ' : 'Ponów'}
            cancelled="Anulowano zlecenie"
          />
        ) : null}
        {request.status === 'DONE' && request.note ? <Warning>{request.note}</Warning> : null}
        <Rows>
          {own.map(({ id, promotion }) => (
            <PromoRow key={id} promotion={promotion} />
          ))}
        </Rows>
      </Card>
    )
  })
}

// ---------------------------------------------------------------- Naprawa kart i blokada

const TILLS: Record<number, string> = { 1: 'zablokowane', 2: 'podać cenę', 3: 'na sztuki', 4: 'waga' }
const SALE_TYPES: Record<number, string> = { 1: 'samoobsługa', 2: 'tradycyjny' }

const saleType = (code: number | null) => (code === null ? null : (SALE_TYPES[code] ?? `kod ${code}`))
const till = (code: number | null) => (code === null ? null : `${code}${TILLS[code] ? ` (${TILLS[code]})` : ''}`)

/** Jedno pole karty: sama wartość, gdy jest dobra, albo dotychczasowa → nowa. */
function CardField({ label, from, to }: { label: string; from: string | null; to: string | null }) {
  const t = useTheme()
  const changed = from !== null && to !== null && from !== to
  return (
    <View style={styles.field}>
      <Muted style={{ flex: 1 }}>{label}</Muted>
      <Text style={[styles.fieldValue, { color: t.text }]}>
        {changed ? <Text style={{ color: t.mutedText, textDecorationLine: 'line-through' }}>{from}</Text> : null}
        {changed ? '  ' : ''}
        <Text style={changed ? { fontWeight: '700' } : null}>{to ?? from ?? 'bez zmian'}</Text>
      </Text>
    </View>
  )
}

function FixFields({ fix }: { fix: SaleFixDraft }) {
  if (blocksSale(fix)) {
    return (
      <>
        <CardField label="Przejście na kasy" from={till(fix.currentTillCode)} to={till(fix.tillCode)} />
        {fix.doubt ? <Warning>{fix.doubt}</Warning> : null}
      </>
    )
  }
  const tillGood = fix.currentTillCode !== null && fix.tillAllowed.includes(fix.currentTillCode)
  const vat = fix.vatPercent !== null ? `${fix.vatPercent}%` : fix.vatCode !== null ? `kod ${fix.vatCode}` : null
  const piece = !fix.weighed && !!fix.unit && fix.unit !== 'szt.' && fix.netContent !== null
  return (
    <>
      <View>
        <CardField label="Sprzedaż" from={null} to={fix.weighed ? 'na wagę' : 'na sztuki'} />
        {fix.saleType ? (
          <CardField label="Rodzaj sprz." from={saleType(fix.currentSaleType)} to={saleType(fix.saleType)} />
        ) : null}
        <CardField label="Jednostka miary" from={fix.currentUnit} to={fix.unit} />
        {piece ? <CardField label="Waga sztuki" from={null} to={`${quantity(fix.netContent)} ${fix.unit}`} /> : null}
        {!fix.weighed || fix.unit === 'kg' ? (
          <CardField label="Multikody" from={null} to={`${fix.weighed ? 'kg' : 'szt'} przy każdym kodzie`} />
        ) : null}
        <CardField
          label="Przejście na kasy"
          from={till(fix.currentTillCode)}
          to={till(tillGood ? fix.currentTillCode : fix.tillCode)}
        />
        <CardField label="VAT, jeśli na karcie jest 0" from={null} to={vat ?? 'nieznany, zostanie'} />
      </View>
      {fix.weighed && fix.scaleCode && !fix.tillScale ? (
        <Muted style={styles.note}>
          Ma kod z wagi {fix.scaleCode}: waga jest już na etykiecie, więc kasa jej nie pyta.
        </Muted>
      ) : null}
      {fix.pluMissing ? (
        <Warning>
          {fix.scaleCode ? 'Nie ma kodu PLU' : 'Nie ma kodu 24 z kodem PLU'}: bez tego waga nie przejdzie na kasę.
        </Warning>
      ) : null}
      {fix.doubt ? <Warning>{fix.doubt}</Warning> : null}
    </>
  )
}

/** „Poprawić kartę?”: wszystkie artykuły odpowiedzi jednym makrem. */
export function SaleFixQuestion({ messageId, proposals }: { messageId: string; proposals: SaleFixProposal[] }) {
  const { storeId, canEdit, run } = useProposals()
  const many = proposals.length > 1
  const onlyBlocks = proposals.every(({ fix }) => blocksSale(fix))
  const key = `naprawa:${proposals[0].id}`
  return (
    <QuestionCard
      messageId={messageId}
      kind="SALE_FIX"
      title={
        onlyBlocks
          ? `Zablokować na kasach ${many ? `artykuły (${proposals.length})` : 'artykuł'}?`
          : `Sprawdzić i poprawić ${many ? counted(proposals.length, 'kartę', 'karty', 'kart') : 'kartę artykułu'} w Mercalys?`
      }
      confirm={
        canEdit
          ? {
              id: key,
              title: `Tak, ${onlyBlocks ? 'zablokuj' : 'popraw'}${many ? ' wszystkie' : ''}`,
              onPress: () => run(key, () => taskApi.createSaleFixes(storeId, proposals)),
            }
          : null
      }
      note={
        !canEdit
          ? 'Karty poprawia osoba z edycją Wprowadzania danych.'
          : onlyBlocks
            ? 'Komputer sklepu wpisze na kartach Przejście na kasy 1, potem wydrukuje oczekujące etykiety i wyśle zmiany na kasy. Reszta karty zostaje bez zmian.'
            : 'Komputer sklepu zmieni tylko to, co na karcie i w multikodach się nie zgadza, potem wydrukuje oczekujące etykiety i wyśle ceny na kasy.'
      }
    >
      <Rows>
        {proposals.map(({ id, fix }) => (
          <View key={id} style={styles.item}>
            <ArticleName article={fix} />
            <FixFields fix={fix} />
          </View>
        ))}
      </Rows>
    </QuestionCard>
  )
}

function fixStatus({ status, queuePosition }: SaleFixRequest): { tone: BadgeTone; label: string } {
  switch (status) {
    case 'DONE':
      return { tone: 'ok', label: 'Sprawdzone w Mercalys' }
    case 'PARTIAL':
      return { tone: 'danger', label: 'Nie wszystko poprawione' }
    case 'FAILED':
      return { tone: 'danger', label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'neutral', label: 'Anulowane' }
    case 'RUNNING':
      return { tone: 'info', label: 'Komputer sklepu poprawia karty' }
    default:
      return { tone: 'warn', label: waitingLabel(queuePosition) }
  }
}

/** Zatwierdzona naprawa: stan makra i co zrobiło przy każdym artykule. */
export function SaleFixTiles({ proposals }: { proposals: SaleFixProposal[] }) {
  const t = useTheme()
  const { canEdit } = useProposals()
  return byRequest<SaleFixRequest, SaleFixProposal>(proposals).map(({ request, proposals: own }) => {
    const { tone, label } = fixStatus(request)
    return (
      <Card key={request.id}>
        <Status tone={tone} working={taskWorking(request)}>
          {label}
        </Status>
        {request.status === 'FAILED' && request.failure ? <Failure>{request.failure}</Failure> : null}
        {canEdit ? <TaskActions tool="sale-fixes" request={request} cancelled="Anulowano naprawę karty" /> : null}
        <Rows>
          {own.map(({ id, fix }) => {
            const result = request.results.find(({ itm8 }) => itm8 === fix.itm8)
            return (
              <View key={id} style={styles.item}>
                <ArticleName article={fix} />
                {result ? (
                  <>
                    {result.changes.map((change) => (
                      <Text key={change} style={[styles.line, { color: t.text }]}>
                        Ustawiono: {change}
                      </Text>
                    ))}
                    {result.problems.map((problem) => (
                      <Failure key={problem}>{`Nie poprawiono: ${problem}`}</Failure>
                    ))}
                    {result.changes.length + result.problems.length === 0 ? (
                      <Muted>
                        {blocksSale(fix)
                          ? 'Artykuł był już zablokowany, nic nie zmieniono.'
                          : 'Karta była już dobra, nic nie zmieniono.'}
                      </Muted>
                    ) : null}
                  </>
                ) : (
                  <FixFields fix={fix} />
                )}
              </View>
            )
          })}
        </Rows>
      </Card>
    )
  })
}

// ---------------------------------------------------------------- Usunięcie artykułów

function Deletion({ deletion }: { deletion: DeletionDraft }) {
  const t = useTheme()
  const { stock, link, warnings } = deletion
  return (
    <>
      <ArticleName article={deletion} />
      {stock !== null ? <Muted style={styles.numbers}>Stan w kartotece: {quantity(stock)}</Muted> : null}
      {link ? (
        <View style={[styles.linkTo, { borderColor: t.border }]}>
          <Text style={[styles.line, { color: t.text }]}>
            Potem {link.codes.length === 1 ? 'kod' : 'kody'}{' '}
            <Text style={[styles.numbers, { fontWeight: '600' }]}>{link.codes.join(', ')}</Text> do artykułu:
          </Text>
          <ArticleName article={link} />
        </View>
      ) : null}
      {warnings.map((warning) => (
        <Warning key={warning}>{warning}</Warning>
      ))}
    </>
  )
}

/** „Usunąć artykuł?”: wszystkie artykuły odpowiedzi jednym makrem. */
export function DeletionQuestion({ messageId, proposals }: { messageId: string; proposals: DeleteProposal[] }) {
  const { storeId, canEdit, run } = useProposals()
  const many = proposals.length > 1
  const key = `usuniecie:${proposals[0].id}`
  return (
    <QuestionCard
      messageId={messageId}
      kind="ARTICLE_DELETE"
      title={many ? `Usunąć artykuły z Mercalys (${proposals.length})?` : 'Usunąć artykuł z Mercalys?'}
      confirm={
        canEdit
          ? {
              id: key,
              title: many ? 'Tak, usuń wszystkie' : 'Tak, usuń',
              danger: true,
              onPress: () => run(key, () => taskApi.createDeletions(storeId, proposals)),
            }
          : null
      }
      note={
        canEdit
          ? 'Znika cała kartoteka artykułu i z tego miejsca nie da się jej przywrócić.'
          : 'Artykuły usuwa osoba z edycją Wprowadzania danych.'
      }
    >
      <Rows>
        {proposals.map(({ id, deletion }) => (
          <View key={id} style={styles.item}>
            <Deletion deletion={deletion} />
          </View>
        ))}
      </Rows>
    </QuestionCard>
  )
}

function deletionStatus({ status, queuePosition, waitsForTransfer }: DeletionRequest): {
  tone: BadgeTone
  label: string
} {
  switch (status) {
    case 'DONE':
      return { tone: 'ok', label: 'Usunięte z Mercalys' }
    case 'FAILED':
      return { tone: 'danger', label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'neutral', label: 'Anulowane' }
    case 'RUNNING':
      return { tone: 'info', label: 'Komputer sklepu usuwa artykuł' }
    default:
      return { tone: 'warn', label: waitsForTransfer ? 'Czeka na przeniesienie stanu' : waitingLabel(queuePosition) }
  }
}

const CODE_STATUS = {
  WAITING: 'czeka na dopięcie',
  DONE: 'dopięty',
  FAILED: 'nie dopięto',
  NO_ARTICLE: 'nie dopięto, artykułu docelowego nie ma w Mercalys',
}

/** Zatwierdzone usunięcie: stan makra, każdego artykułu i jego kodów. */
export function DeletionTiles({ proposals }: { proposals: DeleteProposal[] }) {
  const t = useTheme()
  const { canEdit } = useProposals()
  return byRequest<DeletionRequest, DeleteProposal>(proposals).map(({ request, proposals: own }) => {
    const { tone, label } = deletionStatus(request)
    return (
      <Card key={request.id}>
        <Status tone={tone} working={deletionWorking(request)}>
          {label}
        </Status>
        {request.status === 'FAILED' && request.failure ? <Failure>{request.failure}</Failure> : null}
        {canEdit ? (
          <TaskActions tool="article-deletions" request={request} cancelled="Anulowano usunięcie artykułu" />
        ) : null}
        <Rows>
          {own.map(({ id, deletion }) => {
            const line = request.lines.find(({ proposalId }) => proposalId === id)
            const gone = line?.state === 'DELETED' || line?.state === 'ABSENT'
            return (
              <View key={id} style={styles.item}>
                <Deletion deletion={gone ? { ...deletion, stock: null, warnings: [] } : deletion} />
                {gone ? (
                  <Text style={[styles.line, { color: t.up, fontWeight: '600' }]}>
                    {line.state === 'DELETED' ? 'Usunięty z Mercalys' : 'Nie było go już w Mercalys'}
                  </Text>
                ) : null}
                {line?.codes.map((code) => (
                  <Text
                    key={code.ean}
                    style={[
                      styles.line,
                      { color: code.status === 'FAILED' || code.status === 'NO_ARTICLE' ? t.danger : t.text },
                    ]}
                  >
                    Kod {code.ean}: {CODE_STATUS[code.status]}
                    {code.status === 'FAILED' && code.failure ? ` (${code.failure})` : ''}
                  </Text>
                ))}
                {line?.linkFailure ? (
                  <Failure>
                    {`Kodów nie zlecono do dopięcia: ${line.linkFailure}. Poproś asystenta o dopięcie kodu.`}
                  </Failure>
                ) : null}
              </View>
            )
          })}
        </Rows>
      </Card>
    )
  })
}

const styles = StyleSheet.create({
  numbers: { fontVariant: ['tabular-nums'] },
  item: { gap: 8 },
  note: { lineHeight: 18 },
  line: { fontSize: 14, lineHeight: 19 },
  price: { flexDirection: 'row', alignItems: 'baseline', gap: 8 },
  newPrice: { fontSize: 18, fontWeight: '700', fontVariant: ['tabular-nums'] },
  oldPrice: { fontSize: 14, textDecorationLine: 'line-through', fontVariant: ['tabular-nums'] },
  field: { flexDirection: 'row', alignItems: 'baseline', gap: 12, paddingVertical: 3 },
  fieldValue: { fontSize: 14, lineHeight: 19, textAlign: 'right', flexShrink: 1, fontVariant: ['tabular-nums'] },
  linkTo: { gap: 4, borderLeftWidth: 2, paddingLeft: 12 },
})
