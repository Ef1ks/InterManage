import { useMutation, useQuery } from '@tanstack/react-query'

import { api } from '@/lib/api'
import type {
  DataEntryCatalogArticle,
  Recipe,
  RecipeArticle,
  RecipeImportResult,
  RecipeIngredient,
  RecipeLinkResult,
  RecipeProduct,
  RecipeSummary,
  RecipeUnit,
} from '@/lib/types'
import { useDebouncedValue } from '@/lib/use-debounced-value'

/** Receptury wędlin rzeźni (uprawnienie rzeźni). */
export const recipesPath = '/receptury-garmazu'

export const recipePaths = {
  list: recipesPath,
  ingredients: `${recipesPath}/skladniki`,
  create: `${recipesPath}/nowy`,
  recipe: (id: string) => `${recipesPath}/${id}`,
}

const key = (storeId: string) => ['stores', storeId, 'deli-recipes'] as const
const path = (storeId: string) => `/stores/${storeId}/deli-recipes`

export type RecipeForm = {
  name: string
  batchYield: number | null
  chamberTemperature: number | null
  coreTemperature: number | null
  mercalysFactor: number | null
  trialDays: number | null
  onForm: boolean
  items: { name: string; quantity: number; unit: RecipeUnit }[]
  /** Cena jak w kalkulatorze cen: VAT, marża docelowa (pusta = standardowa), własna cena 1 kg i koszt pracy. */
  vatRate: number
  targetMarkup: number | null
  manualPrice: number | null
  laborMinutes: number | null
  laborRate: number | null
}

export function useRecipes(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'list'],
    queryFn: () => api<RecipeSummary[]>(path(storeId)),
  })
}

export function useRecipe(storeId: string, id: string | undefined) {
  return useQuery({
    queryKey: [...key(storeId), 'recipe', id],
    queryFn: () => api<Recipe>(`${path(storeId)}/${id}`),
    enabled: id !== undefined,
  })
}

export function useRecipeIngredients(storeId: string) {
  return useQuery({
    queryKey: [...key(storeId), 'ingredients'],
    queryFn: () => api<RecipeIngredient[]>(`${path(storeId)}/ingredients`),
  })
}

export function useRecipeMutations(storeId: string) {
  const p = path(storeId)
  return {
    save: useMutation({
      mutationFn: ({ id, form }: { id?: string; form: RecipeForm }) =>
        api<Recipe>(id ? `${p}/${id}` : p, { method: id ? 'PUT' : 'POST', json: form }),
    }),
    remove: useMutation({
      mutationFn: (id: string) => api(`${p}/${id}`, { method: 'DELETE' }),
    }),
    restore: useMutation({
      mutationFn: (id: string) => api<Recipe>(`${p}/${id}/restore`, { method: 'POST' }),
    }),
    importFile: useMutation({
      mutationFn: (file: File) => {
        const form = new FormData()
        form.append('file', file)
        return api<RecipeImportResult>(`${p}/import`, { method: 'POST', formData: form })
      },
    }),
    /** Wyroby na formularzu karty HACCP: cała lista, pozostałe schodzą z formularza. */
    setOnForm: useMutation({
      mutationFn: (ids: string[]) => api<RecipeSummary[]>(`${p}/form`, { method: 'PUT', json: { ids } }),
    }),
    undoImport: useMutation({
      mutationFn: (ids: string[]) => api(`${p}/import/undo`, { method: 'POST', json: { ids } }),
    }),
  }
}

/** Przypięcie nazwy wyrobu albo składnika do artykułu: działa w każdym wyrobie z tą nazwą. */
export function useRecipeLinks(storeId: string) {
  const p = `${path(storeId)}/links`
  return {
    link: useMutation({
      mutationFn: (request: { name: string; itm8: string }) =>
        api<RecipeLinkResult>(p, { method: 'PUT', json: request }),
    }),
    unlink: useMutation({
      mutationFn: (linkId: string) => api(`${p}/${linkId}`, { method: 'DELETE' }),
    }),
    restore: useMutation({
      mutationFn: (linkId: string) => api<RecipeArticle>(`${p}/${linkId}/restore`, { method: 'POST' }),
    }),
  }
}

export function useRecipeLinkSuggestions(storeId: string, text: string) {
  return useQuery({
    queryKey: [...key(storeId), 'link-suggestions', text],
    queryFn: () => api<DataEntryCatalogArticle[]>(`${path(storeId)}/link-suggestions?text=${encodeURIComponent(text)}`),
    enabled: text.trim() !== '',
    staleTime: 60_000,
  })
}

const MIN_SEARCH_LENGTH = 3

export function useRecipeProductSearch(storeId: string, query: string) {
  const debounced = useDebouncedValue(query.trim(), 250)
  const longEnough = debounced.replace(/\s+/g, '').length >= MIN_SEARCH_LENGTH
  return {
    longEnough,
    ...useQuery({
      queryKey: [...key(storeId), 'products', debounced],
      queryFn: () => api<RecipeProduct[]>(`${path(storeId)}/products?query=${encodeURIComponent(debounced)}`),
      enabled: longEnough,
      staleTime: 60_000,
      placeholderData: (previous) => previous,
    }),
  }
}
