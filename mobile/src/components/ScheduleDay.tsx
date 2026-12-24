import { Text, View } from 'react-native'

import { date as formatDate } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import type { MySchedule } from '@/lib/types'
import { hour, hoursLabel, LEAVE_LABELS, shiftMinutes } from '@/lib/week'

export type ScheduleDayData = MySchedule['days'][number]

/** Co jest danego dnia w grafiku, jednym zdaniem: godziny, dzień wolny albo urlop. */
export function ScheduleDayContent({
  day,
  currentStore,
  past = false,
  tint,
}: {
  day: ScheduleDayData
  currentStore?: string
  /** Dzień, który już minął: te same informacje, spokojniejszym kolorem. */
  past?: boolean
  /** Kolor wszystkich napisów na kolorowym tle (dzisiejszy dzień). */
  tint?: string
}) {
  const t = useTheme()
  const quiet = tint ?? t.mutedText
  const strong = tint ?? (past ? t.mutedText : t.text)
  if (day.leave) {
    return (
      <Text style={{ color: tint ?? (past ? t.mutedText : t.infoText), fontSize: 16, fontWeight: '600' }}>
        {LEAVE_LABELS[day.leave]}
      </Text>
    )
  }
  if (day.shifts.length > 0) {
    return (
      <View style={{ gap: 2 }}>
        {day.shifts.map((shift) => (
          <View key={`${shift.start}-${shift.storeNumber}`}>
            <Text
              style={{
                color: strong,
                fontSize: 17,
                fontWeight: past ? '600' : '700',
                fontVariant: ['tabular-nums'],
              }}
            >
              {hour(shift.start)}–{hour(shift.end)}
              <Text style={{ color: quiet, fontSize: 14, fontWeight: '500' }}>
                {'  '}
                {hoursLabel(shiftMinutes(shift.start, shift.end))} h
              </Text>
            </Text>
            <Text style={{ color: quiet, fontSize: 13 }} numberOfLines={1}>
              {shift.department}
              {shift.storeNumber !== currentStore ? ` · sklep ${shift.storeNumber}` : ''}
            </Text>
          </View>
        ))}
      </View>
    )
  }
  if (day.dayOff) {
    return (
      <Text style={{ color: strong, fontSize: 15 }}>
        Wolne{' '}
        <Text style={{ color: quiet }}>
          {day.dayOff.kind === 'WN'
            ? `(WN, za ${day.dayOff.forDate ? formatDate(day.dayOff.forDate) : 'niedzielę'})`
            : `(${day.dayOff.kind})`}
        </Text>
      </Text>
    )
  }
  // Pusty dzień miesiąca, na który kierownik nie opublikował jeszcze grafiku, to nie dzień wolny.
  if (day.published === false) {
    return <Text style={{ color: quiet, fontSize: 15 }}>Jeszcze bez grafiku</Text>
  }
  return <Text style={{ color: quiet, fontSize: 15 }}>Wolne</Text>
}
