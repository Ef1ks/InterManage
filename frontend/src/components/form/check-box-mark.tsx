import { CheckIcon, MinusIcon } from 'lucide-react'

import { cn } from '@/lib/utils'

/**
 * Pole wyboru rysowane w wierszu listy (drzewo nomenklatury, lista wielokrotnego wyboru), żeby od razu było widać,
 * że pozycje się zaznacza, także kilka naraz przeciągnięciem. `implied`: zaznaczone przez rodzica (jaśniejsze).
 */
export function CheckBoxMark({ state, implied = false }: { state: boolean | 'mixed'; implied?: boolean }) {
  return (
    <span
      aria-hidden
      className={cn(
        'grid size-4 shrink-0 place-items-center rounded-[0.3rem] border transition-colors duration-100',
        state === false && 'border-input bg-background dark:bg-input/30',
        state === 'mixed' && 'border-primary bg-primary text-primary-foreground',
        state === true && !implied && 'border-primary bg-primary text-primary-foreground',
        state === true && implied && 'border-primary/50 bg-primary/50 text-primary-foreground',
      )}
    >
      {state === true && <CheckIcon className="size-3" strokeWidth={3} />}
      {state === 'mixed' && <MinusIcon className="size-3" strokeWidth={3} />}
    </span>
  )
}
