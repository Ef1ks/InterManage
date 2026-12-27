import { useEffect, useRef, useState, type ReactNode } from 'react'
import {
  ActivityIndicator,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  useWindowDimensions,
  View,
  type TextInputInstance,
} from 'react-native'

import {
  BanIcon,
  ChartIcon,
  CloseIcon,
  PollIcon,
  ScaleIcon,
  ScanIcon,
  SearchIcon,
  SparklesIcon,
  StoreIcon,
  TagIcon,
  TrashIcon,
  TruckIcon,
} from '@/components/icons'
import { Button, ErrorText } from '@/components/ui'
import type { QuickCommand, QuickQuestion, QuickRequest } from '@/lib/assistant'
import { codeKey, useCodeArticles } from '@/lib/assistant-codes'
import { QUICK_COMMANDS, QUICK_GROUPS, type QuickDraft } from '@/lib/assistant-quick'
import { useChatColors } from '@/lib/chat-themes'
import { addDays, dayOf, money, shortDate } from '@/lib/format'
import { useTheme } from '@/lib/theme'

type CommandIcon = (props: { color: string; size?: number }) => ReactNode

export const QUICK_ICONS: Record<QuickCommand, CommandIcon> = {
  ARTICLE: SearchIcon,
  SALES: ChartIcon,
  PURCHASES: TruckIcon,
  LINK: ScanIcon,
  DELETE_CODE: TrashIcon,
  PROMO_CODES: PollIcon,
  PLU: ScaleIcon,
  PRICE: TagIcon,
  PROMOTION: SparklesIcon,
  SALE_FIX: StoreIcon,
  BLOCK: BanIcon,
}

const EXAMPLES = [
  'Ile kupiliśmy mleka Łaciate w tym miesiącu i po jakiej cenie?',
  'Jaka była marża nabiału w poprzednim tygodniu?',
  'Które artykuły z pieczywa sprzedały się najlepiej w ostatnich 7 dniach?',
]

/** Od tej wielkości czcionki polecenia stoją jedno pod drugim: w dwóch kolumnach nazwy łamałyby się na 3 wiersze. */
const ONE_COLUMN_SCALE = 1.25

/** Początek rozmowy: polecenie, skan, wynik. Pod spodem przykłady pytań własnymi słowami. */
export function QuickPanel({
  commands,
  configured,
  onCommand,
  onExample,
}: {
  commands: QuickCommand[]
  configured: boolean
  onCommand: (command: QuickCommand) => void
  /** Przykład trafia do pola tekstu: pytanie kosztuje, więc wysyła je osoba. */
  onExample: (question: string) => void
}) {
  const t = useTheme()
  const c = useChatColors()
  const { fontScale } = useWindowDimensions()
  const width = fontScale >= ONE_COLUMN_SCALE ? '100%' : '50%'
  const groups = QUICK_GROUPS.map((group) => ({
    ...group,
    commands: group.commands.filter((command) => commands.includes(command)),
  })).filter((group) => group.commands.length > 0)
  return (
    <ScrollView style={{ flex: 1 }} contentContainerStyle={styles.panelScroll} keyboardShouldPersistTaps="handled">
      <View style={[styles.panel, { backgroundColor: c.in }]}>
        {groups.length > 0 ? (
          <View style={{ gap: 3, paddingHorizontal: 8 }}>
            <Text style={{ color: c.text, fontSize: 19, fontWeight: '700' }}>Wybierz, zeskanuj, gotowe</Text>
            <Text style={{ color: c.meta, fontSize: 14, lineHeight: 19 }}>
              Dotknij polecenia i zeskanuj kod z półki albo opakowania.
            </Text>
          </View>
        ) : null}
        {groups.map((group) => (
          <View key={group.label}>
            <Text style={[styles.group, { color: c.meta }]}>{group.label}</Text>
            <View style={{ flexDirection: 'row', flexWrap: 'wrap' }}>
              {group.commands.map((command) => {
                const Icon = QUICK_ICONS[command]
                return (
                  <Pressable
                    key={command}
                    onPress={() => onCommand(command)}
                    accessibilityRole="button"
                    style={({ pressed }) => [styles.command, { width }, pressed ? { backgroundColor: t.muted } : null]}
                  >
                    <Icon color={c.accent} size={22} />
                    <Text style={{ color: c.text, fontSize: 15, lineHeight: 19, fontWeight: '600', flex: 1 }}>
                      {QUICK_COMMANDS[command].label}
                    </Text>
                  </Pressable>
                )
              })}
            </View>
          </View>
        ))}
        {configured ? (
          <View style={{ gap: 8, paddingHorizontal: 8 }}>
            <Text style={{ color: c.meta, fontSize: 14, fontWeight: '600' }}>
              {groups.length > 0 ? 'Albo zapytaj własnymi słowami' : 'O co chcesz zapytać?'}
            </Text>
            {EXAMPLES.map((example) => (
              <Pressable
                key={example}
                onPress={() => onExample(example)}
                accessibilityRole="button"
                style={({ pressed }) => [styles.example, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
              >
                <Text style={{ color: c.text, fontSize: 14, lineHeight: 19 }}>{example}</Text>
              </Pressable>
            ))}
          </View>
        ) : (
          <View style={[styles.example, { backgroundColor: t.warnBg, marginHorizontal: 8 }]}>
            <Text style={{ color: t.warnText, fontSize: 14, lineHeight: 19 }}>
              Na pytania własnymi słowami asystent jeszcze nie odpowie: na serwerze brakuje klucza do modelu AI.
              {groups.length > 0 ? ' Polecenia powyżej działają bez niego.' : ''}
            </Text>
          </View>
        )}
      </View>
    </ScrollView>
  )
}

const SOLD_BY: { value: QuickDraft['soldBy']; label: string }[] = [
  { value: 'catalog', label: 'Jak w kartotece' },
  { value: 'weight', label: 'Na wagę' },
  { value: 'piece', label: 'Na sztuki' },
]

/** Koniec promocji z kilku najczęstszych dni; inne terminy ustawia się na ekranie promocji. */
const DAYS = [0, 1, 3, 7, 14]

/** Szybkie polecenie w miejscu pola tekstu: kod ze skanera, cena, dzień i odpowiedzi na pytanie serwera. */
export function QuickForm({
  storeId,
  draft,
  question,
  error,
  running,
  canLookUp,
  bottom,
  onChange,
  onScan,
  onRun,
  onClose,
}: {
  storeId: string
  draft: QuickDraft
  question: QuickQuestion | null
  error: string | null
  running: boolean
  canLookUp: boolean
  /** Miejsce na pasek nawigacji telefonu. */
  bottom: number
  onChange: (changes: Partial<QuickDraft>) => void
  onScan: (field: 'code' | 'target') => void
  /** `typed`: tekst prosto z pola przy Enterze; skaner wysyła go, zanim stan formularza nadąży. */
  onRun: (answer?: Partial<QuickRequest>, typed?: Partial<QuickDraft>) => void
  onClose: () => void
}) {
  const t = useTheme()
  const c = useChatColors()
  const { label, fields } = QUICK_COMMANDS[draft.command]
  const Icon = QUICK_ICONS[draft.command]
  const price = useRef<TextInputInstance>(null)
  const needsTarget = question !== null && question.options.length === 0
  const link = draft.command === 'LINK'
  const [today] = useState(() => dayOf(new Date().toISOString()))
  const known = draft.code.length >= 6
  const wantsPrice = fields.includes('price') && known && !draft.price && !running

  // Po zeskanowaniu zostaje tylko cena, więc kursor od razu w niej.
  const scanned = useRef(false)
  useEffect(() => {
    if (wantsPrice && scanned.current) price.current?.focus()
    scanned.current = false
  }, [wantsPrice])

  return (
    <ScrollView
      style={{ flexGrow: 0, flexShrink: 1, backgroundColor: t.background }}
      contentContainerStyle={[styles.form, { paddingBottom: bottom + 12 }]}
      keyboardShouldPersistTaps="handled"
      bounces={false}
    >
      <View style={styles.formTitle}>
        <Icon color={c.accent} size={22} />
        <Text style={{ color: t.text, fontSize: 17, fontWeight: '700', flex: 1 }}>{label}</Text>
        <Pressable
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Zamknij polecenie"
          hitSlop={8}
          style={({ pressed }) => [styles.close, { opacity: pressed ? 0.5 : 1 }]}
        >
          <CloseIcon color={t.mutedText} size={22} />
        </Pressable>
      </View>
      <CodeField
        storeId={storeId}
        label={link ? 'Kod z opakowania' : draft.command === 'DELETE_CODE' ? 'Kod EAN do usunięcia' : 'EAN albo ITM8'}
        value={draft.code}
        preview={canLookUp && !link}
        editable={!running}
        onChange={(code) => onChange({ code, target: '' })}
        onScan={() => {
          scanned.current = true
          onScan('code')
        }}
        onSubmit={(code) =>
          fields.includes('price') && !draft.price ? price.current?.focus() : onRun(undefined, { code })
        }
      />
      {needsTarget ? (
        <CodeField
          storeId={storeId}
          label="Dopnij do artykułu (EAN albo ITM8)"
          value={draft.target}
          preview={canLookUp}
          editable={!running}
          onChange={(target) => onChange({ target })}
          onScan={() => onScan('target')}
          onSubmit={(target) => onRun(undefined, { target })}
        />
      ) : null}
      {fields.includes('price') ? (
        <View style={{ gap: 5 }}>
          <Text style={[styles.label, { color: t.mutedText }]}>
            {fields.includes('to') ? 'Cena w promocji' : 'Nowa cena'}
          </Text>
          <TextInput
            ref={price}
            value={draft.price}
            onChangeText={(value) => onChange({ price: value })}
            editable={!running}
            keyboardType="decimal-pad"
            returnKeyType="done"
            onSubmitEditing={(event) => onRun(undefined, { price: event.nativeEvent.text })}
            placeholder="np. 12,99"
            placeholderTextColor={t.mutedText}
            accessibilityLabel={fields.includes('to') ? 'Cena w promocji' : 'Nowa cena'}
            style={[styles.field, { backgroundColor: t.card, color: t.text }]}
          />
        </View>
      ) : null}
      {fields.includes('to') ? (
        <View style={{ gap: 5 }}>
          <Text style={[styles.label, { color: t.mutedText }]}>Do dnia</Text>
          <Choices
            options={DAYS.map((days) => {
              const value = addDays(today, days)
              return { value, label: days === 0 ? 'Dziś' : shortDate(value) }
            })}
            value={draft.to}
            onChange={(to) => onChange({ to })}
          />
        </View>
      ) : null}
      {fields.includes('soldBy') ? (
        <Choices options={SOLD_BY} value={draft.soldBy} onChange={(soldBy) => onChange({ soldBy })} />
      ) : null}
      {question ? (
        <View style={{ gap: 8 }} accessibilityLiveRegion="polite">
          <Text style={{ color: t.text, fontSize: 15, lineHeight: 21, fontWeight: '600' }}>{question.text}</Text>
          {question.options.map((option) => (
            <Button
              key={option.label}
              title={option.label}
              variant="secondary"
              disabled={running}
              onPress={() => onRun(option.answer)}
            />
          ))}
        </View>
      ) : null}
      {error ? <ErrorText>{error}</ErrorText> : null}
      {question && !needsTarget ? null : (
        <Pressable
          onPress={() => onRun()}
          disabled={running}
          accessibilityRole="button"
          accessibilityState={{ busy: running }}
          style={({ pressed }) => [styles.run, { backgroundColor: c.accent, opacity: pressed ? 0.85 : 1 }]}
        >
          {running ? (
            <ActivityIndicator color={c.accentText} />
          ) : (
            <Text style={{ color: c.accentText, fontSize: 16, fontWeight: '700' }}>Wykonaj</Text>
          )}
        </Pressable>
      )}
    </ScrollView>
  )
}

function CodeField({
  storeId,
  label,
  value,
  preview,
  editable,
  onChange,
  onScan,
  onSubmit,
}: {
  storeId: string
  label: string
  value: string
  /** Nazwa i cena spod kodu, żeby przed wykonaniem było widać, czy to właściwy towar. */
  preview: boolean
  editable: boolean
  onChange: (value: string) => void
  onScan: () => void
  onSubmit: (value: string) => void
}) {
  const t = useTheme()
  const c = useChatColors()
  const [settled, setSettled] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => setSettled(value), 250)
    return () => clearTimeout(timer)
  }, [value])
  const ready = /^\d{6,14}$/.test(settled)
  const { data } = useCodeArticles(storeId, [settled], preview && ready)
  const article = ready && preview ? data?.get(codeKey(settled)) : undefined
  return (
    <View style={{ gap: 5 }}>
      <Text style={[styles.label, { color: t.mutedText }]}>{label}</Text>
      <View style={{ flexDirection: 'row', gap: 8 }}>
        <TextInput
          value={value}
          onChangeText={(text) => onChange(text.replace(/\D/g, ''))}
          editable={editable}
          keyboardType="number-pad"
          returnKeyType="done"
          onSubmitEditing={(event) => onSubmit(event.nativeEvent.text.replace(/\D/g, ''))}
          accessibilityLabel={label}
          maxLength={14}
          style={[styles.field, { flex: 1, backgroundColor: t.card, color: t.text }]}
        />
        <Pressable
          onPress={onScan}
          disabled={!editable}
          accessibilityRole="button"
          accessibilityLabel={`Skanuj: ${label}`}
          style={({ pressed }) => [styles.scan, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
        >
          <ScanIcon color={t.text} size={22} />
        </Pressable>
      </View>
      {article ? (
        <Text style={{ color: t.text, fontSize: 14, lineHeight: 19 }}>
          {[article.name, article.regularPrice != null ? money(article.regularPrice) : null]
            .filter(Boolean)
            .join(' · ')}
        </Text>
      ) : null}
    </View>
  )
}

function Choices<T extends string>({
  options,
  value,
  onChange,
}: {
  options: { value: T; label: string }[]
  value: string
  onChange: (value: T) => void
}) {
  const t = useTheme()
  const c = useChatColors()
  return (
    <View accessibilityRole="radiogroup" style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 8 }}>
      {options.map((option) => {
        const selected = option.value === value
        return (
          <Pressable
            key={option.value}
            onPress={() => onChange(option.value)}
            accessibilityRole="radio"
            accessibilityState={{ checked: selected }}
            style={({ pressed }) => [
              styles.choice,
              { backgroundColor: selected ? c.accent : t.card, opacity: pressed ? 0.8 : 1 },
            ]}
          >
            <Text style={{ color: selected ? c.accentText : t.text, fontSize: 15, fontWeight: '600' }}>
              {option.label}
            </Text>
          </Pressable>
        )
      })}
    </View>
  )
}

const styles = StyleSheet.create({
  panelScroll: { flexGrow: 1, justifyContent: 'center', padding: 12 },
  panel: { borderRadius: 14, paddingVertical: 16, paddingHorizontal: 8, gap: 16 },
  group: { fontSize: 14, fontWeight: '600', paddingHorizontal: 8, paddingBottom: 2 },
  command: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    minHeight: 52,
    paddingHorizontal: 8,
    paddingVertical: 8,
    borderRadius: 10,
  },
  example: { borderRadius: 14, paddingHorizontal: 13, paddingVertical: 11 },
  form: { paddingHorizontal: 14, paddingTop: 10, gap: 12 },
  formTitle: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  close: { width: 36, height: 36, alignItems: 'center', justifyContent: 'center' },
  label: { fontSize: 13, fontWeight: '500' },
  field: {
    minHeight: 48,
    borderRadius: 12,
    paddingHorizontal: 14,
    paddingVertical: 10,
    fontSize: 17,
    fontVariant: ['tabular-nums'],
  },
  scan: { width: 52, minHeight: 48, borderRadius: 12, alignItems: 'center', justifyContent: 'center' },
  choice: { minHeight: 44, justifyContent: 'center', borderRadius: 12, paddingHorizontal: 14 },
  run: { minHeight: 50, borderRadius: 14, alignItems: 'center', justifyContent: 'center' },
})
