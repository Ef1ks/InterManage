import { router } from 'expo-router'
import { useState } from 'react'
import { Alert, Linking, Pressable, StyleSheet, Text, View } from 'react-native'

import { Button, Card, Muted } from '@/components/ui'
import { currentServer } from '@/lib/api'
import type { AssistantCell, AssistantColumn, AssistantReport, AssistantTable } from '@/lib/assistant'
import { date, money, percent, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/** Tyle wierszy widać od razu, resztę po dotknięciu. */
const ROWS = 8

const MONTHS = [
  'styczeń',
  'luty',
  'marzec',
  'kwiecień',
  'maj',
  'czerwiec',
  'lipiec',
  'sierpień',
  'wrzesień',
  'październik',
  'listopad',
  'grudzień',
]

/** Pełny raport z tymi samymi filtrami: wykresy, sortowanie i wydruk są w przeglądarce. */
export function openReportInBrowser(path: string, storeId: string) {
  const separator = path.includes('?') ? '&' : '?'
  Linking.openURL(`${currentServer()}${path}${separator}w_sklepie=${encodeURIComponent(storeId)}`).catch(() =>
    Alert.alert('Nie udało się otworzyć przeglądarki'),
  )
}

/** Raport z filtrami od asystenta; `onOpen` pokazuje go w telefonie, brak = da się go otworzyć tylko w przeglądarce. */
export function ReportCard({
  report,
  storeId,
  onOpen,
}: {
  report: AssistantReport
  storeId: string
  onOpen?: () => void
}) {
  const t = useTheme()
  return (
    <Card>
      <View style={{ gap: 2 }}>
        <Text style={[styles.title, { color: t.text }]}>{report.title}</Text>
        <Muted>{report.details}</Muted>
      </View>
      {onOpen ? (
        <Button title="Pokaż raport" onPress={onOpen} />
      ) : (
        <Button
          title="Otwórz raport w przeglądarce"
          variant="secondary"
          onPress={() => openReportInBrowser(report.path, storeId)}
        />
      )}
    </Card>
  )
}

/** Tabela z odpowiedzi jako lista: pierwsza kolumna to tytuł wiersza, pozostałe pod nim z podpisami. */
export function AnswerTable({ table, canOpen }: { table: AssistantTable; canOpen: boolean }) {
  const t = useTheme()
  const [all, setAll] = useState(false)
  const rows = all ? table.rows : table.rows.slice(0, ROWS)
  return (
    <Card>
      <Text style={[styles.title, { color: t.text }]}>{table.title}</Text>
      <View>
        {rows.map((row, index) => {
          const { itm8 } = row
          const content = <TableRow columns={table.columns} cells={row.cells} />
          const style = [styles.row, index > 0 ? { borderTopWidth: 1, borderColor: t.border } : null]
          return itm8 && canOpen ? (
            <Pressable
              key={index}
              accessibilityRole="button"
              accessibilityHint="Otwiera kartę artykułu"
              onPress={() => router.push({ pathname: '/article/[itm8]', params: { itm8 } })}
              style={style}
            >
              {content}
            </Pressable>
          ) : (
            <View key={index} style={style}>
              {content}
            </View>
          )
        })}
        {table.total ? (
          <View style={[styles.row, { borderTopWidth: 1, borderColor: t.border }]}>
            <TableRow
              columns={[{ ...table.columns[0], kind: 'TEXT' }, ...table.columns.slice(1)]}
              cells={table.total}
            />
          </View>
        ) : null}
      </View>
      {table.rows.length > ROWS ? (
        <Button
          title={all ? 'Zwiń' : `Pokaż wszystkie (${table.rows.length})`}
          variant="ghost"
          onPress={() => setAll((current) => !current)}
        />
      ) : null}
    </Card>
  )
}

export function TableRow({ columns, cells }: { columns: AssistantColumn[]; cells: AssistantCell[] }) {
  const t = useTheme()
  return (
    <>
      <Text style={[styles.name, { color: t.text }]}>{cellText(columns[0], cells[0])}</Text>
      <View style={styles.values}>
        {columns.slice(1).map((column, index) => {
          const value = cells[index + 1]
          return value == null ? null : (
            <Text key={column.label} style={[styles.value, { color: t.mutedText }]}>
              {column.label} <Text style={{ color: t.text }}>{cellText(column, value)}</Text>
            </Text>
          )
        })}
      </View>
    </>
  )
}

export function cellText({ kind }: AssistantColumn, value: AssistantCell): string {
  if (value == null) return ''
  if (typeof value === 'string') {
    if (kind === 'DATE') return date(value)
    if (kind === 'MONTH') return `${MONTHS[Number(value.slice(5, 7)) - 1]} ${value.slice(0, 4)}`
    return value
  }
  if (kind === 'MONEY') return money(value)
  if (kind === 'PRICE') return `${quantity(value)} zł`
  if (kind === 'PERCENT') return percent(value)
  return quantity(value)
}

const styles = StyleSheet.create({
  title: { fontSize: 16, fontWeight: '700' },
  row: { paddingVertical: 10, gap: 4 },
  name: { fontSize: 15, fontWeight: '600', lineHeight: 20 },
  values: { flexDirection: 'row', flexWrap: 'wrap', columnGap: 14, rowGap: 2 },
  value: { fontSize: 13, lineHeight: 18, fontVariant: ['tabular-nums'] },
})
