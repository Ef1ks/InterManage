import { ActivityIndicator, Alert, Pressable, StyleSheet, Text, View } from 'react-native'

import { CheckIcon } from '@/components/icons'
import { showError, showSnack } from '@/components/Snackbar'
import { useAuth } from '@/lib/auth'
import { useFinishNotice, useRetryNotice } from '@/lib/chat'
import { doneAtLabel } from '@/lib/chat-format'
import type { ChatColors } from '@/lib/chat-themes'
import { isMatterScreen, openMatter } from '@/lib/notices'
import type { Theme } from '@/lib/theme'
import type { ChatMessage, ChatNotice, ChatNoticeItem } from '@/lib/types'

/** Sprawy do załatwienia od aplikacji: „Otwórz” tam, gdzie telefon ma ekran, a przy załatwionej kto i kiedy. */
export function NoticeCard({
  message,
  notice,
  theme: t,
  colors: c,
  onLongPress,
}: {
  message: ChatMessage
  notice: ChatNotice
  theme: Theme
  colors: ChatColors
  onLongPress?: () => void
}) {
  const finish = useFinishNotice()
  const setDone = (done: boolean) =>
    finish.mutate(
      { messageId: message.id, done },
      {
        onSuccess: () => {
          if (done) {
            showSnack('Oznaczono jako zrobione', { action: { label: 'Przywróć', run: () => setDone(false) } })
          }
        },
        onError: showError('Nie udało się zapisać'),
      },
    )
  const manual = notice.canFinish ? 'Oznacz jako zrobione' : notice.canReopen ? 'Przywróć' : null
  return (
    <View style={styles.card}>
      <Text style={[styles.title, { color: notice.doneAt ? c.meta : c.text }]}>{notice.title}</Text>
      {notice.items.map((item) => (
        <NoticeRow key={item.id} item={item} notice={notice} theme={t} colors={c} onLongPress={onLongPress} />
      ))}
      {notice.computerOnly && !notice.doneAt && !notice.items.some((item) => item.retry || item.progress) ? (
        <Text style={[styles.hint, { color: c.meta }]}>Załatwisz to na komputerze.</Text>
      ) : null}
      {manual ? (
        <Pressable
          disabled={finish.isPending}
          onPress={() => setDone(notice.canFinish)}
          onLongPress={onLongPress}
          delayLongPress={350}
          accessibilityRole="button"
          style={({ pressed }) => [styles.manual, { borderTopColor: c.insetOut, opacity: pressed ? 0.6 : 1 }]}
        >
          {finish.isPending ? (
            <ActivityIndicator size="small" color={c.accent} />
          ) : (
            <Text style={[styles.manualText, { color: c.accent }]}>{manual}</Text>
          )}
        </Pressable>
      ) : null}
    </View>
  )
}

function NoticeRow({
  item,
  notice,
  theme: t,
  colors: c,
  onLongPress,
}: {
  item: ChatNoticeItem
  notice: ChatNotice
  theme: Theme
  colors: ChatColors
  onLongPress?: () => void
}) {
  const { me, selectStore } = useAuth()
  const run = useRetryNotice()
  const { retry } = item
  const start = (path: string) =>
    run.mutate(
      { storeId: notice.storeId, path },
      {
        onSuccess: () => showSnack('Makro zlecone na komputer sklepu'),
        onError: showError('Nie udało się ponowić makra'),
      },
    )
  const askRetry = () => {
    if (!retry) return
    if (!retry.confirm) return start(retry.path)
    Alert.alert('Ponowić makro?', retry.confirm, [
      { text: 'Anuluj', style: 'cancel' },
      { text: 'Tak, ponów', onPress: () => start(retry.path) },
    ])
  }
  const open = () =>
    openMatter({ screen: notice.mobileUrl, page: item.url, storeId: notice.storeId }, me?.stores ?? [], selectStore)
  return (
    <View style={[styles.row, { borderTopColor: c.insetOut }]}>
      <View style={styles.rowText}>
        <Text style={[styles.label, { color: item.doneAt ? c.meta : c.text }]}>{item.label}</Text>
        {item.detail && !item.doneAt ? <Text style={[styles.detail, { color: c.text }]}>{item.detail}</Text> : null}
        {item.doneAt ? (
          <View style={[styles.done, { backgroundColor: t.okBg }]}>
            <CheckIcon color={t.okText} size={13} strokeWidth={3} />
            <Text style={[styles.doneText, { color: t.okText }]}>
              {item.doneBy ? `Zrobione: ${item.doneBy}` : 'Załatwione'}, {doneAtLabel(item.doneAt)}
            </Text>
          </View>
        ) : null}
        {item.progress && !item.doneAt ? (
          <View style={styles.progress}>
            <ActivityIndicator size="small" color={c.accent} />
            <Text style={[styles.progressText, { color: c.text }]}>{item.progress}</Text>
          </View>
        ) : null}
        {retry && !item.doneAt ? (
          <Pressable
            disabled={run.isPending}
            onPress={askRetry}
            onLongPress={onLongPress}
            delayLongPress={350}
            hitSlop={6}
            accessibilityRole="button"
            accessibilityLabel={`${retry.label}: ${item.label}`}
            style={({ pressed }) => [
              styles.open,
              styles.retry,
              { backgroundColor: c.accent, opacity: pressed || run.isPending ? 0.75 : 1 },
            ]}
          >
            {run.isPending ? (
              <ActivityIndicator size="small" color={c.accentText} />
            ) : (
              <Text style={[styles.openText, { color: c.accentText }]}>{retry.label}</Text>
            )}
          </Pressable>
        ) : null}
      </View>
      {isMatterScreen(notice.mobileUrl) && !item.doneAt ? (
        <Pressable
          onPress={open}
          onLongPress={onLongPress}
          delayLongPress={350}
          hitSlop={6}
          accessibilityRole="button"
          accessibilityLabel={`Otwórz: ${item.label}`}
          style={({ pressed }) => [styles.open, { backgroundColor: c.accent, opacity: pressed ? 0.75 : 1 }]}
        >
          <Text style={[styles.openText, { color: c.accentText }]}>Otwórz</Text>
        </Pressable>
      ) : null}
    </View>
  )
}

const styles = StyleSheet.create({
  card: { width: 288, maxWidth: '100%' },
  title: { fontSize: 15.5, lineHeight: 21, fontWeight: '700', marginBottom: 6 },
  row: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    gap: 10,
    paddingVertical: 8,
    borderTopWidth: StyleSheet.hairlineWidth * 2,
  },
  rowText: { flex: 1, minWidth: 0, gap: 2 },
  label: { fontSize: 15, lineHeight: 20, fontWeight: '600' },
  detail: { fontSize: 14, lineHeight: 19 },
  done: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-start',
    gap: 4,
    borderRadius: 6,
    paddingHorizontal: 6,
    paddingVertical: 2,
    marginTop: 2,
  },
  doneText: { flexShrink: 1, fontSize: 12.5, fontWeight: '600' },
  open: { minHeight: 36, justifyContent: 'center', borderRadius: 18, paddingHorizontal: 14 },
  retry: { alignSelf: 'flex-start', alignItems: 'center', marginTop: 6 },
  progress: { flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: 4 },
  progressText: { flexShrink: 1, fontSize: 13, fontWeight: '600' },
  openText: { fontSize: 14, fontWeight: '700' },
  hint: { fontSize: 12.5, marginBottom: 2 },
  manual: {
    minHeight: 44,
    alignItems: 'center',
    justifyContent: 'center',
    borderTopWidth: StyleSheet.hairlineWidth * 2,
    marginTop: 4,
  },
  manualText: { fontSize: 14.5, fontWeight: '600' },
})
