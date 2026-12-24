import { memo, useCallback, useMemo, useState } from 'react'
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { FullSheet } from '@/components/FullSheet'
import { CheckIcon, ChevronDownIcon } from '@/components/icons'
import { Field, Muted } from '@/components/ui'
import { useTheme } from '@/lib/theme'

/** Pozycja listy wyboru; `search` to dodatkowe słowa do szukania (kod, NIP, EAN). */
export type PickerOption = { value: string; label: string; hint?: string | null; search?: string | null }

/** Bez wielkości liter i polskich znaków. */
export const plain = (text: string) =>
  text
    .toLowerCase()
    .replace(/ł/g, 'l')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')

/**
 * Pole wyboru z listy: dotknięcie otwiera listę na cały ekran z wyszukiwaniem (każde wpisane słowo musi pasować).
 */
export function PickerField({
  label,
  placeholder,
  options,
  value,
  onChange,
  searchable = true,
  searchPlaceholder = 'Szukaj',
  emptyText = 'Nic nie pasuje.',
  invalid,
  disabled,
}: {
  label: string
  placeholder: string
  options: PickerOption[]
  value: string | null
  onChange: (value: string) => void
  searchable?: boolean
  searchPlaceholder?: string
  emptyText?: string
  invalid?: boolean
  disabled?: boolean
}) {
  const t = useTheme()
  const [open, setOpen] = useState(false)
  const selected = options.find((option) => option.value === value)

  return (
    <View style={{ gap: 6 }}>
      <Text style={{ color: t.mutedText, fontSize: 13, fontWeight: '500' }}>{label}</Text>
      <Pressable
        onPress={() => setOpen(true)}
        disabled={disabled}
        accessibilityRole="button"
        accessibilityLabel={`${label}: ${selected?.label ?? placeholder}`}
        style={({ pressed }) => [
          styles.field,
          {
            backgroundColor: t.card,
            borderColor: invalid ? t.danger : t.border,
            opacity: disabled ? 0.6 : pressed ? 0.8 : 1,
          },
        ]}
      >
        <View style={{ flex: 1, gap: 1 }}>
          <Text style={{ color: selected ? t.text : t.mutedText, fontSize: 16 }} numberOfLines={2}>
            {selected?.label ?? placeholder}
          </Text>
          {selected?.hint ? <Muted>{selected.hint}</Muted> : null}
        </View>
        <ChevronDownIcon color={t.mutedText} size={18} />
      </Pressable>
      <FullSheet visible={open} title={label} onClose={() => setOpen(false)}>
        <PickerList
          options={options}
          value={value}
          searchable={searchable}
          searchPlaceholder={searchPlaceholder}
          emptyText={emptyText}
          onPick={(next) => {
            setOpen(false)
            onChange(next)
          }}
        />
      </FullSheet>
    </View>
  )
}

function PickerList({
  options,
  value,
  searchable,
  searchPlaceholder,
  emptyText,
  onPick,
}: {
  options: PickerOption[]
  value: string | null
  searchable: boolean
  searchPlaceholder: string
  emptyText: string
  onPick: (value: string) => void
}) {
  const insets = useSafeAreaInsets()
  const [query, setQuery] = useState('')
  const indexed = useMemo(
    () =>
      options.map((option) => ({
        option,
        text: plain([option.label, option.hint, option.search].filter(Boolean).join(' ')),
      })),
    [options],
  )
  const found = useMemo(() => {
    const words = plain(query.trim()).split(/\s+/).filter(Boolean)
    return indexed.filter(({ text }) => words.every((word) => text.includes(word))).map(({ option }) => option)
  }, [indexed, query])
  const renderItem = useCallback(
    ({ item }: { item: PickerOption }) => (
      <OptionRow value={item.value} label={item.label} hint={item.hint} chosen={item.value === value} onPick={onPick} />
    ),
    [value, onPick],
  )

  return (
    <View style={{ flex: 1 }}>
      {searchable ? (
        <View style={{ paddingHorizontal: 20, paddingTop: 12 }}>
          <Field
            label={searchPlaceholder}
            value={query}
            onChangeText={setQuery}
            autoCorrect={false}
            autoCapitalize="none"
            returnKeyType="search"
            clearButtonMode="while-editing"
          />
        </View>
      ) : null}
      <FlatList
        data={found}
        keyExtractor={(item) => item.value}
        renderItem={renderItem}
        keyboardShouldPersistTaps="handled"
        initialNumToRender={16}
        contentContainerStyle={{ padding: 20, paddingBottom: insets.bottom + 20 }}
        ListEmptyComponent={<Muted style={{ fontSize: 15 }}>{emptyText}</Muted>}
      />
    </View>
  )
}

const OptionRow = memo(function OptionRow({
  value,
  label,
  hint,
  chosen,
  onPick,
}: {
  value: string
  label: string
  hint?: string | null
  chosen: boolean
  onPick: (value: string) => void
}) {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => onPick(value)}
      accessibilityRole="radio"
      accessibilityState={{ selected: chosen }}
      style={({ pressed }) => [styles.option, { borderColor: t.border, opacity: pressed ? 0.6 : 1 }]}
    >
      <View style={{ flex: 1, gap: 2 }}>
        <Text style={{ color: t.text, fontSize: 16, fontWeight: chosen ? '700' : '500' }}>{label}</Text>
        {hint ? <Muted>{hint}</Muted> : null}
      </View>
      {chosen ? <CheckIcon color={t.text} size={20} /> : null}
    </Pressable>
  )
})

const styles = StyleSheet.create({
  field: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 50,
    borderWidth: 1,
    borderRadius: 12,
    paddingHorizontal: 14,
    paddingVertical: 8,
  },
  option: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    minHeight: 52,
    paddingVertical: 10,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
})
