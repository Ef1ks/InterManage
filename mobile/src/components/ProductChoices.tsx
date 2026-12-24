import { memo } from 'react'
import { Pressable, StyleSheet, Text, View } from 'react-native'

import { money, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import type { ProductListItem } from '@/lib/types'

/** Kilka artykułów pasuje do zeskanowanego kodu: krótki wybór w oknie skanera. */
export function ProductChoices({ items, onPick }: { items: ProductListItem[]; onPick: (itm8: string) => void }) {
  return (
    <View style={{ gap: 8 }}>
      {items.map((item) => (
        <ProductRow key={item.itm8} item={item} onPick={onPick} />
      ))}
    </View>
  )
}

/** Artykuł na liście trafień, z tym samym opisem co w Magazynie. */
export const ProductRow = memo(function ProductRow({
  item,
  onPick,
}: {
  item: ProductListItem
  onPick: (itm8: string) => void
}) {
  const t = useTheme()
  return (
    <Pressable
      onPress={() => onPick(item.itm8)}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.row,
        {
          backgroundColor: pressed ? t.muted : t.card,
          borderColor: t.border,
          opacity: item.active === false ? 0.6 : 1,
        },
      ]}
    >
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }} numberOfLines={2}>
        {item.name ?? item.itm8}
        {item.brand ? <Text style={{ color: t.mutedText, fontWeight: '400' }}> · {item.brand}</Text> : null}
      </Text>
      <Text style={[styles.numbers, { color: t.mutedText }]}>
        EAN {item.ean} · ITM8 {item.itm8.replace(/^0+/, '')}
      </Text>
      <Text style={[styles.numbers, { color: t.mutedText }]}>
        Stan {quantity(item.stock)} · {money(item.promoPrice ?? item.salePrice)}
        {item.promoPrice != null ? ' (promocja)' : ''}
      </Text>
    </Pressable>
  )
})

const styles = StyleSheet.create({
  row: { borderWidth: 1, borderRadius: 12, padding: 12, gap: 2 },
  numbers: { fontSize: 13, fontVariant: ['tabular-nums'] },
})
