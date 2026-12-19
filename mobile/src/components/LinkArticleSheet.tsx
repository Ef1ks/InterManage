import { useMutation, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { FullSheet } from '@/components/FullSheet'
import { Button, Card, ErrorText, Field, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { proposalApi, type CodeLink, type LinkArticleDraft } from '@/lib/assistant'
import { marginPercent, money, percent } from '@/lib/format'
import { parsePrice, priceText } from '@/lib/meat'
import { useTheme } from '@/lib/theme'

/**
 * Karty artykułu w Mercalys nie było: osoba podaje ceny, komputer sklepu zakłada artykuł i dopina kod jeszcze raz.
 */
export function LinkArticleSheet({
  storeId,
  link,
  visible,
  onClose,
  onCreated,
}: {
  storeId: string
  link: CodeLink
  visible: boolean
  onClose: () => void
  onCreated: () => void
}) {
  const draft = useQuery({
    queryKey: ['stores', storeId, 'product-code-links', link.id, 'article'],
    queryFn: () => proposalApi.linkArticleDraft(storeId, link.id),
    enabled: visible,
  })
  return (
    <FullSheet visible={visible} title="Załóż artykuł w Mercalys" onClose={onClose}>
      {draft.data ? (
        <ArticleForm
          storeId={storeId}
          link={link}
          draft={draft.data}
          onCreated={() => {
            onClose()
            onCreated()
          }}
        />
      ) : draft.isError ? (
        <View style={{ padding: 20, gap: 12 }}>
          <ErrorText>
            {draft.error instanceof ApiError ? draft.error.message : 'Nie udało się wczytać danych artykułu.'}
          </ErrorText>
          <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void draft.refetch()} />
        </View>
      ) : (
        <Loading />
      )}
    </FullSheet>
  )
}

function ArticleForm({
  storeId,
  link,
  draft,
  onCreated,
}: {
  storeId: string
  link: CodeLink
  draft: LinkArticleDraft
  onCreated: () => void
}) {
  const t = useTheme()
  const insets = useSafeAreaInsets()
  const [purchase, setPurchase] = useState('')
  const [sale, setSale] = useState('')
  const create = useMutation({
    mutationFn: (prices: { purchasePrice: number; salePrice: number }) =>
      proposalApi.createLinkArticle(storeId, link.id, prices),
    onSuccess: onCreated,
  })
  const purchasePrice = parsePrice(purchase)
  const salePrice = parsePrice(sale)
  const margin = marginPercent(salePrice, purchasePrice, draft.vatPercent)
  const last = {
    itm8: draft.itm8,
    name: 'Ostatnio w kartotece',
    purchasePrice: draft.lastPurchasePrice,
    salePrice: draft.lastSalePrice,
  }
  const sources = [last, ...draft.siblings].filter((item) => item.purchasePrice !== null || item.salePrice !== null)

  return (
    <ScrollView
      contentContainerStyle={{ padding: 20, gap: 16, paddingBottom: insets.bottom + 24 }}
      keyboardShouldPersistTaps="handled"
    >
      <View style={{ gap: 2 }}>
        <Text style={{ color: t.text, fontSize: 16, fontWeight: '700' }}>
          {[draft.name, draft.brand].filter(Boolean).join(' - ')}
        </Text>
        <Muted>
          EAN {draft.ean} · ITM8 {draft.itm8}
          {draft.vatPercent !== null ? ` · VAT ${draft.vatPercent}%` : ''}
        </Muted>
      </View>
      {draft.supplierCode ? (
        <Muted style={{ lineHeight: 18 }}>
          Artykuł trafi na dostawcę {draft.supplierCode} ({draft.supplierName}), a potem komputer sklepu dopnie kod{' '}
          {link.ean}.
        </Muted>
      ) : (
        <ErrorText>Na liście dostawców sklepu nie ma dostawcy 538. Wgraj listę dostawców w przeglądarce.</ErrorText>
      )}
      <Field
        label="Cena zakupu netto za sztukę"
        value={purchase}
        onChangeText={setPurchase}
        keyboardType="decimal-pad"
      />
      <Field
        label={margin === null ? 'Cena sprzedaży brutto' : `Cena sprzedaży brutto · marża ${percent(margin)}`}
        value={sale}
        onChangeText={setSale}
        keyboardType="decimal-pad"
      />
      {create.isError ? (
        <ErrorText>
          {create.error instanceof ApiError ? create.error.message : 'Nie udało się założyć artykułu.'}
        </ErrorText>
      ) : null}
      <Button
        title="Załóż artykuł"
        loading={create.isPending}
        disabled={!draft.supplierCode || purchasePrice === null || salePrice === null}
        onPress={() =>
          purchasePrice !== null && salePrice !== null ? create.mutate({ purchasePrice, salePrice }) : undefined
        }
      />
      {sources.length > 0 ? (
        <Card>
          <Text style={{ color: t.text, fontSize: 15, fontWeight: '700' }}>Ceny do wstawienia</Text>
          {sources.map((item, index) => (
            <Pressable
              key={`${index}-${item.itm8}`}
              onPress={() => {
                if (item.purchasePrice !== null) setPurchase(priceText(item.purchasePrice))
                if (item.salePrice !== null) setSale(priceText(item.salePrice))
              }}
              accessibilityRole="button"
              accessibilityHint="Wstawia te ceny"
              style={({ pressed }) => [styles.source, { borderColor: t.border, opacity: pressed ? 0.6 : 1 }]}
            >
              <Text style={{ color: t.text, fontSize: 14, fontWeight: '600' }}>{item.name}</Text>
              <Muted>
                zakup {money(item.purchasePrice)} · sprzedaż {money(item.salePrice)}
              </Muted>
            </Pressable>
          ))}
        </Card>
      ) : null}
    </ScrollView>
  )
}

const styles = StyleSheet.create({
  source: { borderTopWidth: StyleSheet.hairlineWidth, paddingVertical: 10, gap: 2, minHeight: 44 },
})
