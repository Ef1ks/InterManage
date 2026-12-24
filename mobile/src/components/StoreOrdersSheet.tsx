import { useState, type ReactElement, type ReactNode } from 'react'
import { FlatList, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'

import { CodeLinkCard, NewArticleCard } from '@/components/assistant-proposals'
import { FullSheet } from '@/components/FullSheet'
import { Segmented } from '@/components/report-parts'
import { Button, ErrorText, Loading, Muted } from '@/components/ui'
import { ApiError } from '@/lib/api'
import { useCodeLinks, useNewArticles } from '@/lib/assistant'

type Tab = 'codes' | 'articles'

/** Zlecenia całego sklepu, nie tylko z tej rozmowy: kody do dopięcia i zakładane kartoteki. */
export function StoreOrdersSheet({
  storeId,
  visible,
  onClose,
  footer,
}: {
  storeId: string
  visible: boolean
  onClose: () => void
  /** Pasek „Przywróć”: ten z ekranu rozmowy jest pod oknem. */
  footer: ReactNode
}) {
  return (
    <FullSheet visible={visible} title="Zlecenia sklepu" onClose={onClose}>
      {visible ? <Orders storeId={storeId} /> : null}
      {footer}
    </FullSheet>
  )
}

function Orders({ storeId }: { storeId: string }) {
  const links = useCodeLinks(storeId, true)
  const articles = useNewArticles(storeId, true)
  const [tab, setTab] = useState<Tab>('codes')
  const waitingCodes = links.data?.filter(({ status }) => status === 'WAITING').length ?? 0
  const stopped = articles.data?.filter(({ status }) => status === 'FAILED' || status === 'LOAD_BY_HAND').length ?? 0
  const count = (value: number) => (value > 0 ? ` (${value})` : '')
  return (
    <View style={{ flex: 1 }}>
      <View style={{ paddingHorizontal: 20, paddingVertical: 12 }}>
        <Segmented
          options={[
            { value: 'codes', label: `Kody do dopięcia${count(waitingCodes)}` },
            { value: 'articles', label: `Nowe kartoteki${count(stopped)}` },
          ]}
          value={tab}
          onChange={setTab}
        />
      </View>
      {tab === 'codes' ? (
        <OrderList
          query={links}
          renderItem={(link) => <CodeLinkCard link={link} />}
          empty="Nie ma kodów do dopięcia. Wyślij asystentowi zdjęcie towaru, który się nie czyta."
        />
      ) : (
        <OrderList
          query={articles}
          renderItem={(article) => <NewArticleCard article={article} listed />}
          empty="Nie ma jeszcze nowych kartotek. Wyślij asystentowi zdjęcie towaru, którego sklep nie ma."
        />
      )}
    </View>
  )
}

function OrderList<T extends { id: string }>({
  query: { data, isError, error, isRefetching, refetch },
  renderItem,
  empty,
}: {
  query: {
    data: T[] | undefined
    isError: boolean
    error: Error | null
    isRefetching: boolean
    refetch: () => Promise<unknown>
  }
  renderItem: (item: T) => ReactElement
  empty: string
}) {
  const insets = useSafeAreaInsets()
  if (!data) {
    return isError ? (
      <View style={{ padding: 20, gap: 12 }}>
        <ErrorText>{error instanceof ApiError ? error.message : 'Nie udało się wczytać listy.'}</ErrorText>
        <Button title="Spróbuj ponownie" variant="secondary" onPress={() => void refetch()} />
      </View>
    ) : (
      <Loading />
    )
  }
  return (
    <FlatList
      data={data}
      keyExtractor={(item) => item.id}
      renderItem={({ item }) => renderItem(item)}
      initialNumToRender={6}
      refreshing={isRefetching}
      onRefresh={() => void refetch()}
      ItemSeparatorComponent={Gap}
      ListEmptyComponent={<Muted style={{ fontSize: 15, lineHeight: 21 }}>{empty}</Muted>}
      contentContainerStyle={{ paddingHorizontal: 20, paddingBottom: insets.bottom + 24 }}
    />
  )
}

const Gap = () => <View style={{ height: 12 }} />
