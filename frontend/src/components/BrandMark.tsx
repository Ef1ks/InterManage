import { RetiloLogo } from '@/components/RetiloLogo'
import { cn } from '@/lib/utils'

/**
 * Znak aplikacji w lewym górnym rogu: kwadratowa ikona (favicon.svg) zawsze w tym samym miejscu, a przy rozwiniętym
 * menu obok niej napis retilo, więc zwijanie i rozwijanie menu nie przesuwa logo. Ikona jest bezpośrednim dzieckiem
 * `[data-brand-mark]`, bo na nią ląduje animacja po zalogowaniu (`LoginIntro`). Jedyne miejsce, gdzie czerwień marki
 * gra pierwsze skrzypce.
 */
export function BrandMark({ className }: { className?: string }) {
  return (
    <div data-brand-mark className={cn('flex items-center gap-2.5', className)}>
      <img src="/favicon.svg" alt="retilo" className="size-8 shrink-0" />
      <RetiloLogo className="h-5 w-auto rail:hidden" />
    </div>
  )
}
