import { useMutation } from '@tanstack/react-query'
import { useMemo, useState } from 'react'
import { ScrollView, Switch, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { FullSheet } from '@/components/FullSheet'
import { PickerField, type PickerOption } from '@/components/PickerField'
import { Segmented } from '@/components/report-parts'
import { Button, Card, ErrorText, Field, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import {
  proposalApi,
  readPluSettings,
  useDepositKinds,
  useNomenclatures,
  useSuggestedPrice,
  writePluSettings,
  type ArticleProposal,
  type NewArticleDraft,
  type NewArticleRequest,
  type PluSettings,
  type SaleUnit,
} from '@/lib/assistant'
import { useSuppliers } from '@/lib/deliveries'
import { marginPercent, money, percent } from '@/lib/format'
import { parsePrice, priceText } from '@/lib/meat'
import { useTheme } from '@/lib/theme'

const NAME_LENGTH = 30
const NO_DEPOSIT = 'none'
const UNITS: { value: SaleUnit; label: string }[] = [
  { value: 'szt.', label: 'szt.' },
  { value: 'kg', label: 'kg' },
  { value: 'L', label: 'L' },
]
const VAT_RATES = ['5', '8', '23'].map((value) => ({ value, label: `${value}%` }))
const SECTIONS: { value: '1' | '2'; label: string }[] = [
  { value: '1', label: 'Sekcja 1' },
  { value: '2', label: 'Sekcja 2' },
]
/** Zwykły termin spożycia: rejon 32 sery, 33 wędliny (jak w przeglądarce). */
const SHELF_LIFE: Record<string, string> = { '32': '4', '33': '10' }
const shelfLifeOf = (subfamily: string | null) => SHELF_LIFE[subfamily?.slice(0, 2) ?? ''] ?? ''

/** Założenie kartoteki z propozycji asystenta: serwer wypełnia formularz, osoba sprawdza i zatwierdza. */
export function NewArticleSheet({
  storeId,
  proposal,
  visible,
  onClose,
  onCreated,
}: {
  storeId: string
  proposal: ArticleProposal
  visible: boolean
  onClose: () => void
  onCreated: () => void
}) {
  return (
    <FullSheet visible={visible} title="Załóż kartotekę" onClose={onClose}>
      <DraftLoader
        storeId={storeId}
        proposal={proposal}
        onCreated={() => {
          onClose()
          onCreated()
        }}
      />
    </FullSheet>
  )
}

/** Wypełnienie formularza kosztuje zapytanie do AI, więc rusza raz, dotknięciem, i nie odświeża się samo. */
function DraftLoader({
  storeId,
  proposal,
  onCreated,
}: {
  storeId: string
  proposal: ArticleProposal
  onCreated: () => void
}) {
  const load = useMutation({
    mutationFn: async () => {
      const [draft, plu] = await Promise.all([proposalApi.newArticleDraft(storeId, proposal), readPluSettings()])
      return { draft, plu }
    },
  })
  if (load.data) {
    return (
      <NewArticleForm
        storeId={storeId}
        proposalId={proposal.id}
        draft={load.data.draft}
        plu={load.data.plu}
        onCreated={onCreated}
      />
    )
  }
  return (
    <View style={{ padding: 20, gap: 14 }}>
      <Muted style={{ fontSize: 15, lineHeight: 21 }}>
        Dane artykułu (nazwa, podrodzina, dostawca, VAT, ceny) wypełnią się z faktur i kartotek. Sprawdzisz je przed
        zapisaniem.
      </Muted>
      {load.isPending ? (
        <>
          <Loading />
          <Muted style={{ textAlign: 'center' }}>Szukam danych na fakturach i w innych sklepach…</Muted>
        </>
      ) : (
        <>
          {load.isError ? (
            <ErrorText>
              {load.error instanceof ApiError ? load.error.message : 'Nie udało się przygotować danych artykułu.'}
            </ErrorText>
          ) : null}
          <Button title={load.isError ? 'Spróbuj ponownie' : 'Wypełnij dane'} onPress={() => load.mutate()} />
        </>
      )}
    </View>
  )
}

function NewArticleForm({
  storeId,
  proposalId,
  draft,
  plu,
  onCreated,
}: {
  storeId: string
  proposalId: string
  draft: NewArticleDraft
  plu: PluSettings
  onCreated: () => void
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const nomenclatures = useNomenclatures(storeId)
  const suppliers = useSuppliers(storeId)
  const depositKinds = useDepositKinds(storeId)
  const [showErrors, setShowErrors] = useState(false)
  const [weighed, setWeighed] = useState(draft.weighed)
  const [name, setName] = useState(draft.name ?? '')
  const [brand, setBrand] = useState(draft.brand ?? '')
  const [ean, setEan] = useState(draft.ean ?? '')
  const [netContent, setNetContent] = useState(priceText(draft.netContent))
  const [unit, setUnit] = useState<SaleUnit>(draft.unit)
  const [subfamily, setSubfamily] = useState(draft.subfamilyCode)
  const [supplierId, setSupplierId] = useState(draft.supplierId)
  const [vat, setVat] = useState(draft.vatPercent === null ? '' : String(draft.vatPercent))
  const [purchase, setPurchase] = useState(priceText(draft.purchasePrice))
  // Cena sugerowana liczy się po wyjściu z pola ceny zakupu, nie przy każdej cyfrze.
  const [settledPurchase, setSettledPurchase] = useState(draft.purchasePrice)
  const [typedSale, setSale] = useState<string | null>(null)
  // Towar z kaucją, której rodzaju serwer nie poznał: trzeba wybrać, „Bez kaucji” nie jest domyślne.
  const [deposit, setDeposit] = useState<string | null>(
    draft.depositCode !== null ? String(draft.depositCode) : draft.deposit ? null : NO_DEPOSIT,
  )
  const [section, setSection] = useState(plu.section)
  const [labelFormat, setLabelFormat] = useState(plu.formats[plu.section])
  const [shelfLife, setShelfLife] = useState(shelfLifeOf(draft.subfamilyCode))

  const suggested =
    useSuggestedPrice(
      storeId,
      subfamily && vat && settledPurchase
        ? { supplierId, subfamily, unitNet: settledPurchase, vat: Number(vat), name: draft.priceName }
        : null,
    ).data?.suggested ?? null
  // Cena idzie za zmianą zakupu, podrodziny, dostawcy i VAT, dopóki osoba nie wpisze swojej.
  const inputsChanged =
    settledPurchase !== draft.purchasePrice ||
    subfamily !== draft.subfamilyCode ||
    supplierId !== draft.supplierId ||
    vat !== (draft.vatPercent === null ? '' : String(draft.vatPercent))
  const sale = typedSale ?? priceText(inputsChanged && suggested !== null ? suggested : draft.salePrice)

  const create = useMutation({
    mutationFn: (request: NewArticleRequest) => proposalApi.createNewArticle(storeId, request),
    onSuccess: () => {
      if (weighed) writePluSettings({ section, formats: { ...plu.formats, [section]: labelFormat.trim() } })
      onCreated()
    },
  })

  const subfamilyOptions = useMemo<PickerOption[]>(() => {
    const items = nomenclatures.data ?? []
    const names = new Map(items.map((item) => [item.code, item.name]))
    const options = items
      .filter((item) => item.level === 'SUBFAMILY')
      .map((item) => ({
        value: item.code,
        label: `${item.code} ${item.name}`,
        hint: [names.get(item.code.slice(0, 2)), names.get(item.code.slice(0, 4))].filter(Boolean).join(' › '),
      }))
    // Propozycje AI na górze listy.
    const proposed = draft.subfamilyProposals.flatMap((code) => {
      const option = options.find((item) => item.value === code)
      return option ? [{ ...option, hint: `Propozycja AI · ${option.hint}` }] : []
    })
    const codes = new Set(proposed.map((option) => option.value))
    return [...proposed, ...options.filter((option) => !codes.has(option.value))]
  }, [nomenclatures.data, draft.subfamilyProposals])
  const supplierOptions = useMemo<PickerOption[]>(
    () =>
      (suppliers.data ?? [])
        .filter((supplier) => supplier.code)
        .map((supplier) => ({
          value: supplier.id,
          label: supplier.name,
          hint: `kod ${supplier.code}`,
          search: supplier.nip,
        })),
    [suppliers.data],
  )
  const depositOptions = useMemo<PickerOption[]>(
    () => [
      { value: NO_DEPOSIT, label: 'Bez kaucji' },
      ...(depositKinds.data ?? []).map((kind) => ({
        value: String(kind.code),
        label: `${kind.code} · ${kind.name}`,
        hint: money(kind.value),
      })),
    ],
    [depositKinds.data],
  )

  const sources = draft.notes.filter((note) => !draft.checks.includes(note))
  const purchasePrice = parsePrice(purchase)
  const salePrice = parsePrice(sale)
  const content = parsePrice(netContent)
  const margin = marginPercent(salePrice, purchasePrice, vat ? Number(vat) : null)
  const wrong = {
    name: !name.trim(),
    ean: !weighed && !/^\d{8,14}$/.test(ean.trim()),
    content: !weighed && content === null,
    subfamily: !subfamily,
    supplier: !supplierId,
    vat: !vat,
    purchase: purchasePrice === null,
    sale: salePrice === null,
    deposit: deposit === null,
    format: weighed && !/^\d{1,2}$/.test(labelFormat.trim()),
    shelfLife: weighed && shelfLife.trim() !== '' && !/^[1-9]\d{0,2}$/.test(shelfLife.trim()),
  }
  const invalid = Object.values(wrong).some(Boolean)
  const red = (field: keyof typeof wrong) => (showErrors && wrong[field] ? { borderColor: t.danger } : undefined)

  const submit = () => {
    if (invalid) {
      setShowErrors(true)
      return
    }
    create.mutate({
      proposalId,
      ean: weighed ? null : ean.trim(),
      name: name.trim(),
      brand: brand.trim() || null,
      unit: weighed ? 'kg' : unit,
      netContent: weighed ? 1 : content!,
      subfamilyCode: subfamily!,
      vatPercent: Number(vat),
      purchasePrice: purchasePrice!,
      salePrice: salePrice!,
      supplierId: supplierId!,
      depositCode: deposit === NO_DEPOSIT ? null : Number(deposit),
      weighed,
      pluSection: weighed ? section : null,
      labelFormat: weighed ? labelFormat.trim() : null,
      shelfLifeDays: weighed && shelfLife.trim() ? Number(shelfLife) : null,
    })
  }

  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: insets.bottom + 24 }}
      keyboardShouldPersistTaps="handled"
    >
      {draft.checks.length > 0 ? (
        <Card style={{ backgroundColor: t.warnBg, borderColor: t.warnBg }}>
          <Text style={{ color: t.warnText, fontSize: 15, fontWeight: '600' }}>Do sprawdzenia</Text>
          {draft.checks.map((check) => (
            <Text key={check} style={{ color: t.warnText, fontSize: 14, lineHeight: 20 }}>
              {check}
            </Text>
          ))}
        </Card>
      ) : null}
      {sources.length > 0 ? (
        <Card>
          {sources.map((note) => (
            <Muted key={note} style={{ lineHeight: 18 }}>
              {note}
            </Muted>
          ))}
        </Card>
      ) : null}

      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 12 }}>
        <View style={{ flex: 1, gap: 2 }}>
          <Text style={{ color: t.text, fontSize: 16, fontWeight: '600' }}>Towar na wagę</Text>
          <Muted>Dostanie wolny kod wagi i od razu kod PLU</Muted>
        </View>
        <Switch value={weighed} onValueChange={setWeighed} accessibilityLabel="Towar na wagę" />
      </View>

      <Field
        label={`Nazwa (${name.length}/${NAME_LENGTH})`}
        value={name}
        onChangeText={setName}
        maxLength={NAME_LENGTH}
        autoCapitalize="characters"
        autoCorrect={false}
        style={red('name')}
      />
      <Field
        label="Marka"
        value={brand}
        onChangeText={setBrand}
        maxLength={100}
        autoCapitalize="characters"
        autoCorrect={false}
      />
      {weighed ? null : (
        <>
          <Field
            label="Kod EAN z opakowania"
            value={ean}
            onChangeText={setEan}
            keyboardType="number-pad"
            maxLength={14}
            style={red('ean')}
          />
          <Field
            label="Masa lub objętość"
            value={netContent}
            onChangeText={setNetContent}
            keyboardType="decimal-pad"
            style={red('content')}
          />
          <Segmented options={UNITS} value={unit} onChange={setUnit} />
        </>
      )}
      <PickerField
        label="Podrodzina"
        placeholder={nomenclatures.isPending ? 'Wczytuję…' : 'Wybierz podrodzinę'}
        options={subfamilyOptions}
        value={subfamily}
        onChange={(code) => {
          setSubfamily(code)
          setShelfLife(shelfLifeOf(code))
        }}
        searchPlaceholder="Nazwa albo kod"
        invalid={showErrors && wrong.subfamily}
      />
      <PickerField
        label="Dostawca"
        placeholder={suppliers.isPending ? 'Wczytuję…' : 'Wybierz dostawcę'}
        options={supplierOptions}
        value={supplierId}
        onChange={setSupplierId}
        searchPlaceholder="Nazwa, kod albo NIP"
        invalid={showErrors && wrong.supplier}
      />
      <Field
        label={`Cena zakupu netto za ${weighed ? 'kilogram' : 'sztukę'}`}
        value={purchase}
        onChangeText={setPurchase}
        onBlur={() => setSettledPurchase(purchasePrice)}
        keyboardType="decimal-pad"
        style={red('purchase')}
      />
      <View style={{ gap: 6 }}>
        <Text style={{ color: showErrors && wrong.vat ? t.danger : t.mutedText, fontSize: 13, fontWeight: '500' }}>
          VAT
        </Text>
        <Segmented options={VAT_RATES} value={vat} onChange={setVat} />
      </View>
      <Field
        label={margin === null ? 'Cena sprzedaży brutto' : `Cena sprzedaży brutto · marża ${percent(margin)}`}
        value={sale}
        onChangeText={setSale}
        keyboardType="decimal-pad"
        style={red('sale')}
      />
      {suggested !== null && suggested !== salePrice ? (
        <Button
          title={`Wstaw cenę sugerowaną ${money(suggested)}`}
          variant="secondary"
          onPress={() => setSale(priceText(suggested))}
        />
      ) : null}
      <PickerField
        label="Kaucja"
        placeholder="Towar ma kaucję: wybierz rodzaj opakowania"
        options={depositOptions}
        value={deposit}
        onChange={setDeposit}
        searchable={false}
        invalid={showErrors && wrong.deposit}
      />
      {weighed ? (
        <>
          <Segmented
            options={SECTIONS}
            value={section}
            onChange={(value) => {
              setSection(value)
              setLabelFormat(plu.formats[value])
            }}
          />
          <Field
            label="Format etykiety"
            value={labelFormat}
            onChangeText={setLabelFormat}
            keyboardType="number-pad"
            maxLength={2}
            style={red('format')}
          />
          <Field
            label="Termin spożycia w dniach (puste: bez terminu)"
            value={shelfLife}
            onChangeText={setShelfLife}
            keyboardType="number-pad"
            maxLength={3}
            style={red('shelfLife')}
          />
        </>
      ) : null}
      {showErrors && invalid ? <ErrorText>Uzupełnij pola zaznaczone na czerwono.</ErrorText> : null}
      {create.isError ? (
        <ErrorText>
          {create.error instanceof ApiError ? create.error.message : 'Nie udało się założyć kartoteki.'}
        </ErrorText>
      ) : null}
      <Button title="Załóż kartotekę" loading={create.isPending} onPress={submit} />
    </ScrollView>
  )
}
