import * as Haptics from 'expo-haptics'
import type { ReactNode } from 'react'
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native'

import { CheckIcon } from '@/components/icons'
import { useTheme } from '@/lib/theme'

/** Odstęp treści ekranu od krawędzi: pasek przewija się aż do brzegu, a nie urywa w połowie kapsuły. */
const SCREEN_PADDING = 20

/** Rząd kapsuł przewijany w bok od krawędzi do krawędzi ekranu. */
export function ChipScroll({ children }: { children: ReactNode }) {
  return (
    <ScrollView
      horizontal
      showsHorizontalScrollIndicator={false}
      keyboardShouldPersistTaps="handled"
      style={{ marginHorizontal: -SCREEN_PADDING, flexGrow: 0 }}
      contentContainerStyle={styles.scroll}
    >
      {children}
    </ScrollView>
  )
}

/** Wybór jednej wartości z kilku, gdy nazwy nie mieszczą się w przełączniku (`Segmented`); `count` = ile pozycji. */
export function FilterChips<T extends string>({
  options,
  value,
  onChange,
}: {
  options: { value: T; label: string; count?: number }[]
  value: T
  onChange: (value: T) => void
}) {
  return (
    <View accessibilityRole="tablist">
      <ChipScroll>
        {options.map((option) => (
          <Chip
            key={option.value}
            label={option.label}
            count={option.count}
            selected={option.value === value}
            onPress={() => onChange(option.value)}
          />
        ))}
      </ChipScroll>
    </View>
  )
}

/** Kapsuła wyboru; `multiple` = można zaznaczyć kilka (zaznaczona ma ptaszka). */
export function Chip({
  label,
  count,
  selected,
  multiple,
  disabled,
  onPress,
}: {
  label: string
  count?: number
  selected: boolean
  multiple?: boolean
  disabled?: boolean
  onPress: () => void
}) {
  const t = useTheme()
  const color = selected ? (multiple ? t.infoText : t.primaryText) : t.text
  const background = selected ? (multiple ? t.infoBg : t.primary) : t.card
  return (
    <Pressable
      onPress={() => {
        if (selected && !multiple) return
        void Haptics.selectionAsync().catch(() => undefined)
        onPress()
      }}
      disabled={disabled}
      hitSlop={{ top: 4, bottom: 4 }}
      accessibilityRole={multiple ? 'checkbox' : 'tab'}
      accessibilityState={multiple ? { checked: selected, disabled } : { selected, disabled }}
      accessibilityLabel={count == null ? label : `${label}: ${count}`}
      style={({ pressed }) => [
        styles.chip,
        { backgroundColor: background, borderColor: selected ? background : t.border },
        { opacity: disabled ? 0.45 : pressed ? 0.75 : 1 },
      ]}
    >
      {multiple && selected ? <CheckIcon color={color} size={15} strokeWidth={2.6} /> : null}
      <Text style={{ color, fontSize: 14, fontWeight: '600' }}>{label}</Text>
      {count == null ? null : (
        <Text style={{ color, opacity: 0.7, fontSize: 14, fontWeight: '600', fontVariant: ['tabular-nums'] }}>
          {count}
        </Text>
      )}
    </Pressable>
  )
}

const styles = StyleSheet.create({
  scroll: { flexDirection: 'row', gap: 8, paddingHorizontal: SCREEN_PADDING },
  chip: {
    minHeight: 40,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    borderRadius: 20,
    borderWidth: 1,
    paddingHorizontal: 14,
  },
})
