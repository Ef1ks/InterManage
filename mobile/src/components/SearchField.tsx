import { useState, type ReactNode, type Ref } from 'react'
import { StyleSheet, TextInput, View, type TextInputInstance, type TextInputProps } from 'react-native'

import { SearchIcon } from '@/components/icons'
import { useTheme } from '@/lib/theme'

/** Pole szukania artykułu: to samo na ekranie głównym i nad listą wyników. `children`: przycisk po prawej. */
export function SearchField({
  ref,
  children,
  ...props
}: Omit<TextInputProps, 'style' | 'onFocus' | 'onBlur'> & { ref?: Ref<TextInputInstance>; children?: ReactNode }) {
  const t = useTheme()
  const [focused, setFocused] = useState(false)
  return (
    <View style={[styles.box, { backgroundColor: t.card, borderColor: focused ? t.text : t.border }]}>
      <SearchIcon color={t.mutedText} size={20} />
      <TextInput
        ref={ref}
        placeholder="Szukaj artykułu: EAN, ITM8, nazwa"
        placeholderTextColor={t.mutedText}
        autoCapitalize="characters"
        autoCorrect={false}
        returnKeyType="search"
        accessibilityLabel="Wyszukaj artykuł po EAN, ITM8 albo nazwie"
        {...props}
        onFocus={() => setFocused(true)}
        onBlur={() => setFocused(false)}
        style={[styles.input, { color: t.text }]}
      />
      {children}
    </View>
  )
}

const styles = StyleSheet.create({
  box: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 54,
    borderRadius: 14,
    borderWidth: 1,
    paddingLeft: 14,
    paddingRight: 7,
  },
  input: { flex: 1, fontSize: 16, paddingVertical: 0 },
})
