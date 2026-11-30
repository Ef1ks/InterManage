import { useState } from 'react'
import { ArrowDownIcon, ArrowUpIcon, EyeIcon, SendIcon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { cn } from '@/lib/utils'

import { useRoundActions, useRoundCollectors, useRoundLines, useRounds, useShelfMap, type ShelfRound } from './api'
import { daysLeftLabel, formatDateTime, formatDay, qtyFormat, RISK_LABELS, RISK_STYLES, showError } from './format'

type Part = { aisleId: string; segmentId: string | null; label: string }

/**
 * Obchód: pracownik wybiera alejki (albo odcinki długich alejek), ustawia kolejność i wysyła na kolektor. Kolektor
 * pobiera listę przy odłożeniu na podstawkę, a wyniki wracają przy kolejnym odłożeniu.
 */
export function RoundsPage({ storeId }: { storeId: string }) {
  const map = useShelfMap(storeId)
  const collectors = useRoundCollectors(storeId)
  const rounds = useRounds(storeId)
  const actions = useRoundActions(storeId)
  const [parts, setParts] = useState<Part[]>([])
  const [collector, setCollector] = useState('')
  const [preview, setPreview] = useState<ShelfRound | null>(null)

  if (map.isLoading) return <LoadingPanel className="h-96 rounded-xl" />
  const elements = map.data?.elements ?? []
  const segments = map.data?.segments ?? []
  const aisles = elements.filter((element) => element.kind === 'AISLE').sort((a, b) => a.routeOrder - b.routeOrder)
  const alertsIn = (aisleId: string, segmentId: string | null) =>
    elements
      .filter((element) => element.aisleId === aisleId && (segmentId === null || element.segmentId === segmentId))
      .reduce((sum, element) => sum + element.shelves.reduce((count, shelf) => count + shelf.alertCount, 0), 0)

  const has = (aisleId: string, segmentId: string | null) =>
    parts.some((part) => part.aisleId === aisleId && part.segmentId === segmentId)
  const toggle = (part: Part) =>
    setParts((current) =>
      has(part.aisleId, part.segmentId)
        ? current.filter((item) => !(item.aisleId === part.aisleId && item.segmentId === part.segmentId))
        : // Cała alejka zastępuje jej odcinki, odcinek zastępuje całą alejkę.
          [
            ...current.filter(
              (item) => item.aisleId !== part.aisleId || (item.segmentId !== null && part.segmentId !== null),
            ),
            part,
          ],
    )
  const shift = (index: number, by: number) =>
    setParts((current) => {
      const next = [...current]
      const target = index + by
      if (target < 0 || target >= next.length) return current
      ;[next[index], next[target]] = [next[target], next[index]]
      return next
    })

  const send = () =>
    actions.create.mutate(
      { collectorId: collector, parts: parts.map(({ aisleId, segmentId }) => ({ aisleId, segmentId })) },
      {
        onSuccess: (round) => {
          setParts([])
          toast.success(`Wysłano na kolektor ${round.collectorName ?? ''}: pobierze obchód na podstawce`)
        },
        onError: showError,
      },
    )

  return (
    <div className="grid gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
      <section className="grid content-start gap-3 rounded-xl border bg-card p-4" aria-labelledby="round-new">
        <div>
          <h2 id="round-new" className="text-lg font-semibold tracking-tight">
            Nowy obchód
          </h2>
          <p className="text-sm text-muted-foreground">
            Zaznacz alejki albo odcinki, które idziesz sprawdzić. Kolejność na liście to kolejność na kolektorze.
          </p>
        </div>
        {aisles.length === 0 ? (
          <p className="text-sm text-muted-foreground">Na mapie nie ma jeszcze alejek.</p>
        ) : (
          <ul className="grid gap-1">
            {aisles.map((aisle) => {
              const aisleSegments = segments
                .filter((segment) => segment.aisleId === aisle.id)
                .sort((a, b) => a.position - b.position)
              return (
                <li key={aisle.id} className="grid gap-1">
                  <PartToggle
                    label={aisle.name}
                    alerts={alertsIn(aisle.id, null)}
                    checked={has(aisle.id, null)}
                    onChange={() => toggle({ aisleId: aisle.id, segmentId: null, label: aisle.name })}
                  />
                  {aisleSegments.map((segment) => (
                    <PartToggle
                      key={segment.id}
                      label={segment.name}
                      nested
                      alerts={alertsIn(aisle.id, segment.id)}
                      checked={has(aisle.id, segment.id)}
                      onChange={() => toggle({ aisleId: aisle.id, segmentId: segment.id, label: segment.name })}
                    />
                  ))}
                </li>
              )
            })}
          </ul>
        )}
        {parts.length > 0 && (
          <ol className="grid gap-1 rounded-lg bg-muted p-2">
            {parts.map((part, index) => (
              <li key={`${part.aisleId}:${part.segmentId}`} className="flex items-center gap-2 text-sm">
                <span className="w-5 text-center text-xs font-semibold tabular-nums">{index + 1}</span>
                <span className="flex-1 truncate">{part.label}</span>
                <Button
                  variant="ghost"
                  size="icon-xs"
                  onClick={() => shift(index, -1)}
                  aria-label="Wyżej"
                  disabled={index === 0}
                >
                  <ArrowUpIcon />
                </Button>
                <Button
                  variant="ghost"
                  size="icon-xs"
                  onClick={() => shift(index, 1)}
                  aria-label="Niżej"
                  disabled={index === parts.length - 1}
                >
                  <ArrowDownIcon />
                </Button>
                <Button variant="ghost" size="icon-xs" onClick={() => toggle(part)} aria-label="Usuń z obchodu">
                  <XIcon />
                </Button>
              </li>
            ))}
          </ol>
        )}
        <div className="flex flex-wrap items-center gap-2">
          <select
            value={collector}
            onChange={(event) => setCollector(event.target.value)}
            className="h-8 min-w-48 flex-1 rounded-lg border border-input bg-background px-2 text-sm dark:bg-input/30"
            aria-label="Kolektor"
          >
            <option value="">Wybierz kolektor…</option>
            {collectors.data?.map((option) => (
              <option key={option.id} value={option.id}>
                {option.name}
              </option>
            ))}
          </select>
          <Button onClick={send} disabled={!collector || parts.length === 0} loading={actions.create.isPending}>
            <SendIcon data-icon="inline-start" />
            Wyślij na kolektor
          </Button>
        </div>
        {collectors.data?.length === 0 && (
          <p className="text-xs text-muted-foreground">Sklep nie ma połączonego kolektora (Kolektory → Urządzenia).</p>
        )}
      </section>

      <section className="grid content-start gap-3 rounded-xl border bg-card p-4" aria-labelledby="round-list">
        <h2 id="round-list" className="text-lg font-semibold tracking-tight">
          Wysłane obchody
        </h2>
        {rounds.isLoading ? (
          <div className="loading-shimmer h-40 rounded-lg" />
        ) : rounds.data?.length === 0 ? (
          <p className="text-sm text-muted-foreground">Nie wysłano jeszcze żadnego obchodu.</p>
        ) : (
          <ul className="grid divide-y">
            {rounds.data?.map((round) => (
              <li key={round.id} className={cn('flex items-center gap-3 py-2', round.cancelledAt && 'opacity-60')}>
                <div className="min-w-0 flex-1">
                  <div className="truncate text-sm font-medium">{round.name}</div>
                  <div className="text-xs text-muted-foreground">
                    {[round.collectorName, round.createdBy, formatDateTime(round.createdAt)]
                      .filter(Boolean)
                      .join(' · ')}
                  </div>
                </div>
                <RoundState round={round} />
                <Button variant="ghost" size="icon-sm" onClick={() => setPreview(round)} aria-label="Lista obchodu">
                  <EyeIcon />
                </Button>
                {!round.cancelledAt && !round.finishedAt && (
                  <Button
                    variant="ghost"
                    size="icon-sm"
                    aria-label="Anuluj obchód"
                    onClick={() =>
                      actions.cancel.mutate(round.id, {
                        onSuccess: () =>
                          toast.success('Anulowano obchód', {
                            action: { label: 'Przywróć', onClick: () => actions.restore.mutate(round.id) },
                          }),
                        onError: showError,
                      })
                    }
                  >
                    <XIcon />
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>
      <RoundPreview storeId={storeId} round={preview} onClose={() => setPreview(null)} />
    </div>
  )
}

function PartToggle({
  label,
  alerts,
  checked,
  nested,
  onChange,
}: {
  label: string
  alerts: number
  checked: boolean
  nested?: boolean
  onChange: () => void
}) {
  return (
    <label
      className={cn(
        'flex cursor-pointer items-center gap-2 rounded-lg px-2 py-1.5 text-sm hover:bg-muted',
        nested && 'ml-6',
        checked && 'bg-primary/5',
      )}
    >
      <input type="checkbox" checked={checked} onChange={onChange} className="size-4 accent-primary" />
      <span className={cn('flex-1 truncate', !nested && 'font-medium')}>{label}</span>
      {alerts > 0 && (
        <Badge className="bg-red-200 text-red-950 tabular-nums dark:bg-red-900/70 dark:text-red-50">{alerts}</Badge>
      )}
    </label>
  )
}

function RoundState({ round }: { round: ShelfRound }) {
  if (round.cancelledAt) return <Badge variant="outline">Anulowany</Badge>
  if (round.finishedAt)
    return (
      <Badge className="bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-50">Zakończony</Badge>
    )
  if (round.downloadedAt)
    return <Badge className="bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-50">Na kolektorze</Badge>
  return <Badge variant="outline">Czeka na podstawkę</Badge>
}

function RoundPreview({ storeId, round, onClose }: { storeId: string; round: ShelfRound | null; onClose: () => void }) {
  const lines = useRoundLines(storeId, round?.id ?? null)
  return (
    <Dialog open={round !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Lista obchodu</DialogTitle>
          <DialogDescription>{round?.name}: dzisiejsze partie do sprawdzenia, po kolei na trasie.</DialogDescription>
        </DialogHeader>
        {lines.isLoading ? (
          <div className="loading-shimmer h-40 rounded-lg" />
        ) : lines.data?.length === 0 ? (
          <p className="text-sm text-muted-foreground">W tych alejkach nie ma dziś krótkich dat.</p>
        ) : (
          <ol className="grid max-h-[60vh] divide-y overflow-y-auto rounded-lg border text-sm">
            {lines.data?.map((line) => (
              <li key={line.batch.id} className="flex items-center gap-3 px-3 py-2">
                <span className="w-6 text-right text-xs text-muted-foreground tabular-nums">{line.order}</span>
                <div className="min-w-0 flex-1">
                  <div className="truncate font-medium">{line.batch.name ?? line.batch.itm8}</div>
                  <div className="truncate text-xs text-muted-foreground">{line.location}</div>
                </div>
                <div className="text-right text-xs tabular-nums">
                  <div>{formatDay(line.batch.expiryDate)}</div>
                  <div className="text-muted-foreground">
                    {daysLeftLabel(line.batch.daysLeft)} · {qtyFormat.format(line.batch.currentQty)} szt.
                  </div>
                </div>
                {line.batch.risk && (
                  <Badge className={RISK_STYLES[line.batch.risk]}>{RISK_LABELS[line.batch.risk]}</Badge>
                )}
              </li>
            ))}
          </ol>
        )}
      </DialogContent>
    </Dialog>
  )
}
