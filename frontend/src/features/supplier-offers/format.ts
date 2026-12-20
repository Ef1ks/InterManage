/** "1 pozycja", "3 pozycje", "5 pozycji". */
export function positionsWord(count: number) {
  if (count === 1) return 'pozycja'
  const lastTwo = count % 100
  const last = count % 10
  return last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? 'pozycje' : 'pozycji'
}

export const offerDate = new Intl.DateTimeFormat('pl-PL', {
  day: 'numeric',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
})
