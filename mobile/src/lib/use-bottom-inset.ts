import { useEffect, useState } from 'react'
import { Keyboard, Platform } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

/** Pasek nawigacji nie bywa wyższy (3 przyciski na Androidzie: 48). */
const MAX_BAR = 48

/** Czy klawiatura jest otwarta (na iOS już w chwili, gdy zaczyna się wysuwać). */
export function useKeyboardOpen(): boolean {
  const [open, setOpen] = useState(() => Keyboard.isVisible())
  useEffect(() => {
    const ios = Platform.OS === 'ios'
    const show = Keyboard.addListener(ios ? 'keyboardWillShow' : 'keyboardDidShow', () => setOpen(true))
    const hide = Keyboard.addListener(ios ? 'keyboardWillHide' : 'keyboardDidHide', () => setOpen(false))
    return () => {
      show.remove()
      hide.remove()
    }
  }, [])
  return open
}

/**
 * Margines pod polem pisania: pasek nawigacji telefonu, a przy otwartej klawiaturze zero. Klawiatura zakrywa ten pasek,
 * a część wersji Androida podaje ją jako margines od dołu, więc pole stawałoby o jej wysokość za wysoko.
 */
export function useBottomInset(): number {
  const { bottom } = useSafeAreaInsets()
  const open = useKeyboardOpen()
  return open ? 0 : Math.min(bottom, MAX_BAR)
}
