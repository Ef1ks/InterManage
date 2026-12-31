import { useEffect, useState } from 'react'
import { Animated, Easing, Pressable, StyleSheet, Text, View } from 'react-native'

import {
  BellIcon,
  BellOffIcon,
  CloseIcon,
  CopyIcon,
  ForwardIcon,
  InfoIcon,
  ListChecksIcon,
  LogOutIcon,
  PinIcon,
  SearchIcon,
  StarIcon,
  StarOffIcon,
  TrashIcon,
} from '@/components/icons'
import { OptionSheet, type SheetOption } from '@/components/OptionSheet'
import { MUTE_TIMES, useLeaveGroup, useMuteChat, type MessageActions } from '@/lib/chat-actions'
import { counted, untilLabel } from '@/lib/chat-format'
import type { ChatColors } from '@/lib/chat-themes'
import { useReduceMotion } from '@/lib/motion'
import { useTheme, type Theme } from '@/lib/theme'
import type { ChatConversation, ChatMessage, ChatPin } from '@/lib/types'

/** Pasek przypiętych wiadomości: dotknięcie przewija do wiadomości, a przy kilku pokazuje następną. */
export function PinnedBar({
  pins,
  canPin,
  colors: c,
  theme: t,
  onJump,
  onUnpin,
}: {
  pins: ChatPin[]
  canPin: boolean
  colors: ChatColors
  theme: Theme
  onJump: (messageId: string) => void
  onUnpin: (messageId: string) => void
}) {
  const [index, setIndex] = useState(0)
  if (pins.length === 0) return null
  const current = index % pins.length
  const pin = pins[current]
  return (
    <View style={[styles.pins, { backgroundColor: t.card, borderBottomColor: t.border }]}>
      {pins.length > 1 ? (
        <View style={styles.pinMarks}>
          {pins.map((item, position) => (
            <View
              key={item.messageId}
              style={{
                flex: 1,
                borderRadius: 2,
                backgroundColor: position === current ? c.accent : t.barMuted,
              }}
            />
          ))}
        </View>
      ) : null}
      <Pressable
        onPress={() => {
          onJump(pin.messageId)
          setIndex((current + 1) % pins.length)
        }}
        accessibilityRole="button"
        accessibilityLabel={`Przypięta wiadomość ${untilLabel(pin.expiresAt)}: ${pin.preview}`}
        style={({ pressed }) => [styles.pin, { opacity: pressed ? 0.6 : 1 }]}
      >
        <PinIcon color={t.mutedText} size={16} />
        <Text numberOfLines={1} style={{ flex: 1, color: t.text, fontSize: 14 }}>
          {pin.authorName ? <Text style={{ fontWeight: '600' }}>{pin.authorName.split(' ')[0]}: </Text> : null}
          {pin.preview}
        </Text>
      </Pressable>
      {canPin ? (
        <Pressable
          onPress={() => onUnpin(pin.messageId)}
          accessibilityRole="button"
          accessibilityLabel="Odepnij wiadomość"
          style={({ pressed }) => [styles.pinClose, { opacity: pressed ? 0.6 : 1 }]}
        >
          <CloseIcon color={t.mutedText} size={18} />
        </Pressable>
      ) : null}
    </View>
  )
}

/** Dymek „ktoś pisze” jak w przeglądarce: trzy kropki podskakują po kolei; przy ograniczonym ruchu stoją. */
export function TypingDots({ colors: c, label, indent }: { colors: ChatColors; label: string; indent: boolean }) {
  const reduceMotion = useReduceMotion()
  const [dots] = useState(() => [0, 1, 2].map(() => new Animated.Value(0)))
  useEffect(() => {
    if (reduceMotion) return
    const step = { duration: 300, easing: Easing.inOut(Easing.quad), useNativeDriver: true }
    const loops = dots.map((value, index) =>
      Animated.loop(
        Animated.sequence([
          Animated.delay(index * 160),
          Animated.timing(value, { toValue: 1, ...step }),
          Animated.timing(value, { toValue: 0, ...step }),
          Animated.delay((2 - index) * 160 + 240),
        ]),
      ),
    )
    loops.forEach((loop) => loop.start())
    return () => loops.forEach((loop) => loop.stop())
  }, [dots, reduceMotion])
  return (
    <View
      accessible
      accessibilityLabel={label}
      accessibilityLiveRegion="polite"
      style={[styles.typing, { backgroundColor: c.in, marginLeft: indent ? 40 : 2 }]}
    >
      {dots.map((value, index) => (
        <Animated.View
          key={index}
          style={[
            styles.typingDot,
            { backgroundColor: c.meta },
            {
              opacity: value.interpolate({ inputRange: [0, 1], outputRange: [0.45, 1] }),
              transform: [{ translateY: value.interpolate({ inputRange: [0, 1], outputRange: [0, -4] }) }],
            },
          ]}
        />
      ))}
    </View>
  )
}

/** Pasek zamiast pola wiadomości, gdy trwa zaznaczanie: ile zaznaczono i co z nimi zrobić. */
export function SelectionBar({
  chosen,
  actions,
  bottom,
  onForward,
  onClose,
}: {
  chosen: ChatMessage[]
  actions: MessageActions
  bottom: number
  onForward: () => void
  onClose: () => void
}) {
  const t = useTheme()
  const [deleting, setDeleting] = useState(false)
  const ids = chosen.map((message) => message.id)
  const alive = chosen.length > 0 && chosen.every((message) => !message.retracted)
  const starred = chosen.length > 0 && chosen.every((message) => message.starred)
  const done = (action: () => void) => () => {
    action()
    onClose()
  }
  const remove: SheetOption[] = [
    {
      label: 'Usuń u mnie',
      icon: (color) => <TrashIcon color={color} size={20} />,
      onPress: done(() => actions.hideForMe(ids)),
    },
  ]
  if (chosen.length > 0 && chosen.every((message) => message.canRetract)) {
    remove.push({
      label: 'Usuń u wszystkich',
      icon: (color) => <TrashIcon color={color} size={20} />,
      danger: true,
      onPress: done(() => void actions.removeForAll(ids)),
    })
  }
  return (
    <View
      accessibilityRole="toolbar"
      style={[
        styles.selection,
        { backgroundColor: t.card, borderTopColor: t.border, paddingBottom: Math.max(bottom, 6) },
      ]}
    >
      <BarButton label="Zakończ zaznaczanie" onPress={onClose}>
        <CloseIcon color={t.text} size={22} />
      </BarButton>
      <Text accessibilityLiveRegion="polite" numberOfLines={2} style={{ flex: 1, color: t.text, fontSize: 14.5 }}>
        {chosen.length === 0
          ? 'Dotknij wiadomości, żeby je zaznaczyć'
          : counted(chosen.length, 'wiadomość', 'wiadomości', 'wiadomości')}
      </Text>
      <BarButton
        label="Kopiuj"
        disabled={!alive || !chosen.some((message) => message.body)}
        onPress={done(() => actions.copy(chosen))}
      >
        <CopyIcon color={t.text} size={21} />
      </BarButton>
      <BarButton
        label={starred ? 'Zdejmij gwiazdki' : 'Oznacz gwiazdką'}
        disabled={!alive}
        onPress={done(() => actions.setStarred(ids, !starred))}
      >
        {starred ? <StarOffIcon color={t.text} size={21} /> : <StarIcon color={t.text} size={21} />}
      </BarButton>
      <BarButton label="Przekaż" disabled={!alive} onPress={onForward}>
        <ForwardIcon color={t.text} size={21} />
      </BarButton>
      <BarButton label="Usuń" disabled={chosen.length === 0} onPress={() => setDeleting(true)}>
        <TrashIcon color={t.text} size={21} />
      </BarButton>
      <OptionSheet visible={deleting} options={remove} onClose={() => setDeleting(false)} />
    </View>
  )
}

function BarButton({
  label,
  disabled = false,
  onPress,
  children,
}: {
  label: string
  disabled?: boolean
  onPress: () => void
  children: React.ReactNode
}) {
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled }}
      style={({ pressed }) => [styles.barButton, { opacity: disabled ? 0.35 : pressed ? 0.6 : 1 }]}
    >
      {children}
    </Pressable>
  )
}

/** Wyciszenie na czas (z menu rozmowy, z listy i z informacji o rozmowie). */
export function MuteSheet({ conversation, onClose }: { conversation: ChatConversation | null; onClose: () => void }) {
  const { mute } = useMuteChat()
  return (
    <OptionSheet
      visible={conversation !== null}
      title={conversation?.kind === 'DIRECT' ? 'Na jak długo wyciszyć osobę?' : 'Na jak długo wyciszyć?'}
      options={MUTE_TIMES.map((time) => ({
        label: time.label,
        icon: (color) => <BellOffIcon color={color} size={20} />,
        onPress: () => conversation && mute(conversation, time),
      }))}
      onClose={onClose}
    />
  )
}

/** Menu rozmowy (trzy kropki w nagłówku). */
export function ThreadMenu({
  visible,
  conversation,
  muted,
  onClose,
  onInfo,
  onSearch,
  onSelect,
  onLeft,
}: {
  visible: boolean
  conversation: ChatConversation
  muted: boolean
  onClose: () => void
  onInfo: () => void
  onSearch: () => void
  onSelect: () => void
  onLeft: () => void
}) {
  const leave = useLeaveGroup()
  const { unmute } = useMuteChat()
  const [muting, setMuting] = useState(false)
  const options: SheetOption[] = [
    {
      label:
        conversation.kind === 'DIRECT'
          ? 'Informacje o kontakcie'
          : conversation.kind === 'SYSTEM'
            ? 'Informacje o rozmowie'
            : 'Informacje o grupie',
      icon: (color) => <InfoIcon color={color} size={20} />,
      onPress: onInfo,
    },
    { label: 'Szukaj', icon: (color) => <SearchIcon color={color} size={20} />, onPress: onSearch },
    {
      label: 'Zaznacz wiadomości',
      icon: (color) => <ListChecksIcon color={color} size={20} />,
      onPress: onSelect,
    },
  ]
  if (!conversation.self) {
    options.push(
      muted
        ? {
            label: 'Włącz powiadomienia',
            icon: (color) => <BellIcon color={color} size={20} />,
            onPress: () => unmute(conversation),
          }
        : {
            label: conversation.kind === 'DIRECT' ? 'Wycisz osobę' : 'Wycisz powiadomienia',
            icon: (color) => <BellOffIcon color={color} size={20} />,
            opens: true,
            onPress: () => setMuting(true),
          },
    )
  }
  if (conversation.kind === 'GROUP') {
    options.push({
      label: 'Opuść grupę',
      icon: (color) => <LogOutIcon color={color} size={20} />,
      danger: true,
      onPress: () => leave(conversation, onLeft),
    })
  }
  return (
    <>
      <OptionSheet visible={visible} options={options} onClose={onClose} />
      <MuteSheet conversation={muting ? conversation : null} onClose={() => setMuting(false)} />
    </>
  )
}

const styles = StyleSheet.create({
  pins: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingLeft: 14,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  pinMarks: { width: 3, height: 30, gap: 2 },
  pin: { flex: 1, flexDirection: 'row', alignItems: 'center', gap: 8, minHeight: 44 },
  pinClose: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  typing: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
    alignSelf: 'flex-start',
    marginTop: 8,
    paddingHorizontal: 12,
    paddingVertical: 11,
    borderRadius: 10,
    borderTopLeftRadius: 0,
  },
  typingDot: { width: 7, height: 7, borderRadius: 4 },
  selection: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 4,
    paddingTop: 6,
    borderTopWidth: StyleSheet.hairlineWidth,
  },
  barButton: { width: 44, height: 46, alignItems: 'center', justifyContent: 'center' },
})
