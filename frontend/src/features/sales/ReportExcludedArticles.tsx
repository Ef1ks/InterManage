import { useState } from 'react'
import { BanIcon, CheckIcon, EyeOffIcon, LockIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { useCan } from '@/features/auth/api'
import { EXCLUSION_MODULES } from '@/features/sales/modules'
import { useExcludeReportArticles, useRemoveReportExcluded, useReportExcludedArticles } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import type { ArticleExclusionReason, ArticleExclusionReport, ReportExcludedArticle } from '@/lib/types'
import { cn } from '@/lib/utils'

const EXCLUSION_REASONS: Record<
  ArticleExclusionReason,
  { label: string; done: string; icon: typeof CheckIcon; badge: string }
> = {
  DONE: {
    label: 'Zrobione',
    done: 'Oznaczono jako zrobione',
    icon: CheckIcon,
    badge: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
  },
  NOT_FIXED: {
    label: 'Nie poprawiamy',
    done: 'Oznaczono: nie poprawiamy',
    icon: BanIcon,
    badge: 'bg-zinc-300 text-zinc-950 dark:bg-zinc-700/70 dark:text-zinc-100',
  },
  BLOCKED: {
    label: 'Zablokuj w zerówkach',
    done: 'Zablokowano w zerówkach',
    icon: LockIcon,
    badge: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
  },
}

const errorText = (error: unknown) =>
  error instanceof ApiError ? error.message : 'Nie udało się zmienić listy zdjętych artykułów'

type Article = { itm8: string; name: string | null }

/**
 * Zdejmowanie artykułów z raportu z powodem i toastem „Cofnij”. {@code hidden}: artykuły zdjęte w tej chwili, żeby
 * zniknęły z tabeli od razu, zanim raport policzy się od nowa.
 */
export function useArticleExclusion(storeId: string, report: ArticleExclusionReport) {
  const canEdit = useCan(EXCLUSION_MODULES[report])
  const exclude = useExcludeReportArticles(storeId, report)
  const remove = useRemoveReportExcluded(storeId, report)
  const [hidden, setHidden] = useState<ReadonlySet<string>>(new Set())

  const mark = (articles: Article[], reason: ArticleExclusionReason) => {
    const itm8s = articles.map((article) => article.itm8)
    setHidden((current) => new Set([...current, ...itm8s]))
    const restoreHidden = () => setHidden((current) => new Set([...current].filter((itm8) => !itm8s.includes(itm8))))
    exclude.mutate(
      { itm8s, reason },
      {
        onError: (error) => {
          restoreHidden()
          toast.error(errorText(error))
        },
        onSuccess: (created) =>
          toast.success(
            articles.length === 1
              ? `${EXCLUSION_REASONS[reason].done}: ${articles[0].name ?? articles[0].itm8.replace(/^0+/, '')}`
              : `${EXCLUSION_REASONS[reason].done}: ${articles.length} art.`,
            {
              action: {
                label: 'Cofnij',
                onClick: () => {
                  restoreHidden()
                  created.forEach((item) =>
                    remove.mutate(item.id, { onError: (error) => toast.error(errorText(error)) }),
                  )
                },
              },
            },
          ),
      },
    )
  }

  return { canEdit, hidden, mark }
}

/** Przyciski powodów przy wierszu raportu (każdy z dostępem do raportu). */
export function ExclusionButtons({
  article,
  reasons,
  onMark,
}: {
  article: Article
  reasons: ArticleExclusionReason[]
  onMark: (articles: Article[], reason: ArticleExclusionReason) => void
}) {
  return (
    <div className="flex items-center justify-end gap-0.5">
      {reasons.map((reason) => {
        const { label, icon: Icon } = EXCLUSION_REASONS[reason]
        return (
          <Button
            key={reason}
            variant="ghost"
            size="icon-xs"
            title={label}
            aria-label={`${label}: ${article.name ?? article.itm8}`}
            className="text-muted-foreground hover:text-foreground"
            onClick={() => onMark([article], reason)}
          >
            <Icon />
          </Button>
        )
      })}
    </div>
  )
}

/** Lista zdjętych z raportu z przywracaniem; przycisk widać, gdy jest na niej co najmniej jeden artykuł. */
export function ReportExcludedDialog({
  storeId,
  report,
  title,
  description,
}: {
  storeId: string
  report: ArticleExclusionReport
  title: string
  description: string
}) {
  const excluded = useReportExcludedArticles(storeId, report)
  const remove = useRemoveReportExcluded(storeId, report)
  const exclude = useExcludeReportArticles(storeId, report)
  const canEdit = useCan(EXCLUSION_MODULES[report])
  const [open, setOpen] = useState(false)
  const items = excluded.data ?? []
  if (items.length === 0 && !open) return null

  const bringBack = (item: ReportExcludedArticle) =>
    remove.mutate(item.id, {
      onError: (error) => toast.error(errorText(error)),
      onSuccess: () =>
        toast.success(`Wróciło do raportu: ${item.name ?? item.itm8}`, {
          action: {
            label: 'Cofnij',
            onClick: () =>
              exclude.mutate(
                { itm8s: [item.itm8], reason: item.reason },
                { onError: (error) => toast.error(errorText(error)) },
              ),
          },
        }),
    })

  return (
    <>
      <Button variant="outline" size="lg" onClick={() => setOpen(true)}>
        <EyeOffIcon />
        {title} ({items.length})
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-4 p-6 sm:max-w-2xl">
          <DialogHeader>
            <DialogTitle className="text-lg">{title}</DialogTitle>
            <DialogDescription>{description}</DialogDescription>
          </DialogHeader>
          {items.length === 0 ? (
            <p className="py-6 text-center text-sm text-muted-foreground">Lista jest pusta.</p>
          ) : (
            <ul className="divide-y">
              {items.map((item) => (
                <li key={item.id} className="flex flex-wrap items-center gap-x-4 gap-y-1 py-2 text-sm">
                  <div className="min-w-0 flex-1 basis-64">
                    <p className="font-medium">
                      {item.name ?? 'Bez nazwy'}
                      {item.brand && <span className="ml-1.5 font-normal text-muted-foreground">{item.brand}</span>}
                      <ArticleStatsButton article={item} className="ml-1" />
                    </p>
                    <p className="flex flex-wrap items-center gap-x-1.5 text-xs text-muted-foreground tabular-nums">
                      <Badge className={cn(EXCLUSION_REASONS[item.reason].badge)}>
                        {item.reason === 'BLOCKED' ? 'Zablokowany' : EXCLUSION_REASONS[item.reason].label}
                      </Badge>
                      ITM8 {item.itm8.replace(/^0+/, '')}
                      {item.ean && ` · EAN ${item.ean}`} · {new Date(item.excludedAt).toLocaleDateString('pl-PL')}
                      {item.excludedBy && ` · ${item.excludedBy}`}
                    </p>
                  </div>
                  {canEdit && (
                    <Button variant="outline" size="sm" onClick={() => bringBack(item)}>
                      Przywróć do raportu
                    </Button>
                  )}
                </li>
              ))}
            </ul>
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}
