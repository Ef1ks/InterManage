import * as Sharing from 'expo-sharing'
import { memo, useEffect, useMemo, useState } from 'react'
import { Alert, FlatList, Pressable, RefreshControl, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { FullSheet } from '@/components/FullSheet'
import { Segmented } from '@/components/report-parts'
import { TransferProvider, useTransferContext, type TransferContext } from '@/components/transfer-notes'
import { TransferNoteSheet } from '@/components/TransferNoteSheet'
import { Badge, Button, Card, EmptyState, ErrorState, Field, Loading, Muted, type BadgeTone } from '@/components/ui'
import { ApiError, downloadToCache } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { addDays, date, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import {
  isUnresolved,
  leftToReceive,
  movementQuery,
  readCopies,
  useIncomingNotes,
  useMovementActions,
  useTransferReport,
  writeCopies,
  type MovementLineStatus,
  type MovementStatus,
  type TransferMovement,
} from '@/lib/transfer-notes'
import { useRefresh } from '@/lib/use-refresh'
import { todayIso } from '@/lib/week'

type TransfersView = 'incoming' | 'report' | 'differences'

const VIEWS: { value: TransfersView; label: string }[] = [
  { value: 'incoming', label: 'Do przyjęcia' },
  { value: 'report', label: 'Raport' },
  { value: 'differences', label: 'Różnice' },
]

/** Raport w telefonie: ostatnie dni; dowolny okres jest na komputerze. */
const REPORT_DAYS = 30

const STATUS: Record<MovementStatus, { label: string; tone: BadgeTone }> = {
  WAITING: { label: 'Czeka na przyjęcie', tone: 'warn' },
  UNDERWAY: { label: 'W trakcie przyjmowania', tone: 'info' },
  RECEIVED: { label: 'Przyjęta w całości', tone: 'ok' },
  DIFFERENCE: { label: 'Różnica', tone: 'danger' },
  UNISSUED: { label: 'Przyjęta bez wydania', tone: 'promo' },
}

const LINE_STATUS: Record<MovementLineStatus, { label: string; tone: BadgeTone }> = {
  WAITING: { label: 'Czeka', tone: 'warn' },
  RECEIVED: { label: 'Przyjęty', tone: 'ok' },
  PARTIAL: { label: 'Przyjęty częściowo', tone: 'danger' },
  MISSING: { label: 'Nieprzyjęty', tone: 'danger' },
  EXCESS: { label: 'Przyjęto więcej', tone: 'danger' },
  UNISSUED: { label: 'Przyjęty bez wydania', tone: 'promo' },
}

const NO_NOTES: ReadonlyMap<string, string> = new Map()

/** MM między sklepami: towar czekający na przyjęcie u nas i raport, co wyszło, a czego drugi sklep nie wprowadził. */
export default function TransfersScreen() {
  const { me, store } = useAuth()
  const [note, setNote] = useState<string | null>(null)
  const [copies, setCopies] = useState(1)
  useEffect(() => {
    void readCopies().then(setCopies)
  }, [])

  const storeId = store?.id ?? ''
  const canEdit = !!me && (me.owner || me.permissions.DATA_ENTRY === 'EDIT' || me.permissions.DELI_ORDERS === 'EDIT')
  const canReceive = canEdit || me?.permissions.DOCUMENTS === 'EDIT'
  const context = useMemo<TransferContext>(
    () => ({
      storeId,
      canEdit,
      canReceive,
      copies,
      setCopies: (value) => {
        setCopies(value)
        void writeCopies(value)
      },
      latest: NO_NOTES,
      open: setNote,
      addMore: () => undefined,
    }),
    [storeId, canEdit, canReceive, copies],
  )
  if (!store) return null
  return (
    <TransferProvider value={context}>
      <Movements key={store.id} />
      <TransferNoteSheet value={note} onClose={() => setNote(null)} />
    </TransferProvider>
  )
}

function Movements() {
  const t = useTheme()
  const dockInset = useDockInset()
  const { storeId } = useTransferContext()
  const [view, setView] = useState<TransfersView>('incoming')
  const [explaining, setExplaining] = useState<TransferMovement | null>(null)
  const today = todayIso()
  const incoming = useIncomingNotes(storeId)
  const report = useTransferReport(storeId, addDays(today, 1 - REPORT_DAYS), today, view !== 'incoming')
  const query = view === 'incoming' ? incoming : report
  const { refreshing, onRefresh } = useRefresh(query.refetch)

  const movements =
    view === 'incoming'
      ? [...(incoming.data?.waiting ?? []), ...(incoming.data?.underway ?? [])]
      : (report.data ?? []).filter(
          ({ status }) => view === 'report' || status === 'DIFFERENCE' || status === 'UNISSUED',
        )

  return (
    <>
      <FlatList
        data={movements}
        keyExtractor={movementQuery}
        renderItem={({ item }) => (
          <MovementCard movement={item} onlyDifferences={view === 'differences'} onExplain={setExplaining} />
        )}
        ListHeaderComponent={
          <View style={{ gap: 10 }}>
            <Segmented options={VIEWS} value={view} onChange={setView} />
            {view === 'incoming' ? null : <Muted>Ostatnie {REPORT_DAYS} dni. Inny okres jest na komputerze.</Muted>}
          </View>
        }
        ListEmptyComponent={
          query.isPending ? (
            <Loading />
          ) : query.isError ? (
            <ErrorState onRetry={() => void query.refetch()} busy={query.isFetching}>
              {query.error instanceof ApiError ? query.error.message : 'Nie udało się wczytać MM.'}
            </ErrorState>
          ) : view === 'incoming' ? (
            <EmptyState title="Nic nie czeka">
              Gdy inny sklep wyda towar dla tego sklepu, pojawi się tu do przyjęcia.
            </EmptyState>
          ) : (
            <EmptyState title={view === 'report' ? 'Brak MM' : 'Brak różnic'}>
              {view === 'report'
                ? 'W tym okresie nie było MM między sklepami.'
                : 'Wszystko, co wyszło, zostało przyjęte.'}
            </EmptyState>
          )
        }
        contentContainerStyle={{ padding: 20, gap: 14, paddingBottom: dockInset }}
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
      />
      <ExplainSheet movement={explaining} onClose={() => setExplaining(null)} />
    </>
  )
}

const MovementCard = memo(function MovementCard({
  movement,
  onlyDifferences,
  onExplain,
}: {
  movement: TransferMovement
  onlyDifferences: boolean
  onExplain: (movement: TransferMovement) => void
}) {
  const t = useTheme()
  const { storeId, canEdit, canReceive, open } = useTransferContext()
  const { receive, correct, unexplain } = useMovementActions(storeId)
  const [expanded, setExpanded] = useState(isUnresolved(movement))
  const [sharing, setSharing] = useState(false)
  const { label, tone } = STATUS[movement.status]
  const issuer = movement.fromStoreId === storeId
  const unresolved = isUnresolved(movement)
  const left = leftToReceive(movement)
  const lines = onlyDifferences ? movement.lines.filter((line) => line.difference !== 0) : movement.lines
  const receipts = movement.receipts.map((one) => [one.number, date(one.date), one.by].filter(Boolean).join(', '))

  const share = async () => {
    setSharing(true)
    try {
      const file = await downloadToCache(
        `/stores/${storeId}/transfer-notes/movement/pdf?${movementQuery(movement)}`,
        'MM.pdf',
      )
      await Sharing.shareAsync(file.uri, { mimeType: file.type, dialogTitle: 'Wydrukuj albo wyślij raport MM' })
    } catch (error) {
      Alert.alert('Nie udało się pobrać pliku', error instanceof ApiError ? error.message : 'Spróbuj ponownie.')
    } finally {
      setSharing(false)
    }
  }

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
          {issuer ? `Wydana do ${movement.toStore}` : `Od ${movement.fromStore}`}
        </Text>
        <Muted style={styles.numbers}>
          {movement.number} · {date(movement.date)} · pozycji: {movement.lines.length}
        </Muted>
        <View style={{ flexDirection: 'row' }}>
          <Badge tone={movement.explanation ? 'ok' : tone}>
            {movement.explanation ? `${label}, wyjaśniona` : label}
          </Badge>
        </View>
      </Pressable>
      {expanded ? (
        <View>
          {lines.map((line) => (
            <View key={`${line.itm8}/${line.status}`} style={[styles.line, { borderColor: t.border }]}>
              <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>{line.name ?? line.itm8}</Text>
              <View style={styles.lineRow}>
                <Text style={[styles.numbers, { color: t.text, fontSize: 14, flex: 1 }]}>
                  Wydano {quantity(line.issued)}
                  {line.status === 'WAITING' ? '' : `, przyjęto ${quantity(line.received)}`}
                </Text>
                <Badge tone={LINE_STATUS[line.status].tone}>{LINE_STATUS[line.status].label}</Badge>
              </View>
            </View>
          ))}
        </View>
      ) : null}
      {expanded && receipts.length > 0 ? <Muted>Przyjęcie: {receipts.join('; ')}</Muted> : null}
      {movement.explanation ? (
        <Text style={{ color: t.text, fontSize: 14, lineHeight: 20 }}>
          Wyjaśnione{movement.explanation.by ? ` (${movement.explanation.by})` : ''}: {movement.explanation.description}
        </Text>
      ) : null}
      {!issuer && movement.openReceiptId ? (
        <Button title="Pokaż przyjęcie" variant="secondary" onPress={() => open(movement.openReceiptId ?? '')} />
      ) : !issuer && canReceive && left > 0 ? (
        <Button
          title={movement.receipts.length > 0 ? 'Przyjmij resztę' : 'Przyjmij MM'}
          variant={movement.receipts.length > 0 ? 'secondary' : 'primary'}
          loading={receive.isPending}
          onPress={() => receive.mutate(movement, { onSuccess: (note) => open(note.id) })}
        />
      ) : null}
      {issuer &&
      canEdit &&
      unresolved &&
      movement.status === 'DIFFERENCE' &&
      movement.lines.some((line) => line.issued > 0 && line.received !== line.issued) ? (
        <Button
          title="Popraw MM"
          loading={correct.isPending}
          onPress={() => correct.mutate(movement, { onSuccess: (note) => open(note.id) })}
        />
      ) : null}
      {canReceive && unresolved ? (
        <Button title="Wyjaśnione" variant="secondary" onPress={() => onExplain(movement)} />
      ) : null}
      {expanded && canReceive && movement.explanation ? (
        <Button
          title="Cofnij wyjaśnienie"
          variant="ghost"
          loading={unexplain.isPending}
          onPress={() => unexplain.mutate(movement)}
        />
      ) : null}
      {expanded ? <Button title="PDF i wydruk" variant="ghost" loading={sharing} onPress={() => void share()} /> : null}
    </Card>
  )
})

/** Skąd różnica: opis zobaczą oba sklepy, a ilości i dokumenty zostają bez zmian. */
function ExplainSheet({ movement, onClose }: { movement: TransferMovement | null; onClose: () => void }) {
  return (
    <FullSheet visible={movement !== null} title="Skąd jest różnica?" onClose={onClose}>
      {movement ? <ExplainForm movement={movement} onClose={onClose} /> : null}
    </FullSheet>
  )
}

function ExplainForm({ movement, onClose }: { movement: TransferMovement; onClose: () => void }) {
  const { storeId } = useTransferContext()
  const { explain } = useMovementActions(storeId)
  const [text, setText] = useState('')
  const description = text.trim()
  return (
    <View style={{ padding: 20, gap: 14 }}>
      <Muted style={{ fontSize: 14, lineHeight: 20 }}>
        {movement.number}. Ilości i dokumenty zostają bez zmian, a oba sklepy zobaczą ten opis w raporcie.
      </Muted>
      <Field
        label="Wyjaśnienie"
        value={text}
        onChangeText={setText}
        autoFocus
        multiline
        maxLength={500}
        style={{ minHeight: 110, textAlignVertical: 'top', paddingTop: 12 }}
      />
      <Button
        title="Zapisz"
        loading={explain.isPending}
        disabled={!description}
        onPress={() => explain.mutate({ movement, description }, { onSuccess: onClose })}
      />
    </View>
  )
}

const styles = StyleSheet.create({
  numbers: { fontVariant: ['tabular-nums'] },
  line: { gap: 5, paddingVertical: 10, borderTopWidth: StyleSheet.hairlineWidth },
  lineRow: { flexDirection: 'row', alignItems: 'center', gap: 10 },
})
