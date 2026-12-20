import { createContext, use, useState, type ReactNode } from 'react'
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native'

import { LinkArticleSheet } from '@/components/LinkArticleSheet'
import { NewArticleSheet } from '@/components/NewArticleSheet'
import { CheckIcon } from '@/components/icons'
import { Badge, Button, Card, Muted, type BadgeTone } from '@/components/ui'
import {
  codeLinkWorking,
  newArticleWorking,
  pluWorking,
  proposalApi,
  type ArticleProposal,
  type CodeLink,
  type CodeProposal,
  type NewArticle,
  type PluCode,
  type PluProposal,
} from '@/lib/assistant'
import { quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/**
 * Co propozycje biorą z ekranu rozmowy: sklep, prawo zatwierdzania (edycja Wprowadzania danych), trwające żądanie
 * i jego uruchomienie. `run` pokazuje błąd i odświeża rozmowę, a `undo` daje pasek „Przywróć”.
 */
export type ProposalContext = {
  storeId: string
  canEdit: boolean
  /** Klucz trwającego żądania; w tym czasie pozostałe przyciski czekają. */
  busy: string | null
  run: (key: string, action: () => Promise<unknown>, undo?: { label: string; action: () => Promise<unknown> }) => void
  refresh: () => void
}

const Context = createContext<ProposalContext | null>(null)
export const ProposalProvider = Context.Provider

function useProposals() {
  const context = use(Context)
  if (!context) throw new Error('useProposals poza ProposalProvider')
  return context
}

const NO_EDIT = 'Zatwierdza osoba z edycją Wprowadzania danych.'

function Title({ children }: { children: ReactNode }) {
  const t = useTheme()
  return <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>{children}</Text>
}

function ArticleName({
  article,
}: {
  article: { itm8: string; name: string | null; brand?: string | null; newArticle?: boolean | null }
}) {
  const t = useTheme()
  return (
    <View style={{ flexShrink: 1, gap: 1 }}>
      <Text style={{ color: t.text, fontSize: 15, fontWeight: '600' }}>
        {[article.name ?? article.itm8, article.brand].filter(Boolean).join(' - ')}
      </Text>
      <Muted>{article.newArticle ? `Nowy artykuł, EAN ${article.itm8}` : `ITM8 ${article.itm8}`}</Muted>
    </View>
  )
}

function Status({ tone, working, children }: { tone: BadgeTone; working?: boolean; children: string }) {
  const t = useTheme()
  return (
    <View style={styles.status} accessibilityLiveRegion="polite">
      <Badge tone={tone}>{children}</Badge>
      {working ? <ActivityIndicator size="small" color={t.mutedText} /> : null}
    </View>
  )
}

/** Mały przycisk pod stanem zlecenia (Ponów, Anuluj…). */
function Action({ id, title, strong, onPress }: { id: string; title: string; strong?: boolean; onPress: () => void }) {
  const t = useTheme()
  const { busy } = useProposals()
  return (
    <Pressable
      onPress={onPress}
      disabled={busy !== null}
      accessibilityRole="button"
      style={({ pressed }) => [
        styles.action,
        {
          backgroundColor: strong ? t.primary : t.muted,
          opacity: busy !== null && busy !== id ? 0.5 : pressed ? 0.8 : 1,
        },
      ]}
    >
      {busy === id ? (
        <ActivityIndicator size="small" color={strong ? t.primaryText : t.text} />
      ) : (
        <Text style={{ color: strong ? t.primaryText : t.text, fontSize: 14, fontWeight: '600' }}>{title}</Text>
      )}
    </Pressable>
  )
}

const Failure = ({ children }: { children: string }) => {
  const t = useTheme()
  return <Text style={{ color: t.danger, fontSize: 14, lineHeight: 19 }}>{children}</Text>
}

// ---------------------------------------------------------------- Kody do dopięcia

type CodeGroup = { ean: string; proposals: CodeProposal[]; link: CodeLink | null }

/** Kody z odpowiedzi: zatwierdzone ze stanem makra, pozostałe w jednym pytaniu z jednym „Tak”. */
export function CodeProposals({ proposals }: { proposals: CodeProposal[] }) {
  const { storeId, canEdit, busy, run } = useProposals()
  const byEan = new Map<string, CodeProposal[]>()
  for (const proposal of proposals) byEan.set(proposal.ean, [...(byEan.get(proposal.ean) ?? []), proposal])
  const groups: CodeGroup[] = [...byEan].map(([ean, group]) => ({
    ean,
    proposals: group,
    link: group.find((proposal) => proposal.link)?.link ?? null,
  }))
  const pending = groups.filter((group) => !group.link)
  const failed = groups.flatMap(({ link }) => (link?.status === 'FAILED' ? [link.id] : []))
  const retryKey = `kody-ponow:${failed[0] ?? ''}`
  return (
    <>
      {groups.map((group) => (group.link ? <LinkedCode key={group.ean} group={group} link={group.link} /> : null))}
      {canEdit && failed.length > 1 ? (
        <Button
          title={`Ponów wszystkie (${failed.length})`}
          loading={busy === retryKey}
          disabled={busy !== null && busy !== retryKey}
          onPress={() => run(retryKey, () => proposalApi.retryLinks(storeId, failed))}
        />
      ) : null}
      {pending.length > 0 ? <CodeQuestion groups={pending} /> : null}
    </>
  )
}

function CodeLine({
  ean,
  traits,
}: {
  ean: string
  traits: Pick<CodeProposal, 'noDeposit' | 'salePack' | 'priceFactor' | 'manual'>
}) {
  const t = useTheme()
  return (
    <View style={styles.codeLine}>
      <Text selectable style={{ color: t.text, fontSize: 15, fontVariant: ['tabular-nums'] }}>
        {ean}
      </Text>
      {traits.priceFactor != null ? (
        <Badge tone="promo">
          −{Math.round((1 - traits.priceFactor) * 100)}% (cena × {quantity(traits.priceFactor)})
        </Badge>
      ) : null}
      {traits.salePack != null && traits.salePack !== 1 ? <Badge>opakowanie {quantity(traits.salePack)}</Badge> : null}
      {traits.noDeposit ? <Badge tone="info">bez kaucji</Badge> : null}
      {traits.manual ? <Badge tone="warn">artykuł wskazany przez kierownika</Badge> : null}
    </View>
  )
}

function CodeQuestion({ groups }: { groups: CodeGroup[] }) {
  const t = useTheme()
  const { storeId, canEdit, busy, run } = useProposals()
  const [chosen, setChosen] = useState<Record<string, string>>({})
  const pick = (group: CodeGroup) =>
    group.proposals.find((proposal) => proposal.itm8 === chosen[group.ean]) ?? group.proposals[0]
  const noDeposit = (group: CodeGroup) => group.proposals.some((proposal) => proposal.noDeposit)
  const many = groups.length > 1
  const choice = groups.some((group) => group.proposals.length > 1)
  const promo = groups.every((group) => group.proposals.every((proposal) => proposal.priceFactor != null))
  const key = `kody:${groups[0].ean}`

  return (
    <Card>
      <Title>
        {promo
          ? many
            ? `Dodać kody promocyjne (${groups.length})?`
            : 'Dodać kod promocyjny?'
          : choice
            ? 'Do którego artykułu dopiąć?'
            : many
              ? `Dopiąć kody (${groups.length})?`
              : 'Dopiąć kod?'}
      </Title>
      {groups.map((group, index) => (
        <View key={group.ean} style={[{ gap: 8 }, index > 0 && [styles.separated, { borderColor: t.border }]]}>
          <CodeLine ean={group.ean} traits={{ ...pick(group), noDeposit: noDeposit(group) }} />
          {group.proposals.length > 1 ? (
            group.proposals.map((proposal) => {
              const selected = pick(group).itm8 === proposal.itm8
              return (
                <Pressable
                  key={proposal.itm8}
                  onPress={() => setChosen((current) => ({ ...current, [group.ean]: proposal.itm8 }))}
                  disabled={!canEdit}
                  accessibilityRole="radio"
                  accessibilityState={{ selected }}
                  style={[styles.choice, { borderColor: selected ? t.text : t.border, borderWidth: selected ? 2 : 1 }]}
                >
                  <View style={{ flex: 1 }}>
                    <ArticleName article={proposal} />
                  </View>
                  {selected ? <CheckIcon color={t.text} size={18} /> : null}
                </Pressable>
              )
            })
          ) : (
            <ArticleName article={group.proposals[0]} />
          )}
          {pick(group).movedFrom ? (
            <Text style={{ color: t.text, fontSize: 14, lineHeight: 19 }}>
              Komputer sklepu usunie ten kod z artykułu {pick(group).movedFrom} i dopnie go tutaj.
            </Text>
          ) : null}
        </View>
      ))}
      {canEdit ? (
        <Button
          title={
            promo ? (many ? 'Tak, dodaj wszystkie' : 'Tak, dodaj') : many ? 'Tak, dopnij wszystkie' : 'Tak, dopnij'
          }
          loading={busy === key}
          disabled={busy !== null && busy !== key}
          onPress={() =>
            run(key, () =>
              proposalApi.linkCodes(
                storeId,
                groups.map((group) => ({
                  itm8: pick(group).itm8,
                  ean: group.ean,
                  noDeposit: noDeposit(group),
                  salePack: pick(group).salePack,
                  priceFactor: pick(group).priceFactor,
                  moved: !!pick(group).movedFrom,
                })),
              ),
            )
          }
        />
      ) : (
        <Muted>{NO_EDIT}</Muted>
      )}
      <Muted style={{ lineHeight: 18 }}>
        Komputer sklepu dopisze {many ? 'kody' : 'kod'} w Mercalys, wydrukuje oczekujące etykiety i wyśle ceny na kasy.
      </Muted>
    </Card>
  )
}

function linkStatus(link: CodeLink): { tone: BadgeTone; label: string } {
  switch (link.status) {
    case 'DONE':
      return { tone: 'ok', label: link.confirmed ? 'Kod jest przy artykule' : 'Kod dopięty' }
    case 'FAILED':
      return { tone: 'danger', label: 'Nie dopięto' }
    case 'NO_ARTICLE':
      return link.articleQueued && !link.failure
        ? { tone: 'info', label: 'Komputer sklepu zakłada artykuł' }
        : { tone: 'danger', label: 'Artykułu nie ma w Mercalys' }
    default:
      return link.inMacro
        ? { tone: 'info', label: 'Komputer sklepu dopina kod' }
        : { tone: 'warn', label: 'Czeka na dopięcie' }
  }
}

function LinkedCode({ group, link }: { group: CodeGroup; link: CodeLink }) {
  const { storeId, canEdit, run, refresh } = useProposals()
  const [articleOpen, setArticleOpen] = useState(false)
  const own = group.proposals.find((proposal) => proposal.itm8 === link.itm8)
  const { tone, label } = linkStatus(link)
  const needsArticle = link.status === 'NO_ARTICLE' && (!link.articleQueued || link.failure !== null)
  const id = (name: string) => `${name}:${link.id}`
  return (
    <Card>
      <CodeLine ean={group.ean} traits={{ ...link, manual: own?.manual ?? null }} />
      {own ? <ArticleName article={own} /> : <Muted>Kod zlecony do innego artykułu: {link.name ?? link.itm8}</Muted>}
      <Status tone={tone} working={codeLinkWorking(link) && link.status !== 'WAITING' ? true : link.inMacro}>
        {label}
      </Status>
      {link.failure ? <Failure>{link.failure}</Failure> : null}
      {needsArticle && !link.failure ? (
        <Muted style={{ lineHeight: 18 }}>
          Karta artykułu w Mercalys jest pusta. Załóż artykuł, a komputer sklepu od razu dopnie kod.
        </Muted>
      ) : null}
      {canEdit && !(link.status === 'DONE' && link.confirmed) ? (
        <View style={styles.actions}>
          {needsArticle ? (
            <Action id={id('artykul')} title="Załóż artykuł" strong onPress={() => setArticleOpen(true)} />
          ) : null}
          {link.status === 'FAILED' ? (
            <Action
              id={id('ponow')}
              title="Ponów"
              strong
              onPress={() => run(id('ponow'), () => proposalApi.retryLink(storeId, link.id))}
            />
          ) : null}
          {link.status === 'FAILED' || link.status === 'WAITING' ? (
            <Action
              id={id('recznie')}
              title="Dopięte ręcznie"
              onPress={() => run(id('recznie'), () => proposalApi.markLinked(storeId, link.id, true))}
            />
          ) : null}
          {link.status === 'DONE' ? (
            <Action
              id={id('cofnij')}
              title="Cofnij oznaczenie"
              onPress={() => run(id('cofnij'), () => proposalApi.markLinked(storeId, link.id, false))}
            />
          ) : (
            <Action
              id={id('anuluj')}
              title="Anuluj"
              onPress={() =>
                run(id('anuluj'), () => proposalApi.cancelLink(storeId, link.id), {
                  label: 'Anulowano dopięcie kodu',
                  action: () => proposalApi.restoreLink(storeId, link.id),
                })
              }
            />
          )}
        </View>
      ) : null}
      {needsArticle ? (
        <LinkArticleSheet
          storeId={storeId}
          link={link}
          visible={articleOpen}
          onClose={() => setArticleOpen(false)}
          onCreated={refresh}
        />
      ) : null}
    </Card>
  )
}

// ---------------------------------------------------------------- Kody PLU

/** Kody PLU: zatwierdzone ze stanem i numerem, pozostałe w jednym pytaniu z jednym „Tak”. */
export function PluProposals({ proposals }: { proposals: PluProposal[] }) {
  const t = useTheme()
  const { storeId, canEdit, busy, run } = useProposals()
  const pending = proposals.filter((proposal) => !proposal.request)
  const failed = proposals.flatMap(({ request }) => (request?.status === 'FAILED' ? [request.id] : []))
  const many = pending.length > 1
  const onlyEdited = pending.length > 0 && pending.every((proposal) => proposal.editedPlu)
  const key = pending.length > 0 ? `plu:${pending[0].id}` : ''
  const retryKey = `plu-ponow:${failed[0] ?? ''}`
  return (
    <>
      {proposals.map((proposal) =>
        proposal.request ? <PluTile key={proposal.id} proposal={proposal} request={proposal.request} /> : null,
      )}
      {canEdit && failed.length > 1 ? (
        <Button
          title={`Ponów wszystkie (${failed.length})`}
          variant="secondary"
          loading={busy === retryKey}
          disabled={busy !== null && busy !== retryKey}
          onPress={() => run(retryKey, () => proposalApi.retryPlu(storeId, failed))}
        />
      ) : null}
      {pending.length > 0 ? (
        <Card>
          <Title>
            {onlyEdited
              ? many
                ? `Zmienić Karty PLU (${pending.length})?`
                : `Zmienić Kartę PLU ${pending[0].editedPlu}?`
              : many
                ? `Założyć kody PLU (${pending.length})?`
                : 'Założyć kod PLU?'}
          </Title>
          {pending.map((proposal, index) => (
            <View key={proposal.id} style={[{ gap: 8 }, index > 0 && [styles.separated, { borderColor: t.border }]]}>
              <ArticleName article={proposal} />
              <Muted>
                {proposal.editedPlu
                  ? `Kod PLU ${proposal.editedPlu} zostaje, zmienią się tylko pola niżej`
                  : proposal.scaleEan
                    ? `Kod wagi ${proposal.scaleEan}`
                    : 'Wolny kod 24 wybierze program'}
              </Muted>
              <LabelTexts proposal={proposal} />
            </View>
          ))}
          {canEdit ? (
            <Button
              title={
                onlyEdited
                  ? many
                    ? 'Tak, zmień wszystkie'
                    : 'Tak, zmień'
                  : many
                    ? 'Tak, załóż wszystkie'
                    : 'Tak, załóż'
              }
              loading={busy === key}
              disabled={busy !== null && busy !== key}
              onPress={() => run(key, () => proposalApi.createPlu(storeId, pending))}
            />
          ) : (
            <Muted>{NO_EDIT}</Muted>
          )}
          <Muted style={{ lineHeight: 18 }}>
            {onlyEdited
              ? 'Komputer sklepu wpisze w Mercalys tylko pokazane pola Karty PLU, wydrukuje oczekujące etykiety i wyśle ceny na kasy.'
              : `Komputer sklepu założy ${many ? 'kody' : 'kod'} PLU, ustawi sprzedaż na kilogramy, wydrukuje oczekujące etykiety i wyśle ceny na kasy.`}
          </Muted>
        </Card>
      ) : null}
    </>
  )
}

/** Teksty, które trafią na Kartę PLU: do sprawdzenia przed zatwierdzeniem. */
function LabelTexts({ proposal }: { proposal: PluProposal }) {
  const t = useTheme()
  const texts: [string, string | null][] = [
    ['Skład', proposal.composition],
    ['Producent', proposal.producer],
    ['Przechowywanie', proposal.storage],
    ['Termin spożycia', proposal.shelfLifeDays ? `${proposal.shelfLifeDays} dni` : null],
  ]
  const shown = texts.filter(([, value]) => value)
  if (shown.length === 0) {
    return (
      <Muted style={{ lineHeight: 18 }}>
        Bez składu. Wyślij zdjęcie etykiety razem z prośbą o kod PLU, a skład też się wpisze.
      </Muted>
    )
  }
  return (
    <View style={{ gap: 6 }}>
      {shown.map(([label, value]) => (
        <View key={label} style={{ gap: 1 }}>
          <Muted>{label}</Muted>
          <Text style={{ color: t.text, fontSize: 14, lineHeight: 19 }}>{value}</Text>
        </View>
      ))}
    </View>
  )
}

function pluStatus(request: PluCode): { tone: BadgeTone; label: string } {
  switch (request.status) {
    case 'DONE':
      return { tone: 'ok', label: request.textsOnly ? 'Karta PLU zmieniona' : 'Kod PLU założony' }
    case 'FAILED':
      return { tone: 'danger', label: request.textsOnly ? 'Nie zmieniono' : 'Nie założono' }
    case 'CANCELLED':
      return { tone: 'neutral', label: 'Anulowane' }
    case 'LINKING':
      return {
        tone: 'info',
        label: request.newScaleCode ? 'Komputer sklepu dopina kod 24' : 'Czeka na kody 24 pozostałych artykułów',
      }
    case 'RUNNING':
      return {
        tone: 'info',
        label: request.textsOnly ? 'Komputer sklepu zmienia Kartę PLU' : 'Komputer sklepu zakłada kod PLU',
      }
    default:
      return {
        tone: 'warn',
        label:
          request.queuePosition && request.queuePosition > 1
            ? `Czeka na komputer (${request.queuePosition}. w kolejce)`
            : 'Czeka na komputer',
      }
  }
}

function PluTile({ proposal, request }: { proposal: PluProposal; request: PluCode }) {
  const t = useTheme()
  const { storeId, canEdit, run } = useProposals()
  const { tone, label } = pluStatus(request)
  const { status } = request
  const id = (name: string) => `${name}:${request.id}`
  return (
    <Card>
      <ArticleName article={proposal} />
      <Muted>Kod wagi {request.scaleEan}</Muted>
      <Status tone={tone} working={pluWorking(request)}>
        {label}
      </Status>
      {status === 'FAILED' && request.failure ? <Failure>{request.failure}</Failure> : null}
      {status === 'DONE' ? (
        request.pluCode ? (
          <View style={[styles.plu, { backgroundColor: t.background, borderColor: t.border }]}>
            <Muted>Kod PLU</Muted>
            <Text selectable style={[styles.pluCode, { color: t.text }]}>
              {request.pluCode}
            </Text>
          </View>
        ) : (
          <Muted>Numeru PLU nie udało się odczytać, sprawdź go na karcie artykułu w Mercalys.</Muted>
        )
      ) : null}
      {status === 'DONE' && !request.textsOnly ? (
        <Muted>Cenówkę z tym kodem utworzysz w aplikacji w przeglądarce.</Muted>
      ) : null}
      {canEdit && status !== 'DONE' && status !== 'RUNNING' ? (
        <View style={styles.actions}>
          {status === 'FAILED' ? (
            <Action
              id={id('ponow')}
              title="Ponów"
              strong
              onPress={() => run(id('ponow'), () => proposalApi.retryPlu(storeId, [request.id]))}
            />
          ) : null}
          {status === 'CANCELLED' ? (
            <Action
              id={id('przywroc')}
              title="Przywróć"
              onPress={() => run(id('przywroc'), () => proposalApi.restorePlu(storeId, request.id))}
            />
          ) : (
            <Action
              id={id('anuluj')}
              title="Anuluj"
              onPress={() =>
                run(id('anuluj'), () => proposalApi.cancelPlu(storeId, request.id), {
                  label: request.textsOnly ? 'Anulowano zmianę Karty PLU' : 'Anulowano zakładanie kodu PLU',
                  action: () => proposalApi.restorePlu(storeId, request.id),
                })
              }
            />
          )}
        </View>
      ) : null}
    </Card>
  )
}

// ---------------------------------------------------------------- Nowe kartoteki

/** Towar, którego sklep nie ma: formularz kartoteki albo stan jej zakładania. */
export function NewArticleProposals({ proposals }: { proposals: ArticleProposal[] }) {
  return proposals.map((proposal) => <NewArticleTile key={proposal.id} proposal={proposal} />)
}

function newArticleStatus(article: NewArticle): { tone: BadgeTone; label: string } {
  switch (article.status) {
    case 'LOADING':
      return { tone: 'info', label: 'Zakładam w Mercalys' }
    case 'LOAD_BY_HAND':
      return { tone: 'warn', label: 'Wczytaj w Mercalys' }
    case 'CARD':
      return { tone: 'info', label: article.weighed ? 'Nadaję kod PLU' : 'Ustawiam kaucję' }
    case 'PRICES':
      return { tone: 'info', label: 'Wysyłam ceny na kasy' }
    case 'DONE':
      return { tone: 'ok', label: 'Kartoteka założona' }
    default:
      return {
        tone: 'danger',
        label: article.cardReady
          ? 'Bez cen na kasach'
          : article.articleLoaded
            ? article.weighed
              ? 'Bez kodu PLU'
              : 'Bez kaucji'
            : 'Nie założono',
      }
  }
}

function NewArticleTile({ proposal }: { proposal: ArticleProposal }) {
  const t = useTheme()
  const { storeId, canEdit, refresh } = useProposals()
  const [open, setOpen] = useState(false)
  const { order } = proposal
  const ean = order?.ean ?? proposal.ean
  return (
    <Card>
      <View style={{ gap: 2 }}>
        <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>
          {[order?.name ?? [proposal.name, proposal.size].filter(Boolean).join(' '), order?.brand ?? proposal.brand]
            .filter(Boolean)
            .join(' - ')}
        </Text>
        <Muted>{ean ?? 'Na wagę, kod nada program'}</Muted>
      </View>
      {order ? (
        <NewArticleState article={order} />
      ) : canEdit ? (
        <>
          <Button title="Załóż kartotekę" onPress={() => setOpen(true)} />
          <NewArticleSheet
            storeId={storeId}
            proposal={proposal}
            visible={open}
            onClose={() => setOpen(false)}
            onCreated={refresh}
          />
        </>
      ) : (
        <Muted>{NO_EDIT}</Muted>
      )}
    </Card>
  )
}

function NewArticleState({ article }: { article: NewArticle }) {
  const { storeId, canEdit, run } = useProposals()
  const { tone, label } = newArticleStatus(article)
  const { status } = article
  const id = (name: string) => `${name}:${article.id}`
  const stopped = status === 'FAILED' || status === 'LOAD_BY_HAND'
  return (
    <>
      <Status tone={tone} working={newArticleWorking(article)}>
        {label}
      </Status>
      {status === 'FAILED' && article.error ? <Failure>{article.error}</Failure> : null}
      {status === 'LOAD_BY_HAND' ? (
        <Muted style={{ lineHeight: 18 }}>
          Dane nowego artykułu są na komputerze sklepu, ale trzeba je wczytać w Mercalys ręcznie.
        </Muted>
      ) : null}
      {canEdit && (stopped || status === 'LOADING') ? (
        <View style={styles.actions}>
          {status === 'FAILED' ? (
            <Action
              id={id('ponow')}
              title="Ponów"
              strong
              onPress={() => run(id('ponow'), () => proposalApi.newArticleStep(storeId, article.id, 'retry'))}
            />
          ) : null}
          {stopped ? (
            <Action
              id={id('recznie')}
              title="Zrobione ręcznie"
              onPress={() => run(id('recznie'), () => proposalApi.newArticleStep(storeId, article.id, 'confirm'))}
            />
          ) : null}
          <Action
            id={id('anuluj')}
            title="Anuluj"
            onPress={() =>
              run(id('anuluj'), () => proposalApi.cancelNewArticle(storeId, article.id), {
                label: 'Anulowano zakładanie kartoteki',
                action: () => proposalApi.newArticleStep(storeId, article.id, 'restore'),
              })
            }
          />
        </View>
      ) : null}
    </>
  )
}

const styles = StyleSheet.create({
  status: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  action: {
    minHeight: 44,
    minWidth: 76,
    borderRadius: 12,
    paddingHorizontal: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  codeLine: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 6 },
  separated: { borderTopWidth: StyleSheet.hairlineWidth, paddingTop: 12 },
  choice: { flexDirection: 'row', alignItems: 'center', gap: 10, borderRadius: 12, padding: 12 },
  plu: {
    flexDirection: 'row',
    alignItems: 'baseline',
    justifyContent: 'space-between',
    borderRadius: 12,
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 14,
    paddingVertical: 10,
  },
  pluCode: { fontSize: 28, fontWeight: '800', fontVariant: ['tabular-nums'] },
})
