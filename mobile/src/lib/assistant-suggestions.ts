import type { AssistantMessage, QuickCommand } from './assistant'
import { alreadyAsked, QUICK_COMMANDS } from './assistant-quick'

/** Podpowiedź następnego kroku: szybkie polecenie (bez pytania modelu) albo gotowa wiadomość do asystenta. */
export type Suggestion = { label: string } & (
  | { kind: 'quick'; command: QuickCommand; code: string }
  | { kind: 'message'; text: string }
)

const LIMIT = 4

const FOR_ARTICLE: QuickCommand[] = ['SALES', 'PURCHASES', 'PROMO_CODES', 'PRICE', 'PROMOTION']

const SALES_TOOLS = new Set(['article_sales', 'group_sales', 'top_articles'])

/**
 * Następne kroki liczone z ostatniej odpowiedzi, tu w telefonie: samo pokazanie podpowiedzi nic nie kosztuje i nie
 * wysyła żadnego zapytania. Ten sam plik ma strona (`frontend/src/features/assistant/suggestions.ts`).
 */
export function suggestions(
  messages: AssistantMessage[],
  {
    commands,
    lastQuick,
    configured,
  }: { commands: QuickCommand[]; lastQuick: QuickCommand | null; configured: boolean },
): Suggestion[] {
  const last = messages.at(-1)
  if (!last || last.role !== 'ASSISTANT') return []
  const result: Suggestion[] = []
  const ownArticles = last.articles.filter(({ store }) => !store)
  const tools = new Set(last.toolCalls.map(({ name }) => name))
  const quick = last.totalTokens == null && last.toolCalls.length > 0

  // Seria tego samego polecenia: następny kod od razu.
  if (quick && lastQuick && commands.includes(lastQuick)) {
    result.push({ kind: 'quick', label: 'Następny artykuł', command: lastQuick, code: '' })
  }
  if (ownArticles.length === 1) {
    const [article] = ownArticles
    FOR_ARTICLE.filter(
      (command) => commands.includes(command) && !alreadyAsked(messages, command, [article.itm8, article.ean]),
    ).forEach((command) =>
      result.push({
        kind: 'quick',
        label: QUICK_COMMANDS[command].label,
        command,
        code: article.itm8,
      }),
    )
  }
  if (configured && !quick) {
    const message = (label: string, text = label) => result.push({ kind: 'message', label, text })
    if (ownArticles.length > 1)
      message('Sprzedaż tych artykułów z 30 dni', 'Pokaż sprzedaż tych artykułów z ostatnich 30 dni')
    if ([...tools].some((name) => SALES_TOOLS.has(name))) {
      message('A rok temu?', 'A jak było rok temu w tym samym okresie?')
      if (!tools.has('top_articles'))
        message('Które artykuły najlepiej?', 'Które artykuły sprzedały się najlepiej w tym okresie?')
    }
    if (tools.has('article_purchases')) message('Od kogo najtaniej?', 'Od którego dostawcy kupiliśmy najtaniej?')
    if ((last.reports?.length ?? 0) > 0) message('A rok temu?', 'Otwórz ten sam raport za ten sam okres rok temu')
  }
  const seen = new Set<string>()
  return result.filter(({ label }) => !seen.has(label) && seen.add(label)).slice(0, LIMIT)
}
