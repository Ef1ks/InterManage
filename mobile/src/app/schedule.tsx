import { useState } from 'react'
import { Pressable, RefreshControl, ScrollView, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import { ScheduleDayContent, type ScheduleDayData } from '@/components/ScheduleDay'
import { Bone, Skeleton } from '@/components/Skeleton'
import { EmptyState, ErrorState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { addDays, plural, shortDate } from '@/lib/format'
import { useMyScheduleWeek } from '@/lib/queries'
import { useTheme } from '@/lib/theme'
import { useRefresh } from '@/lib/use-refresh'
import { hoursLabel, mondayOf, shiftMinutes, todayIso, WEEKDAYS, weekdayIndex } from '@/lib/week'

/** Mój grafik: tydzień pon.-niedz. z opublikowanego grafiku, strzałkami poprzedni i następny. */
export default function ScheduleScreen() {
  const t = useTheme()
  const { store } = useAuth()
  const dockInset = useDockInset()
  const today = todayIso()
  const [monday, setMonday] = useState(() => mondayOf(today))
  const { data, isPending, isError, isFetching, refetch } = useMyScheduleWeek(monday)
  const { refreshing, onRefresh } = useRefresh(refetch)
  const thisWeek = monday === mondayOf(today)

  let body
  if (isPending) {
    body = <WeekSkeleton />
  } else if (isError) {
    body = (
      <ErrorState onRetry={() => void refetch()} busy={isFetching}>
        Nie udało się wczytać grafiku.
      </ErrorState>
    )
  } else if (!data.employee) {
    body = (
      <EmptyState title="Nie ma Cię w grafiku">
        Twoje konto nie jest przypisane jako pracownik sklepu. Poproś kierownika o przypisanie.
      </EmptyState>
    )
  } else if (data.days.every(isUnpublished)) {
    body = (
      <EmptyState title="Grafik jeszcze nieopublikowany">
        Na ten tydzień nie ma jeszcze opublikowanego grafiku. Pojawi się tutaj, gdy kierownik go opublikuje.
      </EmptyState>
    )
  } else {
    body = (
      <>
        <WeekTotal days={data.days} />
        <View style={[styles.list, { backgroundColor: t.card, borderColor: t.border }]}>
          {data.days.map((day, index) => (
            <DayRow key={day.date} day={day} today={today} currentStore={store?.number} first={index === 0} />
          ))}
        </View>
        <Muted style={{ paddingHorizontal: 4, lineHeight: 19 }}>
          Widzisz opublikowany grafik. Zmiany, których kierownik jeszcze nie opublikował, pojawią się po publikacji.
        </Muted>
      </>
    )
  }

  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: dockInset }}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
    >
      <View style={styles.weekBar}>
        <WeekArrow direction="back" onPress={() => setMonday(addDays(monday, -7))} />
        <View style={{ alignItems: 'center', gap: 2, flexShrink: 1 }}>
          <Text style={{ color: t.text, fontSize: 18, fontWeight: '700', fontVariant: ['tabular-nums'] }}>
            {shortDate(monday)} – {shortDate(addDays(monday, 6))}
          </Text>
          {thisWeek ? (
            <Muted>Ten tydzień</Muted>
          ) : (
            <Pressable onPress={() => setMonday(mondayOf(today))} hitSlop={12} accessibilityRole="button">
              <Text style={{ color: t.chartNow, fontSize: 13, fontWeight: '600' }}>Wróć do tego tygodnia</Text>
            </Pressable>
          )}
        </View>
        <WeekArrow direction="forward" onPress={() => setMonday(addDays(monday, 7))} />
      </View>
      {body}
    </ScrollView>
  )
}

const isUnpublished = (day: ScheduleDayData) =>
  day.published === false && day.shifts.length === 0 && !day.leave && !day.dayOff

/** Ile zmian i godzin w tygodniu, nad dniami, bo o to pyta się najczęściej. */
function WeekTotal({ days }: { days: ScheduleDayData[] }) {
  const t = useTheme()
  const shifts = days.flatMap((day) => day.shifts)
  const minutes = shifts.reduce((sum, shift) => sum + shiftMinutes(shift.start, shift.end), 0)
  return (
    <View style={styles.total}>
      <Text style={{ color: t.mutedText, fontSize: 15 }}>
        {shifts.length === 0
          ? 'Bez zmian w tym tygodniu'
          : `${shifts.length} ${plural(shifts.length, 'zmiana', 'zmiany', 'zmian')}`}
      </Text>
      {minutes > 0 ? (
        <Text style={{ color: t.text, fontSize: 17, fontWeight: '700', fontVariant: ['tabular-nums'] }}>
          {hoursLabel(minutes)} h
        </Text>
      ) : null}
    </View>
  )
}

function DayRow({
  day,
  today,
  currentStore,
  first,
}: {
  day: ScheduleDayData
  today: string
  currentStore?: string
  first: boolean
}) {
  const t = useTheme()
  const isToday = day.date === today
  const past = day.date < today
  return (
    <View
      style={[
        styles.day,
        !first && { borderTopWidth: StyleSheet.hairlineWidth, borderColor: t.border },
        isToday && { backgroundColor: t.infoBg },
      ]}
    >
      <View style={{ width: 104, gap: 1 }}>
        <Text
          style={{
            color: isToday ? t.infoText : past ? t.mutedText : t.text,
            fontSize: 15,
            fontWeight: isToday ? '700' : '600',
          }}
          numberOfLines={1}
          adjustsFontSizeToFit
        >
          {WEEKDAYS[weekdayIndex(day.date)]}
        </Text>
        <Text style={{ color: isToday ? t.infoText : t.mutedText, fontSize: 13, fontVariant: ['tabular-nums'] }}>
          {isToday ? `dziś, ${shortDate(day.date)}` : shortDate(day.date)}
        </Text>
      </View>
      <View style={{ flex: 1 }}>
        <ScheduleDayContent day={day} currentStore={currentStore} past={past} tint={isToday ? t.infoText : undefined} />
      </View>
    </View>
  )
}

/** Siedem wierszy wysokości prawdziwych, żeby zmiana tygodnia nie przesuwała ekranu. */
function WeekSkeleton() {
  const t = useTheme()
  return (
    <Skeleton>
      <View style={{ gap: 16 }}>
        <View style={styles.total}>
          <Bone width={80} height={16} />
          <Bone width={64} height={16} />
        </View>
        <View style={[styles.list, { borderColor: t.border }]}>
          {WEEKDAYS.map((name, index) => (
            <View
              key={name}
              style={[styles.day, index > 0 && { borderTopWidth: StyleSheet.hairlineWidth, borderColor: t.border }]}
            >
              <View style={{ width: 104, gap: 7 }}>
                <Bone width={78} height={14} />
                <Bone width={40} height={11} />
              </View>
              <View style={{ flex: 1, gap: 7 }}>
                <Bone width="56%" height={16} />
                <Bone width="34%" height={11} />
              </View>
            </View>
          ))}
        </View>
      </View>
    </Skeleton>
  )
}

function WeekArrow({ direction, onPress }: { direction: 'back' | 'forward'; onPress: () => void }) {
  const t = useTheme()
  return (
    <Pressable
      onPress={onPress}
      hitSlop={8}
      accessibilityRole="button"
      accessibilityLabel={direction === 'back' ? 'Poprzedni tydzień' : 'Następny tydzień'}
      style={({ pressed }) => [styles.arrow, { backgroundColor: pressed ? t.border : t.muted }]}
    >
      <View style={direction === 'back' ? { transform: [{ rotate: '180deg' }] } : undefined}>
        <ChevronRightIcon color={t.text} size={20} />
      </View>
    </Pressable>
  )
}

const styles = StyleSheet.create({
  weekBar: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 12 },
  arrow: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center' },
  total: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    minHeight: 24,
    paddingHorizontal: 4,
  },
  list: { borderRadius: 14, borderWidth: StyleSheet.hairlineWidth, overflow: 'hidden' },
  day: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 16,
    paddingVertical: 12,
    minHeight: 66,
  },
})
