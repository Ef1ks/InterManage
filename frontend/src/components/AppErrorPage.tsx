import { useRouteError } from 'react-router'

import { Button } from '@/components/ui/button'

/** Ekran po nieoczekiwanym błędzie strony zamiast technicznego komunikatu routera. Oba przyciski ładują aplikację od nowa. */
export function AppErrorPage() {
  const error = useRouteError()
  const details = error instanceof Error ? error.message : null

  return (
    <div role="alert" className="flex min-h-svh flex-col items-center justify-center gap-3 p-6 text-center">
      <h1 className="text-lg font-semibold">Ta strona przestała działać</h1>
      <p className="max-w-md text-sm text-muted-foreground">
        Odśwież ją, żeby wrócić do pracy. Jeśli błąd się powtarza, zgłoś go i podaj treść poniżej.
      </p>
      {details && <p className="max-w-md text-sm break-words text-muted-foreground select-text">{details}</p>}
      <div className="mt-2 flex flex-wrap justify-center gap-2">
        <Button onClick={() => window.location.reload()}>Odśwież stronę</Button>
        <Button variant="outline" onClick={() => window.location.assign('/')}>
          Przejdź na start
        </Button>
      </div>
    </div>
  )
}
