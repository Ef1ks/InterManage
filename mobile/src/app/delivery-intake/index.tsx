import { router } from 'expo-router'
import { memo, useMemo } from 'react'
import { ActivityIndicator, Pressable, SectionList, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { CameraIcon } from '@/components/icons'
import { Skeleton, SkeletonList } from '@/components/Skeleton'
import { showSnack, SnackHost } from '@/components/Snackbar'
import { Badge, Button, Card, EmptyState, ErrorState, ErrorText, Muted, type BadgeTone } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import {
  CHILLED_MAX,
  DELIVERY_CATEGORIES,
  FROZEN_MAX,
  removeQueuedDelivery,
  retryDelivery,
  useDeliveryOutbox,
  useIntakeDeliveries,
  type QueuedDelivery,
} from '@/lib/deliveries'
import { addDays, date, dayOf, plural, quantity, shortDate, timeOf } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import type { IntakeDelivery } from '@/lib/types'
import { useRefresh } from '@/lib/use-refresh'
import { todayIso, WEEKDAYS, weekdayIndex } from '@/lib/week'

const STATUS: Record<IntakeDelivery['status'], { label: string; tone: BadgeTone }> = {
  NEW: { label: 'Czeka na potwierdzenie', tone: 'warn' },
  CONFIRMED: { label: 'Potwierdzona', tone: 'ok' },
  CANCELLED: { label: 'Anulowana', tone: 'neutral' },
}

type Section = { day: string; data: IntakeDelivery[] }

/**
 * Dostawy zgłoszone z telefonu: u góry te, które czekają na wysłanie, niżej zgłoszenia z ostatnich 30 dni dzień po
 * dniu, a na dole zawsze pod kciukiem „Przyjmij dostawę” (`new.tsx`). Druga osoba potwierdza dostawę na komputerze
 * w Nowych dostawach.
 */
export default function DeliveryIntakeScreen() {
  const { me, store } = useAuth()
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const outbox = useDeliveryOutbox()
  const deliveries = useIntakeDeliveries(store?.testMode ? store.id : undefined)
  const { refreshing, onRefresh } = useRefresh(deliveries.refetch)

  const sections = useMemo(() => {
    const days = new Map<string, Section>()
    for (const delivery of deliveries.data ?? []) {
      const day = dayOf(delivery.createdAt)
      const section = days.get(day) ?? { day, data: [] }
      section.data.push(delivery)
      days.set(day, section)
    }
    return [...days.values()]
  }, [deliveries.data])

  if (!store || !me) return null
  if (!store.testMode) {
    return (
      <View style={{ padding: 20 }}>
        <EmptyState title="Jeszcze niedostępne w tym sklepie">
          Przyjęcie dostaw działa na razie tylko w sklepie w trybie testowym.
        </EmptyState>
      </View>
    )
  }

  const queued = outbox.filter((entry) => entry.storeId === store.id)
  const today = todayIso()
  const barBottom = insets.bottom + 12

  return (
    <View style={{ flex: 1 }}>
      <SectionList
        sections={sections}
        keyExtractor={(item) => item.id}
        renderItem={({ item, index, section }) => (
          <DeliveryRow delivery={item} first={index === 0} last={index === section.data.length - 1} />
        )}
        renderSectionHeader={({ section }) => (
          <View style={[styles.day, { backgroundColor: t.background }]}>
            <Text style={{ color: t.text, fontSize: 15, fontWeight: '700' }}>{dayTitle(section.day, today)}</Text>
            <Muted>
              {section.data.length} {plural(section.data.length, 'dostawa', 'dostawy', 'dostaw')}
            </Muted>
          </View>
        )}
        stickySectionHeadersEnabled
        ListHeaderComponent={queued.length > 0 ? <Queue entries={queued} /> : undefined}
        ListEmptyComponent={
          deliveries.isPending ? (
            <Skeleton>
              <SkeletonList rows={6} />
            </Skeleton>
          ) : deliveries.isError ? (
            <ErrorState onRetry={() => void deliveries.refetch()} busy={deliveries.isFetching}>
              Nie udało się wczytać dostaw.
            </ErrorState>
          ) : (
            <EmptyState title="Nie ma jeszcze dostaw z ostatnich 30 dni">
              Zrób zdjęcie każdej strony dokumentu i palet, a AI odczyta dostawcę. Przy kurierze bez dokumentu wystarczy
              zdjęcie otwartej paczki. Zgłoszoną dostawę potwierdza druga osoba na komputerze.
            </EmptyState>
          )
        }
        contentContainerStyle={{ padding: 20, paddingTop: 12, paddingBottom: 24 }}
        refreshing={refreshing}
        onRefresh={onRefresh}
      />
      <View
        style={[
          styles.bar,
          { backgroundColor: t.background, borderColor: t.border, paddingBottom: Math.max(barBottom, 16) },
        ]}
      >
        <Button
          title="Przyjmij dostawę"
          icon={<CameraIcon color={t.primaryText} size={20} />}
          onPress={() => router.push('/delivery-intake/new')}
        />
      </View>
      <SnackHost bottom={barBottom + 74} />
    </View>
  )
}

function dayTitle(day: string, today: string) {
  if (day === today) return 'Dziś'
  if (day === addDays(today, -1)) return 'Wczoraj'
  return `${WEEKDAYS[weekdayIndex(day)]}, ${day.slice(0, 4) === today.slice(0, 4) ? shortDate(day) : date(day)}`
}

/** Dostawy, które są jeszcze tylko w tym telefonie; niewysłane na górze, z przyczyną. */
function Queue({ entries }: { entries: QueuedDelivery[] }) {
  const t = useTheme()
  const ordered = [...entries].sort((a, b) => Number(b.state === 'failed') - Number(a.state === 'failed'))
  const remove = (entry: QueuedDelivery) => {
    const restore = removeQueuedDelivery(entry.id)
    showSnack(`Usunięto z kolejki: ${entry.label}`, { action: { label: 'Przywróć', run: restore } })
  }
  return (
    <View style={{ gap: 10, paddingTop: 8, paddingBottom: 12 }}>
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '700', paddingHorizontal: 4 }}>
        Do wysłania z tego telefonu
      </Text>
      {ordered.map((entry) => (
        <Card key={entry.id} style={{ gap: 10 }}>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: 12 }}>
            <View style={{ flex: 1, gap: 3 }}>
              <Text numberOfLines={1} style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
                {entry.label}
              </Text>
              {entry.state === 'failed' ? (
                <ErrorText>{entry.error ?? 'Nie udało się wysłać.'}</ErrorText>
              ) : (
                <Muted>{entry.state === 'sending' ? 'Wysyłam…' : 'Czeka na sieć, wyśle się sama'}</Muted>
              )}
            </View>
            {entry.state === 'sending' ? <ActivityIndicator color={t.mutedText} /> : null}
          </View>
          {entry.state === 'failed' ? (
            <View style={{ flexDirection: 'row', gap: 10 }}>
              <View style={{ flex: 1 }}>
                <Button title="Wyślij ponownie" variant="secondary" onPress={() => retryDelivery(entry.id)} />
              </View>
              <Button title="Usuń" variant="ghost" onPress={() => remove(entry)} />
            </View>
          ) : entry.state === 'waiting' ? (
            <Pressable
              onPress={() => retryDelivery(entry.id)}
              accessibilityRole="button"
              hitSlop={10}
              style={({ pressed }) => ({ alignSelf: 'flex-start', opacity: pressed ? 0.6 : 1 })}
            >
              <Text style={{ color: t.chartNow, fontSize: 14, fontWeight: '600' }}>Spróbuj teraz</Text>
            </Pressable>
          ) : null}
        </Card>
      ))}
    </View>
  )
}

const DeliveryRow = memo(function DeliveryRow({
  delivery,
  first,
  last,
}: {
  delivery: IntakeDelivery
  first: boolean
  last: boolean
}) {
  const t = useTheme()
  const cancelled = delivery.status === 'CANCELLED'
  const category =
    delivery.category && delivery.category !== 'STANDARD'
      ? DELIVERY_CATEGORIES.find((item) => item.value === delivery.category)?.label
      : null
  const facts = [delivery.documentNumber, delivery.createdBy, timeOf(delivery.createdAt)].filter(Boolean)
  const { chilledTemperature: chilled, frozenTemperature: frozen } = delivery
  const warm = [
    chilled != null && chilled > CHILLED_MAX ? `chłodzony ${quantity(chilled)} °C` : null,
    frozen != null && frozen > FROZEN_MAX ? `mrożony ${quantity(frozen)} °C` : null,
  ].filter(Boolean)

  return (
    <View
      style={[
        styles.row,
        { backgroundColor: t.card, borderColor: t.border },
        first && styles.rowFirst,
        last && styles.rowLast,
      ]}
    >
      <Text
        numberOfLines={2}
        style={{
          color: cancelled ? t.mutedText : t.text,
          fontSize: 15,
          fontWeight: '600',
          textDecorationLine: cancelled ? 'line-through' : 'none',
        }}
      >
        {delivery.supplier?.name ?? delivery.supplierName ?? delivery.description ?? 'Kurier'}
      </Text>
      <Muted>{facts.join(' · ')}</Muted>
      {!delivery.quantitiesMatch ? (
        <Text style={{ color: t.text, fontSize: 14, lineHeight: 19 }} numberOfLines={3}>
          <Text style={{ fontWeight: '700' }}>Rozbieżność</Text>
          {delivery.discrepancyNote ? `: ${delivery.discrepancyNote}` : ''}
        </Text>
      ) : null}
      {delivery.temperatureAlert ? (
        <Text style={{ color: t.danger, fontSize: 14, fontWeight: '600' }}>
          Za ciepły towar{warm.length > 0 ? `: ${warm.join(', ')}` : ''}
        </Text>
      ) : null}
      <View style={styles.badges}>
        <Badge tone={STATUS[delivery.status].tone}>{STATUS[delivery.status].label}</Badge>
        {category ? <Badge>{category}</Badge> : null}
      </View>
    </View>
  )
})

const styles = StyleSheet.create({
  day: {
    flexDirection: 'row',
    alignItems: 'baseline',
    justifyContent: 'space-between',
    paddingHorizontal: 4,
    paddingTop: 14,
    paddingBottom: 8,
  },
  row: {
    gap: 4,
    paddingHorizontal: 16,
    paddingVertical: 13,
    borderWidth: StyleSheet.hairlineWidth,
    borderTopWidth: 0,
  },
  rowFirst: { borderTopWidth: StyleSheet.hairlineWidth, borderTopLeftRadius: 14, borderTopRightRadius: 14 },
  rowLast: { borderBottomLeftRadius: 14, borderBottomRightRadius: 14 },
  badges: { flexDirection: 'row', flexWrap: 'wrap', gap: 6, paddingTop: 4 },
  bar: { paddingHorizontal: 20, paddingTop: 12, borderTopWidth: StyleSheet.hairlineWidth },
})
