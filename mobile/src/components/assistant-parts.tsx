import { createContext, use, type ReactNode } from 'react'
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native'

import { Badge, Button, Card, Muted, type BadgeTone } from '@/components/ui'
import type { QuestionKind } from '@/lib/assistant'
import { taskApi, type TaskTool } from '@/lib/assistant-tasks'
import { useTheme } from '@/lib/theme'

/** Pasek na dole po zmianie; z `action` ma „Przywróć”. */
export type Undo = { label: string; action?: () => Promise<unknown> }

/**
 * Co propozycje biorą z ekranu rozmowy: sklep, prawa, trwające żądanie i jego uruchomienie. `run` pokazuje błąd
 * i odświeża rozmowę, a `undo` daje pasek „Przywróć”.
 */
export type ProposalContext = {
  storeId: string
  /** Edycja Wprowadzania danych: zatwierdzanie i zmiany zleceń. */
  canEdit: boolean
  /** Podgląd Wprowadzania danych: protokoły i cenówki. */
  canUse: boolean
  /** Klucz trwającego żądania; w tym czasie pozostałe przyciski czekają. */
  busy: string | null
  run: (key: string, action: () => Promise<unknown>, undo?: Undo) => void
  refresh: () => void
  /** „Nie” na pytanie (`answered`) albo powrót do niego; poza rozmową bez działania. */
  answer: (messageId: string, kind: QuestionKind, answered: boolean) => Promise<unknown>
  /** Karta artykułu; brak = osoba bez dostępu do statystyk. */
  openArticle?: (itm8: string) => void
}

const Context = createContext<ProposalContext | null>(null)
export const ProposalProvider = Context.Provider

export function useProposals() {
  const context = use(Context)
  if (!context) throw new Error('useProposals poza ProposalProvider')
  return context
}

export const NO_EDIT = 'Zatwierdza osoba z edycją Wprowadzania danych.'

export function Title({ children }: { children: ReactNode }) {
  const t = useTheme()
  return <Text style={{ color: t.text, fontSize: 16, fontWeight: '700', lineHeight: 21 }}>{children}</Text>
}

/** Artykuł propozycji; dotknięcie otwiera jego kartę. Nowy artykuł nie ma jeszcze karty. */
export function ArticleName({
  article,
  plain,
}: {
  article: { itm8: string; name: string | null; brand?: string | null; newArticle?: boolean | null }
  /** Sam napis: dotknięcie wybiera artykuł, a nie otwiera jego kartę. */
  plain?: boolean
}) {
  const t = useTheme()
  const { openArticle } = useProposals()
  const content = (
    <>
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600', lineHeight: 20 }}>
        {[article.name ?? article.itm8, article.brand].filter(Boolean).join(' - ')}
      </Text>
      <Muted style={styles.numbers}>
        {article.newArticle ? `Nowy artykuł, EAN ${article.itm8}` : `ITM8 ${article.itm8}`}
      </Muted>
    </>
  )
  if (!openArticle || plain || article.newArticle) return <View style={styles.article}>{content}</View>
  return (
    <Pressable
      onPress={() => openArticle(article.itm8)}
      accessibilityRole="link"
      accessibilityHint="Otwiera kartę artykułu"
      hitSlop={6}
      style={({ pressed }) => [styles.article, pressed ? { opacity: 0.6 } : null]}
    >
      {content}
    </Pressable>
  )
}

export function Status({ tone, working, children }: { tone: BadgeTone; working?: boolean; children: string }) {
  const t = useTheme()
  return (
    <View style={styles.status} accessibilityLiveRegion="polite">
      <Badge tone={tone}>{children}</Badge>
      {working ? <ActivityIndicator size="small" color={t.mutedText} /> : null}
    </View>
  )
}

export const waitingLabel = (queuePosition: number | null) =>
  queuePosition && queuePosition > 1 ? `Czeka na komputer (${queuePosition}. w kolejce)` : 'Czeka na komputer'

/** Mały przycisk pod stanem zlecenia (Ponów, Anuluj…). */
export function Action({
  id,
  title,
  strong,
  onPress,
}: {
  id: string
  title: string
  strong?: boolean
  onPress: () => void
}) {
  const t = useTheme()
  const { busy } = useProposals()
  return (
    <Pressable
      onPress={onPress}
      disabled={busy !== null}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.action,
        {
          backgroundColor: strong ? t.primary : t.muted,
          opacity: busy !== null && busy !== id ? 0.5 : pressed ? 0.8 : 1,
        },
      ]}
    >
      {busy === id ? (
        <ActivityIndicator size="small" color={strong ? t.primaryText : t.text} />
      ) : (
        <Text style={{ color: strong ? t.primaryText : t.text, fontSize: 14, fontWeight: '600' }}>{title}</Text>
      )}
    </Pressable>
  )
}

export function Actions({ children }: { children: ReactNode }) {
  return <View style={styles.actions}>{children}</View>
}

/** Ponów, Anuluj i Przywróć: te same przy każdym zleceniu z asystenta. */
export function TaskActions({
  tool,
  request,
  retryTitle = 'Ponów',
  cancelled,
}: {
  tool: TaskTool
  request: { id: string; status: string }
  retryTitle?: string
  /** Napis na pasku po anulowaniu. */
  cancelled: string
}) {
  const { storeId, run } = useProposals()
  const { id, status } = request
  const key = (name: string) => `${name}:${id}`
  const retry = status === 'FAILED' || status === 'PARTIAL'
  const cancel = status === 'FAILED' || status === 'WAITING'
  if (!retry && !cancel && status !== 'CANCELLED') return null
  return (
    <Actions>
      {retry ? (
        <Action
          id={key('ponow')}
          title={retryTitle}
          strong
          onPress={() => run(key('ponow'), () => taskApi.step(storeId, tool, id, 'retry'))}
        />
      ) : null}
      {cancel ? (
        <Action
          id={key('anuluj')}
          title="Anuluj"
          onPress={() =>
            run(key('anuluj'), () => taskApi.step(storeId, tool, id, 'cancel'), {
              label: cancelled,
              action: () => taskApi.step(storeId, tool, id, 'restore'),
            })
          }
        />
      ) : null}
      {status === 'CANCELLED' ? (
        <Action
          id={key('przywroc')}
          title="Przywróć"
          strong
          onPress={() => run(key('przywroc'), () => taskApi.step(storeId, tool, id, 'restore'))}
        />
      ) : null}
    </Actions>
  )
}

export function Failure({ children }: { children: string }) {
  const t = useTheme()
  return <Text style={{ color: t.danger, fontSize: 14, lineHeight: 19 }}>{children}</Text>
}

export function Warning({ children }: { children: ReactNode }) {
  const t = useTheme()
  return (
    <View style={[styles.warning, { backgroundColor: t.warnBg }]}>
      <Text style={{ color: t.warnText, fontSize: 14, fontWeight: '500', lineHeight: 19 }}>{children}</Text>
    </View>
  )
}

/** Pozycje pod sobą, z kreską między nimi. */
export function Rows({ children }: { children: ReactNode[] }) {
  const t = useTheme()
  return children.map((child, index) => (
    <View key={index} style={[styles.row, index > 0 ? [styles.separated, { borderColor: t.border }] : null]}>
      {child}
    </View>
  ))
}

/**
 * Pytanie asystenta w rozmowie: tytuł, pozycje, główna odpowiedź, dodatkowe i „Nie”, które odkłada pytanie (da się do
 * niego wrócić).
 */
export function QuestionCard({
  messageId,
  kind,
  title,
  children,
  confirm,
  extra,
  note,
  declineLabel = 'Nie',
}: {
  messageId: string
  kind: QuestionKind
  title: string
  children?: ReactNode
  /** Brak = osoba bez prawa zatwierdzania. `id` to klucz żądania w `run`. */
  confirm?: { id: string; title: string; danger?: boolean; disabled?: boolean; onPress: () => void } | null
  extra?: ReactNode
  note?: string | null
  declineLabel?: string
}) {
  const { busy, run, answer } = useProposals()
  const key = `nie:${messageId}:${kind}`
  return (
    <Card>
      <Title>{title}</Title>
      {children}
      <View style={styles.buttons}>
        {confirm ? (
          <Button
            title={confirm.title}
            variant={confirm.danger ? 'danger' : 'primary'}
            loading={busy === confirm.id}
            disabled={confirm.disabled || (busy !== null && busy !== confirm.id)}
            onPress={confirm.onPress}
          />
        ) : null}
        {extra}
        <Button
          title={declineLabel}
          variant="ghost"
          loading={busy === key}
          disabled={busy !== null && busy !== key}
          onPress={() =>
            run(key, () => answer(messageId, kind, true), {
              label: 'Pytanie odłożone',
              action: () => answer(messageId, kind, false),
            })
          }
        />
      </View>
      {note ? <Muted style={styles.note}>{note}</Muted> : null}
    </Card>
  )
}

const styles = StyleSheet.create({
  numbers: { fontVariant: ['tabular-nums'] },
  article: { flexShrink: 1, gap: 1 },
  status: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  action: {
    minHeight: 44,
    minWidth: 76,
    borderRadius: 12,
    paddingHorizontal: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  warning: { borderRadius: 10, paddingHorizontal: 12, paddingVertical: 9 },
  row: { gap: 8 },
  separated: { borderTopWidth: StyleSheet.hairlineWidth, paddingTop: 12 },
  buttons: { gap: 4 },
  note: { lineHeight: 18 },
})
