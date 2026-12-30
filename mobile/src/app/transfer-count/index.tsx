import { router } from 'expo-router'
import { memo } from 'react'
import { FlatList, Pressable, RefreshControl, StyleSheet, Text, View } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { ChevronRightIcon } from '@/components/icons'
import { SnackHost } from '@/components/Snackbar'
import { Badge, Button, EmptyState, ErrorState, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useAuth } from '@/lib/auth'
import { date } from '@/lib/format'
import { useTheme } from '@/lib/theme'
import { countKey, positions, useCountTasks, type CountTask } from '@/lib/transfer-notes'
import { useRefresh } from '@/lib/use-refresh'

/** „Przyjęcie MM”: towar z innych sklepów, który magazynier ma przeliczyć. */
export default function TransferCountScreen() {
  const { store } = useAuth()
  const t = useTheme()
  const dockInset = useDockInset()
  const tasks = useCountTasks(store?.id)
  const { refreshing, onRefresh } = useRefresh(tasks.refetch)
  if (!store) return null
  return (
    <>
      <FlatList
        data={tasks.data ?? []}
        keyExtractor={countKey}
        renderItem={({ item }) => <TaskRow task={item} />}
        ListHeaderComponent={
          tasks.data?.length ? (
            <Muted style={styles.intro}>
              Wybierz MM, z którą przyjechał towar, i sprawdź, czy towar zgadza się z dokumentem.
            </Muted>
          ) : undefined
        }
        ListEmptyComponent={
          tasks.isPending ? (
            <Loading />
          ) : tasks.isError ? (
            <ErrorState onRetry={() => void tasks.refetch()} busy={tasks.isFetching}>
              {tasks.error instanceof ApiError ? tasks.error.message : 'Nie udało się wczytać MM.'}
            </ErrorState>
          ) : (
            <EmptyState title="Nic nie czeka na przeliczenie">
              Gdy inny sklep wyda towar dla tego sklepu, MM pojawi się tu od razu.
            </EmptyState>
          )
        }
        ListFooterComponent={
          <Button title="Stan wszystkich MM" variant="ghost" onPress={() => router.push('/transfers')} />
        }
        contentContainerStyle={{ padding: 20, gap: 12, paddingBottom: dockInset }}
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
      />
      <SnackHost bottom={dockInset} />
    </>
  )
}

const TaskRow = memo(function TaskRow({ task }: { task: CountTask }) {
  const t = useTheme()
  return (
    <Pressable
      onPress={() =>
        router.push({
          pathname: '/transfer-count/sheet',
          params: task.noteId ? { noteId: task.noteId } : { documentId: task.documentId ?? '' },
        })
      }
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.row,
        { backgroundColor: t.card, borderColor: t.border, opacity: pressed ? 0.7 : 1 },
      ]}
    >
      <View style={{ flex: 1, gap: 5 }}>
        <Text style={{ color: t.text, fontSize: 17, lineHeight: 22, fontWeight: '700' }}>Od {task.fromStore}</Text>
        <Muted style={styles.numbers}>
          {date(task.date)} · {positions(task.lineCount)}
          {'\n'}
          {task.number}
        </Muted>
        {task.recount ? (
          <>
            <Badge tone="danger">Przelicz jeszcze raz</Badge>
            {task.reason ? <Text style={{ color: t.text, fontSize: 14, lineHeight: 20 }}>{task.reason}</Text> : null}
          </>
        ) : null}
      </View>
      <ChevronRightIcon color={t.mutedText} size={20} />
    </Pressable>
  )
})

const styles = StyleSheet.create({
  intro: { fontSize: 14, lineHeight: 20 },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    minHeight: 72,
    borderRadius: 14,
    borderWidth: StyleSheet.hairlineWidth,
    padding: 16,
  },
  numbers: { fontVariant: ['tabular-nums'], fontSize: 14 },
})
