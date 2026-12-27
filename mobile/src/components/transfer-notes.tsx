import { createContext, use, type ReactNode } from 'react'
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native'

import { Badge, Button, Card, Muted, type BadgeTone } from '@/components/ui'
import { useTheme } from '@/lib/theme'
import {
  needsTarget,
  openIssues,
  positions,
  transferApi,
  transferTitle,
  useTransferChange,
  type AssistantTransferNotes,
  type TransferNote,
} from '@/lib/transfer-notes'

/** Otwarte okno: id MM albo lista MM do wycofania. */
export const TRANSFER_LIST = 'lista'

/** Co kafelki i okno MM biorą z ekranu rozmowy. */
export type TransferContext = {
  storeId: string
  /** Edycja Wprowadzania danych albo Zamówienia garmażu. */
  canEdit: boolean
  /** Przyjęcie MM: to samo albo edycja Dokumentów. */
  canReceive: boolean
  /** Kopie wydruku: wspólne dla kafelka i okna. */
  copies: number
  setCopies: (copies: number) => void
  /** Najnowsza odpowiedź z daną MM: tylko tam stoi jej kafelek. */
  latest: ReadonlyMap<string, string>
  open: (value: string) => void
  /** Pole tekstu czeka na EAN-y z ilościami. */
  addMore: () => void
}

const Context = createContext<TransferContext | null>(null)
export const TransferProvider = Context.Provider

export function useTransferContext() {
  const context = use(Context)
  if (!context) throw new Error('useTransferContext poza TransferProvider')
  return context
}

/** Czy osoba może zmieniać i zatwierdzić tę MM. */
export function useCanEditNote(note: TransferNote) {
  const { canEdit, canReceive } = useTransferContext()
  return note.kind === 'RECEIPT' ? canReceive : canEdit
}

/** Kierunek dużymi literami: pomyłka zmieniłaby stan w złą stronę. */
export function TransferDirection({ note }: { note: TransferNote }) {
  const t = useTheme()
  if (note.kind === 'REVERSAL') return null
  const received = note.kind === 'RECEIPT'
  const color = received ? t.okText : t.infoText
  return (
    <View style={[styles.direction, { backgroundColor: received ? t.okBg : t.infoBg }]}>
      <Text style={{ color, fontSize: 17, lineHeight: 22, fontWeight: '700' }}>
        {received ? 'PRZYJĘCIE od' : 'WYDANIE do'} {note.targetName ?? 'sklepu do wybrania'}
      </Text>
      <Text style={{ color, fontSize: 14 }}>
        {received ? 'Towar wchodzi na stan tego sklepu.' : 'Towar schodzi ze stanu tego sklepu.'}
      </Text>
    </View>
  )
}

function statusOf(note: TransferNote): { tone: BadgeTone; label: string } {
  switch (note.status) {
    case 'DRAFT':
      return { tone: 'info', label: 'Szkic' }
    case 'DONE':
      return { tone: 'ok', label: note.kind === 'RECEIPT' ? 'Przyjęta w Mercalys' : 'MM jest w Mercalys' }
    case 'FAILED':
      return { tone: 'danger', label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'neutral', label: note.approvedAt ? 'Anulowana' : 'Odrzucona' }
    case 'RUNNING':
      return {
        tone: 'info',
        label: note.kind === 'RECEIPT' ? 'Komputer sklepu przyjmuje MM' : 'Komputer sklepu tworzy MM',
      }
    default:
      return {
        tone: 'warn',
        label:
          note.queuePosition && note.queuePosition > 1
            ? `Czeka na komputer (${note.queuePosition}. w kolejce)`
            : 'Czeka na komputer',
      }
  }
}

export function TransferNoteStatus({ note }: { note: TransferNote }) {
  const t = useTheme()
  const { tone, label } = statusOf(note)
  return (
    <View style={styles.status} accessibilityLiveRegion="polite">
      <Badge tone={tone}>{label}</Badge>
      {note.status === 'RUNNING' ? <ActivityIndicator size="small" color={t.mutedText} /> : null}
    </View>
  )
}

export function TransferWarning({ children }: { children: ReactNode }) {
  const t = useTheme()
  return (
    <View style={[styles.warning, { backgroundColor: t.warnBg }]}>
      <Text style={{ color: t.warnText, fontSize: 14, lineHeight: 19 }}>{children}</Text>
    </View>
  )
}

const COPIES = [
  { value: 0, label: 'Bez' },
  { value: 1, label: '1' },
  { value: 2, label: '2' },
  { value: 3, label: '3' },
]

/** Ile kopii MM wydrukuje komputer sklepu. */
export function CopiesField() {
  const { copies, setCopies } = useTransferContext()
  return <CopiesPicker label="Kopie wydruku MM" copies={copies} onChange={setCopies} />
}

export function CopiesPicker({
  label,
  copies,
  onChange,
}: {
  label: string
  copies: number
  onChange: (copies: number) => void
}) {
  const t = useTheme()
  // Asystent mógł wpisać więcej kopii, niż jest w wyborze.
  const options = COPIES.some(({ value }) => value === copies)
    ? COPIES
    : [...COPIES, { value: copies, label: String(copies) }]
  return (
    <View style={styles.copies} accessibilityRole="radiogroup" accessibilityLabel={label}>
      <Muted style={{ fontSize: 14, flex: 1 }}>Kopie wydruku</Muted>
      {options.map(({ value, label: text }) => {
        const selected = value === copies
        return (
          <Pressable
            key={value}
            onPress={() => onChange(value)}
            accessibilityRole="radio"
            accessibilityLabel={value === 0 ? 'Bez wydruku' : text}
            accessibilityState={{ selected }}
            style={({ pressed }) => [
              styles.copy,
              { backgroundColor: selected ? t.primary : t.muted, opacity: pressed ? 0.8 : 1 },
            ]}
          >
            <Text style={{ color: selected ? t.primaryText : t.text, fontSize: 15, fontWeight: '600' }}>{text}</Text>
          </Pressable>
        )
      })}
    </View>
  )
}

/** MM przy odpowiedzi: szkic do utworzenia, stan utworzonej i wejście do pozycji. */
export function TransferNoteCards({
  messageId,
  transferNotes,
}: {
  messageId: string
  transferNotes: AssistantTransferNotes
}) {
  const { latest, open } = useTransferContext()
  return (
    <>
      {transferNotes.list ? (
        <Button title="Wybierz MM do wycofania albo poprawy" variant="secondary" onPress={() => open(TRANSFER_LIST)} />
      ) : null}
      {transferNotes.notes.map((note) =>
        latest.get(note.id) === messageId ? <TransferNoteCard key={note.id} note={note} /> : null,
      )}
    </>
  )
}

function TransferNoteCard({ note }: { note: TransferNote }) {
  const t = useTheme()
  const { open } = useTransferContext()
  const draft = note.status === 'DRAFT'
  return (
    <Card>
      <View style={{ gap: 6 }}>
        <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>{transferTitle(note)}</Text>
        <TransferNoteStatus note={note} />
        {draft ? null : (
          <Muted>
            {positions(openIssues(note).ready.length)}
            {note.documentNumber ? ` · nr ${note.documentNumber}` : ''}
          </Muted>
        )}
      </View>
      {note.status === 'FAILED' && note.failure ? (
        <Text style={{ color: t.danger, fontSize: 14, lineHeight: 19 }}>{note.failure}</Text>
      ) : null}
      {draft ? (
        <DraftQuestion note={note} />
      ) : (
        <Button title="Pokaż MM i pliki" variant="secondary" onPress={() => open(note.id)} />
      )}
    </Card>
  )
}

/** Czy coś jeszcze ma być na MM, a jeśli nie, jej utworzenie. */
function DraftQuestion({ note }: { note: TransferNote }) {
  const t = useTheme()
  const { storeId, copies, open, addMore } = useTransferContext()
  const canEdit = useCanEditNote(note)
  const { run, isPending } = useTransferChange(storeId)
  const { unknown, doubtful, empty, ready } = openIssues(note)
  const reversal = note.kind === 'REVERSAL'
  const receipt = note.kind === 'RECEIPT'
  const noTarget = needsTarget(note)
  const blocked = unknown.length > 0 || noTarget
  const todo = [
    noTarget ? 'wybór sklepu' : null,
    unknown.length > 0 ? `${positions(unknown.length)} do wyboru artykułu` : null,
    doubtful.length > 0 ? `${positions(doubtful.length)} do sprawdzenia z kartką` : null,
    empty.length > 0 ? `${positions(empty.length)} bez ilości (nie trafi na MM)` : null,
  ].filter(Boolean)
  const canCreate = canEdit && !blocked && ready.length > 0

  return (
    <>
      <TransferDirection note={note} />
      <Text style={{ color: t.text, fontSize: 15, lineHeight: 21 }}>
        Na MM: {positions(ready.length)}.{todo.length > 0 ? ` Zostało: ${todo.join(', ')}.` : ''}
        {blocked
          ? noTarget
            ? ' Najpierw wybierz sklep.'
            : ' Najpierw wybierz artykuły.'
          : reversal
            ? ''
            : receipt
              ? ' Czy przyszło coś jeszcze?'
              : ' Czy ma zawierać coś jeszcze?'}
      </Text>
      {receipt && note.sourceNumber ? <Muted>Numer w sklepie, który wydał towar: {note.sourceNumber}</Muted> : null}
      {note.warnings.map((warning) => (
        <TransferWarning key={warning}>{warning}</TransferWarning>
      ))}
      <Button
        title="Sprawdź pozycje"
        variant={canCreate ? 'secondary' : 'primary'}
        disabled={isPending}
        onPress={() => open(note.id)}
      />
      {canEdit && !reversal ? (
        <Button title="Dopisz artykuły" variant="secondary" disabled={isPending} onPress={addMore} />
      ) : null}
      {canCreate ? (
        <>
          <CopiesField />
          <Button
            title={reversal ? 'Tak, utwórz MM' : receipt ? 'Nic więcej, przyjmij MM' : 'Nic więcej, utwórz MM'}
            loading={isPending}
            onPress={() => void run(() => transferApi.approve(storeId, note.id, copies))}
          />
        </>
      ) : null}
      {canEdit ? null : (
        <Muted>
          {receipt ? 'MM przyjmuje osoba z edycją Dokumentów,' : 'MM tworzy osoba z edycją'} Wprowadzania danych albo
          Zamówienia garmażu.
        </Muted>
      )}
    </>
  )
}

const styles = StyleSheet.create({
  status: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  direction: { borderRadius: 12, paddingHorizontal: 14, paddingVertical: 10, gap: 2 },
  warning: { borderRadius: 10, paddingHorizontal: 12, paddingVertical: 9 },
  copies: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  copy: {
    minWidth: 46,
    height: 44,
    borderRadius: 10,
    paddingHorizontal: 10,
    alignItems: 'center',
    justifyContent: 'center',
  },
})
