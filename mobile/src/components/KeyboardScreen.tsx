import { HeaderHeightContext } from 'expo-router/react-navigation'
import { use, type ReactNode } from 'react'
import { KeyboardAvoidingView, type StyleProp, type ViewStyle } from 'react-native'

/**
 * Ekran, który kurczy się nad otwartą klawiaturą.
 *
 * Na Androidzie aplikacja rysuje się od krawędzi do krawędzi (Expo 54+), więc okno
 * nie zmniejsza się samo pod klawiaturę i trzeba ją odjąć tak jak na iOS (`padding`).
 * Przesunięcie to wysokość nagłówka, bo `KeyboardAvoidingView` liczy swoje położenie
 * względem ekranu pod nagłówkiem.
 *
 * Klawiatura okna otwartego nad ekranem też go kurczy, przez co długa lista pod spodem się przewija: `enabled` tylko
 * wtedy, gdy pole ekranu ma kursor, zostawia ją w miejscu.
 */
export function KeyboardScreen({
  children,
  style,
  enabled = true,
}: {
  children: ReactNode
  style?: StyleProp<ViewStyle>
  enabled?: boolean
}) {
  const headerHeight = use(HeaderHeightContext) ?? 0
  return (
    <KeyboardAvoidingView
      style={[{ flex: 1 }, style]}
      behavior="padding"
      keyboardVerticalOffset={headerHeight}
      enabled={enabled}
    >
      {children}
    </KeyboardAvoidingView>
  )
}
