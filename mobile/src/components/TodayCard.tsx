import { router } from 'expo-router'
import { Pressable, StyleSheet, Text, View } from 'react-native'

import { ChevronRightIcon } from '@/components/icons'
import { Card, Muted } from '@/components/ui'
import { money, percent, quantity, shortDate, timeOf, zloty } from '@/lib/format'
import { useTodayPanel } from '@/lib/queries'
import { useTheme } from '@/lib/theme'
import type { TodayPanel } from '@/lib/types'

/**
 * Sprzedaż trwającego dnia, jak panel „Dzisiaj” na pulpicie w przeglądarce: obrót, klienci i koszyk z kas wobec tych
 * samych godzin tydzień temu (największe działy są
 * głębiej, w „Sprzedaż dzisiaj”). Sklep, który nie pobiera sprzedaży w trakcie dnia, karty nie ma.
 */
export function TodayCard({ storeId }: { storeId: string }) {
  const t = useTheme()
  const { data } = useTodayPanel(storeId)
  if (!data?.expected) return null
  return (
    <Card style={styles.card}>
      <View style={{ gap: 2 }}>
        <Text style={[styles.title, { color: t.text }]}>Dzisiaj</Text>
        <Muted>
          {data.tills ? `Obrót brutto z kas · stan na ${timeOf(data.tills.importedAt)}` : 'Obrót brutto z kas'}
        </Muted>
      </View>
      {data.tills ? (
        <Tills tills={data.tills} previousDay={data.previousDay} />
      ) : (
        <Muted style={styles.note}>Obrót pojawi się po pierwszym dzisiejszym pobraniu z programu kasowego.</Muted>
      )}
      {data.departments.length > 0 ? (
        <Pressable
          onPress={() => router.push('/reports/today')}
          accessibilityRole="link"
          style={({ pressed }) => [styles.more, { borderColor: t.border, opacity: pressed ? 0.6 : 1 }]}
        >
          <Text style={[styles.name, { color: t.text }]}>Największe działy</Text>
          <ChevronRightIcon color={t.mutedText} size={20} />
        </Pressable>
      ) : null}
    </Card>
  )
}

function Tills({ tills, previousDay }: { tills: NonNullable<TodayPanel['tills']>; previousDay: string }) {
  const t = useTheme()
  const { total, comparable: now, previousComparable: then } = tills
  const change = now && then && then.gross ? (now.gross / then.gross - 1) * 100 : null
  const up = (change ?? 0) >= 0
  return (
    <View style={{ gap: 14 }}>
      <View style={{ gap: 6 }}>
        <View style={styles.row}>
          <Text style={[styles.hero, { color: t.text }]} adjustsFontSizeToFit numberOfLines={1}>
            {zloty(total.gross)}
          </Text>
          {change != null ? (
            <View style={[styles.pill, { backgroundColor: up ? t.okBg : t.dangerBg }]}>
              <Text style={[styles.pillText, { color: up ? t.okText : t.dangerText }]}>
                {up ? '▲ ' : '▼ '}
                {percent(Math.abs(change))}
              </Text>
            </View>
          ) : null}
        </View>
        <Muted style={styles.note}>
          {now && then
            ? `Do ${tills.until}:00 było ${zloty(now.gross)}, a tydzień temu (${shortDate(previousDay)}) ${zloty(then.gross)}.`
            : 'Bez porównania z zeszłym tygodniem.'}
        </Muted>
      </View>
      <View style={{ flexDirection: 'row', gap: 32 }}>
        <Figure label="Klienci" value={quantity(total.customers)} />
        <Figure label="Średni koszyk" value={money(total.basket)} />
      </View>
    </View>
  )
}

function Figure({ label, value }: { label: string; value: string }) {
  const t = useTheme()
  return (
    <View style={{ gap: 2 }}>
      <Muted>{label}</Muted>
      <Text style={[styles.figure, { color: t.text }]}>{value}</Text>
    </View>
  )
}

const styles = StyleSheet.create({
  card: { gap: 16 },
  title: { fontSize: 17, fontWeight: '700' },
  note: { fontSize: 14 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  hero: { fontSize: 38, fontWeight: '700', letterSpacing: -0.8, flexShrink: 1, fontVariant: ['tabular-nums'] },
  pill: { borderRadius: 8, paddingHorizontal: 8, paddingVertical: 3 },
  pillText: { fontSize: 14, fontWeight: '700' },
  figure: { fontSize: 18, fontWeight: '700', fontVariant: ['tabular-nums'] },
  more: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 44,
    marginBottom: -10,
    borderTopWidth: StyleSheet.hairlineWidth,
    paddingTop: 6,
  },
  name: { flex: 1, fontSize: 15 },
})
