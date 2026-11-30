import { useState } from 'react'
import { LayersIcon, PrinterIcon, RectangleHorizontalIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { ApiError } from '@/lib/api'

import { printShelfLabels } from './api'

const OPTIONS = [
  {
    shelves: false,
    label: 'Tylko regały',
    hint: 'Jedna naklejka na regał, półkę wybiera się cyfrą na kolektorze',
    icon: RectangleHorizontalIcon,
  },
  {
    shelves: true,
    label: 'Regały i każda półka',
    hint: 'Dodatkowo naklejka na każdą półkę i część palety',
    icon: LayersIcon,
  },
]

/** Wydruk kodów do naklejenia: wskazane regały, palety albo alejki (bez nich cała mapa). */
export function PrintLabelsButton({
  storeId,
  elementIds = [],
  label,
  size = 'default',
  variant = 'outline',
  className,
}: {
  storeId: string
  elementIds?: string[]
  label: string
  size?: 'default' | 'sm' | 'xs'
  variant?: 'outline' | 'ghost'
  className?: string
}) {
  const [pending, setPending] = useState(false)

  const run = (shelves: boolean) => {
    setPending(true)
    printShelfLabels(storeId, elementIds, shelves)
      .catch((error) =>
        toast.error(error instanceof ApiError ? error.message : 'Nie udało się przygotować wydruku kodów.'),
      )
      .finally(() => setPending(false))
  }

  return (
    <DropdownMenu>
      <DropdownMenuTrigger render={<Button variant={variant} size={size} loading={pending} className={className} />}>
        <PrinterIcon data-icon="inline-start" />
        {label}
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-72">
        {OPTIONS.map(({ shelves, label: option, hint, icon: Icon }) => (
          <DropdownMenuItem key={option} onClick={() => run(shelves)} className="items-start gap-2.5 py-2">
            <Icon className="mt-0.5" />
            <span className="grid">
              <span>{option}</span>
              <span className="text-xs text-muted-foreground">{hint}</span>
            </span>
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}
