import { Popover } from '@base-ui/react/popover'
import { BellIcon, CircleAlertIcon, CircleCheckIcon, InfoIcon, TriangleAlertIcon } from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { PendingLabelsPin } from '@/features/agent-macros/PendingLabelsPin'
import { useCurrentUser } from '@/features/auth/api'
import {
  clearToastHistory,
  markToastsSeen,
  restoreToastHistory,
  startToastHistory,
  toastAction,
  useToastHistory,
  type ToastEntry,
  type ToastTone,
} from '@/lib/toast-history'
import { cn } from '@/lib/utils'

const TONE: Record<ToastTone, { icon: typeof InfoIcon; className: string }> = {
  success: { icon: CircleCheckIcon, className: 'text-emerald-700 dark:text-emerald-300' },
  error: { icon: CircleAlertIcon, className: 'text-red-700 dark:text-red-300' },
  warning: { icon: TriangleAlertIcon, className: 'text-amber-700 dark:text-amber-300' },
  info: { icon: InfoIcon, className: 'text-sky-700 dark:text-sky-300' },
  message: { icon: InfoIcon, className: 'text-muted-foreground' },
}

type Filter = 'all' | 'problems'

function when(at: number): string {
  const date = new Date(at)
  const today = new Date()
  const sameDay = date.toDateString() === today.toDateString()
  return date.toLocaleString('pl-PL', {
    ...(sameDay ? {} : { day: 'numeric', month: 'numeric' }),
    hour: '2-digit',
    minute: '2-digit',
  })
}

/**
 * Historia powiadomień w nagłówku: wszystkie toasty z tej przeglądarki (lib/toast-history), od najnowszego. Licznik
 * na dzwonku to błędy i ostrzeżenia, których jeszcze nie przejrzano; inne nowe powiadomienia to sama kropka.
 */
export function ToastHistoryButton() {
  const me = useCurrentUser()
  const userId = me?.id
  useEffect(() => (userId ? startToastHistory(userId) : undefined), [userId])
  const { entries, seenAt } = useToastHistory()
  const [filter, setFilter] = useState<Filter>('all')
  const [open, setOpen] = useState(false)
  const navigate = useNavigate()

  const unseen = entries.filter((entry) => entry.updatedAt > seenAt)
  const problems = unseen.filter((entry) => entry.tone === 'error' || entry.tone === 'warning').length
  const shown = useMemo(
    () => (filter === 'all' ? entries : entries.filter((entry) => entry.tone === 'error' || entry.tone === 'warning')),
    [entries, filter],
  )

  const label =
    problems > 0
      ? `Powiadomienia: ${problems} błędów i ostrzeżeń`
      : unseen.length > 0
        ? `Powiadomienia: ${unseen.length} nowych`
        : 'Historia powiadomień'

  const clear = () => {
    const previous = clearToastHistory()
    toast.success('Wyczyszczono historię powiadomień', {
      action: { label: 'Przywróć', onClick: () => restoreToastHistory(previous) },
    })
  }

  return (
    <Popover.Root
      onOpenChange={(next) => {
        setOpen(next)
        if (!next) markToastsSeen()
      }}
    >
      <Popover.Trigger
        render={<Button variant="ghost" size="icon" className="relative" aria-label={label} title={label} />}
      >
        <BellIcon />
        {problems > 0 ? (
          <span className="pointer-events-none absolute -top-0.5 -right-0.5 min-w-[1.125rem] rounded-full bg-red-600 px-1 text-center text-[0.65rem] leading-[1.125rem] font-bold text-white tabular-nums ring-2 ring-background">
            {problems > 99 ? '99+' : problems}
          </span>
        ) : unseen.length > 0 ? (
          <span className="pointer-events-none absolute top-1 right-1 size-2 rounded-full bg-sky-600 ring-2 ring-background dark:bg-sky-400" />
        ) : null}
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner side="bottom" align="end" sideOffset={6} collisionPadding={12} className="z-50">
          <Popover.Popup className="flex max-h-[75vh] w-[26rem] max-w-[calc(100vw-2rem)] origin-(--transform-origin) flex-col gap-2 rounded-xl glass-float p-3 text-sm text-popover-foreground outline-none transition-[opacity,scale] duration-150 data-ending-style:scale-95 data-ending-style:opacity-0 data-starting-style:scale-95 data-starting-style:opacity-0 motion-reduce:transition-none">
            <div className="flex items-center gap-2 px-1">
              <Popover.Title className="font-semibold">Powiadomienia</Popover.Title>
              <div className="ml-auto flex rounded-md bg-muted p-0.5 text-xs" role="group" aria-label="Pokaż">
                {(
                  [
                    ['all', 'Wszystkie'],
                    ['problems', 'Błędy i ostrzeżenia'],
                  ] as const
                ).map(([value, text]) => (
                  <button
                    key={value}
                    type="button"
                    aria-pressed={filter === value}
                    onClick={() => setFilter(value)}
                    className={cn(
                      'rounded px-2 py-0.5 font-medium',
                      filter === value ? 'bg-background shadow-sm' : 'text-muted-foreground hover:text-foreground',
                    )}
                  >
                    {text}
                  </button>
                ))}
              </div>
            </div>
            <PendingLabelsPin open={open} />
            {shown.length === 0 ? (
              <p className="px-1 py-6 text-center text-muted-foreground">
                {entries.length === 0 ? 'Nie było jeszcze żadnych powiadomień.' : 'Brak błędów i ostrzeżeń.'}
              </p>
            ) : (
              <ul className="-mx-1 grid grid-cols-1 gap-0.5 overflow-x-hidden overflow-y-auto px-1">
                {shown.map((entry) => (
                  <EntryRow key={entry.key} entry={entry} fresh={entry.updatedAt > seenAt} onOpen={navigate} />
                ))}
              </ul>
            )}
            {entries.length > 0 && (
              <div className="flex items-center justify-between border-t pt-2 text-xs text-muted-foreground">
                <span>Ostatnie {entries.length} w tej przeglądarce</span>
                <Button variant="ghost" size="sm" onClick={clear}>
                  Odczytane
                </Button>
              </div>
            )}
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}

function EntryRow({ entry, fresh, onOpen }: { entry: ToastEntry; fresh: boolean; onOpen: (path: string) => void }) {
  const { icon: Icon, className } = TONE[entry.tone]
  const action = toastAction(entry.key)
  return (
    <li className={cn('flex gap-2 rounded-lg px-2 py-1.5', fresh && 'bg-sky-100 dark:bg-sky-950/60')}>
      <Icon className={cn('mt-0.5 size-4 shrink-0', className)} />
      <div className="grid min-w-0 flex-1 gap-0.5">
        <div className="flex items-baseline gap-2">
          <span className="min-w-0 flex-1 font-medium wrap-anywhere">{entry.title}</span>
          <time className="shrink-0 text-xs text-muted-foreground tabular-nums">{when(entry.at)}</time>
        </div>
        {entry.description && (
          <p className="text-xs whitespace-pre-line wrap-anywhere text-muted-foreground">{entry.description}</p>
        )}
        {(action || (entry.path && entry.path !== location.pathname)) && (
          <div className="flex flex-wrap gap-1 pt-0.5">
            {action && (
              <Button size="xs" variant="outline" onClick={action.onClick}>
                {action.label}
              </Button>
            )}
            {entry.path && entry.path !== location.pathname && (
              <Button size="xs" variant="ghost" onClick={() => onOpen(entry.path!)}>
                Przejdź do strony
              </Button>
            )}
          </div>
        )}
      </div>
    </li>
  )
}
