import { Link2Icon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import type { RecipeArticle } from '@/lib/types'

/**
 * Przypięty artykuł pod nazwą wyrobu albo składnika, a bez niego bursztynowa plakietka. Z prawem zmiany klik
 * otwiera okno przypinania.
 */
export function ArticleCell({
  article,
  canEdit,
  onLink,
}: {
  article: RecipeArticle | null
  canEdit: boolean
  onLink: () => void
}) {
  if (!article) {
    return canEdit ? (
      <button
        type="button"
        onClick={(event) => {
          event.stopPropagation()
          onLink()
        }}
        className="inline-flex items-center gap-1 rounded-md bg-amber-200 px-1.5 py-0.5 text-xs font-medium text-amber-950 transition-colors hover:bg-amber-300 dark:bg-amber-900 dark:text-amber-50 dark:hover:bg-amber-800"
      >
        <Link2Icon className="size-3" />
        bez artykułu · przypisz
      </button>
    ) : (
      <span className="inline-flex rounded-md bg-amber-200 px-1.5 py-0.5 text-xs font-medium text-amber-950 dark:bg-amber-900 dark:text-amber-50">
        bez artykułu
      </span>
    )
  }
  return (
    <span className="flex min-w-0 items-center gap-1.5 text-xs text-muted-foreground">
      <Link2Icon className="size-3 shrink-0 text-sky-700 dark:text-sky-300" aria-label="Przypięty artykuł" />
      <span className="truncate">
        {article.name}
        <span className="tabular-nums"> · ITM8 {article.itm8.replace(/^0+/, '')}</span>
      </span>
      {canEdit && (
        <Button
          variant="ghost"
          size="sm"
          className="h-6 shrink-0 px-1.5 text-xs"
          onClick={(event) => {
            event.stopPropagation()
            onLink()
          }}
        >
          Zmień
        </Button>
      )}
    </span>
  )
}
