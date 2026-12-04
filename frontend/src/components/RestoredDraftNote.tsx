import { HistoryIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'

/** Pasek nad formularzem, gdy wróciły niezapisane zmiany z poprzedniego wejścia; „Odrzuć zmiany” wraca do zapisanych. */
export function RestoredDraftNote({ onDiscard }: { onDiscard: () => void }) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-amber-200 px-4 py-2.5 text-sm text-amber-950 dark:bg-amber-900/60 dark:text-amber-100">
      <span className="flex items-center gap-2">
        <HistoryIcon className="size-4 shrink-0" aria-hidden />
        Przywrócono niezapisane zmiany z poprzedniego wejścia. Zapisz kartę, żeby je zachować.
      </span>
      <Button variant="outline" size="sm" onClick={onDiscard}>
        Odrzuć zmiany
      </Button>
    </div>
  )
}
