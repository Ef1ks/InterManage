import type { ReactNode } from 'react'
import { ArrowLeftIcon } from 'lucide-react'
import { Link, useNavigate } from 'react-router'

import { takePreviousInWindow, usePreviousInWindow } from '@/lib/window-history'
import { cn } from '@/lib/utils'

/**
 * Powrót u góry podstrony. Cofa do poprzedniego ekranu bieżącej karty aplikacji (wraca tam, skąd przyszliśmy, np. do
 * faktur KSeF, z filtrami), nigdy do innej karty; etykieta zostaje, gdy to ten sam ekran co {@code to}, inaczej
 * „Wstecz”. Gdy karta nie ma wcześniejszego ekranu (nowa karta, odświeżenie), prowadzi do {@code to}.
 */
export function BackLink({ to, children, className }: { to: string; children: ReactNode; className?: string }) {
  const navigate = useNavigate()
  const previous = usePreviousInWindow()
  const previousPath = previous?.split(/[?#]/)[0] ?? null
  const target = to.split('?')[0]

  return (
    <Link
      to={to}
      onClick={(event) => {
        if (previous && !event.metaKey && !event.ctrlKey && !event.shiftKey && event.button === 0) {
          event.preventDefault()
          const url = takePreviousInWindow()
          navigate(url ?? to)
        }
      }}
      className={cn(
        'mb-4 inline-flex w-fit items-center gap-1.5 text-sm text-muted-foreground transition-colors hover:text-foreground',
        className,
      )}
    >
      <ArrowLeftIcon className="size-4" />
      {previousPath && previousPath !== target ? 'Wstecz' : children}
    </Link>
  )
}
