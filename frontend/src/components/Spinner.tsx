import { LoaderCircleIcon } from 'lucide-react'

import { cn } from '@/lib/utils'

/**
 * Kręciołek „w toku”. Obraca się element HTML, nie samo SVG: obrót SVG Chrome liczy na głównym wątku, więc przy zajętej
 * stronie (odpytywanie, duża tabela) ikona stawała w miejscu. Obrót zwykłego elementu idzie na karcie graficznej.
 */
export function Spinner({ className, iconClassName }: { className?: string; iconClassName?: string }) {
  return (
    <span className={cn('inline-flex size-4 shrink-0 animate-spin will-change-transform', className)} aria-hidden>
      <LoaderCircleIcon className={cn('size-full', iconClassName)} />
    </span>
  )
}
