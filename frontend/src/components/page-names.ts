import { createContext, useContext } from 'react'
import { useLocation } from 'react-router'

type PageName = {
  label?: string
  description?: string
  /** Podpis bieżącego sklepu: strony podają go pod tytułem. */
  store?: string
}

/** Własna nazwa i opis modułu pod tym adresem; `title` to nazwa wpisana na stronie. */
export type FindPageName = (pathname: string, title: string) => PageName | undefined

export const PageNamesContext = createContext<FindPageName>(() => undefined)

/** Nagłówek strony z nazwą nadaną przez właściciela, tą samą co w menu i na kafelku. */
export function usePageName(title: string) {
  const find = useContext(PageNamesContext)
  return find(useLocation().pathname, title)
}
