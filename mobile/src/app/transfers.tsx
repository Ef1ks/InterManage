import { memo, useState } from 'react'
import { FlatList, Pressable, RefreshControl, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { Segmented } from '@/components/report-parts'
import { Badge, Card, EmptyState, ErrorState, Loading, Muted, type BadgeTone } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { date, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import {
  movementKey,
  positions,
  useTransferBoard,
  type MovementLine,
  type MovementStatus,
  type TransferMovement,
} from '@/lib/transfer-notes'
import { useRefresh } from '@/lib/use-refresh'

type Direction = 'incoming' | 'outgoing'

const DIRECTIONS: { value: Direction; label: string }[] = [
  { value: 'incoming', label: 'Przychodzące' },
  { value: 'outgoing', label: 'Wydane' },
]

const STATUS: Record<MovementStatus, { label: string; tone: BadgeTone }> = {
  WAITING: { label: 'Czeka na przeliczenie', tone: 'warn' },
  WITHDRAWN: { label: 'Wycofana', tone: 'neutral' },
  COUNTED: { label: 'Przyjęta, czeka na komputer', tone: 'info' },
  UNDERWAY: { label: 'Komputer przyjmuje', tone: 'info' },
  RECOUNT: { label: 'Do ponownego przeliczenia', tone: 'warn' },
  RECEIVED: { label: 'Zakończona', tone: 'ok' },
  DIFFERENCE: { label: 'Zakończona, różnica', tone: 'danger' },
  UNISSUED: { label: 'Przyjęta bez wydania', tone: 'danger' },
}

/** Przyjęcie bez wydania zamyka tylko para albo korekta, więc wyjaśnienie go nie zmienia. */
function badge(movement: TransferMovement): { label: string; tone: BadgeTone } {
  const { status, explanation } = movement
  // Stan dodany na serwerze po wydaniu tej wersji nie może zamknąć ekranu.
  const own = STATUS[status] ?? { label: 'Zaktualizuj aplikację', tone: 'neutral' }
  if (movement.receiptId && status === 'WITHDRAWN') return { label: 'Skorygowana', tone: 'ok' }
  if (status === 'UNISSUED') return movement.correctionId ? { label: 'Korekta w toku', tone: 'info' } : own
  if (explanation) return { label: `${own.label}, wyjaśniona`, tone: 'ok' }
  if (movement.dismissal) return { label: 'Usunięta z listy', tone: own.tone }
  if (movement.legacy) return { label: 'Zaległa', tone: own.tone }
  return own
}

/** Stan MM w obu kierunkach. Tylko do podglądu: towar przelicza się w „Przyjęciu MM”, a resztę robi się na komputerze. */
export default function TransfersScreen() {
  const { store } = useAuth()
  const t = useTheme()
  const dockInset = useDockInset()
  const [direction, setDirection] = useState<Direction>('incoming')
  const board = useTransferBoard(store?.id)
  const { refreshing, onRefresh } = useRefresh(board.refetch)
  if (!store) return null
  const incoming = direction === 'incoming'
  return (
    <FlatList
      data={board.data?.[direction] ?? []}
      keyExtractor={movementKey}
      renderItem={({ item }) => <MovementCard movement={item} incoming={incoming} />}
      ListHeaderComponent={
        <View style={{ gap: 10 }}>
          <Segmented options={DIRECTIONS} value={direction} onChange={setDirection} />
          <Muted style={styles.hint}>
            Zatwierdzenie i poprawki robi się na komputerze: Zakupy, MM między sklepami.
          </Muted>
        </View>
      }
      ListEmptyComponent={
        board.isPending ? (
          <Loading />
        ) : board.isError ? (
          <ErrorState onRetry={() => void board.refetch()} busy={board.isFetching}>
            {board.error instanceof ApiError ? board.error.message : 'Nie udało się wczytać MM.'}
          </ErrorState>
        ) : (
          <EmptyState title={incoming ? 'Brak przychodzących MM' : 'Brak wydanych MM'}>
            {incoming
              ? 'Pojawią się tu MM, które inny sklep wyda dla tego sklepu.'
              : 'Pojawią się tu MM wydane z tego sklepu do innego.'}
          </EmptyState>
        )
      }
      contentContainerStyle={{ padding: 20, gap: 14, paddingBottom: dockInset }}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
    />
  )
}

const MovementCard = memo(function MovementCard({
  movement,
  incoming,
}: {
  movement: TransferMovement
  incoming: boolean
}) {
  const t = useTheme()
  const { issue, count, dispute, explanation, lines } = movement
  const { label, tone } = badge(movement)
  const [expanded, setExpanded] = useState(false)
  const failed = !incoming && issue?.status === 'FAILED'
  return (
    <Card>
      <Pressable
        onPress={() => setExpanded((value) => !value)}
        accessibilityRole="button"
        accessibilityState={{ expanded }}
        accessibilityHint="Pokazuje artykuły"
        style={({ pressed }) => ({ gap: 6, opacity: pressed ? 0.7 : 1 })}
      >
        <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>
          {incoming ? `Od ${movement.fromStore}` : `${movement.receiptId ? 'Przyjęta w' : 'Do'} ${movement.toStore}`}
        </Text>
        <Muted style={styles.numbers}>
          {date(movement.date)} · {positions(lines.length)}
          {'\n'}
          {movement.number}
        </Muted>
        <View style={styles.badges}>
          <Badge tone={tone}>{label}</Badge>
          {failed ? <Badge tone="danger">Nie weszła do Mercalys</Badge> : null}
        </View>
      </Pressable>
      {expanded ? (
        <>
          {count?.by ? <Muted>Towar przeliczył: {count.by}</Muted> : null}
          {dispute && !dispute.outcome ? <Note title="Do wyjaśnienia">{dispute.description}</Note> : null}
          {explanation ? <Note title="Wyjaśnione">{explanation.description}</Note> : null}
          <View>
            {lines.map((line) => (
              <LineRow key={line.key} line={line} />
            ))}
          </View>
        </>
      ) : null}
    </Card>
  )
})

function Note({ title, children }: { title: string; children: string }) {
  const t = useTheme()
  return (
    <Text style={{ color: t.text, fontSize: 14, lineHeight: 20 }}>
      <Text style={{ fontWeight: '700' }}>{title}: </Text>
      {children}
    </Text>
  )
}

/** Ilość jeszcze niepoliczona po prostu się nie pojawia. */
function LineRow({ line }: { line: MovementLine }) {
  const t = useTheme()
  const arrived = line.status === 'WAITING' ? line.counted : (line.counted ?? line.received)
  const parts = [
    line.issued === null ? null : `wydano ${quantity(line.issued)}`,
    arrived === null ? null : `przyszło ${quantity(arrived)}`,
  ].filter((part) => part !== null)
  return (
    <View style={[styles.line, { borderColor: t.border }]}>
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{line.name ?? line.ean ?? 'Artykuł'}</Text>
      {line.brand ? <Text style={{ color: t.text, fontSize: 14 }}>{line.brand}</Text> : null}
      {parts.length > 0 ? <Muted style={styles.numbers}>{parts.join(', ')}</Muted> : null}
    </View>
  )
}

const styles = StyleSheet.create({
  hint: { fontSize: 14, lineHeight: 20 },
  numbers: { fontVariant: ['tabular-nums'] },
  badges: { flexDirection: 'row', flexWrap: 'wrap', gap: 6 },
  line: { gap: 3, paddingVertical: 10, borderTopWidth: StyleSheet.hairlineWidth },
})
