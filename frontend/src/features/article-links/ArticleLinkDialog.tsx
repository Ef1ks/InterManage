import { useMemo, useState } from 'react'
import { Link2Icon, Unlink2Icon } from 'lucide-react'

import { SearchableSelectField, SegmentedField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useArticleLinks } from '@/features/article-links/api'
import { brandKeys, brandOptions, isMeat } from '@/features/article-links/brands'
import { shortItm8 } from '@/features/article-links/format'
import { cn } from '@/lib/utils'

export type LinkStore = { id: string; number: string; name: string }
export type LinkItem = {
  itm8: string
  name: string | null
  brand?: string | null
  /** Kod nomenklatury (wystarczy rejon): przy mięsie (24, 46) najpierw wybiera się markę. */
  nomenclature?: string | null
  hint?: string
}

/** Wartość pola „Marka” dla wszystkich marek (klucze marek są niepuste). */
const ALL_BRANDS = ''

/**
 * Sklep, w którym wiersz nie ma połączonego artykułu, z artykułami tego sklepu do wyboru. {@code matched}: artykuł
 * dopasowany teraz bez połączenia (np. po tym samym EAN-ie); połączenie go zastąpi.
 */
export type LinkTarget = { store: LinkStore; candidates: LinkItem[]; matched?: LinkItem }

export type ExistingLink = { store: LinkStore; item: LinkItem; linkId: string }

const normalize = (text: string) =>
  text
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/ł/gi, 'l')
    .toUpperCase()
    .split(/[^A-Z0-9]+/)
    .filter((word) => word.length >= 2)

/**
 * Jak bardzo nazwa kandydata przypomina nazwę artykułu: udział słów artykułu, które mają w kandydacie słowo o tych
 * samych trzech pierwszych znakach (sklepy skracają nazwy różnie: „KARKOWKA B/K” i „KARK. BEZ KOSCI”).
 */
function similarity(source: string[], candidate: string | null) {
  if (source.length === 0 || !candidate) return 0
  const words = normalize(candidate)
  let score = 0
  for (const word of source) {
    if (words.includes(word)) score += 1
    else if (word.length >= 3 && words.some((other) => other.slice(0, 3) === word.slice(0, 3))) score += 0.6
  }
  return score / source.length
}

/**
 * Łączy artykuł jednego sklepu z tym samym towarem w innym sklepie, który ma inne kody i nazwę. Połączenie zapisuje
 * się w bazie i od razu działa w raporcie lady, w porównaniu cen mięsa i w artykułach w sklepach, w obie strony.
 * <p>
 * Przy mięsie (rejony 24 i 46) marka to gatunek, a nazwy się powtarzają (łopatka wieprzowa i wołowa), więc marka
 * artykułu jest od razu wybrana i dopiero w niej szuka się nazwy. Poza mięsem marka tylko przesuwa kandydata wyżej.
 */
export function ArticleLinkDialog({
  storeId,
  open,
  onOpenChange,
  source,
  linked,
  targets,
  canEdit,
  loading = false,
  error,
  same = [],
  keepOpen = false,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  source: { store: LinkStore; item: LinkItem }
  linked: ExistingLink[]
  targets: LinkTarget[]
  canEdit: boolean
  /** Kandydaci jeszcze się wczytują (raport ze stronami pobiera ich z serwera po otwarciu okna). */
  loading?: boolean
  /** Kandydaci się nie wczytali: ponowienie. */
  error?: () => void
  /** Sklepy z tym samym krajowym kodem: raporty łączą je same, więc nie ma czego łączyć. */
  same?: { store: LinkStore; item: LinkItem }[]
  /** Okno wczytuje połączenia samo, więc po połączeniu z jednym z kilku sklepów zostaje na następny. */
  keepOpen?: boolean
}) {
  const links = useArticleLinks(storeId)
  const [targetId, setTargetId] = useState<string | null>(null)
  const [search, setSearch] = useState('')
  /** `null` = marka dobrana sama; wybór zostaje przy zmianie sklepu, jeśli tamten sklep ma tę markę. */
  const [chosenBrand, setChosenBrand] = useState<string | null>(null)
  const target = targets.find((item) => item.store.id === targetId) ?? targets[0]

  const sourceWords = useMemo(() => normalize(source.item.name ?? ''), [source.item.name])
  const sourceBrands = useMemo(
    () => brandKeys(source.item.brand, source.item.nomenclature),
    [source.item.brand, source.item.nomenclature],
  )
  const brands = useMemo(() => brandOptions(target?.candidates ?? [], sourceBrands), [target, sourceBrands])
  // Marka mięsa wybrana od razu, gdy sklep ma ją wśród artykułów do połączenia.
  const suggestedBrand = brands.find((option) => option.meat && option.same)?.value ?? ALL_BRANDS
  const brand =
    chosenBrand != null && (chosenBrand === ALL_BRANDS || brands.some((option) => option.value === chosenBrand))
      ? chosenBrand
      : suggestedBrand
  const brandMissing =
    Boolean(source.item.brand) &&
    isMeat(source.item.nomenclature) &&
    brands.length > 0 &&
    !brands.some((option) => option.same)

  const candidates = useMemo(() => {
    if (!target) return []
    const words = normalize(search)
    return target.candidates
      .map((item) => {
        const keys = brandKeys(item.brand, item.nomenclature ?? '')
        return {
          item,
          keys,
          sameBrand: keys.some((key) => sourceBrands.includes(key)),
          score: similarity(sourceWords, item.name),
        }
      })
      .filter(({ item, keys }) => {
        if (brand !== ALL_BRANDS && !keys.includes(brand)) return false
        if (words.length === 0) return true
        const haystack = normalize(`${item.name ?? ''} ${item.brand ?? ''} ${shortItm8(item.itm8)}`)
        return words.every((word) => haystack.some((other) => other.startsWith(word)))
      })
      .sort(
        (a, b) =>
          // Ta sama nazwa z inną marką (łopatka wołowa przy wieprzowej) nie może stać wyżej niż właściwa.
          Number(b.sameBrand && b.score > 0) - Number(a.sameBrand && a.score > 0) ||
          b.score - a.score ||
          (a.item.name ?? '').localeCompare(b.item.name ?? '', 'pl'),
      )
  }, [target, search, sourceWords, sourceBrands, brand])

  const close = () => onOpenChange(false)
  const afterLink = () => {
    const next = targets.find((item) => item.store.id !== target?.store.id)
    if (!keepOpen || !next) return close()
    setTargetId(next.store.id)
    setSearch('')
    setChosenBrand(null)
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-5 p-6 *:min-w-0 sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Połącz artykuły sklepów</DialogTitle>
          <DialogDescription>
            Każdy sklep ma własne kody i nazwy (towar na wagę ma inny kod wagi w każdym sklepie). Połączony artykuł
            raporty porównujące sklepy pokazują w jednym wierszu, także później i w obu sklepach.
          </DialogDescription>
        </DialogHeader>

        <ArticleLine store={source.store} item={source.item} emphasis />

        {linked.length > 0 && (
          <section className="space-y-2">
            <h3 className="text-sm font-medium">Połączony z</h3>
            <ul className="divide-y rounded-lg border">
              {linked.map((entry) => (
                <li key={entry.linkId} className="flex items-center gap-3 px-3 py-2">
                  <ArticleLine store={entry.store} item={entry.item} />
                  {canEdit && (
                    <Button
                      variant="outline"
                      size="sm"
                      className="ml-auto shrink-0"
                      disabled={links.pending}
                      onClick={() =>
                        links.unlink(
                          entry.linkId,
                          entry.item.name ?? shortItm8(entry.item.itm8),
                          keepOpen ? undefined : close,
                        )
                      }
                    >
                      <Unlink2Icon />
                      Odłącz
                    </Button>
                  )}
                </li>
              ))}
            </ul>
          </section>
        )}

        {same.length > 0 && (
          <section className="space-y-2">
            <h3 className="text-sm font-medium">Ten sam kod, raport łączy go sam</h3>
            <ul className="divide-y rounded-lg border">
              {same.map((entry) => (
                <li key={entry.store.id} className="px-3 py-2">
                  <ArticleLine store={entry.store} item={entry.item} />
                </li>
              ))}
            </ul>
          </section>
        )}

        {error && (
          <div className="rounded-lg bg-muted px-3 py-6 text-center text-sm">
            <p>Nie udało się wczytać artykułów sklepów.</p>
            <Button variant="outline" size="sm" className="mt-3" onClick={error}>
              Spróbuj ponownie
            </Button>
          </div>
        )}

        {canEdit && loading && <LoadingPanel className="h-48 rounded-lg" />}

        {canEdit && !loading && target && (
          <section className="space-y-3">
            <div className="flex flex-wrap items-end justify-between gap-3">
              <h3 className="text-sm font-medium">Ten sam towar w sklepie {target.store.number}</h3>
              {targets.length > 1 && (
                <SegmentedField
                  label="Sklep"
                  options={targets.map((item) => ({ value: item.store.id, label: item.store.number }))}
                  value={target.store.id}
                  onChange={(value) => setTargetId(value)}
                />
              )}
            </div>
            {target.matched && (
              <div className="space-y-1">
                <p className="text-xs text-muted-foreground">
                  Teraz bez połączenia (ten sam EAN). Jeśli to inny towar, połącz właściwy artykuł:
                </p>
                <ArticleLine store={target.store} item={target.matched} />
              </div>
            )}
            <div className={cn('grid gap-2', brands.length > 0 && 'sm:grid-cols-[14rem_minmax(0,1fr)]')}>
              {brands.length > 0 && (
                <SearchableSelectField
                  label="Marka"
                  options={[
                    { value: ALL_BRANDS, label: `Wszystkie marki (${target.candidates.length})` },
                    ...brands.map((option) => ({ value: option.value, label: `${option.label} (${option.count})` })),
                  ]}
                  value={brand}
                  onChange={setChosenBrand}
                />
              )}
              <SearchInput
                value={search}
                onChange={setSearch}
                placeholder="Szukaj po nazwie albo ITM8"
                className="[&_input]:h-12"
                autoFocus
              />
            </div>
            {brandMissing && (
              <p className="text-xs text-amber-800 dark:text-amber-300">
                Sklep {target.store.number} nie ma do połączenia artykułu marki {source.item.brand}. Sprawdź markę,
                zanim połączysz.
              </p>
            )}
            {candidates.length === 0 ? (
              <div className="rounded-lg bg-muted px-3 py-6 text-center text-sm text-muted-foreground">
                <p>
                  {target.candidates.length === 0
                    ? `Sklep ${target.store.number} nie ma w tym okresie artykułu bez odpowiednika.`
                    : brand === ALL_BRANDS
                      ? 'Nic nie pasuje do wyszukiwania.'
                      : 'W tej marce nic nie pasuje do wyszukiwania.'}
                </p>
                {brand !== ALL_BRANDS && target.candidates.length > 0 && (
                  <Button variant="outline" size="sm" className="mt-3" onClick={() => setChosenBrand(ALL_BRANDS)}>
                    Szukaj we wszystkich markach
                  </Button>
                )}
              </div>
            ) : (
              <ul className="max-h-[50vh] divide-y overflow-y-auto rounded-lg border">
                {candidates.map(({ item, score, sameBrand }, index) => (
                  <li key={item.itm8} className="flex items-center gap-3 px-3 py-2 hover:bg-muted">
                    <ArticleLine item={item} />
                    {index === 0 &&
                      score >= 0.5 &&
                      search === '' &&
                      (sameBrand || !source.item.brand || !isMeat(item.nomenclature)) && (
                        <span className="shrink-0 rounded-md bg-sky-200 max-sm:hidden px-1.5 py-0.5 text-xs font-medium text-sky-950 dark:bg-sky-900 dark:text-sky-100">
                          najbardziej podobny
                        </span>
                      )}
                    <Button
                      size="sm"
                      className="ml-auto shrink-0"
                      disabled={links.pending}
                      onClick={() =>
                        links.link(
                          {
                            storeId: source.store.id,
                            itm8: source.item.itm8,
                            linkedStoreId: target.store.id,
                            linkedItm8: item.itm8,
                          },
                          `${source.item.name ?? shortItm8(source.item.itm8)} = ${item.name ?? shortItm8(item.itm8)} (${target.store.number})`,
                          afterLink,
                        )
                      }
                    >
                      <Link2Icon />
                      Połącz
                    </Button>
                  </li>
                ))}
              </ul>
            )}
          </section>
        )}
      </DialogContent>
    </Dialog>
  )
}

function ArticleLine({ store, item, emphasis }: { store?: LinkStore; item: LinkItem; emphasis?: boolean }) {
  return (
    <div className={cn('min-w-0', emphasis && 'rounded-lg bg-muted px-3 py-2')}>
      <p className="flex min-w-0 items-baseline gap-1.5 text-sm">
        {store && <span className="shrink-0 font-semibold tabular-nums">{store.number}</span>}
        <span className={cn('min-w-0 truncate', emphasis && 'font-semibold')} title={item.name ?? undefined}>
          {item.name ?? 'Brak nazwy w kartotece'}
        </span>
        {/* Marka obok nazwy i bez skracania: przy mięsie to ona odróżnia łopatkę wieprzową od wołowej. */}
        {item.brand && <span className="shrink-0 text-muted-foreground">{item.brand}</span>}
      </p>
      <p className="truncate text-xs text-muted-foreground tabular-nums">
        {/* Marka mięsa bywa nazwą podrodziny (WIEPRZOWE), więc bez powtórzeń. */}
        {[`ITM8 ${shortItm8(item.itm8)}`, item.hint !== item.brand && item.hint].filter(Boolean).join(' · ')}
      </p>
    </div>
  )
}
