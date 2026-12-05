import { ExternalLinkIcon } from 'lucide-react'

import { adminPanelUrl } from '@/admin/host'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'

/** Dawne Ustawienia → Użytkownicy: konta firmy prowadzi teraz panel administratora, a sklep ma swoich Użytkowników. */
export function AccountsMovedPage() {
  return (
    <>
      <PageHeader title="Użytkownicy" />
      <Card className="max-w-2xl gap-4 p-6">
        <p className="text-sm text-balance">
          Wszystkie konta firmy (zakładanie Aderonów, sklepy kont, blokady) są teraz w panelu administratora. Logujesz
          się tam osobno, hasłem i kodem z aplikacji w telefonie.
        </p>
        <p className="text-sm text-muted-foreground text-balance">
          Konta jednego sklepu widać w Ustawieniach → Użytkownicy wybranego sklepu. Zakłada je Aderon albo ranga z
          uprawnieniem „Zakładanie kont”.
        </p>
        <Button size="lg" className="w-fit" nativeButton={false} render={<a href={adminPanelUrl()} />}>
          Otwórz panel administratora
          <ExternalLinkIcon />
        </Button>
      </Card>
    </>
  )
}
