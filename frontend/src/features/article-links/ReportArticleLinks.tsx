import { type ReactNode, useMemo, useState } from 'react'
import { Link2Icon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { useArticleLinkOptions } from '@/features/article-links/api'
import { ArticleLinkDialog, type LinkStore } from '@/features/article-links/ArticleLinkDialog'
import { isLocalItm8, shortItm8 } from '@/features/article-links/format'
import { ReportLinksContext, useReportLinks } from '@/features/article-links/report-links'
import { useCanAny } from '@/features/auth/api'
import { LINKING_MODULES } from '@/features/sales/modules'
import type { DateRange } from '@/features/sales/periods'
import { useCurrentStore } from '@/features/stores/current-store'
import type { ArticleLinkSource } from '@/lib/types'
import { cn } from '@/lib/utils'

type Linking = { source: ArticleLinkSource; name: string | null }

/**
 * Łączenie artykułów w raporcie kilku sklepów: przycisk stoi w wierszu ({@link ArticleLinkButton}), a okno tutaj, bo
 * po połączeniu wiersz sąsiedniego sklepu znika z tabeli, a okno ma zostać do połączenia z kolejnym sklepem.
 * {@code stores}: sklepy raportu bez bieżącego; puste (raport jednego sklepu) = przycisków nie ma.
 */
export function ReportArticleLinks({
  storeId,
  stores,
  range,
  children,
}: {
  storeId: string
  stores: LinkStore[]
  range: DateRange
  children: ReactNode
}) {
  const canEdit = useCanAny(LINKING_MODULES, 'EDIT')
  const [linking, setLinking] = useState<Linking | null>(null)
  const active = stores.length > 0
  const value = useMemo(
    () =>
      active
        ? { canEdit, open: (source: ArticleLinkSource, name: string | null) => setLinking({ source, name }) }
        : null,
    [active, canEdit],
  )
  return (
    <ReportLinksContext value={value}>
      {children}
      {active && linking && (
        <LinkDialog
          key={`${linking.source.storeId}:${linking.source.itm8}`}
          storeId={storeId}
          stores={stores}
          range={range}
          linking={linking}
          canEdit={canEdit}
          onClose={() => setLinking(null)}
        />
      )}
    </ReportLinksContext>
  )
}

function LinkDialog({
  storeId,
  stores,
  range,
  linking,
  canEdit,
  onClose,
}: {
  storeId: string
  stores: LinkStore[]
  range: DateRange
  linking: Linking
  canEdit: boolean
  onClose: () => void
}) {
  const { source } = linking
  const current = useCurrentStore()
  const all: LinkStore[] = [{ id: storeId, number: current?.number ?? '', name: current?.name ?? '' }, ...stores]
  const options = useArticleLinkOptions(storeId, {
    source: source.storeId,
    itm8: source.itm8,
    stores: all.map((store) => store.id),
    range,
  })
  const targets = options.data?.targets ?? []
  return (
    <ArticleLinkDialog
      storeId={storeId}
      open
      onOpenChange={(open) => !open && onClose()}
      canEdit={canEdit}
      loading={options.isPending}
      error={options.isError && !options.data ? () => void options.refetch() : undefined}
      keepOpen
      source={{
        store: options.data?.store ?? all.find((store) => store.id === source.storeId) ?? all[0],
        item: options.data?.item ?? { itm8: source.itm8, name: linking.name },
      }}
      linked={targets.flatMap(({ store, linked, linkId }) =>
        linked && linkId ? [{ store, item: linked, linkId }] : [],
      )}
      same={targets.flatMap(({ store, same }) => (same ? [{ store, item: same }] : []))}
      targets={targets.flatMap(({ store, linked, same, candidates }) =>
        linked || same
          ? []
          : [{ store, candidates: candidates.map((item) => ({ ...item, hint: item.hint ?? undefined })) }],
      )}
    />
  )
}

/**
 * Przycisk łączenia w wierszu artykułu (wiersz ma klasę {@code group}). Połączony jest niebieski i zawsze widoczny,
 * lokalny kod bez połączenia też zawsze widoczny (bez połączenia stoi w raporcie osobno dla każdego sklepu), a
 * krajowy dopiero po najechaniu, bo sklepy łączą się po nim same.
 */
export function ArticleLinkButton({ link, name }: { link: ArticleLinkSource | null | undefined; name: string | null }) {
  const links = useReportLinks()
  if (!links || !link || !(link.linked || (links.canEdit && link.missing))) return null
  const label = link.linked ? 'Połączony z artykułem innego sklepu' : 'Połącz z tym samym towarem w innym sklepie'
  return (
    <Button
      type="button"
      variant="ghost"
      size="icon-xs"
      aria-label={`${label}: ${name ?? shortItm8(link.itm8)}`}
      title={label}
      onClick={(event) => {
        event.stopPropagation()
        links.open(link, name)
      }}
      className={cn(
        '-my-0.5 shrink-0',
        link.linked
          ? 'text-sky-700 dark:text-sky-300'
          : isLocalItm8(link.itm8)
            ? 'text-amber-700 dark:text-amber-300'
            : 'text-muted-foreground opacity-0 group-hover:opacity-100 focus-visible:opacity-100 pointer-coarse:opacity-100',
      )}
    >
      <Link2Icon />
    </Button>
  )
}
