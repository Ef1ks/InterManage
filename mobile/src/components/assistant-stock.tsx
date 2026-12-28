import { createContext, use, useMemo, useState, type Dispatch, type ReactNode, type SetStateAction } from 'react'
import { Platform, Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import {
  Action,
  Actions,
  ArticleName,
  Failure,
  QuestionCard,
  Rows,
  Status,
  TaskActions,
  Title,
  useProposals,
  waitingLabel,
  Warning,
} from '@/components/assistant-parts'
import { ArticleSearchSheet } from '@/components/ArticleSearchSheet'
import { FullSheet } from '@/components/FullSheet'
import { TrashIcon } from '@/components/icons'
import { CopiesPicker, useTransferContext } from '@/components/transfer-notes'
import { Button, Card, Muted, type BadgeTone } from '@/components/ui'
import {
  editedItem,
  editKey,
  isTouched,
  missingIn,
  quantityField,
  signedQuantity,
  type ItemEdit,
  type ItemEdits,
} from '@/lib/assistant-stock'
import {
  byRequest,
  plusSides,
  taskApi,
  taskWorking,
  type ProtocolItem,
  type ProtocolProposal,
  type ProtocolRequest,
  type StockItem,
  type StockTransferProposal,
  type StockTransferRequest,
  type TransferSide,
} from '@/lib/assistant-tasks'
import { money, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

type Sign = '−' | '+' | null

/** Najwięcej cyfr przed przecinkiem, jak przyjmuje serwer. */
const MAX_DIGITS = 6

// ---------------------------------------------------------------- Poprawki osoby

const EditsContext = createContext<[ItemEdits, Dispatch<SetStateAction<ItemEdits>>] | null>(null)

/** Poprawki trzyma ekran, nie kafelek: przewinięcie rozmowy odmontowuje kafelek i wpisane ilości by przepadły. */
export function StockEditsProvider({ children }: { children: ReactNode }) {
  const state = useState<ItemEdits>({})
  return <EditsContext.Provider value={state}>{children}</EditsContext.Provider>
}

function useEdits() {
  const context = use(EditsContext)
  if (!context) throw new Error('useEdits poza StockEditsProvider')
  const [edits, setEdits] = context
  const change = (key: string, next: ItemEdit) =>
    setEdits((current) => ({ ...current, [key]: { ...current[key], ...next } }))
  return { edits, change }
}

/** Artykuł na liście: `key` prowadzi do poprawki, `removable` = można go usunąć z listy. */
type Line = { key: string; sign: Sign; item: StockItem; removable: boolean }
type Group = {
  id: string
  /** Nagłówek przy kilku protokołach. */
  label: string | null
  lines: Line[]
  summary: string | null
  warnings: string[]
  problem: string | null
}

// ---------------------------------------------------------------- Wspólne kafelki

function Quantity({ sign, value }: { sign: Sign; value: number | null }) {
  const t = useTheme()
  const [background, color] =
    sign === '−' ? [t.dangerBg, t.dangerText] : sign === '+' ? [t.okBg, t.okText] : [t.muted, t.text]
  return (
    <View style={[styles.quantity, { backgroundColor: background }]}>
      <Text style={[styles.quantityText, { color }]}>
        {sign ?? ''}
        {value === null ? '?' : quantity(value)}
      </Text>
    </View>
  )
}

/** Skąd wziął się artykuł i ilość: podana nazwa, stan i dopisek z dokumentu. */
function ItemDetails({ item }: { item: StockItem }) {
  const { itm8, name, readName, stock, note } = item
  return (
    <>
      {itm8 !== null && readName && readName !== name ? <Muted>Podana nazwa: „{readName}”</Muted> : null}
      {stock !== null ? <Muted style={styles.numbers}>Stan w kartotece: {quantity(stock)}</Muted> : null}
      {note ? <Muted style={styles.numbers}>Ilość: {note}</Muted> : null}
    </>
  )
}

function StockLine({ sign, item }: { sign: Sign; item: StockItem }) {
  const t = useTheme()
  return (
    <View style={styles.line}>
      <Quantity sign={sign} value={item.quantity} />
      <View style={styles.lineText}>
        {item.itm8 === null ? (
          <Text style={[styles.unknown, { color: t.danger }]}>{item.readName ?? 'Artykuł do wyboru'}</Text>
        ) : (
          <ArticleName article={{ itm8: item.itm8, name: item.name, brand: item.brand }} />
        )}
        <ItemDetails item={item} />
      </View>
    </View>
  )
}

function GroupView({ group, edits }: { group: Group; edits: ItemEdits }) {
  const t = useTheme()
  return (
    <View style={{ gap: 10 }}>
      {group.label ? <Text style={{ color: t.text, fontSize: 15, fontWeight: '700' }}>{group.label}</Text> : null}
      {group.lines.map(({ key, sign, item }) =>
        edits[key]?.removed ? null : <StockLine key={key} sign={sign} item={item} />,
      )}
      {group.summary ? <Text style={[styles.summary, { color: t.text }]}>{group.summary}</Text> : null}
      {group.warnings.map((warning) => (
        <Warning key={warning}>{warning}</Warning>
      ))}
    </View>
  )
}

/**
 * Pytanie o ruch w stanach: lista w rozmowie, a poprawki (artykuł, ilość, usunięcie) w oknie na cały ekran, bo pola
 * w środku rozmowy zasłaniałaby klawiatura.
 */
function StockQuestion({
  messageId,
  kind,
  id,
  title,
  confirmTitle,
  allowed,
  groups,
  pickTitle,
  note,
  options,
  onConfirm,
}: {
  messageId: string
  kind: 'TRANSFER' | 'PROTOCOL'
  /** Klucz żądania w `run`. */
  id: string
  title: string
  confirmTitle: string
  allowed: boolean
  groups: Group[]
  pickTitle: (sign: Sign) => string
  note: string
  /** Np. liczba kopii wydruku. */
  options?: ReactNode
  onConfirm: () => void
}) {
  const { edits } = useEdits()
  const { busy } = useProposals()
  const [open, setOpen] = useState(false)
  const missing = groups.find(({ problem }) => problem !== null)?.problem ?? null
  return (
    <>
      <QuestionCard
        messageId={messageId}
        kind={kind}
        title={title}
        confirm={
          !allowed
            ? null
            : missing
              ? { id: `${id}:popraw`, title: 'Uzupełnij pozycje', onPress: () => setOpen(true) }
              : { id, title: confirmTitle, onPress: onConfirm }
        }
        extra={
          allowed && !missing ? (
            <Button title="Popraw pozycje" variant="secondary" disabled={busy !== null} onPress={() => setOpen(true)} />
          ) : null
        }
        note={missing && allowed ? missing : note}
      >
        <Rows>
          {groups.map((group) => (
            <GroupView key={group.id} group={group} edits={edits} />
          ))}
        </Rows>
        {allowed ? options : null}
      </QuestionCard>
      {allowed ? (
        <FullSheet visible={open} title="Popraw pozycje" onClose={() => setOpen(false)}>
          {open ? (
            <EditList groups={groups} pickTitle={pickTitle} missing={missing} onDone={() => setOpen(false)} />
          ) : null}
        </FullSheet>
      ) : null}
    </>
  )
}

function EditList({
  groups,
  pickTitle,
  missing,
  onDone,
}: {
  groups: Group[]
  pickTitle: (sign: Sign) => string
  missing: string | null
  onDone: () => void
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const { storeId } = useProposals()
  const { edits, change } = useEdits()
  const [picking, setPicking] = useState<Line | null>(null)
  return (
    <>
      <ScrollView
        style={{ flex: 1 }}
        contentContainerStyle={styles.sheet}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="interactive"
        automaticallyAdjustKeyboardInsets
      >
        {groups.map((group) => (
          <View key={group.id}>
            {group.label ? <Title>{group.label}</Title> : null}
            {group.lines.map((line) => (
              <EditableLine
                key={line.key}
                line={line}
                edit={edits[line.key]}
                onChange={(next) => change(line.key, next)}
                onPick={() => setPicking(line)}
              />
            ))}
            {group.summary ? <Text style={[styles.summary, { color: t.text }]}>{group.summary}</Text> : null}
          </View>
        ))}
      </ScrollView>
      <View
        style={[
          styles.bottom,
          { backgroundColor: t.card, borderColor: t.border, paddingBottom: Math.max(insets.bottom, 12) },
        ]}
      >
        {missing ? <Failure>{missing}</Failure> : null}
        <Button title={missing ? 'Wróć do pytania' : 'Gotowe'} onPress={onDone} />
      </View>
      <ArticleSearchSheet
        storeId={storeId}
        visible={picking !== null}
        title={pickTitle(picking?.sign ?? null)}
        candidates={picking?.item.candidates}
        onPick={(article) => {
          if (picking) change(picking.key, { article })
          setPicking(null)
        }}
        onClose={() => setPicking(null)}
      />
    </>
  )
}

function EditableLine({
  line: { sign, item, removable },
  edit,
  onChange,
  onPick,
}: {
  line: Line
  edit: ItemEdit | undefined
  onChange: (edit: ItemEdit) => void
  onPick: () => void
}) {
  const t = useTheme()
  const label = item.name ?? item.readName ?? 'artykuł'
  if (edit?.removed) {
    return (
      <View style={[styles.editable, styles.line, { borderColor: t.border }]}>
        <Text numberOfLines={1} style={[styles.removed, { color: t.mutedText }]}>
          {label}
        </Text>
        <SmallButton title="Przywróć" onPress={() => onChange({ removed: false })} />
      </View>
    )
  }
  const text = edit?.quantity ?? quantityField(item.quantity)
  return (
    <View style={[styles.editable, { borderColor: t.border }]}>
      <View style={styles.line}>
        <View style={styles.lineText}>
          <Text style={[styles.unknown, { color: item.itm8 === null ? t.danger : t.text }]}>
            {[label, item.itm8 === null ? null : item.brand].filter(Boolean).join(' - ')}
          </Text>
          {item.itm8 !== null ? <Muted style={styles.numbers}>ITM8 {item.itm8}</Muted> : null}
          <ItemDetails item={item} />
        </View>
        {sign ? <Text style={[styles.sign, { color: sign === '−' ? t.danger : t.up }]}>{sign}</Text> : null}
        <TextInput
          value={text}
          onChangeText={(next) => onChange({ quantity: next })}
          selectTextOnFocus
          // Protokół (bez znaku przy polu) przyjmuje minus, a klawiatura z samymi cyframi go nie ma.
          keyboardType={sign !== null ? 'decimal-pad' : Platform.OS === 'ios' ? 'numbers-and-punctuation' : 'default'}
          returnKeyType="done"
          placeholder="ile?"
          placeholderTextColor={t.mutedText}
          accessibilityLabel={`Ilość: ${label}`}
          style={[
            styles.input,
            { color: t.text, backgroundColor: t.card, borderColor: item.quantity === null ? t.danger : t.border },
          ]}
        />
        {removable ? (
          <Pressable
            onPress={() => onChange({ removed: true })}
            accessibilityRole="button"
            accessibilityLabel={`Usuń z listy: ${label}`}
            style={({ pressed }) => [styles.remove, { opacity: pressed ? 0.5 : 1 }]}
          >
            <TrashIcon color={t.mutedText} size={20} />
          </Pressable>
        ) : null}
      </View>
      <SmallButton
        title={item.itm8 === null ? 'Wybierz artykuł' : 'Zmień artykuł'}
        strong={item.itm8 === null}
        onPress={onPick}
      />
    </View>
  )
}

function SmallButton({ title, strong, onPress }: { title: string; strong?: boolean; onPress: () => void }) {
  const t = useTheme()
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.small,
        { backgroundColor: strong ? t.primary : t.muted, opacity: pressed ? 0.8 : 1 },
      ]}
    >
      <Text style={{ color: strong ? t.primaryText : t.text, fontSize: 14, fontWeight: '600' }}>{title}</Text>
    </Pressable>
  )
}

// ---------------------------------------------------------------- Przeniesienie stanu

/** Szacunek z ostatniego zakupu artykułu na minusie. */
function costOf(from: TransferSide, plus: TransferSide[]) {
  if (from.purchasePrice === null || from.quantity === null || plus.some(({ quantity: count }) => count === null)) {
    return null
  }
  const value = from.purchasePrice * from.quantity
  const count = plus.reduce((sum, { quantity: one }) => sum + (one ?? 0), 0)
  return count > 0
    ? `Wartość ok. ${money(value)} netto, jednostka wyjdzie ${plus.length > 1 ? 'średnio ' : ''}po ok. ${money(value / count)}.`
    : null
}

/** „Przenieść stan?”: wszystkie pary odpowiedzi jednym makrem. */
export function TransferQuestion({ messageId, proposals }: { messageId: string; proposals: StockTransferProposal[] }) {
  const { storeId, canEdit, run } = useProposals()
  const { edits } = useEdits()
  const many = proposals.length > 1
  const print = proposals.some((proposal) => proposal.print === true)
  const ready = useMemo(
    () =>
      proposals.map(({ id, transfer }) => {
        const sides = [transfer.from, ...plusSides(transfer)]
        const shown = sides.map((side, index) =>
          editedItem(side, edits[editKey(id, index)], MAX_DIGITS, { purchasePrice: null }),
        )
        const [from, ...allPlus] = shown
        const plus = allPlus.filter((_, index) => !edits[editKey(id, index + 1)]?.removed)
        const touched = sides.some((_, index) => isTouched(edits[editKey(id, index)]))
        const problem = from.itm8 === null ? 'Wybierz artykuł, z którego zejdzie stan.' : missingIn([from, ...plus])
        const group: Group = {
          id,
          label: null,
          lines: shown.map((item, index) => ({
            key: editKey(id, index),
            sign: index === 0 ? '−' : '+',
            item,
            removable: index > 0 && plus.length > 1,
          })),
          summary: costOf(from, plus),
          // Ostrzeżenia liczył serwer dla pierwotnych artykułów i ilości.
          warnings: touched ? [] : transfer.warnings,
          problem,
        }
        return { from, plus, group }
      }),
    [proposals, edits],
  )
  const key = `stan:${proposals[0].id}`
  const submit = () =>
    run(key, () =>
      taskApi.createTransfers(
        storeId,
        ready.map(({ from, plus, group }) => {
          const [first, ...others] = plus.map(({ itm8, quantity: count }) => ({ code: itm8!, quantity: count! }))
          return {
            proposalId: group.id,
            from: from.itm8!,
            fromQuantity: from.quantity!,
            to: first.code,
            toQuantity: first.quantity,
            others,
          }
        }),
        print,
      ),
    )
  return (
    <StockQuestion
      messageId={messageId}
      kind="TRANSFER"
      id={key}
      title={many ? `Przenieść stany w Mercalys (${proposals.length})?` : 'Przenieść stan w Mercalys?'}
      confirmTitle={many ? 'Tak, przenieś wszystkie' : 'Tak, przenieś'}
      allowed={canEdit}
      groups={ready.map(({ group }) => group)}
      pickTitle={(sign) => (sign === '−' ? 'Z którego artykułu zejdzie stan?' : 'Który to artykuł?')}
      note={
        canEdit
          ? `Ceny są orientacyjne, z ostatniego zakupu. Dokładną wartość (FIFO) przenosi Mercalys. ${print ? 'Dane transakcji się wydrukują.' : 'Bez wydruku.'}`
          : 'Stany przenosi osoba z edycją Wprowadzania danych.'
      }
      onConfirm={submit}
    />
  )
}

function transferStatus({ status, queuePosition }: StockTransferRequest): { tone: BadgeTone; label: string } {
  switch (status) {
    case 'DONE':
      return { tone: 'ok', label: 'Przeniesione w Mercalys' }
    case 'CHECK':
      return { tone: 'danger', label: 'Sprawdź w Mercalys' }
    case 'FAILED':
      return { tone: 'danger', label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'neutral', label: 'Anulowane' }
    case 'RUNNING':
      return { tone: 'info', label: 'Komputer sklepu przenosi stan' }
    default:
      return { tone: 'warn', label: waitingLabel(queuePosition) }
  }
}

/** Zatwierdzone przeniesienie: stan makra i każdej pary, z tym, co naprawdę zlecono. */
export function TransferTiles({ proposals }: { proposals: StockTransferProposal[] }) {
  const t = useTheme()
  const { storeId, canEdit, run } = useProposals()
  return byRequest<StockTransferRequest, StockTransferProposal>(proposals).map(({ request, proposals: own }) => {
    const { tone, label } = transferStatus(request)
    const { status } = request
    const failed = status === 'FAILED' || status === 'CHECK'
    return (
      <Card key={request.id}>
        <Status tone={tone} working={taskWorking(request)}>
          {label}
        </Status>
        {failed && request.failure ? <Failure>{request.failure}</Failure> : null}
        {canEdit ? (
          <TaskActions tool="stock-transfers" request={request} cancelled="Anulowano przeniesienie stanu" />
        ) : null}
        <Rows>
          {own.map(({ id, transfer }) => {
            const line = request.lines.find(({ proposalId }) => proposalId === id)
            const known = [transfer.from, ...plusSides(transfer)]
            const sides: { itm8: string | null; name: string | null; quantity: number | null }[] = line
              ? [line.from, ...line.to]
              : known
            return (
              <View key={id} style={{ gap: 10 }}>
                {sides.map((side, index) => (
                  <View key={side.itm8 ?? index} style={styles.line}>
                    <Quantity sign={index === 0 ? '−' : '+'} value={side.quantity} />
                    <View style={styles.lineText}>
                      {side.itm8 === null ? null : (
                        <ArticleName
                          article={{
                            itm8: side.itm8,
                            name: side.name,
                            brand: known.find(({ itm8 }) => itm8 === side.itm8)?.brand,
                          }}
                        />
                      )}
                    </View>
                  </View>
                ))}
                {line?.state === 'DONE' && status !== 'DONE' ? (
                  <Text style={[styles.summary, { color: t.up, fontWeight: '600' }]}>
                    Przeniesione, nie pójdzie drugi raz
                  </Text>
                ) : null}
                {status === 'CHECK' && line?.state === 'UNKNOWN' ? (
                  <>
                    <Text style={[styles.summary, { color: t.text }]}>
                      Makro stanęło przy potwierdzaniu. Sprawdź w Mercalys ruchy tych artykułów: czy stan jest już
                      przeniesiony?
                    </Text>
                    {canEdit ? (
                      <Actions>
                        <Action
                          id={`jest:${line.id}`}
                          title="Jest przeniesiony"
                          onPress={() =>
                            run(`jest:${line.id}`, () => taskApi.resolveTransfer(storeId, request.id, line.id, true))
                          }
                        />
                        <Action
                          id={`niema:${line.id}`}
                          title="Nie jest, można ponowić"
                          onPress={() =>
                            run(`niema:${line.id}`, () => taskApi.resolveTransfer(storeId, request.id, line.id, false))
                          }
                        />
                      </Actions>
                    ) : null}
                  </>
                ) : null}
              </View>
            )
          })}
        </Rows>
      </Card>
    )
  })
}

// ---------------------------------------------------------------- Protokoły

/** Wartość netto według ostatniego zakupu; `null`, gdy przy którejś pozycji nie jest znana. */
function valueOf(items: ProtocolItem[]) {
  let sum = 0
  for (const { unitNet, quantity: count } of items) {
    if (unitNet === null || count === null) return null
    sum += unitNet * count
  }
  return items.length > 0 ? `Wartość ok. ${money(sum)} netto, według ostatniego zakupu.` : null
}

const copiesLabel = (copies: number) =>
  copies === 0 ? 'bez wydruku' : copies === 1 ? '1 kopia' : `${copies} ${copies < 5 ? 'kopie' : 'kopii'}`

/** „Wprowadzić protokół?”: pozycje do poprawienia, liczba kopii i jedno „Tak”. */
export function ProtocolQuestion({ messageId, proposals }: { messageId: string; proposals: ProtocolProposal[] }) {
  const { storeId, canUse, run } = useProposals()
  const { edits } = useEdits()
  const { copies: remembered, setCopies } = useTransferContext()
  const [chosen, setChosen] = useState<number | null>(null)
  const copies = chosen ?? proposals.find((proposal) => proposal.copies !== null)?.copies ?? remembered
  const many = proposals.length > 1
  const ready = useMemo(
    () =>
      proposals.map(({ id, protocol }) => {
        const shown = protocol.items.map((item, index) =>
          editedItem(item, edits[editKey(id, index)], MAX_DIGITS, { unitNet: null }, signedQuantity),
        )
        const items = shown.filter((_, index) => !edits[editKey(id, index)]?.removed)
        const touched = shown.some((_, index) => isTouched(edits[editKey(id, index)]))
        const group: Group = {
          id,
          label: many ? protocol.label : null,
          lines: shown.map((item, index) => ({ key: editKey(id, index), sign: null, item, removable: true })),
          summary: valueOf(items),
          warnings: touched ? [] : protocol.warnings,
          problem:
            items.length === 0
              ? 'Protokół nie ma pozycji: przywróć którąś albo odpowiedz „Nie”.'
              : missingIn(items, true),
        }
        return { kind: protocol.kind, items, group }
      }),
    [proposals, edits, many],
  )
  const minus = ready.some(({ items }) => items.some(({ quantity: count }) => count !== null && count < 0))
  const key = `protokol:${proposals[0].id}`
  const submit = () =>
    run(key, () =>
      taskApi.createProtocols(
        storeId,
        ready.map(({ kind, items, group }) => ({
          proposalId: group.id,
          kind,
          copies,
          items: items.map(({ itm8, quantity: count }) => ({ code: itm8!, quantity: count! })),
        })),
      ),
    )
  return (
    <StockQuestion
      messageId={messageId}
      kind="PROTOCOL"
      id={key}
      title={
        many
          ? `Wprowadzić protokoły do Mercalys (${proposals.length})?`
          : `Wprowadzić protokół „${proposals[0].protocol.label}” do Mercalys?`
      }
      confirmTitle={many ? 'Tak, wprowadź wszystkie' : 'Tak, wprowadź'}
      allowed={canUse}
      groups={ready.map(({ group }) => group)}
      pickTitle={() => 'Który to artykuł?'}
      note={
        canUse
          ? `Towar zejdzie ze stanu${minus ? ', a ilości na minusie na niego wrócą' : ''}. Wprowadza i drukuje komputer sklepu.`
          : 'Protokoły wprowadza osoba z dostępem do Wprowadzania danych.'
      }
      options={
        <CopiesPicker
          label="Kopie wydruku protokołu"
          copies={copies}
          onChange={(next) => {
            setChosen(next)
            setCopies(next)
          }}
        />
      }
      onConfirm={submit}
    />
  )
}

function protocolStatus({ status, queuePosition }: ProtocolRequest): { tone: BadgeTone; label: string } {
  switch (status) {
    case 'DONE':
      return { tone: 'ok', label: 'Wprowadzony do Mercalys' }
    case 'FAILED':
      return { tone: 'danger', label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'neutral', label: 'Anulowany' }
    case 'RUNNING':
      return { tone: 'info', label: 'Komputer sklepu wprowadza protokół' }
    default:
      return { tone: 'warn', label: waitingLabel(queuePosition) }
  }
}

/** Zatwierdzony protokół: stan makra i to, co naprawdę zlecono. */
export function ProtocolTiles({ proposals }: { proposals: ProtocolProposal[] }) {
  const { canUse } = useProposals()
  return proposals.map(({ id, request, protocol: { items } }) => {
    if (!request) return null
    const { tone, label } = protocolStatus(request)
    const brandOf = (itm8: string) =>
      [...items, ...items.flatMap(({ candidates }) => candidates)].find((item) => item.itm8 === itm8)?.brand ?? null
    return (
      <Card key={id}>
        <Title>Protokół „{request.label}”</Title>
        <Status tone={tone} working={taskWorking(request)}>
          {label}
        </Status>
        {request.status === 'FAILED' && request.failure ? <Failure>{request.failure}</Failure> : null}
        {canUse ? <TaskActions tool="store-protocols" request={request} cancelled="Anulowano protokół" /> : null}
        {request.lines.map(({ itm8, name, quantity: count }) => (
          <View key={itm8} style={styles.line}>
            <Quantity sign={null} value={count} />
            <View style={styles.lineText}>
              <ArticleName article={{ itm8, name, brand: brandOf(itm8) }} />
            </View>
          </View>
        ))}
        <Muted>Wydruk: {copiesLabel(request.copies)}</Muted>
      </Card>
    )
  })
}

const styles = StyleSheet.create({
  numbers: { fontVariant: ['tabular-nums'] },
  line: { flexDirection: 'row', alignItems: 'flex-start', gap: 10 },
  lineText: { flex: 1, gap: 2 },
  quantity: { minWidth: 56, borderRadius: 8, paddingHorizontal: 8, paddingVertical: 5, alignItems: 'center' },
  quantityText: { fontSize: 15, fontWeight: '700', fontVariant: ['tabular-nums'] },
  unknown: { fontSize: 15, fontWeight: '600', lineHeight: 20 },
  summary: { fontSize: 14, lineHeight: 19 },
  sheet: { paddingHorizontal: 20, paddingVertical: 12, gap: 20 },
  editable: { gap: 10, paddingVertical: 12, borderBottomWidth: StyleSheet.hairlineWidth },
  removed: { flex: 1, fontSize: 15, textDecorationLine: 'line-through', alignSelf: 'center' },
  sign: { fontSize: 20, fontWeight: '700', lineHeight: 46 },
  input: {
    width: 82,
    minHeight: 46,
    borderWidth: 1,
    borderRadius: 10,
    paddingHorizontal: 10,
    fontSize: 16,
    textAlign: 'right',
    fontVariant: ['tabular-nums'],
  },
  remove: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  small: {
    minHeight: 44,
    alignSelf: 'flex-start',
    borderRadius: 10,
    paddingHorizontal: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  bottom: { gap: 10, paddingHorizontal: 20, paddingTop: 12, borderTopWidth: StyleSheet.hairlineWidth },
})
