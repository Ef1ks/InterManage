import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import type { DepositKind } from '@/lib/types'
import { cn } from '@/lib/utils'

import { depositKindLabel } from './deposit-macro'

const NONE = 'none'

type Props = {
  kinds: DepositKind[]
  value: number | null
  onChange: (code: number | null) => void
  /** Napis pozycji „bez kaucji” (makro nie zmienia pola); bez niego trzeba wybrać kod. */
  noneLabel?: string
  className?: string
  'aria-label': string
}

/** Kod kaucji z listy opakowań zwrotnych sklepu. */
export function DepositSelect({ kinds, value, onChange, noneLabel, className, 'aria-label': ariaLabel }: Props) {
  const items = [
    ...(noneLabel ? [{ value: NONE, label: noneLabel }] : []),
    ...kinds.map((kind) => ({ value: String(kind.code), label: depositKindLabel(kind) })),
  ]
  return (
    <Select
      items={items}
      value={value === null ? (noneLabel ? NONE : null) : String(value)}
      onValueChange={(next) => next && onChange(next === NONE ? null : Number(next))}
    >
      <SelectTrigger aria-label={ariaLabel} className={cn('h-8 w-64 min-w-0', className)}>
        <SelectValue placeholder="Wybierz kaucję" />
      </SelectTrigger>
      <SelectContent>
        {items.map((item) => (
          <SelectItem key={item.value} value={item.value}>
            {item.label}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  )
}
