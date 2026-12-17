import * as Clipboard from 'expo-clipboard'
import * as Haptics from 'expo-haptics'
import { useEffect, useState, type ReactNode } from 'react'
import { Alert, Animated, Modal, PanResponder, Pressable, StyleSheet, Text, TextInput, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { CopyIcon, ReplyIcon, SmilePlusIcon } from '@/components/icons'
import { useReduceMotion } from '@/lib/motion'
import type { Theme } from '@/lib/theme'
import type { ChatMessage, ChatReaction, ChatReply } from '@/lib/types'

/*
 * Odpowiedzi i reakcje w rozmowie w telefonie (jak w WhatsAppie): przesunięcie dymka w prawo zaczyna odpowiedź,
 * przytrzymanie otwiera menu z szybkimi reakcjami i akcjami, a pod dymkiem stoją plakietki reakcji.
 * Gesty na PanResponder i Animated z samego React Native, bez nowych bibliotek natywnych.
 */

/** Szybkie reakcje jak w przeglądarce (`EmojiGifPicker.tsx`). */
export const QUICK_REACTIONS = ['👍', '❤️', '😂', '😮', '😢', '🙏']

/** Od tylu punktów przesunięcia puszczenie zaczyna odpowiedź. */
const SWIPE_THRESHOLD = 56
const SWIPE_MAX = 80

/** Gest przesunięcia poza komponentem: stan gestu (przekroczony próg, bieżące wywołania) żyje w zamknięciu, nie w refach. */
function createSwipe() {
  const x = new Animated.Value(0)
  let armed = false
  let onReply = () => {}
  let reduceMotion = false
  const back = () => {
    armed = false
    if (reduceMotion) {
      x.setValue(0)
      return
    }
    Animated.spring(x, { toValue: 0, useNativeDriver: true, bounciness: 4, speed: 18 }).start()
  }
  const responder = PanResponder.create({
    // Przechwycenie przy wyraźnie poziomym ruchu w prawo, więc przewijanie listy i przytrzymanie działają dalej.
    onMoveShouldSetPanResponderCapture: (_, gesture) =>
      gesture.dx > 12 && Math.abs(gesture.dx) > Math.abs(gesture.dy) * 2,
    onPanResponderTerminationRequest: () => false,
    onPanResponderGrant: () => {
      armed = false
    },
    onPanResponderMove: (_, gesture) => {
      const dx = Math.max(0, gesture.dx)
      // Za progiem opór: dymek idzie coraz wolniej.
      const shown = dx <= SWIPE_THRESHOLD ? dx : Math.min(SWIPE_MAX, SWIPE_THRESHOLD + (dx - SWIPE_THRESHOLD) * 0.3)
      x.setValue(shown)
      const crossed = dx >= SWIPE_THRESHOLD
      if (crossed !== armed) {
        armed = crossed
        if (crossed) void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => undefined)
      }
    },
    onPanResponderRelease: () => {
      if (armed) onReply()
      back()
    },
    onPanResponderTerminate: back,
  })
  return {
    x,
    responder,
    update(nextOnReply: () => void, nextReduceMotion: boolean) {
      onReply = nextOnReply
      reduceMotion = nextReduceMotion
    },
  }
}

/** Przesunięcie w prawo: za dymkiem pojawia się strzałka, po progu krótka wibracja, puszczenie = odpowiedź. */
export function SwipeToReply({
  enabled,
  onReply,
  theme: t,
  children,
}: {
  enabled: boolean
  onReply: () => void
  theme: Theme
  children: ReactNode
}) {
  const reduceMotion = useReduceMotion()
  // Gest tworzony raz na dymek; bieżące onReply i ograniczony ruch dostaje po każdej zmianie.
  const [swipe] = useState(createSwipe)
  useEffect(() => swipe.update(onReply, reduceMotion), [swipe, onReply, reduceMotion])
  const { x, responder } = swipe

  if (!enabled) return <>{children}</>
  const iconOpacity = x.interpolate({ inputRange: [8, SWIPE_THRESHOLD], outputRange: [0, 1], extrapolate: 'clamp' })
  const iconScale = x.interpolate({ inputRange: [8, SWIPE_THRESHOLD], outputRange: [0.5, 1], extrapolate: 'clamp' })
  return (
    <View {...responder.panHandlers}>
      <Animated.View
        pointerEvents="none"
        style={[
          styles.swipeIcon,
          { backgroundColor: t.muted, opacity: iconOpacity, transform: [{ scale: iconScale }] },
        ]}
      >
        <ReplyIcon color={t.text} size={16} />
      </Animated.View>
      <Animated.View style={{ transform: [{ translateX: x }] }}>{children}</Animated.View>
    </View>
  )
}

/** Krótki opis wiadomości, na którą ktoś odpowiada (cytat w dymku i pasek nad polem pisania). */
export function replyPreview(reply: Pick<ChatReply, 'preview' | 'attachmentCount' | 'retracted'>) {
  if (reply.retracted) return 'Wiadomość cofnięta'
  if (reply.preview) return reply.preview
  if (reply.attachmentCount === 1) return 'Zdjęcie'
  return reply.attachmentCount > 1 ? `Zdjęcia: ${reply.attachmentCount}` : ''
}

/** Wiadomość jako podgląd odpowiedzi (zanim serwer odda swój). */
export function replyOf(message: ChatMessage): ChatReply {
  return {
    id: message.id,
    authorId: message.authorId,
    authorName: message.authorName,
    preview: message.body ? message.body.slice(0, 140) : null,
    attachmentCount: message.attachments.length,
    retracted: message.retracted,
  }
}

/** Cytat w dymku: dotknięcie przewija do wiadomości, na którą to odpowiedź. */
export function ReplyQuote({
  reply,
  mine,
  theme: t,
  onPress,
}: {
  reply: ChatReply
  mine: boolean
  theme: Theme
  onPress: () => void
}) {
  const color = mine ? t.primaryText : t.text
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={`Odpowiedź na wiadomość od ${reply.authorName ?? 'nieznanej osoby'}. Pokaż ją`}
      style={({ pressed }) => [
        styles.quote,
        {
          backgroundColor: mine ? 'rgba(255,255,255,0.18)' : t.card,
          borderLeftColor: mine ? t.primaryText : t.chartNow,
          opacity: pressed ? 0.7 : 1,
        },
      ]}
    >
      <Text numberOfLines={1} style={[styles.quoteAuthor, { color }]}>
        {reply.authorName ?? 'Nieznana osoba'}
      </Text>
      <Text
        numberOfLines={2}
        style={[styles.quoteText, { color, opacity: 0.8 }, reply.retracted ? { fontStyle: 'italic' } : null]}
      >
        {replyPreview(reply)}
      </Text>
    </Pressable>
  )
}

/** Pasek nad polem pisania: na co odpowiadam, „×” rezygnuje. */
export function ReplyBar({ reply, theme: t, onCancel }: { reply: ChatReply; theme: Theme; onCancel: () => void }) {
  return (
    <View style={[styles.replyBar, { borderLeftColor: t.chartNow }]}>
      <ReplyIcon color={t.mutedText} size={16} />
      <View style={{ flex: 1 }}>
        <Text numberOfLines={1} style={[styles.quoteAuthor, { color: t.text }]}>
          Odpowiedź do: {reply.authorName ?? 'nieznanej osoby'}
        </Text>
        <Text numberOfLines={1} style={[styles.quoteText, { color: t.mutedText }]}>
          {replyPreview(reply)}
        </Text>
      </View>
      <Pressable
        onPress={onCancel}
        accessibilityRole="button"
        accessibilityLabel="Nie odpowiadaj na tę wiadomość"
        hitSlop={10}
        style={({ pressed }) => [styles.replyClose, { backgroundColor: t.muted, opacity: pressed ? 0.7 : 1 }]}
      >
        <Text style={{ color: t.text, fontSize: 16, lineHeight: 18, fontWeight: '700' }}>×</Text>
      </Pressable>
    </View>
  )
}

/** Plakietki pod dymkiem: dotknięcie dodaje albo zdejmuje moją reakcję, przytrzymanie pokazuje, kto zareagował. */
export function ReactionChips({
  reactions,
  mine,
  theme: t,
  onToggle,
}: {
  reactions: ChatReaction[]
  mine: boolean
  theme: Theme
  onToggle: (emoji: string) => void
}) {
  return (
    <View style={[styles.chips, mine ? { justifyContent: 'flex-end' } : null]}>
      {reactions.map((reaction) => (
        <Pressable
          key={reaction.emoji}
          onPress={() => onToggle(reaction.emoji)}
          onLongPress={() => Alert.alert(reaction.emoji, reaction.names.join('\n'))}
          delayLongPress={350}
          accessibilityRole="button"
          accessibilityState={{ selected: reaction.mine }}
          accessibilityLabel={`${reaction.emoji}: ${reaction.names.join(', ')}${
            reaction.mine ? '. Dotknij, żeby zdjąć swoją reakcję' : '. Dotknij, żeby dodać swoją'
          }`}
          hitSlop={4}
          style={({ pressed }) => [
            styles.chip,
            reaction.mine
              ? { backgroundColor: t.infoBg, borderColor: t.infoText }
              : { backgroundColor: t.card, borderColor: t.border },
            pressed ? { transform: [{ scale: 0.94 }] } : null,
          ]}
        >
          <Text style={styles.chipEmoji}>{reaction.emoji}</Text>
          {reaction.count > 1 ? (
            <Text style={[styles.chipCount, { color: reaction.mine ? t.infoText : t.mutedText }]}>
              {reaction.count}
            </Text>
          ) : null}
        </Pressable>
      ))}
    </View>
  )
}

/**
 * Menu po przytrzymaniu wiadomości: szybkie reakcje (moje zaznaczone, „+” wpisuje dowolną emotkę z klawiatury),
 * „Odpowiedz” i cofnięcie albo przywrócenie, gdy wolno.
 */
export function MessageMenu({
  message,
  theme: t,
  onClose,
  onReact,
  onReply,
  onRetract,
  onRestore,
}: {
  message: ChatMessage | null
  theme: Theme
  onClose: () => void
  onReact: (message: ChatMessage, emoji: string) => void
  onReply: (message: ChatMessage) => void
  onRetract: (message: ChatMessage) => void
  onRestore: (message: ChatMessage) => void
}) {
  const insets = useSafeAreaInsets()
  const [custom, setCustom] = useState(false)
  const [shown, setShown] = useState<ChatMessage | null>(message)
  // Treść zostaje na czas znikania okna; nowa wiadomość zaczyna bez pola własnej emotki.
  if (message && message !== shown) {
    setShown(message)
    setCustom(false)
  }
  const current = message ?? shown
  const canReact = !!current && !current.retracted
  const mine = new Set((current?.reactions ?? []).filter((reaction) => reaction.mine).map((reaction) => reaction.emoji))

  const react = (emoji: string) => {
    if (!current) return
    onClose()
    onReact(current, emoji)
  }
  const action = (run: (message: ChatMessage) => void) => () => {
    if (!current) return
    onClose()
    run(current)
  }

  return (
    <Modal visible={message !== null} transparent animationType="fade" onRequestClose={onClose}>
      <Pressable style={styles.backdrop} onPress={onClose} accessibilityLabel="Zamknij menu wiadomości">
        <Pressable
          // Dotknięcie karty nie zamyka menu.
          onPress={() => undefined}
          style={[styles.menu, { backgroundColor: t.card, marginBottom: Math.max(insets.bottom, 12) + 8 }]}
        >
          {current?.body ? (
            <Text numberOfLines={3} style={[styles.menuPreview, { color: t.mutedText }]}>
              {current.body}
            </Text>
          ) : null}
          {canReact ? (
            custom ? (
              <TextInput
                autoFocus
                placeholder="Wpisz emotkę z klawiatury"
                placeholderTextColor={t.mutedText}
                onChangeText={(value) => {
                  const emoji = value.trim()
                  if (emoji) react(emoji)
                }}
                style={[styles.customInput, { color: t.text, borderColor: t.border, backgroundColor: t.background }]}
              />
            ) : (
              <View style={styles.quickRow}>
                {QUICK_REACTIONS.map((emoji) => (
                  <Pressable
                    key={emoji}
                    onPress={() => react(emoji)}
                    accessibilityRole="button"
                    accessibilityState={{ selected: mine.has(emoji) }}
                    accessibilityLabel={mine.has(emoji) ? `Zdejmij reakcję ${emoji}` : `Zareaguj ${emoji}`}
                    style={({ pressed }) => [
                      styles.quick,
                      mine.has(emoji) ? { backgroundColor: t.infoBg } : null,
                      pressed ? { transform: [{ scale: 0.9 }], backgroundColor: t.muted } : null,
                    ]}
                  >
                    <Text style={styles.quickEmoji}>{emoji}</Text>
                  </Pressable>
                ))}
                <Pressable
                  onPress={() => setCustom(true)}
                  accessibilityRole="button"
                  accessibilityLabel="Inna emotka"
                  style={({ pressed }) => [styles.quick, { backgroundColor: pressed ? t.border : t.muted }]}
                >
                  <SmilePlusIcon color={t.text} size={20} />
                </Pressable>
              </View>
            )
          ) : null}
          {canReact ? (
            <MenuItem label="Odpowiedz" theme={t} onPress={action(onReply)} icon={<ReplyIcon color={t.text} />} />
          ) : null}
          {canReact && current?.body ? (
            <MenuItem
              label="Kopiuj"
              theme={t}
              onPress={action((message) => {
                void Clipboard.setStringAsync(message.body ?? '')
                  .then(() => Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success))
                  .catch(() => Alert.alert('Nie udało się skopiować'))
              })}
              icon={<CopyIcon color={t.text} />}
            />
          ) : null}
          {current?.canRetract ? (
            <MenuItem label="Cofnij dla wszystkich" theme={t} danger onPress={action(onRetract)} />
          ) : null}
          {current?.canRestore ? <MenuItem label="Przywróć wiadomość" theme={t} onPress={action(onRestore)} /> : null}
        </Pressable>
      </Pressable>
    </Modal>
  )
}

function MenuItem({
  label,
  theme: t,
  icon,
  danger,
  onPress,
}: {
  label: string
  theme: Theme
  icon?: ReactNode
  danger?: boolean
  onPress: () => void
}) {
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.menuItem,
        { borderTopColor: t.border },
        pressed ? { backgroundColor: t.muted } : null,
      ]}
    >
      {icon ?? <View style={{ width: 20 }} />}
      <Text style={[styles.menuLabel, { color: danger ? t.danger : t.text }]}>{label}</Text>
    </Pressable>
  )
}

const styles = StyleSheet.create({
  swipeIcon: {
    position: 'absolute',
    left: 4,
    top: '50%',
    marginTop: -15,
    width: 30,
    height: 30,
    borderRadius: 15,
    alignItems: 'center',
    justifyContent: 'center',
  },
  quote: { borderLeftWidth: 3, borderRadius: 8, paddingHorizontal: 8, paddingVertical: 4, marginBottom: 4 },
  quoteAuthor: { fontSize: 12, fontWeight: '700' },
  quoteText: { fontSize: 13, lineHeight: 17 },
  replyBar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    marginHorizontal: 12,
    marginTop: 8,
    paddingLeft: 10,
    borderLeftWidth: 3,
  },
  replyClose: { width: 26, height: 26, borderRadius: 13, alignItems: 'center', justifyContent: 'center' },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 4, marginTop: -4, marginHorizontal: 6 },
  chip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 3,
    borderWidth: 1,
    borderRadius: 999,
    paddingHorizontal: 7,
    paddingVertical: 2,
  },
  chipEmoji: { fontSize: 14 },
  chipCount: { fontSize: 12, fontWeight: '600', fontVariant: ['tabular-nums'] },
  backdrop: { flex: 1, justifyContent: 'flex-end', backgroundColor: 'rgba(0,0,0,0.35)', paddingHorizontal: 12 },
  menu: { borderRadius: 18, overflow: 'hidden', paddingTop: 12 },
  menuPreview: { fontSize: 13, lineHeight: 18, paddingHorizontal: 16, marginBottom: 8 },
  quickRow: { flexDirection: 'row', justifyContent: 'space-between', paddingHorizontal: 10, paddingBottom: 10 },
  quick: { width: 42, height: 42, borderRadius: 21, alignItems: 'center', justifyContent: 'center' },
  quickEmoji: { fontSize: 24 },
  customInput: {
    marginHorizontal: 12,
    marginBottom: 10,
    borderWidth: 1,
    borderRadius: 12,
    paddingHorizontal: 12,
    paddingVertical: 10,
    fontSize: 16,
  },
  menuItem: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 16,
    paddingVertical: 14,
    borderTopWidth: StyleSheet.hairlineWidth,
  },
  menuLabel: { fontSize: 16 },
})
