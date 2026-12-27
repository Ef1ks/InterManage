import { useState } from 'react'
import { Pressable, StyleSheet, Text, View } from 'react-native'

import {
  Action,
  Actions,
  ArticleName,
  Failure,
  NO_EDIT,
  QuestionCard,
  Rows,
  Status,
  Title,
  useProposals,
  waitingLabel,
} from '@/components/assistant-parts'
import { CheckIcon } from '@/components/icons'
import { LinkArticleSheet } from '@/components/LinkArticleSheet'
import { NewArticleSheet } from '@/components/NewArticleSheet'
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
  type PluCardField,
  type PluCode,
  type PluProposal,
} from '@/lib/assistant'
import { taskApi } from '@/lib/assistant-tasks'
import { quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

// ---------------------------------------------------------------- Kody do dopięcia

type CodeGroup = { ean: string; proposals: CodeProposal[]; link: CodeLink | null }

/** Propozycje tego samego kodu razem: osoba wybiera z nich jeden artykuł. */
function byCode(proposals: CodeProposal[]): CodeGroup[] {
  const byEan = new Map<string, CodeProposal[]>()
  for (const proposal of proposals) {
    const key = proposal.removal ? `${proposal.ean} ${proposal.itm8}` : proposal.ean
    byEan.set(key, [...(byEan.get(key) ?? []), proposal])
  }
  return [...byEan.values()].map((group) => ({
    ean: group[0].ean,
    proposals: group,
    link: group.find((proposal) => proposal.link)?.link ?? null,
  }))
}

/** Zatwierdzone kody ze stanem makra; kilka nieudanych da się ponowić naraz. */
export function CodeTiles({ proposals }: { proposals: CodeProposal[] }) {
  const { storeId, canEdit, busy, run } = useProposals()
  const groups = byCode(proposals)
  const failed = groups.flatMap(({ link }) => (link?.status === 'FAILED' ? [link.id] : []))
  const retryKey = `kody-ponow:${failed[0] ?? ''}`
  return (
    <>
      {groups.map((group) => (group.link ? <LinkedCode key={group.link.id} group={group} link={group.link} /> : null))}
      {canEdit && failed.length > 1 ? (
        <Button
          title={`Ponów wszystkie (${failed.length})`}
          loading={busy === retryKey}
          disabled={busy !== null && busy !== retryKey}
          onPress={() => run(retryKey, () => proposalApi.retryLinks(storeId, failed))}
        />
      ) : null}
    </>
  )
}

/** Wzór kodu wagi producenta (zera w miejscu wagi): kasa czyta po nim każdą paczkę. Kody 20 i 24 nadaje sklep. */
const producerWeightCode = (ean: string) => /^2[1-35-9]\d{5}0{6}$/.test(ean)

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
      {producerWeightCode(ean) ? <Badge tone="info">kod wagi producenta</Badge> : null}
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

/** „Dopiąć kod?”: wszystkie kody odpowiedzi razem, przy kilku propozycjach kodu wybór artykułu. */
export function CodeQuestion({ messageId, proposals }: { messageId: string; proposals: CodeProposal[] }) {
  const t = useTheme()
  const { storeId, canEdit, run } = useProposals()
  const groups = byCode(proposals)
  const [chosen, setChosen] = useState<Record<string, string>>({})
  const pick = (group: CodeGroup) =>
    group.proposals.find((proposal) => proposal.itm8 === chosen[group.ean]) ?? group.proposals[0]
  const noDeposit = (group: CodeGroup) => group.proposals.some((proposal) => proposal.noDeposit)
  const many = groups.length > 1
  const choice = groups.some((group) => group.proposals.length > 1)
  const promo = groups.every((group) => group.proposals.every((proposal) => proposal.priceFactor != null))
  const key = `kody:${groups[0].ean}`

  return (
    <QuestionCard
      messageId={messageId}
      kind="CODES"
      title={
        promo
          ? many
            ? `Dodać kody promocyjne (${groups.length})?`
            : 'Dodać kod promocyjny?'
          : choice
            ? many
              ? 'Do których artykułów dopiąć kody?'
              : 'Do którego artykułu dopiąć kod?'
            : many
              ? `Dopiąć kody (${groups.length})?`
              : 'Dopiąć kod?'
      }
      confirm={
        canEdit
          ? {
              id: key,
              title: promo
                ? many
                  ? 'Tak, dodaj wszystkie'
                  : 'Tak, dodaj'
                : many
                  ? 'Tak, dopnij wszystkie'
                  : 'Tak, dopnij',
              onPress: () =>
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
                ),
            }
          : null
      }
      note={
        canEdit
          ? `Komputer sklepu dopisze ${many ? 'kody' : 'kod'} w Mercalys, wydrukuje oczekujące etykiety i wyśle ceny na kasy.`
          : NO_EDIT
      }
    >
      <Rows>
        {groups.map((group) => (
          <View key={group.ean} style={styles.group}>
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
                    style={[
                      styles.choice,
                      { borderColor: selected ? t.text : t.border, borderWidth: selected ? 2 : 1 },
                    ]}
                  >
                    <View style={{ flex: 1 }}>
                      <ArticleName article={proposal} plain />
                    </View>
                    {selected ? <CheckIcon color={t.text} size={18} /> : null}
                  </Pressable>
                )
              })
            ) : (
              <ArticleName article={group.proposals[0]} />
            )}
            {pick(group).movedFrom ? (
              <Text style={[styles.line, { color: t.text }]}>
                Komputer sklepu usunie ten kod z artykułu {pick(group).movedFrom} i dopnie go tutaj.
              </Text>
            ) : null}
          </View>
        ))}
      </Rows>
    </QuestionCard>
  )
}

/** „Usunąć kod?”: wszystkie kody odpowiedzi razem, artykuły zostają. */
export function CodeRemovalQuestion({ messageId, proposals }: { messageId: string; proposals: CodeProposal[] }) {
  const t = useTheme()
  const { storeId, canEdit, run } = useProposals()
  const many = proposals.length > 1
  const key = `kody-usun:${proposals[0].ean}`
  return (
    <QuestionCard
      messageId={messageId}
      kind="CODES"
      title={many ? `Usunąć kody EAN (${proposals.length})?` : 'Usunąć kod EAN?'}
      confirm={
        canEdit
          ? {
              id: key,
              title: many ? 'Tak, usuń wszystkie' : 'Tak, usuń',
              onPress: () =>
                run(key, () =>
                  proposalApi.linkCodes(
                    storeId,
                    proposals.map(({ itm8, ean }) => ({
                      itm8,
                      ean,
                      noDeposit: false,
                      salePack: null,
                      priceFactor: null,
                      moved: false,
                      removal: true,
                    })),
                  ),
                ),
            }
          : null
      }
      note={
        canEdit
          ? `Komputer sklepu usunie ${many ? 'kody' : 'kod'} w Mercalys i wyśle zmiany na kasy. ${many ? 'Artykuły zostają, a usunięte kody przestaną' : 'Artykuł zostaje, a usunięty kod przestanie'} się czytać.`
          : NO_EDIT
      }
    >
      <Rows>
        {proposals.map((proposal) => (
          <View key={`${proposal.itm8}-${proposal.ean}`} style={styles.group}>
            <CodeLine
              ean={proposal.ean}
              traits={{ noDeposit: null, salePack: null, priceFactor: null, manual: null }}
            />
            <ArticleName article={proposal} />
            {proposal.newPriority ? (
              <Text style={[styles.line, { color: t.text }]}>
                To kod priorytetowy. Priorytet przejdzie na {proposal.newPriority}.
              </Text>
            ) : null}
          </View>
        ))}
      </Rows>
    </QuestionCard>
  )
}

function linkStatus(link: CodeLink): { tone: BadgeTone; label: string } {
  switch (link.status) {
    case 'DONE':
      return {
        tone: 'ok',
        label: link.removal ? 'Kod usunięty' : link.confirmed ? 'Kod jest przy artykule' : 'Kod dopięty',
      }
    case 'FAILED':
      return { tone: 'danger', label: link.removal ? 'Nie usunięto' : 'Nie dopięto' }
    case 'NO_ARTICLE':
      return link.articleQueued && !link.failure
        ? { tone: 'info', label: 'Komputer sklepu zakłada artykuł' }
        : { tone: 'danger', label: 'Artykułu nie ma w Mercalys' }
    default:
      return link.inMacro
        ? { tone: 'info', label: link.removal ? 'Komputer sklepu usuwa kod' : 'Komputer sklepu dopina kod' }
        : { tone: 'warn', label: link.removal ? 'Czeka na usunięcie' : 'Czeka na dopięcie' }
  }
}

function LinkedCode({ group, link }: { group: CodeGroup; link: CodeLink }) {
  const own = group.proposals.find((proposal) => proposal.itm8 === link.itm8)
  return (
    <Card>
      <CodeLine ean={group.ean} traits={{ ...link, manual: own?.manual ?? null }} />
      {own ? <ArticleName article={own} /> : <Muted>Kod zlecony do innego artykułu: {link.name ?? link.itm8}</Muted>}
      <LinkState link={link} />
    </Card>
  )
}

/** Kod z listy „Kody do dopięcia”: artykuł, stan i kto go zlecił. */
export function CodeLinkCard({ link }: { link: CodeLink }) {
  return (
    <Card>
      <CodeLine ean={link.ean} traits={{ ...link, manual: null }} />
      <ArticleName article={link} />
      <OrderedBy by={link.createdBy} at={link.createdAt} />
      <LinkState link={link} />
    </Card>
  )
}

function OrderedBy({ by, at, supplier }: { by?: string | null; at?: string; supplier?: string | null }) {
  const day = at ? new Date(at) : null
  const text = [supplier, by, day ? `${day.getDate()}.${day.getMonth() + 1}.${day.getFullYear()}` : null]
    .filter(Boolean)
    .join(', ')
  return text ? <Muted>{text}</Muted> : null
}

/** Stan zlecenia z powodem porażki i tym, co można z nim zrobić. */
function LinkState({ link }: { link: CodeLink }) {
  const { storeId, canEdit, run, refresh } = useProposals()
  const [articleOpen, setArticleOpen] = useState(false)
  const { tone, label } = linkStatus(link)
  const needsArticle = !link.removal && link.status === 'NO_ARTICLE' && (!link.articleQueued || link.failure !== null)
  const id = (name: string) => `${name}:${link.id}`
  return (
    <>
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
        <Actions>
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
              title={link.removal ? 'Usunięte ręcznie' : 'Dopięte ręcznie'}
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
                  label: link.removal ? 'Anulowano usunięcie kodu' : 'Anulowano dopięcie kodu',
                  action: () => proposalApi.restoreLink(storeId, link.id),
                })
              }
            />
          )}
        </Actions>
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
    </>
  )
}

// ---------------------------------------------------------------- Kody PLU

/** Zatwierdzone kody PLU ze stanem i numerem; przy kilku wspólne ponowienie i cenówki. */
export function PluTiles({ proposals }: { proposals: PluProposal[] }) {
  const { storeId, canEdit, canUse, busy, run } = useProposals()
  const requests = proposals.flatMap(({ request }) => (request ? [request] : []))
  const failed = requests.filter(({ status }) => status === 'FAILED').map(({ id }) => id)
  const done = requests.filter(({ status, textsOnly, removePlu }) => status === 'DONE' && !textsOnly && !removePlu)
  const retryKey = `plu-ponow:${failed[0] ?? ''}`
  const labelsKey = `cenowki:${done[0]?.id ?? ''}:wszystkie`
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
      {canUse && done.length > 1 ? (
        <Button
          title={`Utwórz cenówki (${done.length})`}
          variant="secondary"
          loading={busy === labelsKey}
          disabled={busy !== null && busy !== labelsKey}
          onPress={() => run(labelsKey, () => createLabels(storeId, done), { label: labelsSent(done.length) })}
        />
      ) : null}
    </>
  )
}

const createLabels = (storeId: string, requests: PluCode[]) =>
  taskApi.createPluLabels(
    storeId,
    requests.map(({ id }) => id),
  )

const labelsSent = (count: number) => `Komputer sklepu zapisuje ${count > 1 ? 'cenówki' : 'cenówkę'}`

/** „Założyć kod PLU?”: wszystkie artykuły odpowiedzi jednym „Tak”, także zmiana Karty PLU i założenie od nowa. */
export function PluQuestion({ messageId, proposals }: { messageId: string; proposals: PluProposal[] }) {
  const t = useTheme()
  const { storeId, canEdit, run } = useProposals()
  const many = proposals.length > 1
  const freeCode = proposals.some(({ scaleEan }) => !scaleEan)
  const onlyEdited = proposals.every(({ editedPlu }) => editedPlu)
  const onlyRemoved = proposals.every(({ removedPlu }) => removedPlu)
  const onlyReplaced = proposals.every(({ replacedPlu }) => replacedPlu)
  const key = `plu:${proposals[0].id}`
  return (
    <QuestionCard
      messageId={messageId}
      kind="PLU"
      title={
        onlyRemoved
          ? many
            ? `Usunąć kody PLU (${proposals.length})?`
            : `Usunąć kod PLU ${proposals[0].removedPlu}?`
          : onlyEdited
            ? many
              ? `Zmienić Karty PLU (${proposals.length})?`
              : `Zmienić Kartę PLU ${proposals[0].editedPlu}?`
            : onlyReplaced
              ? `Usunąć ${many ? `kody PLU (${proposals.length})` : 'kod PLU'} i założyć od nowa?`
              : many
                ? `Założyć kody PLU (${proposals.length})?`
                : 'Założyć kod PLU?'
      }
      confirm={
        canEdit
          ? {
              id: key,
              title: `Tak, ${onlyRemoved ? 'usuń' : onlyEdited ? 'zmień' : onlyReplaced ? 'usuń i załóż' : 'załóż'}${many && !onlyReplaced ? ' wszystkie' : ''}`,
              onPress: () => run(key, () => proposalApi.createPlu(storeId, proposals)),
            }
          : null
      }
      note={
        !canEdit
          ? NO_EDIT
          : onlyRemoved
            ? 'Komputer sklepu usunie kod PLU w Mercalys i wyśle zmiany na kasy. Artykuł i kod 24 zostają, ale waga nie wydrukuje jego etykiety, dopóki nie dostanie nowego kodu PLU.'
            : onlyEdited
              ? 'Komputer sklepu zmieni w Mercalys tylko pokazane pola Karty PLU, wydrukuje oczekujące etykiety i wyśle ceny na kasy.'
              : onlyReplaced
                ? 'Komputer sklepu odczyta skład, usunie stary kod PLU, założy nowy z tym samym składem, wydrukuje oczekujące etykiety i wyśle ceny na kasy. Numer może być inny, więc wymień cenówkę.'
                : `Komputer sklepu ${freeCode ? `dopnie ${many ? 'wolne kody' : 'wolny kod'} 24, ` : ''}założy ${many ? 'kody' : 'kod'} PLU, ustawi sprzedaż na kilogramy, wydrukuje oczekujące etykiety i wyśle ceny na kasy.`
      }
    >
      <Rows>
        {proposals.map((proposal) => (
          <View key={proposal.id} style={styles.group}>
            <ArticleName article={proposal} />
            <Muted>
              {proposal.removedPlu
                ? `PLU ${proposal.removedPlu} zostanie usunięte, bez nowego`
                : proposal.editedPlu
                  ? `Kod PLU ${proposal.editedPlu} zostaje, zmienią się tylko pola niżej`
                  : [
                      proposal.scaleEan ? `Kod wagi ${proposal.scaleEan}` : 'Wolny kod 24 wybierze program',
                      proposal.section ? `sekcja wagi ${proposal.section}` : null,
                    ]
                      .filter(Boolean)
                      .join(', ')}
            </Muted>
            {proposal.replacedPlu ? (
              <Text style={[styles.line, { color: t.danger, fontWeight: '600' }]}>
                PLU {proposal.replacedPlu} zostanie usunięte
              </Text>
            ) : null}
            <LabelTexts proposal={proposal} />
          </View>
        ))}
      </Rows>
    </QuestionCard>
  )
}

/** „Utworzyć cenówki?” po założeniu kodów PLU z jednej odpowiedzi; zapisuje je komputer sklepu. */
export function LabelsQuestion({ messageId, requests }: { messageId: string; requests: PluCode[] }) {
  const t = useTheme()
  const { storeId, canUse, run, answer } = useProposals()
  const many = requests.length > 1
  const key = `cenowki:${messageId}`
  return (
    <QuestionCard
      messageId={messageId}
      kind="LABELS"
      title={many ? `Kody PLU założone. Utworzyć cenówki (${requests.length})?` : 'Kod PLU założony. Utworzyć cenówkę?'}
      confirm={
        canUse
          ? {
              id: key,
              title: 'Tak, utwórz',
              onPress: () =>
                run(
                  key,
                  async () => {
                    await createLabels(storeId, requests)
                    // Cenówki już idą: nieudany zapis odpowiedzi nie może wyglądać jak ich błąd.
                    await answer(messageId, 'LABELS', true).catch(() => undefined)
                  },
                  { label: labelsSent(requests.length) },
                ),
            }
          : null
      }
      note={canUse ? null : 'Cenówki tworzy osoba z dostępem do Wprowadzania danych.'}
    >
      {requests.map((request) => (
        <View key={request.id} style={styles.label}>
          <Text style={[styles.line, { color: t.text, flex: 1 }]}>{request.name ?? request.itm8}</Text>
          <Text style={[styles.line, styles.numbers, { color: t.text, fontWeight: '600' }]}>
            {request.pluCode ? `PLU ${request.pluCode}` : request.scaleEan}
          </Text>
        </View>
      ))}
    </QuestionCard>
  )
}

/** Teksty, które trafią na Kartę PLU: do sprawdzenia przed zatwierdzeniem. */
function LabelTexts({ proposal }: { proposal: PluProposal }) {
  const t = useTheme()
  if (proposal.removedPlu) return null
  const cleared = (field: PluCardField) => (proposal.clear?.includes(field) ? 'zostanie wyczyszczone' : null)
  const texts: [string, string | null][] = [
    ['Skład', proposal.composition ?? cleared('COMPOSITION')],
    ['Producent', proposal.producer ?? cleared('PRODUCER')],
    ['Przechowywanie', proposal.storage ?? cleared('STORAGE')],
    ['Termin spożycia', proposal.shelfLifeDays ? `${proposal.shelfLifeDays} dni` : cleared('SHELF_LIFE')],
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

const pluMode = ({ textsOnly, removePlu }: PluCode) => (removePlu ? 'remove' : textsOnly ? 'texts' : 'create')

const PLU_TEXTS = {
  create: {
    done: 'Kod PLU założony',
    failed: 'Nie założono',
    running: 'Komputer sklepu zakłada kod PLU',
    cancelled: 'Anulowano zakładanie kodu PLU',
  },
  texts: {
    done: 'Karta PLU zmieniona',
    failed: 'Nie zmieniono',
    running: 'Komputer sklepu zmienia Kartę PLU',
    cancelled: 'Anulowano zmianę Karty PLU',
  },
  remove: {
    done: 'Kod PLU usunięty',
    failed: 'Nie usunięto',
    running: 'Komputer sklepu usuwa kod PLU',
    cancelled: 'Anulowano usunięcie kodu PLU',
  },
}

function pluStatus(request: PluCode): { tone: BadgeTone; label: string } {
  switch (request.status) {
    case 'DONE':
      return { tone: 'ok', label: PLU_TEXTS[pluMode(request)].done }
    case 'FAILED':
      return { tone: 'danger', label: PLU_TEXTS[pluMode(request)].failed }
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
        label: PLU_TEXTS[pluMode(request)].running,
      }
    default:
      return {
        tone: 'warn',
        label: waitingLabel(request.queuePosition),
      }
  }
}

function PluTile({ proposal, request }: { proposal: PluProposal; request: PluCode }) {
  const t = useTheme()
  const { storeId, canEdit, canUse, run } = useProposals()
  const { tone, label } = pluStatus(request)
  const { status } = request
  const id = (name: string) => `${name}:${request.id}`
  return (
    <Card>
      <ArticleName article={proposal} />
      <Muted>
        Kod wagi {request.scaleEan}
        {request.newScaleCode ? ' (nowy)' : ''}
      </Muted>
      <Status tone={tone} working={pluWorking(request)}>
        {label}
      </Status>
      {status === 'FAILED' && request.failure ? <Failure>{request.failure}</Failure> : null}
      {status === 'DONE' && !request.removePlu ? (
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
      {canUse && status === 'DONE' && pluMode(request) === 'create' ? (
        <Actions>
          <Action
            id={id('cenowki')}
            title="Utwórz cenówkę"
            onPress={() => run(id('cenowki'), () => createLabels(storeId, [request]), { label: labelsSent(1) })}
          />
        </Actions>
      ) : null}
      {canEdit && status !== 'DONE' && status !== 'RUNNING' ? (
        <Actions>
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
                  label: PLU_TEXTS[pluMode(request)].cancelled,
                  action: () => proposalApi.restorePlu(storeId, request.id),
                })
              }
            />
          )}
        </Actions>
      ) : null}
    </Card>
  )
}

// ---------------------------------------------------------------- Nowe kartoteki

/** Zlecone kartoteki ze stanem. */
export function NewArticleTiles({ proposals }: { proposals: ArticleProposal[] }) {
  return proposals.map(({ id, order }) => (order ? <NewArticleCard key={id} article={order} /> : null))
}

/** Towar, którego sklep nie ma: formularz kartoteki przy każdym artykule. */
export function NewArticleQuestion({ messageId, proposals }: { messageId: string; proposals: ArticleProposal[] }) {
  const { canEdit } = useProposals()
  return (
    <QuestionCard
      messageId={messageId}
      kind="ARTICLES"
      title={proposals.length > 1 ? 'Założyć nowe kartoteki?' : 'Założyć nową kartotekę?'}
      note={canEdit ? null : NO_EDIT}
    >
      <Rows>
        {proposals.map((proposal) => (
          <NewArticleDraftRow key={proposal.id} proposal={proposal} />
        ))}
      </Rows>
    </QuestionCard>
  )
}

const cardText = (article: NewArticle) =>
  [
    article.weighed ? (article.byPiece ? 'z kodem PLU na sztuki' : 'z kodem PLU') : null,
    article.depositCode != null ? `z kaucją ${article.depositCode}` : null,
  ]
    .filter(Boolean)
    .join(', ') || 'bez kaucji'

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

function NewArticleDraftRow({ proposal }: { proposal: ArticleProposal }) {
  const t = useTheme()
  const { storeId, canEdit, refresh } = useProposals()
  const [open, setOpen] = useState(false)
  return (
    <View style={styles.group}>
      <View style={{ gap: 2 }}>
        <Text style={[styles.name, { color: t.text }]}>
          {[[proposal.name, proposal.size].filter(Boolean).join(' '), proposal.brand].filter(Boolean).join(' - ')}
        </Text>
        <Muted style={styles.numbers}>{proposal.ean ?? 'Na wagę, kod nada program'}</Muted>
      </View>
      {canEdit ? (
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
      ) : null}
    </View>
  )
}

/** Zakładana kartoteka: przy odpowiedzi i na liście „Nowe kartoteki”. */
export function NewArticleCard({ article, listed }: { article: NewArticle; listed?: boolean }) {
  return (
    <Card>
      <View style={{ gap: 2 }}>
        <Title>{[article.name, article.brand].filter(Boolean).join(' - ')}</Title>
        <Muted style={styles.numbers}>
          {article.ean}, {cardText(article)}
        </Muted>
        {listed ? <OrderedBy by={article.createdBy} at={article.createdAt} supplier={article.supplier} /> : null}
      </View>
      <NewArticleState article={article} />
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
        <Actions>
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
        </Actions>
      ) : null}
    </>
  )
}

const styles = StyleSheet.create({
  numbers: { fontVariant: ['tabular-nums'] },
  group: { gap: 8 },
  line: { fontSize: 14, lineHeight: 19 },
  name: { fontSize: 15, fontWeight: '600', lineHeight: 20 },
  label: { flexDirection: 'row', alignItems: 'baseline', gap: 12 },
  codeLine: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 6 },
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
