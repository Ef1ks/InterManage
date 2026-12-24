import { cn } from '@/lib/utils'

import type { QuickCommand } from './api'
import { QUICK_COMMANDS, QUICK_GROUPS } from './quick-commands'

const EXAMPLES = [
  'Ile sprzedało się wódki Ogiński od 1 do 30 listopada?',
  'Jaka była marża nabiału w poprzednim tygodniu?',
  'Najlepiej sprzedające się artykuły z pieczywa w ostatnich 7 dniach',
  'Wystaw MM na sklep…',
]

/** Początek rozmowy: polecenie, kod, wynik. Pod spodem przykłady pytań własnymi słowami. */
export function QuickPanel({
  commands,
  configured,
  onCommand,
  onExample,
}: {
  commands: QuickCommand[]
  configured: boolean
  onCommand: (command: QuickCommand) => void
  /** Przykład trafia do pola tekstu, a nie od razu do asystenta: pytanie kosztuje, więc wysyła je osoba. */
  onExample: (question: string) => void
}) {
  const groups = QUICK_GROUPS.map((group) => ({
    ...group,
    commands: group.commands.filter((command) => commands.includes(command)),
  })).filter((group) => group.commands.length > 0)
  return (
    <div className="@container mx-auto w-full max-w-3xl">
      <section className="rounded-lg bg-chat-in p-4 shadow-xs sm:p-5">
        {groups.length > 0 && (
          <>
            <h2 className="text-lg font-semibold">Wybierz, zeskanuj, gotowe</h2>
            <p className="mt-0.5 text-sm text-pretty text-muted-foreground">
              Kliknij polecenie i podaj kod z półki albo opakowania.
            </p>
            <div className="mt-4 grid gap-x-3 gap-y-4 @xl:grid-cols-3">
              {groups.map((group) => (
                <div key={group.label} role="group" aria-label={group.label} className="min-w-0">
                  <h3 className="px-2 pb-1 text-sm font-medium text-muted-foreground">{group.label}</h3>
                  <ul className="@max-xl:grid @max-xl:grid-cols-2">
                    {group.commands.map((command) => (
                      <li key={command}>
                        <CommandButton command={command} onClick={() => onCommand(command)} />
                      </li>
                    ))}
                  </ul>
                </div>
              ))}
            </div>
          </>
        )}
        {configured ? (
          <div className={cn(groups.length > 0 && 'mt-4 border-t pt-4')}>
            <h3 className="px-2 text-sm font-medium text-muted-foreground">
              {groups.length > 0 ? 'Albo zapytaj własnymi słowami' : 'O co chcesz zapytać?'}
            </h3>
            <ul className="mt-2 flex flex-wrap gap-2">
              {EXAMPLES.map((example) => (
                <li key={example}>
                  <button
                    type="button"
                    onClick={() => onExample(example)}
                    className="rounded-2xl bg-muted px-3 py-1.5 text-left text-sm transition-colors outline-none hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring"
                  >
                    {example}
                  </button>
                </li>
              ))}
            </ul>
          </div>
        ) : (
          <p
            className={cn(
              'rounded-lg bg-amber-200 px-3 py-2.5 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
              groups.length > 0 && 'mt-4',
            )}
          >
            Na pytania własnymi słowami asystent jeszcze nie odpowie: na serwerze brakuje klucza do modelu AI.
            {groups.length > 0 && ' Polecenia powyżej działają bez niego.'}
          </p>
        )}
      </section>
    </div>
  )
}

function CommandButton({ command, onClick }: { command: QuickCommand; onClick: () => void }) {
  const { label, icon: Icon } = QUICK_COMMANDS[command]
  return (
    <button
      type="button"
      onClick={onClick}
      className="flex min-h-11 w-full items-center gap-2.5 rounded-lg px-2 py-2 text-left text-[0.9rem] leading-tight font-medium transition-colors outline-none hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring active:bg-accent"
    >
      <Icon aria-hidden className="size-5 shrink-0 text-chat-accent" />
      {label}
    </button>
  )
}
