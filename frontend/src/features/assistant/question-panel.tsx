import type { ReactNode } from 'react'

import { Button } from '@/components/ui/button'

/**
 * Jedno pytanie nad polem tekstu: tytuł, przewijana treść i odpowiedzi zawsze na widoku. „Nie” odkłada pytanie (da się
 * je przywrócić w rozmowie).
 */
export function QuestionPanel({
  title,
  children,
  actions,
  note,
  onDecline,
  declineLabel = 'Nie',
}: {
  title: string
  children?: ReactNode
  actions: ReactNode
  note?: string
  onDecline: () => void
  declineLabel?: string
}) {
  return (
    <section aria-label={title} className="flex min-h-0 flex-col gap-3">
      <h3 className="font-medium text-pretty">{title}</h3>
      {children && <div className="max-h-[32svh] min-h-0 overflow-y-auto">{children}</div>}
      <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
        <div className="flex flex-wrap items-center gap-2">
          {actions}
          <Button variant="ghost" onClick={onDecline}>
            {declineLabel}
          </Button>
        </div>
        {note && <p className="min-w-0 flex-1 basis-64 text-xs text-muted-foreground">{note}</p>}
      </div>
    </section>
  )
}
