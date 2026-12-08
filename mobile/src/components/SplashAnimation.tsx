import * as NativeSplash from 'expo-splash-screen'
import { useEffect, useRef, useState } from 'react'
import { AccessibilityInfo, Animated, Easing, Pressable, StyleSheet, useWindowDimensions } from 'react-native'

import { LOGO_FRAMES, logoRatio, pieceStyle, piecesOf, type LogoPiece } from '@/components/Logo'
import { useTheme } from '@/lib/theme'

// Te same czasy i krzywe co animacja w przeglądarce (frontend/src/index.css, klatki splash-*).
const STAGGER = 55
const BAR_DELAY = 480
const RISE_DELAY = 600
const ACCENT_DELAY = 820
const SLIDE = 760
const BAR = 620
const RISE = 520
const ACCENT = 420
/** Od startu do zniknięcia: wjazd ok. 1,2 s, chwila na przeczytanie, potem wyjście. */
const HOLD_UNTIL = 1650
const EXIT = 420
/** Najdłużej tyle czekamy na wczytanie kawałków, zanim ruszy animacja. */
const LOAD_TIMEOUT = 1500

const SLIDE_EASING = Easing.bezier(0.16, 1, 0.3, 1)
const ACCENT_EASING = Easing.bezier(0.34, 1.56, 0.64, 1)
const EXIT_EASING = Easing.bezier(0.4, 0, 1, 1)

/** Pełne logo retilo.app, jak animacja w przeglądarce. */
const PIECES = piecesOf('full')

function delayOf(piece: LogoPiece) {
  if (piece.motion === 'bar') return BAR_DELAY
  if (piece.motion === 'rise') return RISE_DELAY + piece.order * STAGGER
  if (piece.motion === 'accent') return ACCENT_DELAY + piece.order * 90
  return piece.order * STAGGER
}

function durationOf(piece: LogoPiece) {
  if (piece.motion === 'bar') return BAR
  if (piece.motion === 'rise') return RISE
  if (piece.motion === 'accent') return ACCENT
  return SLIDE
}

/**
 * Animacja startowa jak na stronie: logo retilo.app na pełny ekran składa się z kawałków („ret” wjeżdża z lewej, „ilo”
 * z prawej, potem pas, „app” i kropki), ok. 2 s przy każdym uruchomieniu aplikacji. Aplikacja ładuje się pod spodem,
 * dotknięcie pomija, przy ograniczonym ruchu animacji nie ma. Systemowy ekran startowy to samo tło (przezroczysty
 * obraz w app.json), więc przejście do tej animacji jest niewidoczne.
 */
export function SplashAnimation() {
  const t = useTheme()
  const { width: screenWidth } = useWindowDimensions()
  const [phase, setPhase] = useState<'loading' | 'play' | 'exit' | 'done'>('loading')
  const [progress] = useState(() => PIECES.map(() => new Animated.Value(0)))
  const [exit] = useState(() => new Animated.Value(0))
  const loaded = useRef(0)

  const logoWidth = Math.min(screenWidth * 0.78, 440)
  const logoHeight = logoWidth / logoRatio('full')

  // Systemowy ekran startowy chowamy dopiero, gdy ta warstwa (w tym samym kolorze) już stoi.
  useEffect(() => {
    void NativeSplash.hideAsync().catch(() => undefined)
    let cancelled = false
    void AccessibilityInfo.isReduceMotionEnabled()
      .then((reduce) => {
        if (!cancelled && reduce) setPhase('done')
      })
      .catch(() => undefined)
    const timer = setTimeout(() => setPhase((current) => (current === 'loading' ? 'play' : current)), LOAD_TIMEOUT)
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [])

  useEffect(() => {
    if (phase === 'play') {
      Animated.parallel(
        PIECES.map((piece, index) =>
          Animated.timing(progress[index], {
            toValue: 1,
            duration: durationOf(piece),
            delay: delayOf(piece),
            easing: piece.motion === 'accent' ? ACCENT_EASING : SLIDE_EASING,
            useNativeDriver: true,
          }),
        ),
      ).start()
      const timer = setTimeout(() => setPhase('exit'), HOLD_UNTIL)
      return () => clearTimeout(timer)
    }
    if (phase === 'exit') {
      Animated.timing(exit, { toValue: 1, duration: EXIT, easing: EXIT_EASING, useNativeDriver: true }).start(() =>
        setPhase('done'),
      )
    }
  }, [phase, progress, exit])

  if (phase === 'done') return null

  const onLoad = () => {
    loaded.current += 1
    if (loaded.current >= PIECES.length) setPhase((current) => (current === 'loading' ? 'play' : current))
  }

  return (
    <Animated.View
      style={[
        StyleSheet.absoluteFill,
        {
          backgroundColor: t.background,
          zIndex: 1000,
          opacity: exit.interpolate({ inputRange: [0, 1], outputRange: [1, 0] }),
        },
      ]}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
    >
      <Pressable
        style={{ flex: 1, alignItems: 'center', justifyContent: 'center' }}
        onPressIn={() => setPhase((current) => (current === 'exit' || current === 'done' ? current : 'exit'))}
      >
        <Animated.View
          style={{
            width: logoWidth,
            height: logoHeight,
            transform: [{ scale: exit.interpolate({ inputRange: [0, 1], outputRange: [1, 1.04] }) }],
          }}
        >
          {PIECES.map((piece, index) => {
            const value = progress[index]
            const tint = { tintColor: t.logo[piece.tone] }
            return (
              <Animated.Image
                key={piece.id}
                source={piece.source}
                resizeMode="stretch"
                onLoad={onLoad}
                style={[pieceStyle(piece, 'full'), tint, motionStyle(piece, value, screenWidth, logoHeight)]}
              />
            )
          })}
        </Animated.View>
      </Pressable>
    </Animated.View>
  )
}

/** Odpowiedniki klatek splash-from-left / -right / -bar / -rise / -accent z przeglądarki. */
function motionStyle(piece: LogoPiece, value: Animated.Value, screenWidth: number, logoHeight: number) {
  switch (piece.motion) {
    case 'left':
    case 'right': {
      const side = piece.motion === 'left' ? -1 : 1
      return {
        // Litery wjeżdżają z boku, pochylone w stronę jazdy, i prostują się przy hamowaniu.
        opacity: value.interpolate({ inputRange: [0, 0.25, 1], outputRange: [0, 1, 1] }),
        transform: [
          { translateX: value.interpolate({ inputRange: [0, 1], outputRange: [side * screenWidth * 0.7, 0] }) },
          { skewX: value.interpolate({ inputRange: [0, 1], outputRange: [`${side * 14}deg`, '0deg'] }) },
        ],
      }
    }
    case 'bar':
      return {
        opacity: value.interpolate({ inputRange: [0, 0.001, 1], outputRange: [0, 1, 1] }),
        transformOrigin: 'left center',
        transform: [{ scaleX: value.interpolate({ inputRange: [0, 1], outputRange: [0.0001, 1] }) }],
      }
    case 'rise': {
      const height = (logoHeight * piece.box.h) / LOGO_FRAMES.full.h
      return {
        opacity: value.interpolate({ inputRange: [0, 1], outputRange: [0, 1], extrapolate: 'clamp' as const }),
        transform: [{ translateY: value.interpolate({ inputRange: [0, 1], outputRange: [0.45 * height, 0] }) }],
      }
    }
    case 'accent': {
      const height = (logoHeight * piece.box.h) / LOGO_FRAMES.full.h
      return {
        opacity: value.interpolate({ inputRange: [0, 1], outputRange: [0, 1], extrapolate: 'clamp' as const }),
        transform: [{ translateY: value.interpolate({ inputRange: [0, 1], outputRange: [-1.6 * height, 0] }) }],
      }
    }
  }
}
