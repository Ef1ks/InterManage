import { type ReactNode } from 'react'
import { FileTextIcon, GlobeIcon, PanelRightOpenIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { dayLabel, messageTime } from '@/features/chat/format'
import { formatMoney, formatPercent, formatPrice, formatQuantity } from '@/features/documents/format'
import { cn } from '@/lib/utils'

import { AnswerTable, ReportTiles } from './answer-data'
import type { AssistantArticle, AssistantMessage, AssistantWebResult } from './api'
import { DeletionTiles } from './article-deletions'
import { CodeTiles } from './code-links'
import { NewArticleTiles } from './new-articles'
import { PluTiles } from './plu-codes'
import { PromoTiles } from './promotions'
import { splitCodes } from './question-text'
import { DeclinedQuestions } from './QuestionDock'
import { SaleFixTiles } from './sale-fixes'
import { TransferTiles } from './stock-transfers'
import { ProtocolTiles } from './store-protocols'
import { TransferNoteTiles } from './transfer-notes'

/** Dymek jak w czacie pracowników (`chat/MessageBubble`). */
const BUBBLE =
  'chat-bubble rounded-lg px-2.5 py-1.5 text-[0.9rem] leading-snug text-foreground wrap-anywhere shadow-[0_1px_0.5px_rgb(11_20_26/0.13)]'

/**
 * Pytanie osoby: zdjęcia i skany nad tekstem, klik otwiera je w nowej karcie (pusty adres = plik jeszcze się wysyła).
 */
export function UserBubble({
  photos = [],
  documents = [],
  files = [],
  time,
  children,
}: {
  photos?: string[]
  documents?: string[]
  /** Excel, Word, CSV i inne pliki: klik pobiera. */
  files?: { url: string; name: string }[]
  /** Brak = pytanie jeszcze się wysyła. */
  time?: string
  children: string
}) {
  const { text, codes } = splitCodes(children)
  return (
    <div className="flex justify-end">
      <div
        className={cn(
          BUBBLE,
          'chat-tail-out max-w-[min(38rem,85%)] rounded-tr-none bg-chat-out',
          !time && 'opacity-80',
        )}
      >
        {photos.some(Boolean) && (
          <div className="mb-1 flex flex-wrap gap-1">
            {photos.filter(Boolean).map((url, index) => (
              <a key={url} href={url} target="_blank" rel="noreferrer" className="rounded-md">
                <img
                  src={url}
                  alt={`Zdjęcie ${index + 1} do pytania`}
                  className="h-40 w-32 rounded-md bg-muted object-cover"
                />
              </a>
            ))}
          </div>
        )}
        {documents.map((url, index) => (
          <a
            key={index}
            href={url || undefined}
            target="_blank"
            rel="noreferrer"
            className="mb-1 flex items-center gap-2.5 rounded-md bg-black/5 px-2.5 py-2 font-medium hover:bg-black/10 dark:bg-white/8 dark:hover:bg-white/14"
          >
            <FileTextIcon aria-hidden className="size-6 text-chat-accent" strokeWidth={1.5} />
            Skan PDF{documents.length > 1 && ` ${index + 1}`}
          </a>
        ))}
        {files.map(({ url, name }, index) => (
          <a
            key={index}
            href={url || undefined}
            className="mb-1 flex items-center gap-2.5 rounded-md bg-black/5 px-2.5 py-2 font-medium hover:bg-black/10 dark:bg-white/8 dark:hover:bg-white/14"
          >
            <FileTextIcon aria-hidden className="size-6 shrink-0 text-chat-accent" strokeWidth={1.5} />
            <span className="min-w-0 wrap-anywhere">{name}</span>
          </a>
        ))}
        {text && <span className="whitespace-pre-wrap">{text}</span>}
        {codes.length > 0 && (
          <details className={cn(text && 'mt-1')}>
            <summary className="cursor-pointer font-medium select-none">Kody ({codes.length})</summary>
            <ul className="mt-1 pl-2 tabular-nums">
              {codes.map((code) => (
                <li key={code}>{code}</li>
              ))}
            </ul>
          </details>
        )}
        <Meta>{time ? messageTime(time) : 'wysyłam'}</Meta>
      </div>
    </div>
  )
}

/** Godzina w rogu dymka, jak w czacie. */
function Meta({ children }: { children: ReactNode }) {
  return (
    <span className="float-right mt-2 ml-2 translate-y-0.5 text-[0.68rem] leading-none text-chat-meta tabular-nums select-none">
      {children}
    </span>
  )
}

/** Dzień nad pierwszą wiadomością z tego dnia. */
export function DayPill({ at }: { at: string }) {
  return (
    <div className="my-1 flex justify-center">
      <span className="rounded-lg bg-card/95 px-3 py-1 text-xs font-medium text-muted-foreground shadow-xs first-letter:uppercase">
        {dayLabel(at)}
      </span>
    </div>
  )
}

/** Asystent sprawdza dane: kropki jak „pisze…” w czacie i słowa, na co się czeka. */
export function Thinking({ children }: { children: ReactNode }) {
  return (
    <div
      role="status"
      className={cn(BUBBLE, 'chat-tail-in flex w-fit items-center gap-2 rounded-tl-none bg-chat-in py-2.5')}
    >
      <span aria-hidden className="flex items-center gap-1">
        {[0, 1, 2].map((dot) => (
          <span
            key={dot}
            className="chat-typing-dot size-1.5 rounded-full bg-muted-foreground"
            style={{ animationDelay: `${dot * 160}ms` }}
          />
        ))}
      </span>
      <span className="text-sm text-chat-meta">{children}</span>
    </div>
  )
}

export function AnswerBlock({
  storeId,
  conversationId,
  message,
  asking,
  canOpenArticles,
  openArticle,
  openReport,
  onOpenArticle,
  onOpenReport,
  olderNotes,
  openNote,
  onOpenNote,
}: {
  storeId: string
  conversationId: string
  message: AssistantMessage
  /** Pytanie z wyborem stoi teraz nad polem tekstu, więc w rozmowie go nie powtarzamy. */
  asking: boolean
  canOpenArticles: boolean
  openArticle: string | null
  openReport: string | null
  onOpenArticle: (itm8: string) => void
  onOpenReport?: (path: string) => void
  /** MM z tej odpowiedzi pokazane też w nowszej. */
  olderNotes: ReadonlySet<string>
  openNote: string | null
  onOpenNote?: (value: string) => void
}) {
  return (
    <div className="flex max-w-3xl flex-col gap-1">
      {(message.content || (message.choice && !asking)) && (
        <div className={cn(BUBBLE, 'chat-tail-in w-fit max-w-[min(42rem,95%)] rounded-tl-none bg-chat-in')}>
          {message.content && (
            <RichText
              text={message.content}
              trailing={message.choice && !asking ? null : <Meta>{messageTime(message.createdAt)}</Meta>}
            />
          )}
          {message.choice && !asking && (
            <p className={cn('leading-relaxed', message.content && 'mt-2.5')}>
              {message.choice.question}
              <Meta>{messageTime(message.createdAt)}</Meta>
            </p>
          )}
        </div>
      )}
      {message.webResults.map((result, index) => (
        <WebResult key={index} result={result} />
      ))}
      {onOpenReport && <ReportTiles reports={message.reports} openReport={openReport} onOpen={onOpenReport} />}
      {message.tables.map((table) => (
        <AnswerTable key={table.title} table={table} />
      ))}
      {/* Tu tylko to, co już zatwierdzone; pytania czekają nad polem tekstu (QuestionDock). */}
      <CodeTiles storeId={storeId} proposals={message.codeProposals} />
      <NewArticleTiles storeId={storeId} proposals={message.articleProposals} />
      <PluTiles storeId={storeId} proposals={message.pluProposals} />
      <PromoTiles storeId={storeId} proposals={message.promoProposals} />
      <SaleFixTiles storeId={storeId} proposals={message.saleFixProposals} />
      <TransferTiles storeId={storeId} proposals={message.transferProposals} />
      <DeletionTiles storeId={storeId} proposals={message.deleteProposals} />
      <ProtocolTiles storeId={storeId} proposals={message.protocolProposals} />
      {onOpenNote && (
        <TransferNoteTiles
          storeId={storeId}
          transferNotes={message.transferNotes}
          hidden={olderNotes}
          openNote={openNote}
          onOpen={onOpenNote}
        />
      )}
      <DeclinedQuestions storeId={storeId} conversationId={conversationId} message={message} />
      {message.articles.map((article) => (
        // Karta po prawej działa w sklepie rozmowy, więc artykuł z innego sklepu jej nie otwiera.
        <ArticleFacts
          key={`${article.store?.number ?? ''}-${article.itm8}`}
          article={article}
          open={!article.store && openArticle === article.itm8}
          onOpen={canOpenArticles && !article.store ? () => onOpenArticle(article.itm8) : undefined}
        />
      ))}
      {message.toolCalls.length > 0 && (
        <details className="w-fit rounded-lg bg-card/95 px-2.5 py-1 text-xs text-muted-foreground shadow-xs">
          <summary className="cursor-pointer select-none hover:text-foreground">
            Sprawdzone dane ({message.toolCalls.length})
          </summary>
          <ul className="mt-1.5 flex flex-col gap-0.5 pl-4">
            {message.toolCalls.map((call, index) => (
              <li key={index} className="list-disc">
                {call.summary}
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  )
}

/**
 * Informacja z internetu, osobno od danych sklepu. Tekst, źródła i podpowiedzi Google stoją razem i bez zmian, bo tego
 * wymagają warunki Google; ich HTML siedzi w ramce bez skryptów i bez dostępu do aplikacji.
 */
function WebResult({ result }: { result: AssistantWebResult }) {
  return (
    <section
      aria-label={`Z internetu: ${result.subject}`}
      className="w-full max-w-[min(42rem,95%)] overflow-hidden rounded-lg bg-chat-in text-[0.9rem] shadow-xs"
    >
      <header className="flex items-center gap-2 border-b px-3 py-2">
        <GlobeIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
        <h3 className="shrink-0 text-sm font-medium">Z internetu</h3>
        <span className="min-w-0 truncate text-sm text-muted-foreground" title={result.subject}>
          {result.subject}
        </span>
      </header>
      <div className="px-3 py-2.5 wrap-anywhere">
        <RichText text={result.text} trailing={null} />
        <p className="mt-3 text-sm text-muted-foreground">Źródła</p>
        <ul className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
          {result.sources.map((source) => (
            <li key={source.url} className="max-w-full">
              <a
                href={source.url}
                target="_blank"
                rel="noreferrer"
                className="block truncate py-0.5 underline underline-offset-4 hover:no-underline"
              >
                {source.title}
              </a>
            </li>
          ))}
        </ul>
      </div>
      {result.suggestions && (
        <iframe
          title="Podpowiedzi wyszukiwania Google"
          sandbox="allow-popups allow-popups-to-escape-sandbox"
          referrerPolicy="no-referrer"
          srcDoc={`<!doctype html><base target="_blank"><style>body{margin:0}</style>${result.suggestions}`}
          className="block h-16 w-full"
        />
      )}
    </section>
  )
}

/** Odpowiedź modelu: akapity, listy „- ” i **pogrubienie**, bez HTML-a z odpowiedzi. */
function RichText({ text, trailing }: { text: string; trailing: ReactNode }) {
  const lines = text.split('\n').filter((line) => line.trim())
  const blocks: ReactNode[] = []
  let list: ReactNode[] = []
  const flush = () => {
    if (list.length === 0) return
    const items = list
    blocks.push(
      <ul key={blocks.length} className="flex list-disc flex-col gap-1 pl-5">
        {items.map((item, index) => (
          <li key={index}>{item}</li>
        ))}
      </ul>,
    )
    list = []
  }
  for (const [at, line] of lines.entries()) {
    const end = at === lines.length - 1 ? trailing : null
    const item = /^\s*[-*•]\s+(.*)$/.exec(line)
    if (item) {
      list.push(
        <>
          {inline(item[1])}
          {end}
        </>,
      )
      continue
    }
    flush()
    blocks.push(
      <p key={blocks.length}>
        {inline(line)}
        {end}
      </p>,
    )
  }
  flush()
  return <div className="flex flex-col gap-2.5 leading-relaxed">{blocks}</div>
}

function inline(text: string): ReactNode[] {
  return text.split(/(\*\*[^*]+\*\*)/g).map((part, index) =>
    part.startsWith('**') && part.endsWith('**') && part.length > 4 ? (
      <strong key={index} className="font-semibold">
        {part.slice(2, -2)}
      </strong>
    ) : (
      part
    ),
  )
}

/** Najważniejsze dane artykułu przy odpowiedzi i przycisk karty po prawej. */
function ArticleFacts({ article, open, onOpen }: { article: AssistantArticle; open: boolean; onOpen?: () => void }) {
  const promo = article.promoPrice != null
  const { leafletPromotion: leaflet, tillPromotion: till } = article
  return (
    <div className={cn('rounded-lg bg-chat-in p-4 shadow-xs', open && 'ring-2 ring-ring/60')}>
      <div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
        <div className="min-w-0">
          <p className="font-medium">
            {article.name ?? article.itm8}
            {article.brand && <> - {article.brand}</>}
            {article.active === false && (
              <span className="ml-2 rounded bg-muted px-1.5 py-0.5 text-xs font-normal text-muted-foreground">
                nieaktywny
              </span>
            )}
          </p>
          <p className="mt-0.5 text-xs text-muted-foreground tabular-nums">
            ITM8 {article.itm8}
            {article.ean && <> · EAN {article.ean}</>}
            {article.scaleCode && article.scaleCode !== article.ean && <> · Kod wagi {article.scaleCode}</>}
          </p>
          {article.store && (
            <p className="mt-1.5 w-fit rounded bg-sky-200 px-1.5 py-0.5 text-xs font-medium text-sky-950 dark:bg-sky-900/70 dark:text-sky-100">
              Dane ze sklepu {article.store.number} {article.store.name}
            </p>
          )}
        </div>
        {onOpen && (
          <Button variant={open ? 'secondary' : 'outline'} size="sm" onClick={onOpen}>
            <PanelRightOpenIcon data-icon="inline-start" />
            {open ? 'Karta otwarta' : 'Otwórz kartę'}
          </Button>
        )}
      </div>
      <dl className="mt-3 grid grid-cols-[repeat(auto-fill,minmax(7.5rem,1fr))] gap-x-4 gap-y-2 text-sm">
        {article.pluCode && <Fact label="Kod PLU">{article.pluCode}</Fact>}
        {article.stock != null && <Fact label="Stan">{formatQuantity(article.stock)}</Fact>}
        {promo ? (
          <Fact label="Cena (promocja)">
            {formatMoney(article.promoPrice)} zł{' '}
            {article.salePrice != null && (
              <span className="text-xs text-muted-foreground line-through">{formatMoney(article.salePrice)}</span>
            )}
          </Fact>
        ) : (
          article.salePrice != null && <Fact label="Cena sprzedaży">{formatMoney(article.salePrice)} zł</Fact>
        )}
        {article.purchasePrice != null && <Fact label="Zakup netto">{formatPrice(article.purchasePrice)} zł</Fact>}
        {article.marginPercent != null && <Fact label="Marża z cen">{formatPercent(article.marginPercent)}</Fact>}
        {article.rotation != null && <Fact label="Rotacja">{formatPrice(article.rotation)}</Fact>}
        {article.caseSize != null && <Fact label="Karton">{formatPrice(article.caseSize)}</Fact>}
        {article.vatPercent != null && <Fact label="VAT">{article.vatPercent}%</Fact>}
      </dl>
      {(article.suppliers.length > 0 || leaflet || till || article.losses.length > 0) && (
        <dl className="mt-3 grid gap-x-4 gap-y-2 border-t pt-3 text-sm sm:grid-cols-2">
          {article.suppliers.length > 0 && (
            <Detail label={article.suppliers.length === 1 ? 'Ostatni dostawca' : 'Ostatni dostawcy'}>
              {article.suppliers.map((supplier) => (
                <span key={`${supplier.code}-${supplier.name}`} className="block">
                  {supplier.name}{' '}
                  <span className="text-xs whitespace-nowrap text-muted-foreground">
                    {numericDate(supplier.lastDelivery)}
                  </span>
                </span>
              ))}
            </Detail>
          )}
          {article.losses.length > 0 && (
            <Detail label="Straty (% sprzedaży brutto)">
              {article.losses.map((loss) => (
                <span key={`${loss.from}-${loss.to}`} className="block">
                  {loss.percent != null && <>{formatPercent(loss.percent)} · </>}
                  {formatMoney(loss.value)} zł{' '}
                  <span className="text-xs whitespace-nowrap text-muted-foreground">
                    {dateRange(loss.from, loss.to)}
                  </span>
                </span>
              ))}
            </Detail>
          )}
          {leaflet && (
            <Detail label="Ostatnia gazetka">
              {dateRange(leaflet.from, leaflet.to)}
              {leaflet.number && (
                <span className="block text-xs text-muted-foreground">
                  MEA {leaflet.number}
                  {leaflet.title && <> · {leaflet.title}</>}
                </span>
              )}
            </Detail>
          )}
          {till && (
            <Detail label="Ostatnia promocja z kasy">
              {formatMoney(till.price)} zł{' '}
              {till.regularPrice != null && till.regularPrice !== till.price && (
                <span className="text-xs text-muted-foreground line-through">{formatMoney(till.regularPrice)}</span>
              )}
              <span className="block text-xs text-muted-foreground">{dateRange(till.from, till.to)}</span>
            </Detail>
          )}
        </dl>
      )}
      {article.nomenclature && <p className="mt-3 text-xs text-muted-foreground">{article.nomenclature}</p>}
    </div>
  )
}

function Detail({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="break-words tabular-nums">{children}</dd>
    </div>
  )
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="wrap-anywhere tabular-nums">{children}</dd>
    </div>
  )
}

/** Dzień z rokiem (12.11.2026), bo ostatnia dostawa albo promocja bywa sprzed wielu miesięcy. */
const numericDate = (value: string) => value.split('-').reverse().join('.')

const dateRange = (from: string, to: string) =>
  from === to ? numericDate(from) : `${numericDate(from)} – ${numericDate(to)}`
