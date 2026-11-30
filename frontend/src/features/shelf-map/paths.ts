/** Mapa sklepu i daty ważności: grupa w menu i strony modułu. */
export const shelfMapPaths = {
  group: '/mapa-i-daty-waznosci',
  map: '/mapa-sklepu',
  expiry: '/mapa-sklepu/daty-waznosci',
  rounds: '/mapa-sklepu/obchody',
}

/** Mapa z zaznaczoną półką (np. z listy dat ważności). */
export function shelfOnMap(shelfId: string) {
  return `${shelfMapPaths.map}?polka=${shelfId}`
}
