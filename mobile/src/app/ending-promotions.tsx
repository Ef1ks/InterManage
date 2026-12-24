import * as Haptics from 'expo-haptics'
import { router } from 'expo-router'
import { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { ActivityIndicator, Pressable, SectionList, StyleSheet, Text, View } from 'react-native'

import { FilterChips } from '@/components/FilterChips'
import { useDockInset } from '@/components/FloatingDock'
import { CheckIcon } from '@/components/icons'
import { ReportSkeleton } from '@/components/Skeleton'
import { Badge, EmptyState, ErrorState, ErrorText, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { dateTime, money, quantity, shortDate } from '@/lib/format'
import { tabOf, useEndingPromotions, useRemovalActions, type EndingTab } from '@/lib/promotions'
import { useTheme } from '@/lib/theme'
import type { EndingPromotion } from '@/lib/types'
import { useRefresh } from '@/lib/use-refresh'

const TABS: { value: EndingTab; label: string; hint: string }[] = [
  {
    value: 'AFTER',
    label: 'Po końcu',
    hint: 'Promocja już się skończyła, a nikt nie oznaczył, że cenówki i nadstawki zdjęto z sali. Zdejmij je i dotknij „Zdjęte”.',
  },
  { value: 'TODAY', label: 'Dziś', hint: 'Ostatni dzień promocji: oznaczenia zdejmij po zamknięciu albo jutro rano.' },
  { value: 'TOMORROW', label: 'Jutro', hint: 'Promocja kończy się jutro. Lista na zapas, żeby wiedzieć, co zdjąć.' },
  { value: 'REMOVED', label: 'Zdjęte', hint: 'Oznaczone jako zdjęte. Pomyłkę cofnij przyciskiem przy artykule.' },
]

const UNDO_MS = 5000

type Section = { title: string; data: EndingPromotion[] }

/**
 * Kończące się promocje do sprawdzenia na sali: czy oznaczenia promocji zdjęto. Artykuły po dziale (rejon
 * nomenklatury), żeby iść regał po regale; „Zdjęte” zapisuje się od razu i można je cofnąć.
 */
export default function EndingPromotionsScreen() {
  const { store } = useAuth()
  const t = useTheme()
  const dockInset = useDockInset()
  const report = useEndingPromotions(store?.id)
  const { refreshing, onRefresh } = useRefresh(report.refetch)
  const { remove, cancel } = useRemovalActions(store?.id ?? '')
  const [tab, setTab] = useState<EndingTab>('AFTER')
  const [error, setError] = useState<string | null>(null)
  const [undo, setUndo] = useState<EndingPromotion | null>(null)
  const undoTimer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const [busy, setBusy] = useState<ReadonlySet<string>>(new Set())

  useEffect(() => () => clearTimeout(undoTimer.current ?? undefined), [])

  const today = report.data?.today ?? ''
  const counts = useMemo(() => {
    const result: Record<EndingTab, number> = { AFTER: 0, TODAY: 0, TOMORROW: 0, REMOVED: 0 }
    report.data?.items.forEach((item) => (result[tabOf(item, today)] += 1))
    return result
  }, [report.data, today])

  const sections = useMemo<Section[]>(() => {
    const groups = new Map<string, Section>()
    for (const item of report.data?.items ?? []) {
      if (tabOf(item, today) !== tab) continue
      const title = item.regionCode ? `${item.regionCode} ${item.regionName ?? ''}`.trim() : 'Bez nomenklatury'
      const group = groups.get(title) ?? { title, data: [] }
      group.data.push(item)
      groups.set(title, group)
    }
    return [...groups.values()]
  }, [report.data, today, tab])

  const setRowBusy = useCallback((id: string, on: boolean) => {
    setBusy((current) => {
      const next = new Set(current)
      if (on) next.add(id)
      else next.delete(id)
      return next
    })
  }, [])

  const markRemoved = useCallback(
    (item: EndingPromotion) => {
      const id = rowKey(item)
      setError(null)
      setRowBusy(id, true)
      remove.mutate(item, {
        onSuccess: () => {
          void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => undefined)
          clearTimeout(undoTimer.current ?? undefined)
          setUndo(item)
          undoTimer.current = setTimeout(() => setUndo(null), UNDO_MS)
        },
        onError: (e) => setError(e instanceof ApiError ? e.message : 'Nie udało się zapisać.'),
        onSettled: () => setRowBusy(id, false),
      })
    },
    [remove, setRowBusy],
  )

  const cancelRemoval = useCallback(
    (item: EndingPromotion) => {
      if (!item.removal) return
      const id = rowKey(item)
      setError(null)
      setRowBusy(id, true)
      cancel.mutate(item, {
        onError: (e) => setError(e instanceof ApiError ? e.message : 'Nie udało się cofnąć.'),
        onSettled: () => setRowBusy(id, false),
      })
    },
    [cancel, setRowBusy],
  )

  const undoLast = useCallback(() => {
    if (!undo) return
    // Wiersz w pamięci ma już oznaczenie z odpowiedzi serwera, więc bierzemy go stamtąd.
    const current = report.data?.items.find((item) => rowKey(item) === rowKey(undo))
    if (current?.removal) cancelRemoval(current)
    clearTimeout(undoTimer.current ?? undefined)
    setUndo(null)
  }, [undo, report.data, cancelRemoval])

  const open = useCallback((itm8: string) => router.push({ pathname: '/article/[itm8]', params: { itm8 } }), [])
  const spec = TABS.find((item) => item.value === tab)!

  if (report.isPending || report.isError)
    return (
      <View style={{ padding: 20 }}>
        {report.isPending ? (
          <ReportSkeleton tiles={0} rows={7} />
        ) : (
          <ErrorState onRetry={() => void report.refetch()} busy={report.isFetching}>
            Nie udało się wczytać kończących się promocji.
          </ErrorState>
        )}
      </View>
    )

  const header = (
    <View style={{ gap: 12, paddingBottom: 4 }}>
      <FilterChips
        options={TABS.map((item) => ({ value: item.value, label: item.label, count: counts[item.value] }))}
        value={tab}
        onChange={setTab}
      />
      <Muted style={{ lineHeight: 18 }}>{spec.hint}</Muted>
      {error ? <ErrorText>{error}</ErrorText> : null}
    </View>
  )

  return (
    <View style={{ flex: 1 }}>
      <SectionList
        sections={sections}
        keyExtractor={rowKey}
        renderItem={({ item }) => (
          <PromotionRow
            item={item}
            today={today}
            busy={busy.has(rowKey(item))}
            onOpen={open}
            onRemove={markRemoved}
            onCancel={cancelRemoval}
          />
        )}
        renderSectionHeader={({ section }) => (
          <Text style={[styles.section, { color: t.mutedText, backgroundColor: t.background }]}>
            {section.title} · {section.data.length}
          </Text>
        )}
        stickySectionHeadersEnabled
        ListHeaderComponent={header}
        ListEmptyComponent={
          <View style={{ paddingTop: 8 }}>
            <EmptyState title={tab === 'REMOVED' ? 'Nic jeszcze nie oznaczono' : 'Nic tu nie czeka'} />
          </View>
        }
        contentContainerStyle={{ padding: 20, paddingBottom: dockInset + (undo ? 64 : 0) }}
        onRefresh={onRefresh}
        refreshing={refreshing}
      />
      {undo ? (
        <View
          style={[styles.undo, { bottom: dockInset - 8, backgroundColor: t.text }]}
          accessibilityLiveRegion="polite"
        >
          <Text style={{ color: t.background, flex: 1, fontSize: 14 }} numberOfLines={1}>
            Zdjęte: {undo.name ?? undo.itm8}
          </Text>
          <Pressable onPress={undoLast} accessibilityRole="button" hitSlop={10}>
            <Text style={{ color: t.background, fontSize: 14, fontWeight: '700' }}>Cofnij</Text>
          </Pressable>
        </View>
      ) : null}
    </View>
  )
}

const rowKey = (item: EndingPromotion) => `${item.itm8}:${item.endDate}`

const PromotionRow = memo(function PromotionRow({
  item,
  today,
  busy,
  onOpen,
  onRemove,
  onCancel,
}: {
  item: EndingPromotion
  today: string
  busy: boolean
  onOpen: (itm8: string) => void
  onRemove: (item: EndingPromotion) => void
  onCancel: (item: EndingPromotion) => void
}) {
  const t = useTheme()
  const removed = item.removal != null
  const ended = item.endDate < today
  return (
    <View style={[styles.row, { backgroundColor: t.card, borderColor: t.border }]}>
      <Pressable
        onPress={() => onOpen(item.itm8)}
        accessibilityRole="button"
        accessibilityHint="Otwiera kartę artykułu"
        style={({ pressed }) => ({ flex: 1, gap: 3, opacity: pressed ? 0.7 : 1 })}
      >
        <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }} numberOfLines={2}>
          {item.name ?? item.itm8}
        </Text>
        <Muted>{[item.brand, item.ean].filter(Boolean).join(' · ')}</Muted>
        <Text style={{ color: t.mutedText, fontSize: 13 }}>
          promocja{' '}
          <Text style={{ color: t.text, fontWeight: '600' }}>
            {shortDate(item.startDate)}–{shortDate(item.endDate)}
          </Text>{' '}
          za <Text style={{ color: t.text, fontWeight: '600' }}>{money(item.promoPrice)}</Text>
          {item.regularPrice != null ? `, zwykła ${money(item.regularPrice)}` : ''}
        </Text>
        <View style={{ flexDirection: 'row', gap: 6, flexWrap: 'wrap', marginTop: 2 }}>
          {ended && !removed ? <Badge tone="danger">skończyła się {shortDate(item.endDate)}</Badge> : null}
          {item.next ? (
            <Badge tone="warn">
              od {shortDate(item.next.from)} nowa cena {money(item.next.promoPrice)}: wymień cenówkę
            </Badge>
          ) : null}
          {item.stock != null ? <Badge>stan {quantity(item.stock)}</Badge> : null}
          {item.source === 'TILL' ? <Badge tone="info">z kasy</Badge> : null}
        </View>
        {item.removal ? (
          <Muted style={{ marginTop: 2 }}>
            Zdjęte {dateTime(item.removal.removedAt)}
            {item.removal.removedBy ? ` · ${item.removal.removedBy}` : ''}
          </Muted>
        ) : null}
      </Pressable>
      <Pressable
        onPress={() => (removed ? onCancel(item) : onRemove(item))}
        disabled={busy}
        accessibilityRole="button"
        accessibilityLabel={removed ? 'Cofnij oznaczenie zdjęte' : 'Oznacz jako zdjęte'}
        hitSlop={6}
        style={({ pressed }) => [
          styles.action,
          removed
            ? { backgroundColor: t.muted }
            : { backgroundColor: t.okBg, borderColor: t.okText, borderWidth: StyleSheet.hairlineWidth },
          pressed && { transform: [{ scale: 0.96 }] },
        ]}
      >
        {busy ? (
          <ActivityIndicator color={removed ? t.text : t.okText} />
        ) : removed ? (
          <Text style={{ color: t.text, fontSize: 13, fontWeight: '600' }}>Cofnij</Text>
        ) : (
          <>
            <CheckIcon color={t.okText} size={20} strokeWidth={2.5} />
            <Text style={{ color: t.okText, fontSize: 13, fontWeight: '700' }}>Zdjęte</Text>
          </>
        )}
      </Pressable>
    </View>
  )
})

const styles = StyleSheet.create({
  section: { fontSize: 13, fontWeight: '700', paddingTop: 14, paddingBottom: 6 },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    padding: 14,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    marginBottom: 10,
  },
  action: {
    width: 76,
    minHeight: 64,
    borderRadius: 12,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 2,
  },
  undo: {
    position: 'absolute',
    left: 20,
    right: 20,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 16,
    paddingVertical: 14,
    borderRadius: 14,
  },
})
