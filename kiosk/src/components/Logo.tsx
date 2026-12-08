import { Image, View, type ImageStyle } from 'react-native'

import { LOGO_FRAMES, LOGO_PIECES, type LogoPiece, type LogoVariant } from '@/components/logo-pieces'
import { useTheme } from '@/lib/theme'

export { LOGO_FRAMES, LOGO_PIECES, type LogoPiece, type LogoVariant }

/** Kawałki danego wariantu logo. */
export function piecesOf(variant: LogoVariant) {
  return LOGO_PIECES.filter((piece) => piece.variants.includes(variant))
}

/** Szerokość do wysokości kadru wariantu. */
export function logoRatio(variant: LogoVariant) {
  const frame = LOGO_FRAMES[variant]
  return frame.w / frame.h
}

/** Położenie kawałka w % kadru wariantu. */
export function pieceStyle(piece: LogoPiece, variant: LogoVariant): ImageStyle {
  const frame = LOGO_FRAMES[variant]
  return {
    position: 'absolute',
    left: `${((piece.box.x - frame.x) / frame.w) * 100}%`,
    top: `${((piece.box.y - frame.y) / frame.h) * 100}%`,
    width: `${(piece.box.w / frame.w) * 100}%`,
    height: `${(piece.box.h / frame.h) * 100}%`,
  }
}

/**
 * Logo retilo z kawałków (`logo-pieces.ts`, wygenerowane z `frontend/public/retilo`). Kawałki są białe, kolor daje
 * `tintColor` z motywu, więc to samo logo działa w jasnym i ciemnym. `plain`: sam napis, `text`: z hasłem (logowanie),
 * `full`: retilo.app z pasem (animacja startowa). `width` w punktach, wysokość wynika z proporcji.
 */
export function Logo({ width, variant = 'plain' }: { width: number; variant?: LogoVariant }) {
  const t = useTheme()
  return (
    <View
      accessible
      accessibilityRole="image"
      accessibilityLabel={variant === 'text' ? 'retilo — Twój sklep. Zawsze pod ręką.' : 'retilo'}
      style={{ width, height: width / logoRatio(variant) }}
    >
      {piecesOf(variant).map((piece) => (
        <Image
          key={piece.id}
          source={piece.source}
          resizeMode="stretch"
          style={[pieceStyle(piece, variant), { tintColor: t.logo[piece.tone] }]}
        />
      ))}
    </View>
  )
}
