import { router } from 'expo-router'
import { useState, type ReactNode } from 'react'
import { Pressable, StyleSheet, Text, View } from 'react-native'

import { ChevronDownIcon } from '@/components/icons'
import { Badge, Button, Card, Muted } from '@/components/ui'
import type { AssistantArticle, AssistantMessage } from '@/lib/assistant'
import { useChatColors } from '@/lib/chat-themes'
import { date, money, percent, quantity } from '@/lib/format'
import { useTheme } from '@/lib/theme'

/** Odpowiedź modelu: akapity, listy „- ” i **pogrubienie**; nic więcej z odpowiedzi nie jest interpretowane. */
export function AnswerText({ text }: { text: string }) {
  const t = useTheme()
  const lines = text.split('\n').filter((line) => line.trim())
  return (
    <View style={{ gap: 8 }}>
      {lines.map((line, index) => {
        const item = /^\s*[-*•]\s+(.*)$/.exec(line)
        const content = (
          <Text selectable style={[styles.text, { color: t.text }, item ? { flex: 1 } : null]}>
            {inline(item ? item[1] : line)}
          </Text>
        )
        if (!item) return <View key={index}>{content}</View>
        return (
          <View key={index} style={{ flexDirection: 'row', gap: 8, paddingLeft: 4 }}>
            <Text style={[styles.text, { color: t.mutedText }]}>•</Text>
            {content}
          </View>
        )
      })}
    </View>
  )
}

const inline = (text: string): ReactNode[] =>
  text.split(/(\*\*[^*]+\*\*)/g).map((part, index) =>
    part.length > 4 && part.startsWith('**') && part.endsWith('**') ? (
      <Text key={index} style={{ fontWeight: '700' }}>
        {part.slice(2, -2)}
      </Text>
    ) : (
      part
    ),
  )

const period = (from: string, to: string) => (from === to ? date(from) : `${date(from)} – ${date(to)}`)

/** Najważniejsze dane artykułu z chwili odpowiedzi; karta z innego sklepu nie otwiera statystyk. */
export function ArticleFacts({ article, canOpen }: { article: AssistantArticle; canOpen: boolean }) {
  const t = useTheme()
  const { leafletPromotion: leaflet, tillPromotion: till } = article
  const suppliers = article.suppliers ?? []
  const losses = article.losses ?? []
  const facts: [string, string][] = []
  if (article.pluCode) facts.push(['Kod PLU', article.pluCode])
  if (article.stock != null) facts.push(['Stan', quantity(article.stock)])
  if (article.promoPrice != null) facts.push(['Cena w promocji', money(article.promoPrice)])
  if (article.salePrice != null) {
    facts.push([article.promoPrice != null ? 'Cena zwykła' : 'Cena sprzedaży', money(article.salePrice)])
  }
  if (article.purchasePrice != null) facts.push(['Zakup netto', money(article.purchasePrice)])
  if (article.marginPercent != null) facts.push(['Marża z cen', percent(article.marginPercent)])
  if (article.rotation != null) facts.push(['Rotacja', quantity(article.rotation)])
  if (article.caseSize != null) facts.push(['Karton', quantity(article.caseSize)])
  if (article.vatPercent != null) facts.push(['VAT', `${article.vatPercent}%`])

  return (
    <Card>
      <View style={{ gap: 4 }}>
        <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>
          {[article.name ?? article.itm8, article.brand].filter(Boolean).join(' - ')}
        </Text>
        <Muted>
          {[
            `ITM8 ${article.itm8}`,
            article.ean && `EAN ${article.ean}`,
            article.scaleCode && article.scaleCode !== article.ean && `kod wagi ${article.scaleCode}`,
          ]
            .filter(Boolean)
            .join(' · ')}
        </Muted>
        {article.active === false ? <Badge>nieaktywny</Badge> : null}
        {article.store ? (
          <Badge tone="info">
            Dane ze sklepu {article.store.number} {article.store.name}
          </Badge>
        ) : null}
      </View>
      {facts.length > 0 ? (
        <View style={styles.facts}>
          {facts.map(([label, value]) => (
            <View key={label} style={styles.fact}>
              <Muted>{label}</Muted>
              <Text style={[styles.value, { color: t.text }]}>{value}</Text>
            </View>
          ))}
        </View>
      ) : null}
      {suppliers.length > 0 ? (
        <Detail label={suppliers.length === 1 ? 'Ostatni dostawca' : 'Ostatni dostawcy'}>
          {suppliers.map((supplier) => `${supplier.name}, ${date(supplier.lastDelivery)}`)}
        </Detail>
      ) : null}
      {losses.length > 0 ? (
        <Detail label="Straty (% sprzedaży brutto)">
          {losses.map((loss) =>
            [loss.percent != null && percent(loss.percent), money(loss.value), period(loss.from, loss.to)]
              .filter(Boolean)
              .join(' · '),
          )}
        </Detail>
      ) : null}
      {leaflet ? (
        <Detail label="Ostatnia gazetka">
          {[
            [period(leaflet.from, leaflet.to), leaflet.number && `MEA ${leaflet.number}`, leaflet.title]
              .filter(Boolean)
              .join(' · '),
          ]}
        </Detail>
      ) : null}
      {till ? (
        <Detail label="Ostatnia promocja z kasy">
          {[
            [
              money(till.price),
              till.regularPrice != null && till.regularPrice !== till.price && `zwykła ${money(till.regularPrice)}`,
              period(till.from, till.to),
            ]
              .filter(Boolean)
              .join(' · '),
          ]}
        </Detail>
      ) : null}
      {article.nomenclature ? <Muted>{article.nomenclature}</Muted> : null}
      {canOpen && !article.store ? (
        <Button
          title="Otwórz kartę artykułu"
          variant="secondary"
          onPress={() => router.push({ pathname: '/article/[itm8]', params: { itm8: article.itm8 } })}
        />
      ) : null}
    </Card>
  )
}

function Detail({ label, children }: { label: string; children: string[] }) {
  const t = useTheme()
  return (
    <View style={{ gap: 2 }}>
      <Muted>{label}</Muted>
      {children.map((line) => (
        <Text key={line} style={{ color: t.text, fontSize: 14, lineHeight: 19 }}>
          {line}
        </Text>
      ))}
    </View>
  )
}

/** „Sprawdzone dane”: z czego model ułożył odpowiedź, zwinięte. */
export function CheckedData({ calls }: { calls: AssistantMessage['toolCalls'] }) {
  const t = useTheme()
  const c = useChatColors()
  const [open, setOpen] = useState(false)
  if (calls.length === 0) return null
  return (
    <View style={[styles.checked, { backgroundColor: c.in }]}>
      <Pressable
        onPress={() => setOpen((current) => !current)}
        accessibilityRole="button"
        accessibilityState={{ expanded: open }}
        hitSlop={8}
        style={{ flexDirection: 'row', alignItems: 'center', gap: 4, paddingVertical: 4 }}
      >
        <Muted>Sprawdzone dane ({calls.length})</Muted>
        <View style={open ? { transform: [{ rotate: '180deg' }] } : undefined}>
          <ChevronDownIcon color={t.mutedText} size={14} />
        </View>
      </Pressable>
      {open ? calls.map((call, index) => <Muted key={index}>• {call.summary}</Muted>) : null}
    </View>
  )
}

const styles = StyleSheet.create({
  checked: { alignSelf: 'flex-start', gap: 4, borderRadius: 10, paddingHorizontal: 10, paddingVertical: 2 },
  text: { fontSize: 15, lineHeight: 22 },
  facts: { flexDirection: 'row', flexWrap: 'wrap', rowGap: 10 },
  fact: { width: '50%', gap: 1, paddingRight: 8 },
  value: { fontSize: 15, fontWeight: '600', fontVariant: ['tabular-nums'] },
})
