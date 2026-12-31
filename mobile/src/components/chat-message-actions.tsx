import * as Haptics from 'expo-haptics'
import { Image } from 'expo-image'
import { useEffect, useState, type ReactNode } from 'react'
import { Alert, Animated, PanResponder, Pressable, StyleSheet, Text, TextInput, View } from 'react-native'

import {
  BellOffIcon,
  CloseIcon,
  CopyIcon,
  ForwardIcon,
  InfoIcon,
  ListChecksIcon,
  MessageIcon,
  MicIcon,
  PencilIcon,
  PinIcon,
  PinOffIcon,
  PlusIcon,
  ReplyIcon,
  RotateIcon,
  ShareIcon,
  StarIcon,
  StarOffIcon,
  TrashIcon,
} from '@/components/icons'
import { runAfterClose, SheetFrame, SheetItem, type SheetOption } from '@/components/OptionSheet'
import { imageSource } from '@/lib/api'
import { chatImagePath } from '@/lib/chat'
import type { MessageActions } from '@/lib/chat-actions'
import { replyText } from '@/lib/chat-format'
import { plainText } from '@/lib/chat-markup'
import type { ChatColors } from '@/lib/chat-themes'
import { useReduceMotion } from '@/lib/motion'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatMessage, ChatReaction, ChatReply } from '@/lib/types'

/*
 * Odpowiedzi, reakcje i menu wiadomości w telefonie (jak w WhatsAppie): przesunięcie dymka w prawo zaczyna odpowiedź,
 * przytrzymanie otwiera menu z szybkimi reakcjami i czynnościami, a pod dymkiem stoją plakietki reakcji.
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
        style={[styles.swipeIcon, { backgroundColor: t.card, opacity: iconOpacity, transform: [{ scale: iconScale }] }]}
      >
        <ReplyIcon color={t.text} size={16} />
      </Animated.View>
      <Animated.View style={{ transform: [{ translateX: x }] }}>{children}</Animated.View>
    </View>
  )
}

/** Wiadomość jako podgląd odpowiedzi (zanim serwer odda swój). */
export function replyOf(message: ChatMessage): ChatReply {
  const first = message.attachments[0]
  return {
    id: message.id,
    authorId: message.authorId,
    authorName: message.authorName,
    preview: message.body ? message.body.slice(0, 140) : null,
    attachmentCount: message.attachments.length,
    retracted: message.retracted,
    attachmentKind: first?.kind ?? null,
    durationMs: first?.durationMs ?? null,
    imageId: first?.kind === 'IMAGE' ? first.id : null,
  }
}

const authorOf = (reply: ChatReply, meId: string) => (reply.authorId === meId ? 'Ty' : (reply.authorName ?? 'Ktoś'))

/** Cytat w dymku: dotknięcie przewija do wiadomości, na którą to odpowiedź. */
export function ReplyQuote({
  reply,
  meId,
  mine,
  colors: c,
  onPress,
  onLongPress,
}: {
  reply: ChatReply
  meId: string
  mine: boolean
  colors: ChatColors
  onPress: () => void
  onLongPress?: () => void
}) {
  const author = authorOf(reply, meId)
  return (
    <Pressable
      onPress={onPress}
      onLongPress={onLongPress}
      delayLongPress={350}
      accessibilityRole="button"
      accessibilityLabel={`Odpowiedź na wiadomość: ${author}. Pokaż ją`}
      style={({ pressed }) => [
        styles.quote,
        { backgroundColor: mine ? c.insetOut : c.insetIn, borderLeftColor: c.accent, opacity: pressed ? 0.7 : 1 },
      ]}
    >
      <View style={styles.quoteText}>
        <Text numberOfLines={1} style={[styles.quoteAuthor, { color: c.accent }]}>
          {author}
        </Text>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: 3 }}>
          {reply.attachmentKind === 'AUDIO' && !reply.retracted ? <MicIcon color={c.meta} size={14} /> : null}
          <Text
            numberOfLines={2}
            style={[styles.quoteBody, { color: c.meta }, reply.retracted ? { fontStyle: 'italic' } : null]}
          >
            {plainText(replyText(reply))}
          </Text>
        </View>
      </View>
      {reply.imageId ? (
        <Image
          source={imageSource(chatImagePath(reply.imageId))}
          contentFit="cover"
          cachePolicy="memory-disk"
          style={{ width: 48, minHeight: 48 }}
        />
      ) : null}
    </Pressable>
  )
}

/** Pasek nad polem pisania: na co odpowiadam albo co zmieniam; „×” rezygnuje. */
export function ReplyBar({
  reply,
  editing,
  meId,
  colors: c,
  theme: t,
  onCancel,
}: {
  reply: ChatReply
  editing: boolean
  meId: string
  colors: ChatColors
  theme: Theme
  onCancel: () => void
}) {
  return (
    <View style={[styles.replyBar, { borderLeftColor: c.accent, backgroundColor: t.card }]}>
      {editing ? <PencilIcon color={t.mutedText} size={17} /> : <ReplyIcon color={t.mutedText} size={17} />}
      <View style={{ flex: 1 }}>
        <Text numberOfLines={1} style={[styles.quoteAuthor, { color: c.accent }]}>
          {editing ? 'Zmiana wiadomości' : authorOf(reply, meId)}
        </Text>
        <Text numberOfLines={1} style={[styles.quoteBody, { color: t.mutedText }]}>
          {plainText(replyText(reply))}
        </Text>
      </View>
      <Pressable
        onPress={onCancel}
        accessibilityRole="button"
        accessibilityLabel={editing ? 'Nie zmieniaj' : 'Nie odpowiadaj na tę wiadomość'}
        hitSlop={8}
        style={({ pressed }) => [styles.replyClose, { opacity: pressed ? 0.6 : 1 }]}
      >
        <CloseIcon color={t.mutedText} size={20} />
      </Pressable>
    </View>
  )
}

/** Plakietki pod dymkiem: dotknięcie dodaje albo zdejmuje moją reakcję, przytrzymanie pokazuje, kto zareagował. */
export function ReactionChips({
  reactions,
  mine,
  colors: c,
  theme: t,
  onToggle,
}: {
  reactions: ChatReaction[]
  mine: boolean
  colors: ChatColors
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
          hitSlop={6}
          style={({ pressed }) => [
            styles.chip,
            reaction.mine
              ? { backgroundColor: c.out, borderColor: c.accent }
              : { backgroundColor: c.in, borderColor: t.border },
            pressed ? { transform: [{ scale: 0.94 }] } : null,
          ]}
        >
          <Text style={styles.chipEmoji}>{reaction.emoji}</Text>
          {reaction.count > 1 ? <Text style={[styles.chipCount, { color: c.text }]}>{reaction.count}</Text> : null}
        </Pressable>
      ))}
    </View>
  )
}

const PIN_TIMES = [
  { hours: 24, label: 'Na 24 godziny' },
  { hours: 168, label: 'Na 7 dni' },
  { hours: 720, label: 'Na 30 dni' },
]

/** `openedAt`: czy wiadomość da się jeszcze zmienić, liczy się w chwili otwarcia menu. */
export type MenuTarget = { message: ChatMessage; openedAt: number }

type MenuProps = {
  target: MenuTarget | null
  colors: ChatColors
  onClose: () => void
  mine: boolean
  group: boolean
  pinned: boolean
  canPin: boolean
  canPost: boolean
  muted: boolean
  actions: MessageActions
  onReact: (message: ChatMessage, emoji: string) => void
  onReply: (message: ChatMessage) => void
  onEdit: (message: ChatMessage) => void
  onForward: (message: ChatMessage) => void
  onShare: (message: ChatMessage) => void
  onSelect: (message: ChatMessage) => void
  onInfo: (message: ChatMessage) => void
  onWrite: (message: ChatMessage) => void
  onMuteAuthor: (message: ChatMessage) => void
}

/** Menu po przytrzymaniu wiadomości: szybkie reakcje i czynności w kolejności z WhatsAppa. */
export function MessageMenu(props: MenuProps) {
  const { target, onClose } = props
  // Treść zostaje na czas znikania okna.
  const [shown, setShown] = useState<MenuTarget | null>(target)
  if (target && target !== shown) setShown(target)
  return (
    <SheetFrame visible={target !== null} onClose={onClose}>
      {shown ? <MenuContent key={`${shown.message.id}:${shown.openedAt}`} {...props} target={shown} /> : null}
    </SheetFrame>
  )
}

function MenuContent({
  target,
  colors: c,
  onClose,
  mine,
  group,
  pinned,
  canPin,
  canPost,
  muted,
  actions,
  ...on
}: MenuProps & { target: MenuTarget }) {
  const t = useTheme()
  const [view, setView] = useState<'main' | 'emoji' | 'pin'>('main')
  const { message } = target
  const ids = [message.id]
  const alive = !message.retracted
  const file =
    message.attachments.length === 1 && message.attachments[0].kind !== 'AUDIO' ? message.attachments[0] : null
  const editable = !!message.editableUntil && new Date(message.editableUntil).getTime() > target.openedAt
  const active = new Set((message.reactions ?? []).filter((reaction) => reaction.mine).map((item) => item.emoji))

  const run = (action: () => void, opens = false) => {
    onClose()
    runAfterClose(action, opens)
  }
  const react = (emoji: string) => run(() => on.onReact(message, emoji))

  if (view === 'emoji') {
    return (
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
    )
  }
  if (view === 'pin') {
    return (
      <>
        <Text style={[styles.pinTitle, { color: t.mutedText }]}>Jak długo ma być przypięta?</Text>
        {PIN_TIMES.map((time) => (
          <SheetItem
            key={String(time.hours)}
            label={time.label}
            icon={(color) => <PinIcon color={color} size={20} />}
            onPress={() => run(() => actions.pinMessage(message.id, time.hours))}
          />
        ))}
      </>
    )
  }

  const items: (SheetOption | false | null)[] = [
    alive &&
      canPost && {
        label: 'Odpowiedz',
        icon: (color) => <ReplyIcon color={color} size={20} />,
        onPress: () => run(() => on.onReply(message)),
      },
    group &&
      !mine &&
      !!message.authorId && {
        label: `Napisz do: ${message.authorName ?? 'tej osoby'}`,
        icon: (color) => <MessageIcon color={color} size={20} />,
        onPress: () => run(() => on.onWrite(message)),
      },
    mine &&
      alive && {
        label: 'Informacje o wiadomości',
        icon: (color) => <InfoIcon color={color} size={20} />,
        onPress: () => run(() => on.onInfo(message)),
      },
    alive &&
      !!message.body && {
        label: 'Kopiuj',
        icon: (color) => <CopyIcon color={color} size={20} />,
        onPress: () => run(() => actions.copy([message])),
      },
    alive &&
      editable && {
        label: 'Edytuj',
        icon: (color) => <PencilIcon color={color} size={20} />,
        onPress: () => run(() => on.onEdit(message)),
      },
    alive && {
      label: 'Przekaż',
      icon: (color) => <ForwardIcon color={color} size={20} />,
      onPress: () => run(() => on.onForward(message)),
    },
    alive &&
      !!file && {
        label: 'Zapisz albo udostępnij',
        icon: (color) => <ShareIcon color={color} size={20} />,
        onPress: () => run(() => on.onShare(message), true),
      },
    alive &&
      canPin && {
        label: pinned ? 'Odepnij' : 'Przypnij',
        icon: (color) => (pinned ? <PinOffIcon color={color} size={20} /> : <PinIcon color={color} size={20} />),
        onPress: () => (pinned ? run(() => actions.unpinMessage(message.id)) : setView('pin')),
      },
    alive && {
      label: message.starred ? 'Zdejmij gwiazdkę' : 'Oznacz gwiazdką',
      icon: (color) =>
        message.starred ? <StarOffIcon color={color} size={20} /> : <StarIcon color={color} size={20} />,
      onPress: () => run(() => actions.setStarred(ids, !message.starred)),
    },
    {
      label: 'Zaznacz',
      icon: (color) => <ListChecksIcon color={color} size={20} />,
      onPress: () => run(() => on.onSelect(message)),
    },
    group &&
      !mine &&
      !muted &&
      !!message.authorId && {
        label: `Wycisz: ${message.authorName ?? 'tę osobę'}`,
        icon: (color) => <BellOffIcon color={color} size={20} />,
        onPress: () => run(() => on.onMuteAuthor(message)),
      },
    message.canRestore && {
      label: 'Przywróć wiadomość',
      icon: (color) => <RotateIcon color={color} size={20} />,
      onPress: () => run(() => actions.restoreMessage(message.id)),
    },
    {
      label: 'Usuń u mnie',
      icon: (color) => <TrashIcon color={color} size={20} />,
      onPress: () => run(() => actions.hideForMe(ids)),
    },
    message.canRetract && {
      label: 'Usuń u wszystkich',
      icon: (color) => <TrashIcon color={color} size={20} />,
      danger: true,
      onPress: () => run(() => void actions.removeForAll(ids)),
    },
  ]

  return (
    <>
      {alive && !message.notice ? (
        <View style={[styles.quickRow, { borderBottomColor: t.border }]}>
          {QUICK_REACTIONS.map((emoji) => (
            <Pressable
              key={emoji}
              onPress={() => react(emoji)}
              accessibilityRole="button"
              accessibilityState={{ selected: active.has(emoji) }}
              accessibilityLabel={active.has(emoji) ? `Zdejmij reakcję ${emoji}` : `Zareaguj ${emoji}`}
              style={({ pressed }) => [
                styles.quick,
                active.has(emoji) ? { backgroundColor: c.out } : null,
                pressed ? { transform: [{ scale: 0.9 }], backgroundColor: t.muted } : null,
              ]}
            >
              <Text style={styles.quickEmoji}>{emoji}</Text>
            </Pressable>
          ))}
          <Pressable
            onPress={() => setView('emoji')}
            accessibilityRole="button"
            accessibilityLabel="Inna emotka"
            style={({ pressed }) => [styles.quick, { backgroundColor: pressed ? t.border : t.muted }]}
          >
            <PlusIcon color={t.text} size={20} />
          </Pressable>
        </View>
      ) : null}
      {items.map((item) => (item ? <SheetItem key={item.label} {...item} /> : null))}
    </>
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
  quote: {
    flexDirection: 'row',
    minWidth: 150,
    borderLeftWidth: 4,
    borderRadius: 6,
    overflow: 'hidden',
    marginBottom: 4,
  },
  quoteText: { flexGrow: 1, flexShrink: 1, paddingHorizontal: 8, paddingVertical: 5 },
  quoteAuthor: { fontSize: 13, fontWeight: '700' },
  quoteBody: { fontSize: 13.5, lineHeight: 18, flexShrink: 1 },
  replyBar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    marginHorizontal: 8,
    marginBottom: 6,
    paddingLeft: 10,
    paddingVertical: 4,
    borderLeftWidth: 4,
    borderRadius: 10,
  },
  replyClose: { width: 40, height: 40, alignItems: 'center', justifyContent: 'center' },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 4, marginTop: -5, marginHorizontal: 8, marginBottom: 2 },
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
  chipCount: { fontSize: 12.5, fontWeight: '600', fontVariant: ['tabular-nums'] },
  quickRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    paddingHorizontal: 12,
    paddingTop: 6,
    paddingBottom: 10,
    marginBottom: 4,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  quick: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center' },
  quickEmoji: { fontSize: 26 },
  pinTitle: { fontSize: 13.5, fontWeight: '600', paddingHorizontal: 18, paddingTop: 10, paddingBottom: 6 },
  customInput: {
    marginHorizontal: 14,
    marginVertical: 10,
    borderWidth: 1,
    borderRadius: 12,
    paddingHorizontal: 12,
    paddingVertical: 10,
    fontSize: 16,
  },
})
