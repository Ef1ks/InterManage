import { useQueryClient } from '@tanstack/react-query'
import { useLocalSearchParams } from 'expo-router'
import { useRef, useState } from 'react'
import { RefreshControl, ScrollView, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native'

import { useDockInset } from '@/components/FloatingDock'
import { SkeletonList } from '@/components/Skeleton'
import { ContactButtons, PersonLine } from '@/components/team-parts'
import { Button, EmptyState, ErrorState, Muted } from '@/components/ui'
import { useAuth } from '@/lib/auth'
import { plural } from '@/lib/format'
import { hoursOf, useTeamNow } from '@/lib/team'
import { useTheme } from '@/lib/theme'
import type { TeamDepartment, TeamPerson } from '@/lib/types'
import { useRefresh } from '@/lib/use-refresh'

/** „Aktualnie w pracy”: działy w kolejności drzewa zespołu, przewinięte do działu, z którego lidera się weszło. */
export default function TeamScreen() {
  const { me, store } = useAuth()
  const { dzial } = useLocalSearchParams<{ dzial?: string }>()
  if (!store || !me?.seesTeam) {
    return (
      <EmptyState title="Brak dostępu">Kto jest teraz w pracy, widzi Zastępca kierownika i każdy wyżej.</EmptyState>
    )
  }
  return <Team key={store.id} storeId={store.id} target={dzial} />
}

function Team({ storeId, target }: { storeId: string; target: string | undefined }) {
  const t = useTheme()
  const dockInset = useDockInset()
  const queryClient = useQueryClient()
  const { data, isError, isFetching, refetch } = useTeamNow(storeId)
  const { refreshing, onRefresh } = useRefresh(() =>
    queryClient.refetchQueries({ queryKey: ['stores', storeId, 'team-now'] }),
  )
  const scroll = useRef<ScrollViewInstance>(null)
  const scrolled = useRef(false)

  if (!data) {
    return isError ? (
      <ErrorState onRetry={() => void refetch()} busy={isFetching}>
        Nie udało się wczytać zespołu.
      </ErrorState>
    ) : (
      <SkeletonList />
    )
  }

  // Tylko pierwszy raz: odświeżenie danych nie przewija ekranu z powrotem.
  const reveal = (y: number) => {
    if (scrolled.current) return
    scrolled.current = true
    // Po ułożeniu całej listy, inaczej dolnych działów nie ma jeszcze dokąd przewinąć.
    requestAnimationFrame(() => scroll.current?.scrollTo({ y: Math.max(0, y - 12), animated: true }))
  }

  const everyone = new Map(data.departments.flatMap((department) => department.people).map((p) => [p.employeeId, p]))
  const present = [...everyone.values()].filter((person) => person.state === 'PRESENT').length

  return (
    <ScrollView
      ref={scroll}
      contentContainerStyle={{ padding: 20, gap: 14, paddingBottom: dockInset }}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={onRefresh} tintColor={t.mutedText} />}
    >
      <Text style={[styles.total, { color: t.text }]}>
        {present} {plural(present, 'osoba', 'osoby', 'osób')} w pracy
      </Text>
      {data.departments.length === 0 ? <EmptyState title="Nie ma jeszcze działów" /> : null}
      {data.departments.map((department) => (
        <View
          key={department.id}
          onLayout={department.id === target ? (event) => reveal(event.nativeEvent.layout.y) : undefined}
          style={[
            styles.section,
            { backgroundColor: t.card, borderColor: department.id === target ? t.chartNow : t.border },
          ]}
        >
          <DepartmentSection department={department} storeId={storeId} />
        </View>
      ))}
    </ScrollView>
  )
}

function DepartmentSection({ department, storeId }: { department: TeamDepartment; storeId: string }) {
  const t = useTheme()
  const [showAbsent, setShowAbsent] = useState(false)
  const { leader, deputy } = department
  const heads = [leader?.employeeId, deputy?.employeeId]
  const others = department.people.filter((person) => !heads.includes(person.employeeId))
  const absent = others.filter((person) => person.state === 'ABSENT')
  const present = department.people.filter((person) => person.state === 'PRESENT').length

  return (
    <>
      <View style={styles.head}>
        <Text accessibilityRole="header" style={[styles.title, { color: t.text }]}>
          {department.name}
        </Text>
        <Muted>{present === 0 ? 'nikogo w pracy' : `${present} w pracy`}</Muted>
      </View>
      {leader ? <PersonRow person={leader} storeId={storeId} role="Lider" /> : null}
      {deputy ? <PersonRow person={deputy} storeId={storeId} role="Zastępca lidera" /> : null}
      {others.map((person) =>
        person.state !== 'ABSENT' || showAbsent ? (
          <PersonRow key={person.employeeId} person={person} storeId={storeId} />
        ) : null,
      )}
      {!leader && !deputy && department.people.length === 0 ? <Muted>Nikt nie pracuje w tym dziale.</Muted> : null}
      {absent.length > 0 ? (
        <Button
          title={showAbsent ? 'Ukryj nieobecnych' : `Nie ma teraz (${absent.length})`}
          variant="secondary"
          onPress={() => setShowAbsent((shown) => !shown)}
        />
      ) : null}
    </>
  )
}

function PersonRow({ person, storeId, role }: { person: TeamPerson; storeId: string; role?: string }) {
  const detail = [role ?? person.position, person.otherStore ? `ze sklepu ${person.otherStore}` : null, hoursOf(person)]
    .filter(Boolean)
    .join(' · ')
  return (
    <View style={styles.row}>
      <PersonLine person={person} detail={detail} />
      <ContactButtons person={person} storeId={storeId} />
    </View>
  )
}

const styles = StyleSheet.create({
  total: { fontSize: 24, fontWeight: '700', letterSpacing: -0.4, fontVariant: ['tabular-nums'] },
  section: { borderRadius: 14, borderWidth: 1, padding: 16, gap: 14 },
  head: { flexDirection: 'row', alignItems: 'baseline', gap: 10 },
  title: { flex: 1, fontSize: 18, fontWeight: '700' },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10 },
})
