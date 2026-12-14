import { useEffect, useMemo, useState } from 'react'
import { TriangleAlertIcon, XIcon } from 'lucide-react'
import { Link, useSearchParams } from 'react-router'

import {
  FormNote,
  MultiComboboxField,
  NomenclatureTreeField,
  SearchableSelectField,
  SegmentedField,
} from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { SortableHead } from '@/components/SortableHead'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { InsertIntoDataEntry } from '@/features/data-entry/InsertIntoDataEntry'
import { emptyRow, withScannedProduct } from '@/features/data-entry/rows'
import {
  formatDocumentDate,
  formatMoney,
  formatPercent,
  formatPrice,
  formatQuantity,
} from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { usePriceCheckCategories, useSalesNomenclatures, useShelfPrices } from '@/features/sales/api'
import { salesPaths } from '@/features/sales/paths'
import {
  ALL_CATEGORIES,
  ALL_SUPPLIERS,
  articlesWord,
  CategoryTabBar,
  OTHER_CATEGORY,
  regionInCategory,
} from '@/features/sales/price-review'
import { ExclusionButtons, ReportExcludedDialog, useArticleExclusion } from '@/features/sales/ReportExcludedArticles'
import { ReportExclusions } from '@/features/sales/ReportExclusions'
import { FilterGroup, StatTile } from '@/features/sales/report-parts'
import { ReportExportButtons } from '@/features/sales/report-export'
import {
  FilterSwitch,
  ReportError,
  ReportFilterGrid,
  ReportFilterRow,
  ReportFilters,
  ReportHeader,
  ReportStats,
  ReportSwitches,
  ReportToolbar,
} from '@/features/sales/report-layout'
import { storeSettingsPaths } from '@/features/store-settings/paths'
import { matchesSearch } from '@/lib/search'
import { compareSupplierCodes } from '@/lib/supplier-order'
import { type SortAccessors, useTableSort } from '@/lib/table-sort'
import type { ShelfPriceItem, ShelfPriceRule } from '@/lib/types'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

const PAGE = 100

const pill = 'inline-block rounded-md px-1.5 py-0.5 text-xs font-medium whitespace-nowrap'
const RED = 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
const AMBER = 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100'
const SKY = 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100'
const INDIGO = 'bg-indigo-200 text-indigo-950 dark:bg-indigo-900/70 dark:text-indigo-100'
const ORANGE = 'bg-orange-200 text-orange-950 dark:bg-orange-900/70 dark:text-orange-100'

/** Zakładki reguł (`?regula=`): wszystkie albo jedna złamana reguła. */
const RULES: { rule: ShelfPriceRule | null; label: string; param: string | null }[] = [
  { rule: null, label: 'Wszystkie', param: null },
  { rule: 'LEAFLET', label: 'Inna niż w gazetce', param: 'gazetka' },
  { rule: 'CADENCIER', label: 'Poniżej cadencier', param: 'cadencier' },
  { rule: 'MARGIN', label: 'Poniżej marży', param: 'marza' },
]
const RULE_LABELS: Record<ShelfPriceRule, string> = { LEAFLET: 'gazetka', CADENCIER: 'cadencier', MARGIN: 'marża' }
const RULE_PILLS: Record<ShelfPriceRule, string> = { LEAFLET: SKY, CADENCIER: INDIGO, MARGIN: ORANGE }

/** Dopuszczalne odchylenie marży od wymaganej (`?odchylenie=`), w punktach; domyślnie 0 = każda poniżej. */
const MIN_GAPS = [0, 1, 2, 5]

/** Dzień RRRR-MM-DD jako DD.MM. */
const formatDay = (day: string) => `${day.slice(8, 10)}.${day.slice(5, 7)}`

type SortKey = 'name' | 'sold' | 'shelf' | 'minimum' | 'difference' | 'margin' | 'lost'

const SORT_ACCESSORS: SortAccessors<ShelfPriceItem, SortKey> = {
  name: (item) => item.name,
  sold: (item) => item.soldQuantity,
  shelf: (item) => item.shelfPrice,
  minimum: (item) => item.minimumPrice,
  difference: (item) => item.difference,
  margin: (item) => item.shelfMargin,
  lost: (item) => item.lostValue,
}

/**
 * Ceny na półce: dzisiejsza cena na kasie każdego artykułu wobec reguły sklepu. Gazetka musi mieć cenę z gazetki
 * (zgodnych nie pokazujemy), cadencier co najmniej cenę cadencier, reszta marżę wymaganą z Ustawień sklepu.
 */
export function ShelfPriceReport({ storeId }: { storeId: string }) {
  const [params, setParams] = useSearchParams()
  const { text: search, setText: setSearch } = useSearchParamText('szukaj')
  const minGap = MIN_GAPS.find((value) => String(value) === params.get('odchylenie')) ?? 0
  const query = useShelfPrices(storeId, minGap)
  const supplier = params.get('dostawca') ?? ALL_SUPPLIERS
  const onlySold = params.get('sprzedaz') === 'tak'
  const withoutStorePromo = params.get('promocje') === 'nie'
  const rule = RULES.find((tab) => tab.param !== null && tab.param === params.get('regula')) ?? RULES[0]
  const brands = useMemo(() => [...new Set(params.getAll('marka'))].sort(), [params])
  const nomenclatureCodes = useMemo(() => [...new Set(params.getAll('nom'))].sort(), [params])
  const nomenclatures = useSalesNomenclatures(storeId)
  const exclusion = useArticleExclusion(storeId, 'SHELF_PRICE')
  const setParam = (key: string, value: string | string[] | null) =>
    setParams(
      (current) => {
        const updated = new URLSearchParams(current)
        updated.delete(key)
        for (const one of Array.isArray(value) ? value : value ? [value] : []) updated.append(key, one)
        return updated
      },
      { replace: true },
    )

  const categories = usePriceCheckCategories(storeId).data ?? []
  // Oznaczone przed chwilą znikają od razu, zanim raport policzy się od nowa.
  const all = useMemo(
    () => (query.data?.items ?? []).filter((item) => !exclusion.hidden.has(item.itm8)),
    [query.data, exclusion.hidden],
  )
  const brandOptions = useMemo(() => {
    const counts = new Map<string, number>()
    for (const item of all) if (item.brand) counts.set(item.brand, (counts.get(item.brand) ?? 0) + 1)
    const options = [...counts.entries()]
      .sort(([a], [b]) => a.localeCompare(b, 'pl'))
      .map(([brand, count]) => ({ value: brand, label: `${brand} (${count})` }))
    // Wybrana marka zostaje na liście, nawet gdy w raporcie nie ma już jej artykułów.
    return [
      ...options,
      ...brands.filter((brand) => !counts.has(brand)).map((brand) => ({ value: brand, label: brand })),
    ]
  }, [all, brands])
  const suppliers = useMemo(
    () =>
      [
        ...new Map(
          all
            .filter((item) => item.supplierCode)
            .map((item) => [item.supplierCode!, [item.supplierCode, item.supplierName].filter(Boolean).join(' ')]),
        ),
      ]
        .map(([value, label]) => ({ value, label }))
        .sort((a, b) => compareSupplierCodes(a.value, b.value)),
    [all],
  )

  const filtered = all.filter(
    (item) =>
      (supplier === ALL_SUPPLIERS || item.supplierCode === supplier) &&
      (!onlySold || (item.soldQuantity ?? 0) > 0) &&
      (!withoutStorePromo || item.rule === 'LEAFLET' || item.promoPrice == null) &&
      (brands.length === 0 || (item.brand != null && brands.includes(item.brand))) &&
      (nomenclatureCodes.length === 0 ||
        (item.nomenclatureCode != null &&
          nomenclatureCodes.some((code) => item.nomenclatureCode!.replace(/\D/g, '').startsWith(code)))) &&
      (!search ||
        matchesSearch([item.name, item.brand, item.ean, item.itm8, item.supplierName, item.supplierCode], search)),
  )
  const ruleCounts = new Map<ShelfPriceRule | null, number>([[null, filtered.length]])
  filtered.forEach((item) => ruleCounts.set(item.rule, (ruleCounts.get(item.rule) ?? 0) + 1))
  const inRule = filtered.filter((item) => rule.rule === null || item.rule === rule.rule)
  const categoryParam = params.get('kategoria')
  const category =
    categories.find((item) => item.id === categoryParam)?.id ??
    (categoryParam === OTHER_CATEGORY && categories.length > 0 ? OTHER_CATEGORY : ALL_CATEGORIES)
  const items = inRule.filter((item) => regionInCategory(item.regionCode, category, categories))

  const filterKeys = ['szukaj', 'dostawca', 'marka', 'nom', 'sprzedaz', 'promocje', 'odchylenie']
  const filtersActive = filterKeys.some((key) => params.has(key)) || search !== ''
  const report = query.data

  return (
    <>
      <ReportHeader
        title="Ceny na półce"
        actions={
          report && (
            <ReportExclusions
              storeId={storeId}
              report="SHELF_PRICE"
              description="Artykuły z tych nomenklatur i od tych dostawców nie trafiają do raportu. Listy są wspólne dla sklepu."
              supplierHint="Liczy się dostawca ostatniego przyjęcia PZ."
              skipped={{ nomenclatures: report.nomenclatureSkipped, suppliers: report.supplierSkipped }}
              note={
                report.excludedSuppliers.length > 0 ? (
                  <FormNote>
                    W regule marży zawsze pomijani (dostawcy z{' '}
                    <Link to={salesPaths.lowMargins} className="underline underline-offset-4">
                      weryfikacji przyjęć
                    </Link>
                    ): {report.excludedSuppliers.map((item) => item.name ?? item.code).join(', ')}.
                  </FormNote>
                ) : undefined
              }
            />
          )
        }
      >
        Dzisiejsza cena na kasie (promocja, gdy trwa, inaczej cena zwykła) wobec reguł sklepu: artykuł z gazetki ma cenę
        z gazetki, artykuł z cadencier co najmniej cenę cadencier, a pozostałe marżę wymaganą z Ustawień sklepu (od
        sprzedaży brutto, przy ostatniej cenie zakupu).
      </ReportHeader>

      {query.isError ? (
        <ReportError error={query.error} onRetry={() => query.refetch()} />
      ) : !report ? (
        <LoadingPanel className="h-72 rounded-xl" />
      ) : (
        <>
          <ReportFilters>
            <ReportFilterRow>
              <FilterGroup legend="Marża może być niższa od wymaganej o">
                <SegmentedField
                  label="Marża może być niższa od wymaganej o"
                  size="field"
                  options={MIN_GAPS.map((value) => ({ value: String(value), label: `${value} pkt` }))}
                  value={String(minGap)}
                  onChange={(next) => setParam('odchylenie', next === '0' ? null : next)}
                />
              </FilterGroup>
            </ReportFilterRow>
            <ReportFilterGrid>
              <FilterGroup legend="Nomenklatura">
                <NomenclatureTreeField
                  label="Nomenklatura"
                  hideLabel
                  options={nomenclatures.data}
                  loading={nomenclatures.isPending}
                  value={nomenclatureCodes}
                  onChange={(codes) => setParam('nom', codes)}
                />
              </FilterGroup>
              <FilterGroup legend="Marka">
                <MultiComboboxField
                  label="Marka"
                  hideLabel
                  hint="Z kartoteki. Ta sama marka bywa zapisana różnie, wybierz wszystkie."
                  options={brandOptions}
                  value={brands}
                  onChange={(next) => setParam('marka', next)}
                  commitDelay={500}
                  placeholder="Szukaj marki…"
                />
              </FilterGroup>
              <FilterGroup legend="Dostawca">
                <SearchableSelectField
                  label="Dostawca ostatniej dostawy"
                  options={[{ value: ALL_SUPPLIERS, label: 'Wszyscy dostawcy' }, ...suppliers]}
                  value={supplier}
                  onChange={(next) => setParam('dostawca', next && next !== ALL_SUPPLIERS ? next : null)}
                />
              </FilterGroup>
            </ReportFilterGrid>
            <ReportSwitches>
              <FilterSwitch
                label="Tylko sprzedające się"
                checked={onlySold}
                onCheckedChange={(checked) => setParam('sprzedaz', checked ? 'tak' : null)}
              />
              <FilterSwitch
                label="Bez promocji sklepu"
                description="Ukrywa artykuły, które mają dziś własną promocję (nie z gazetki)."
                checked={withoutStorePromo}
                onCheckedChange={(checked) => setParam('promocje', checked ? 'nie' : null)}
              />
            </ReportSwitches>
          </ReportFilters>

          <div role="tablist" aria-label="Reguła" className="mb-3 flex flex-wrap gap-1.5">
            {RULES.map((tab) => {
              const selected = tab === rule
              return (
                <button
                  key={tab.label}
                  type="button"
                  role="tab"
                  aria-selected={selected}
                  onClick={() => setParam('regula', tab.param)}
                  className={cn(
                    'inline-flex h-9 items-center gap-2 rounded-lg border px-3.5 text-sm font-medium transition-[background-color,border-color,color,transform] duration-150 ease-out outline-none focus-visible:ring-3 focus-visible:ring-ring/50 active:scale-[0.97] motion-reduce:active:scale-100',
                    selected
                      ? 'border-foreground bg-foreground text-background'
                      : 'bg-card text-muted-foreground hover:border-foreground/30 hover:text-foreground',
                  )}
                >
                  {tab.label}
                  <span
                    className={cn(
                      'min-w-5 rounded-full px-1.5 text-xs tabular-nums',
                      selected ? 'bg-background/20' : 'bg-muted',
                    )}
                  >
                    {ruleCounts.get(tab.rule) ?? 0}
                  </span>
                </button>
              )
            })}
          </div>

          <CategoryTabBar
            categories={categories}
            countOf={(key) => inRule.filter((item) => regionInCategory(item.regionCode, key, categories)).length}
            value={category}
            onChange={(next) => setParam('kategoria', next === ALL_CATEGORIES ? null : next)}
          />

          <div className="mb-4 grid gap-2 text-sm">
            {!report.marginsConfigured && (
              <p className="flex items-start gap-2 text-amber-700 dark:text-amber-400">
                <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
                <span>
                  Sklep nie ma ustawionej marży wymaganej, więc artykuły spoza gazetki i cadencier nie są sprawdzane.
                  Ustawisz ją w{' '}
                  <Link to={storeSettingsPaths.margins} className="underline underline-offset-4">
                    Ustawieniach sklepu
                  </Link>
                  .
                </span>
              </p>
            )}
            {!report.cadencierNumber && (
              <p className="flex items-start gap-2 text-amber-700 dark:text-amber-400">
                <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
                Dziś nie obowiązuje żaden wgrany plik TOP, więc cena cadencier jest z kartoteki (CENA_CAD).
              </p>
            )}
            {report.roundingAccepted > 0 && (
              <p className="text-muted-foreground">
                Pominięte, bo brakuje im do marży tylko przez zaokrąglenie (np. 25,99 zamiast 26,99):{' '}
                {articlesWord(report.roundingAccepted)}.
              </p>
            )}
            {report.leafletWithoutPrice > 0 && (
              <p className="text-muted-foreground">
                Bez ceny w gazetce do porównania: {articlesWord(report.leafletWithoutPrice)}.
              </p>
            )}
          </div>

          <Tiles items={items} leafletMatching={report.leafletMatching} cadencier={report} />

          <ReportToolbar
            search={
              <SearchInput
                value={search}
                onChange={setSearch}
                placeholder="Szukaj: artykuł, marka, EAN, ITM8, dostawca"
              />
            }
          >
            {filtersActive && (
              <Button
                variant="ghost"
                size="lg"
                onClick={() =>
                  setParams(
                    (current) => {
                      const updated = new URLSearchParams(current)
                      for (const key of filterKeys) updated.delete(key)
                      return updated
                    },
                    { replace: true },
                  )
                }
              >
                <XIcon />
                Wyczyść filtry
              </Button>
            )}
            <ReportExcludedDialog
              storeId={storeId}
              report="SHELF_PRICE"
              title="Oznaczone"
              description="Zrobione i „nie poprawiamy” nie wracają do raportu, nawet gdy cena dalej łamie regułę. Lista jest wspólna dla całego sklepu."
            />
            <ReportExportButtons
              storeId={storeId}
              disabled={items.length === 0}
              table={() => ({
                title: 'Ceny na półce',
                notes: [rule.label, minGap > 0 ? `Marża może być niższa o ${minGap} pkt` : null],
                columns: [
                  { header: 'ITM8', value: (item) => item.itm8.replace(/^0+/, ''), width: 10 },
                  { header: 'EAN', value: (item) => item.ean, width: 15 },
                  { header: 'Nazwa', value: (item) => item.name, width: 34 },
                  { header: 'Marka', value: (item) => item.brand, width: 14 },
                  { header: 'Reguła', value: (item) => RULE_LABELS[item.rule], width: 10 },
                  {
                    header: 'Dostawca',
                    value: (item) => [item.supplierCode, item.supplierName].filter(Boolean).join(' '),
                    width: 22,
                  },
                  { header: 'Sprzedaż 3 mies.', kind: 'number', value: (item) => item.soldQuantity },
                  { header: 'Na półce', kind: 'money', value: (item) => item.shelfPrice },
                  { header: 'Powinna być', kind: 'money', value: (item) => item.minimumPrice },
                  { header: 'Proponowana', kind: 'money', value: (item) => item.suggestedPrice },
                  { header: 'Różnica', kind: 'money', value: (item) => item.difference },
                  { header: 'Cena zakupu', kind: 'money', value: (item) => item.purchasePrice },
                  { header: 'Marża na półce', kind: 'percent', value: (item) => item.shelfMargin },
                  { header: 'Marża wymagana', kind: 'percent', value: (item) => item.requiredMargin },
                  { header: 'Za tanio: 3 mies.', kind: 'money', value: (item) => item.lostValue },
                ],
                rows: items,
              })}
            />
          </ReportToolbar>

          {items.length === 0 ? (
            <Card className="items-center gap-1 px-6 py-10 text-center">
              <p className="font-medium">{filtersActive ? 'Brak artykułów dla wybranych filtrów' : 'Ceny w normie'}</p>
              <p className="max-w-sm text-sm text-muted-foreground">
                {filtersActive
                  ? 'Zmień albo wyczyść filtry nad listą.'
                  : 'Żaden artykuł w tej zakładce nie ma ceny poza regułą sklepu.'}
              </p>
            </Card>
          ) : (
            <ItemsTable
              key={`${rule.param}:${category}`}
              storeId={storeId}
              items={items}
              onMark={exclusion.canEdit ? exclusion.mark : undefined}
            />
          )}
        </>
      )}
    </>
  )
}

function Tiles({
  items,
  leafletMatching,
  cadencier,
}: {
  items: ShelfPriceItem[]
  leafletMatching: number
  cadencier: { cadencierNumber: string | null; cadencierFrom: string | null }
}) {
  const lost = items.reduce((sum, item) => sum + (item.lostValue ?? 0), 0)
  const tooExpensive = items.filter((item) => item.rule === 'LEAFLET' && item.difference < 0).length
  return (
    <ReportStats>
      <StatTile label="Artykuły" value={String(items.length)} tone={items.length > 0 ? 'bad' : 'good'} />
      <StatTile label="Za tanio: 3 miesiące" value={formatMoney(lost)} detail="różnica brutto × sprzedaż 3 miesięcy" />
      <StatTile
        label="Drożej niż w gazetce"
        value={String(tooExpensive)}
        tone={tooExpensive > 0 ? 'bad' : undefined}
        detail={`zgodne z gazetką: ${leafletMatching}`}
      />
      <StatTile
        label="Cadencier"
        value={cadencier.cadencierNumber ?? 'z kartoteki'}
        detail={
          cadencier.cadencierFrom ? `plik TOP od ${formatDocumentDate(cadencier.cadencierFrom)}` : 'bez pliku TOP'
        }
      />
    </ReportStats>
  )
}

type MarkArticles = ReturnType<typeof useArticleExclusion>['mark']

function ItemsTable({
  storeId,
  items,
  onMark,
}: {
  storeId: string
  items: ShelfPriceItem[]
  /** Oznaczanie zrobionych i „nie poprawiamy”; bez niego wiersze nie mają przycisków. */
  onMark?: MarkArticles
}) {
  // Zaznaczenie przetrwa powrót z wprowadzania danych: pamięć karty, osobno dla sklepu.
  const selectionKey = `intermanage.shelfPriceSelection.${storeId}`
  const [selected, setSelected] = useState<Set<string>>(() => {
    try {
      return new Set(JSON.parse(sessionStorage.getItem(selectionKey) ?? '[]') as string[])
    } catch {
      return new Set()
    }
  })
  useEffect(() => {
    try {
      if (selected.size === 0) sessionStorage.removeItem(selectionKey)
      else sessionStorage.setItem(selectionKey, JSON.stringify([...selected]))
    } catch {
      // Bez pamięci karty zaznaczenie po prostu nie przetrwa powrotu.
    }
  }, [selected, selectionKey])
  const toggleOne = (itm8: string) =>
    setSelected((current) => {
      const next = new Set(current)
      if (!next.delete(itm8)) next.add(itm8)
      return next
    })
  const chosen = items.filter((item) => selected.has(item.itm8))
  const { sorted, sort, toggle } = useTableSort(items, SORT_ACCESSORS, { key: 'lost', direction: 'desc' })
  const [shown, setShown] = useState(PAGE)
  const more = useLoadMore<HTMLDivElement>(() => setShown((count) => count + PAGE), shown < sorted.length, shown)
  const insertable = sorted.filter((item) => item.ean && selected.has(item.itm8))

  return (
    <div className="grid gap-2">
      <div className="flex flex-wrap items-center justify-end gap-2">
        <span className="mr-auto text-sm text-muted-foreground tabular-nums">
          {articlesWord(sorted.length)}
          {chosen.length > 0 && ` · zaznaczone: ${chosen.length}`}
        </span>
        <InsertIntoDataEntry
          storeId={storeId}
          eans={insertable.map((item) => item.ean!)}
          buildRows={(byEan) =>
            insertable.map((item) => ({
              ...withScannedProduct({ ...emptyRow(), ean: item.ean! }, byEan.get(item.ean!.replace(/^0+/, '')) ?? null),
              quantity: 1,
              unitNet: item.purchasePrice,
              salePrice: item.suggestedPrice,
            }))
          }
          label={`Do wprowadzania danych (${insertable.length})`}
          title="Zaznaczone artykuły trafią do tabeli wprowadzania danych z proponowaną ceną sprzedaży"
          successTitle="Artykuły w tabeli"
          successDescription={(count) =>
            `Artykuły: ${count}. Sprawdź proponowane ceny, wskaż dostawcę i kliknij „Zmień ceny”, żeby wystawić plik.`
          }
          askDescription="Zastąpić je artykułami z tego raportu czy dopisać je na końcu?"
          size="sm"
        />
      </div>
      <div className="overflow-x-auto rounded-lg border bg-background shadow-xs">
        <Table className="tabular-nums">
          <TableHeader className="bg-muted/60">
            <TableRow className="hover:bg-transparent">
              <TableHead className="w-10 pl-4">
                <input
                  type="checkbox"
                  aria-label="Zaznacz wszystkie"
                  className="size-4 accent-foreground"
                  checked={chosen.length > 0 && chosen.length === items.length}
                  ref={(element) => {
                    if (element) element.indeterminate = chosen.length > 0 && chosen.length < items.length
                  }}
                  onChange={(event) =>
                    setSelected(event.target.checked ? new Set(items.map((item) => item.itm8)) : new Set())
                  }
                />
              </TableHead>
              <SortableHead column="name" sort={sort} onSort={toggle}>
                Artykuł
              </SortableHead>
              <SortableHead column="sold" sort={sort} onSort={toggle} align="right">
                Sprzedaż 3 mies.
              </SortableHead>
              <SortableHead column="shelf" sort={sort} onSort={toggle} align="right">
                Na półce
              </SortableHead>
              <SortableHead column="minimum" sort={sort} onSort={toggle} align="right">
                Powinna być
              </SortableHead>
              <SortableHead column="difference" sort={sort} onSort={toggle} align="right">
                Różnica
              </SortableHead>
              <SortableHead column="margin" sort={sort} onSort={toggle} align="right">
                Marża na półce
              </SortableHead>
              <SortableHead column="lost" sort={sort} onSort={toggle} align="right" className="pr-4">
                Za tanio: 3 mies.
              </SortableHead>
              {onMark && (
                <th className="px-2 pr-4 text-right text-xs font-medium whitespace-nowrap text-muted-foreground">
                  Oznacz
                </th>
              )}
            </TableRow>
          </TableHeader>
          <TableBody>
            {sorted.slice(0, shown).map((item) => (
              <ItemRow
                key={item.itm8}
                item={item}
                selected={selected.has(item.itm8)}
                onToggle={() => toggleOne(item.itm8)}
                onMark={onMark}
              />
            ))}
          </TableBody>
        </Table>
      </div>
      {shown < sorted.length && <div ref={more} aria-hidden className="h-1" />}
    </div>
  )
}

function ItemRow({
  item,
  selected,
  onToggle,
  onMark,
}: {
  item: ShelfPriceItem
  selected: boolean
  onToggle: () => void
  onMark?: MarkArticles
}) {
  const tooCheap = item.difference > 0
  const below = item.requiredMargin != null && item.shelfMargin != null && item.shelfMargin < item.requiredMargin
  return (
    <TableRow data-state={selected ? 'selected' : undefined}>
      <TableCell className="w-10 pl-4">
        <input
          type="checkbox"
          aria-label={`Zaznacz ${item.name ?? item.itm8}`}
          className="size-4 accent-foreground"
          checked={selected}
          onChange={onToggle}
        />
      </TableCell>
      <TableCell className="max-w-80 whitespace-normal">
        <p className="font-medium">
          {item.name ?? 'Bez nazwy'}
          <ArticleStatsButton article={item} className="ml-1" />
          <span className={cn(pill, RULE_PILLS[item.rule], 'ml-1')}>{RULE_LABELS[item.rule]}</span>
        </p>
        <p className="text-xs text-muted-foreground">
          {[item.brand, item.ean && `EAN ${item.ean}`, `ITM8 ${item.itm8}`].filter(Boolean).join(' · ')}
        </p>
        {item.supplierCode && (
          <p className="text-xs text-muted-foreground">
            {[item.supplierName, item.supplierCode].filter(Boolean).join(' · ')}
          </p>
        )}
      </TableCell>
      <TableCell className="text-right">
        {item.soldQuantity == null ? '–' : formatQuantity(item.soldQuantity)}
      </TableCell>
      <TableCell className="text-right">
        <span className="font-semibold">{formatPrice(item.shelfPrice)}</span>
        <span className="block text-xs text-muted-foreground">
          {item.promoPrice == null ? (
            'cena zwykła'
          ) : (
            <>
              promocja{item.promoTo && ` do ${formatDay(item.promoTo)}`}
              {item.promoSource && ` · ${item.promoSource === 'LIST' ? 'lista' : 'kasa'}`}
              <span className="block">
                zwykła <span className="line-through">{formatPrice(item.regularPrice)}</span>
              </span>
            </>
          )}
        </span>
      </TableCell>
      <TableCell className="text-right">
        <span className="font-semibold">{formatPrice(item.minimumPrice)}</span>
        <span className="block text-xs text-muted-foreground">
          {item.rule === 'LEAFLET' &&
            [
              item.leafletNumber && `gazetka ${item.leafletNumber}`,
              item.leafletFrom && item.leafletTo && `${formatDay(item.leafletFrom)}–${formatDay(item.leafletTo)}`,
            ]
              .filter(Boolean)
              .join(' · ')}
          {item.rule === 'CADENCIER' &&
            (item.cadencierSource === 'TOP' ? `cadencier ${item.cadencierNumber ?? ''}` : 'CENA_CAD z kartoteki')}
          {item.rule === 'MARGIN' && (
            <>
              marża {formatPercent(item.requiredMargin)}
              {item.suggestedPrice !== item.minimumPrice && (
                <span className="block">po zaokrągleniu {formatPrice(item.suggestedPrice)}</span>
              )}
            </>
          )}
        </span>
      </TableCell>
      <TableCell className="text-right">
        <span className={cn(pill, 'text-sm', tooCheap ? RED : AMBER)}>
          {tooCheap ? '−' : '+'}
          {formatPrice(Math.abs(item.difference))}
        </span>
        <span className="block text-xs text-muted-foreground">{tooCheap ? 'za tanio' : 'za drogo'}</span>
      </TableCell>
      <TableCell className="text-right">
        {item.shelfMargin == null ? (
          <span className="text-muted-foreground">–</span>
        ) : (
          <>
            <span className={cn(below && 'font-semibold text-red-700 dark:text-red-400')}>
              {formatPercent(item.shelfMargin)}
            </span>
            <span className="block text-xs text-muted-foreground">
              {item.requiredMargin != null && `wymagana ${formatPercent(item.requiredMargin)} · `}
              zakup {formatPrice(item.purchasePrice)}
              {item.purchaseSource === 'DELIVERY' && item.lastPurchaseDate
                ? ` PZ ${formatDocumentDate(item.lastPurchaseDate)}`
                : ' z kartoteki'}
            </span>
          </>
        )}
      </TableCell>
      <TableCell className="pr-4 text-right">
        {item.lostValue == null ? (
          <span className="text-muted-foreground">–</span>
        ) : (
          <span className="font-medium">{formatMoney(item.lostValue)}</span>
        )}
      </TableCell>
      {onMark && (
        <TableCell className="px-2 pr-4">
          <ExclusionButtons article={item} reasons={['DONE', 'NOT_FIXED']} onMark={onMark} />
        </TableCell>
      )}
    </TableRow>
  )
}
