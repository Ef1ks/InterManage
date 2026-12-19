import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { PlusIcon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SwitchField, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { meQueryKey, useCan, useCurrentUser } from '@/features/auth/api'
import { useSalesNomenclatures } from '@/features/sales/api'
import { useChangeEffect } from '@/lib/use-change-effect'
import { cn } from '@/lib/utils'

import { showError } from './format'
import { useAlertRuleActions, useAlertRules, useSetShelfFeature, useShelfFeature } from './api'

/**
 * Ustawienia mapy sklepu i dat ważności w Ustawieniach sklepu: włącznik modułu (tylko właściciel) i dni alertu
 * przed końcem terminu (domyślne sklepu oraz wyjątki dla nomenklatury albo artykułu).
 */
export function ShelfSettings({ storeId }: { storeId: string }) {
  const me = useCurrentUser()
  const feature = useShelfFeature(storeId)
  const setFeature = useSetShelfFeature(storeId)
  const queryClient = useQueryClient()
  const enabled = feature.data?.enabled ?? false

  return (
    <div className="grid max-w-3xl gap-4">
      <Card className="p-4">
        <SwitchField
          label="Mapa sklepu i daty ważności"
          description={
            me.owner
              ? 'Włącza moduł w tym sklepie, w przeglądarce i na kolektorach. Wyłączenie niczego nie usuwa.'
              : 'Moduł włącza i wyłącza właściciel aplikacji.'
          }
          checked={enabled}
          disabled={!me.owner || feature.isLoading || setFeature.isPending}
          onCheckedChange={(checked) =>
            setFeature.mutate(checked, {
              onSuccess: () => {
                void queryClient.invalidateQueries({ queryKey: meQueryKey })
                toast.success(
                  checked ? 'Włączono mapę sklepu i daty ważności' : 'Wyłączono mapę sklepu i daty ważności',
                )
              },
              onError: showError,
            })
          }
        />
      </Card>
      {enabled && <AlertDays storeId={storeId} />}
    </div>
  )
}

function AlertDays({ storeId }: { storeId: string }) {
  const canEdit = useCan('SHELF_MAP', 'EDIT')
  const rules = useAlertRules(storeId, canEdit)
  const actions = useAlertRuleActions(storeId)
  const nomenclatures = useSalesNomenclatures(storeId, canEdit)
  const [days, setDays] = useState('')
  const [code, setCode] = useState('')
  const [itm8, setItm8] = useState('')
  const [ruleDays, setRuleDays] = useState('')
  const [askLegacy, setAskLegacy] = useState(false)
  useChangeEffect(() => {
    if (rules.data) setDays(String(rules.data.defaultDays))
  }, [rules.data])

  if (!canEdit) {
    return <p className="text-sm text-muted-foreground">Dni alertu ustawia osoba z edycją mapy sklepu.</p>
  }

  const names = new Map((nomenclatures.data ?? []).map((item) => [item.code, item.name]))
  const addRule = () => {
    const number = Number(ruleDays)
    if (!Number.isInteger(number) || number < 0 || (!code && !itm8.trim())) {
      toast.error('Wybierz nomenklaturę albo wpisz ITM8 i podaj liczbę dni')
      return
    }
    actions.add.mutate(
      { ...(code ? { code } : { itm8: itm8.trim() }), alertDays: number, askLegacy },
      {
        onSuccess: () => {
          setCode('')
          setItm8('')
          setRuleDays('')
          setAskLegacy(false)
          toast.success('Dodano wyjątek')
        },
        onError: showError,
      },
    )
  }

  return (
    <Card className="grid gap-5 p-4">
      <div>
        <h3 className="font-semibold">Dni alertu</h3>
        <p className="text-sm text-muted-foreground">
          Ile dni przed końcem terminu partia trafia na listę obchodu. Wyjątek dla podrodziny ma pierwszeństwo przed
          rodziną, rodzina przed rejonem, a artykuł przed wszystkim.
        </p>
      </div>
      <form
        className="flex flex-wrap items-end gap-2"
        onSubmit={(event) => {
          event.preventDefault()
          const number = Number(days)
          if (Number.isInteger(number) && number >= 0 && number <= 365) {
            actions.setDefault.mutate(number, { onSuccess: () => toast.success('Zapisano'), onError: showError })
          }
        }}
      >
        <TextField
          label="Domyślnie dla sklepu (dni)"
          inputMode="numeric"
          value={days}
          onChange={(event) => setDays(event.target.value)}
          className="w-56"
        />
        <Button type="submit" variant="outline" size="lg" loading={actions.setDefault.isPending}>
          Zapisz
        </Button>
      </form>

      <div className="grid gap-2">
        <h4 className="text-sm font-medium">Wyjątki</h4>
        {rules.data?.rules.length === 0 && (
          <p className="text-sm text-muted-foreground">
            Bez wyjątków. Dla krótkich terminów (mięso, pieczywo, nabiał) ustaw mniej dni i pytanie o stare sztuki.
          </p>
        )}
        <ul className="grid divide-y rounded-lg border">
          {rules.data?.rules.map((rule) => (
            <li key={rule.id} className="flex items-center gap-3 px-3 py-2 text-sm">
              <span className="font-mono text-xs text-muted-foreground">{rule.code ?? `ITM8 ${rule.itm8}`}</span>
              <span className="min-w-0 flex-1 truncate">{rule.name ?? '–'}</span>
              <span className="tabular-nums">{rule.alertDays} dni</span>
              {rule.askLegacy && <span className="text-xs text-muted-foreground">pyta o stare sztuki</span>}
              <Button
                variant="ghost"
                size="icon-xs"
                aria-label="Usuń wyjątek"
                onClick={() =>
                  actions.remove.mutate(rule.id, {
                    onSuccess: () =>
                      toast.success('Usunięto wyjątek', {
                        action: {
                          label: 'Przywróć',
                          onClick: () => actions.restore.mutate(rule.id, { onError: showError }),
                        },
                      }),
                    onError: showError,
                  })
                }
              >
                <XIcon />
              </Button>
            </li>
          ))}
        </ul>
        <div className="grid gap-2 rounded-lg bg-muted/50 p-3 sm:grid-cols-[minmax(0,2fr)_minmax(0,1fr)_6rem]">
          <select
            value={code}
            onChange={(event) => {
              setCode(event.target.value)
              if (event.target.value) setItm8('')
            }}
            className="h-12 rounded-lg border border-input bg-background px-2 text-sm dark:bg-input/30"
            aria-label="Nomenklatura"
          >
            <option value="">Nomenklatura…</option>
            {(nomenclatures.data ?? []).map((item) => (
              <option key={item.code} value={item.code}>
                {`${'  '.repeat(item.code.length / 2 - 1)}${item.code} ${item.name}`}
              </option>
            ))}
          </select>
          <TextField
            label="albo ITM8"
            value={itm8}
            onChange={(event) => {
              setItm8(event.target.value)
              if (event.target.value) setCode('')
            }}
          />
          <TextField
            label="Dni"
            inputMode="numeric"
            value={ruleDays}
            onChange={(event) => setRuleDays(event.target.value)}
          />
          <label className={cn('flex items-center gap-2 text-sm sm:col-span-2')}>
            <input
              type="checkbox"
              checked={askLegacy}
              onChange={(event) => setAskLegacy(event.target.checked)}
              className="size-4 accent-primary"
            />
            Przy wykładaniu pytaj, ile starych sztuk stoi na półce
          </label>
          <Button onClick={addRule} loading={actions.add.isPending}>
            <PlusIcon data-icon="inline-start" />
            Dodaj
          </Button>
        </div>
        {code && names.get(code) && <p className="text-xs text-muted-foreground">Wybrano: {names.get(code)}</p>}
      </div>
    </Card>
  )
}
