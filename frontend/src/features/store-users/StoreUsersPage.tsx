import { useState } from 'react'
import { MailIcon, PlusIcon } from 'lucide-react'
import { toast } from 'sonner'

import { FullPageMessage } from '@/components/FullPageMessage'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { EmployeeDialog } from '@/features/staff/EmployeeDialog'
import { useEmployeeActions } from '@/features/staff/api'
import { useStoreUsers } from '@/features/store-users/api'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import { matchesSearch } from '@/lib/search'
import type { StoreUser } from '@/lib/types'
import { useSearchParamText } from '@/lib/use-search-param-text'

/**
 * Użytkownicy sklepu: każde konto z dostępem do wybranego sklepu. Konto zakłada się zawsze jako pracownika ze
 * stanowiskiem (to samo okno co w Pracownikach), a stanowisko ustala rangę. Uprawnienie „Zakładanie kont”.
 */
export function StoreUsersPage() {
  const store = useCurrentStore()
  const canCreate = useCan('ACCOUNTS', 'EDIT')
  const { data: users, isPending, isError, refetch } = useStoreUsers(store?.id)
  const { resendInvitation } = useEmployeeActions(store?.id ?? '')
  const { text, setText, debounced } = useSearchParamText('szukaj')
  const [creating, setCreating] = useState(false)

  if (!store) return null

  const visible = (users ?? []).filter((user) =>
    matchesSearch([user.displayName, user.username, user.email, user.rankName, user.positionName], debounced),
  )

  const resend = (user: StoreUser) => {
    if (!user.employeeId) return
    resendInvitation.mutate(user.employeeId, {
      onSuccess: () => toast.success(`Wysłano ponownie link aktywacyjny do ${user.displayName}`),
      onError: (error) =>
        toast.error(error instanceof ApiError ? error.message : 'Nie udało się wysłać linku aktywacyjnego'),
    })
  }

  return (
    <>
      <PageHeader
        title="Użytkownicy"
        description={`Konta z dostępem do sklepu ${storeLabel(store)}. Nowe konto zawsze dostaje stanowisko w Pracownikach, a ono ustala rangę.`}
        actions={
          canCreate && (
            <Button size="lg" onClick={() => setCreating(true)}>
              <PlusIcon />
              Załóż konto
            </Button>
          )
        }
      />

      <SearchInput
        value={text}
        onChange={setText}
        placeholder="Szukaj: imię, login, e-mail, ranga, stanowisko"
        className="mb-4 max-w-md"
      />

      {isError ? (
        <FullPageMessage
          title="Nie udało się wczytać użytkowników"
          action={{ label: 'Spróbuj ponownie', onClick: () => refetch() }}
          inline
        />
      ) : (
        <Card className="py-0">
          <Table>
            <TableHeader>
              <TableRow className="hover:bg-transparent">
                <TableHead className="pl-4">Osoba</TableHead>
                <TableHead>Login</TableHead>
                <TableHead>Ranga</TableHead>
                <TableHead>Stanowisko</TableHead>
                <TableHead>Status</TableHead>
                <TableHead className="w-16 pr-4">
                  <span className="sr-only">Akcje</span>
                </TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {isPending ? (
                <TableSkeletonRows columns={6} />
              ) : visible.length === 0 ? (
                <TableRow className="hover:bg-transparent">
                  <TableCell colSpan={6} className="py-10 text-center text-muted-foreground">
                    {debounced ? 'Nikt nie pasuje do wyszukiwania.' : 'Nikt nie ma jeszcze dostępu do tego sklepu.'}
                  </TableCell>
                </TableRow>
              ) : (
                visible.map((user) => (
                  <TableRow key={user.id}>
                    <TableCell className="py-3 pl-4">
                      <div className="font-medium">{user.displayName}</div>
                      {user.email && <div className="text-xs text-muted-foreground">{user.email}</div>}
                    </TableCell>
                    <TableCell className="text-muted-foreground">{user.username}</TableCell>
                    <TableCell>{user.rankName ?? <span className="text-muted-foreground">bez rangi</span>}</TableCell>
                    <TableCell>
                      {user.positionName ? (
                        <>
                          {user.positionName}
                          {user.positionStoreNumber && (
                            <div className="text-xs text-muted-foreground">w sklepie {user.positionStoreNumber}</div>
                          )}
                        </>
                      ) : (
                        <span className="text-muted-foreground">
                          {user.owner ? 'właściciel aplikacji' : 'spoza sklepu'}
                        </span>
                      )}
                    </TableCell>
                    <TableCell>
                      <StoreUserStatus user={user} />
                    </TableCell>
                    <TableCell className="pr-4 text-right">
                      {canCreate && user.pendingActivation && user.enabled && user.employeeId && (
                        <Button
                          variant="ghost"
                          size="icon-sm"
                          aria-label={`Wyślij ponownie link aktywacyjny do ${user.displayName}`}
                          title="Wyślij link ponownie"
                          disabled={resendInvitation.isPending && resendInvitation.variables === user.employeeId}
                          onClick={() => resend(user)}
                        >
                          <MailIcon />
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))
              )}
            </TableBody>
          </Table>
        </Card>
      )}

      <EmployeeDialog storeId={store.id} stores={[store]} open={creating} onOpenChange={setCreating} accountOnly />
    </>
  )
}

function StoreUserStatus({ user }: { user: StoreUser }) {
  if (!user.enabled) {
    return <Badge variant="destructive">Zablokowany</Badge>
  }
  if (user.pendingActivation) {
    return (
      <Badge
        variant="outline"
        className="border-amber-300 bg-amber-200 text-amber-950 dark:border-amber-500/50 dark:bg-amber-900/70 dark:text-amber-100"
      >
        Czeka na aktywację
      </Badge>
    )
  }
  return (
    <Badge variant="outline" className="gap-1.5">
      <span aria-hidden className="size-1.5 rounded-full bg-emerald-500" />
      Aktywny
    </Badge>
  )
}
