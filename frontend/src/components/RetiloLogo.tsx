import { useId, type SVGProps } from 'react'

import { cn } from '@/lib/utils'

import {
  LOGO_APP_PATH,
  LOGO_FRAMES,
  LOGO_PIECES,
  type LogoPiece,
  type LogoTone,
  type LogoVariant,
} from './retilo-logo-data'

/** Kolory jak w plikach `public/retilo` (black = jasny motyw, white = ciemny). */
const TONE: Record<LogoTone, string> = {
  ink: 'fill-[#0B0C0E] dark:fill-white',
  muted: 'fill-[#505257] dark:fill-[#B0B4B6]',
  brand: 'fill-[#C71E2E] dark:fill-[#D62839]',
}

const LABEL: Record<LogoVariant, string> = {
  plain: 'retilo',
  text: 'retilo — Twój sklep. Zawsze pod ręką.',
  full: 'retilo.app',
}

type Props = {
  /** `plain`: sam napis (pasek aplikacji), `text`: z hasłem (logowanie, aktywacja), `full`: retilo.app z pasem. */
  variant?: LogoVariant
  className?: string
  /** Dodatkowe atrybuty każdej litery (animacja startowa). */
  pieceProps?: (piece: LogoPiece) => SVGProps<SVGPathElement>
}

/**
 * Logo Retilo rysowane w kodzie z tych samych ścieżek co `public/retilo/*.svg` (`retilo-logo-data.ts`), więc samo
 * zmienia kolory z motywem i da się je animować literami. Wysokość z klasy (np. `h-6 w-auto`), proporcje z kadru.
 */
export function RetiloLogo({ variant = 'plain', className, pieceProps }: Props) {
  const maskId = useId()
  const frame = LOGO_FRAMES[variant]
  const pieces = LOGO_PIECES.filter((piece) => piece.variants.includes(variant))
  return (
    <svg
      viewBox={`${frame.x} ${frame.y} ${frame.w} ${frame.h}`}
      role="img"
      aria-label={LABEL[variant]}
      className={cn('shrink-0 overflow-visible', className)}
    >
      {variant === 'full' && (
        <defs>
          <mask id={maskId} maskUnits="userSpaceOnUse" x="0" y="0" width="500" height="172">
            <rect width="500" height="172" fill="#fff" />
            <path d={LOGO_APP_PATH} fill="#000" stroke="#000" strokeWidth={7} strokeLinejoin="round" />
          </mask>
        </defs>
      )}
      {pieces.map((piece) => {
        const path = (
          <path
            key={piece.id}
            d={piece.d}
            fillRule={piece.evenOdd ? 'evenodd' : undefined}
            className={TONE[piece.tone]}
            {...pieceProps?.(piece)}
          />
        )
        // Maska na grupie, nie na samym pasie: wycięcie wokół „app” stoi w miejscu, gdy pas się rozciąga.
        return piece.masked ? (
          <g key={piece.id} mask={`url(#${maskId})`}>
            {path}
          </g>
        ) : (
          path
        )
      })}
    </svg>
  )
}
