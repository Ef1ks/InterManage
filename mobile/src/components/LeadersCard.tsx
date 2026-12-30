import { router } from 'expo-router'
import { useState } from 'react'
import { Pressable, StyleSheet, Text, View } from 'react-native'

import { ChevronRightIcon } from '@/components/icons'
import { ContactButtons, PersonLine } from '@/components/team-parts'
import { Button, Card, Muted } from '@/components/ui'
import { hoursOf, useTeamNow } from '@/lib/team'
import { useTheme } from '@/lib/theme'
import type { TeamDepartment } from '@/lib/types'

/**
 * Liderzy działów i który z nich jest teraz w pracy, jak na pulpicie w przeglądarce: najważniejsi od razu, reszta po
 * kliknięciu. Lider otwiera „Aktualnie w pracy” na swoim dziale. Drzewo zespołu układa się tylko w przeglądarce.
 */
export function LeadersCard({ storeId }: { storeId: string }) {
  const t = useTheme()
  const { data } = useTeamNow(storeId)
  const [all, setAll] = useState(false)
  if (!data) return null

  const led = data.departments.filter((department) => department.leader !== null)
  const main = led.filter((department) => department.onDashboard)
  const rest = led.filter((department) => !department.onDashboard)

  return (
    <Card style={styles.card}>
      <Pressable
        onPress={() => router.push('/team')}
        accessibilityRole="link"
        accessibilityLabel="Aktualnie w pracy"
        style={({ pressed }) => [styles.head, { opacity: pressed ? 0.6 : 1 }]}
      >
        <Text style={[styles.title, { color: t.text }]}>Liderzy działów</Text>
        <Muted>Aktualnie w pracy</Muted>
        <ChevronRightIcon color={t.mutedText} size={18} />
      </Pressable>
      {led.length === 0 ? (
        <Muted style={{ lineHeight: 20 }}>
          {data.canSetLeaders
            ? 'Działy nie mają jeszcze liderów. Ustawisz ich w przeglądarce: Pracownicy, Drzewo zespołu.'
            : 'Działy nie mają jeszcze liderów.'}
        </Muted>
      ) : null}
      {(all ? [...main, ...rest] : main).map((department) => (
        <LeaderRow key={department.id} department={department} storeId={storeId} />
      ))}
      {rest.length > 0 ? (
        <Button
          title={all ? 'Pokaż najważniejszych' : `Pokaż wszystkich (${led.length})`}
          variant="secondary"
          onPress={() => setAll((shown) => !shown)}
        />
      ) : null}
    </Card>
  )
}

function LeaderRow({ department, storeId }: { department: TeamDepartment; storeId: string }) {
  const t = useTheme()
  const { leader, deputy } = department
  if (!leader) return null
  const hours = hoursOf(leader)
  // Lidera nie ma, a zastępca jest: to do niego trzeba teraz iść.
  const standIn = leader.state !== 'PRESENT' && deputy?.state === 'PRESENT' ? deputy : null
  return (
    <View style={{ gap: 8 }}>
      <View style={styles.row}>
        <Pressable
          onPress={() => router.push({ pathname: '/team', params: { dzial: department.id } })}
          accessibilityRole="link"
          style={({ pressed }) => [styles.person, { opacity: pressed ? 0.6 : 1 }]}
        >
          <PersonLine person={leader} detail={hours ? `${department.name} · ${hours}` : department.name} />
        </Pressable>
        <ContactButtons person={leader} storeId={storeId} />
      </View>
      {standIn ? (
        <View style={[styles.row, styles.standIn]}>
          <Text style={[styles.standInText, { color: t.mutedText }]}>
            W pracy jest zastępca: <Text style={{ color: t.text, fontWeight: '600' }}>{standIn.name}</Text>
          </Text>
          <ContactButtons person={standIn} storeId={storeId} />
        </View>
      ) : null}
    </View>
  )
}

const styles = StyleSheet.create({
  card: { gap: 14 },
  head: { flexDirection: 'row', alignItems: 'center', gap: 4, minHeight: 32 },
  title: { flex: 1, fontSize: 17, fontWeight: '700' },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  person: { flex: 1 },
  standIn: { paddingLeft: 54 },
  standInText: { flex: 1, fontSize: 14, lineHeight: 19 },
})
