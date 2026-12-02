import { toast } from 'sonner'

const SECONDS = 3

/** Tyle ms ma pracownik na „Cofnij” po „Zapisz”, zanim pliki trafią na dysk. */
const SAVE_UNDO_MS = 2000

/**
 * Zapis z chwilą na cofnięcie: od razu toast „Zapisane” z „Cofnij”, a pliki zapisują się dopiero po 2 s (folder sklepu
 * wczytuje je od razu, więc potem jest już za późno). `true` = nikt nie cofnął, można zapisywać. Zgodę na folder trzeba
 * wziąć przed tym oknem, póki trwa kliknięcie.
 */
export function confirmSave(): Promise<boolean> {
  return new Promise((resolve) => {
    const id = `save-undo:${crypto.randomUUID?.() ?? Math.random()}`
    const finish = (confirmed: boolean) => {
      window.clearTimeout(timer)
      toast.dismiss(id)
      if (!confirmed) toast.message('Cofnięto zapis: pliki nie zostały zapisane')
      resolve(confirmed)
    }
    const timer = window.setTimeout(() => finish(true), SAVE_UNDO_MS)
    toast.success('Zapisane', {
      id,
      description: 'Pliki trafią do folderów za 2 s.',
      duration: Infinity,
      dismissible: false,
      action: { label: 'Cofnij', onClick: () => finish(false) },
    })
  })
}

/**
 * Chwila na rozmyślenie się przed zapisem pliku z artykułami: plik w folderze sklepu od razu wczytuje makro, więc potem
 * jest już za późno. Pokazuje odliczanie z „Anuluj”; `true` = nikt nie anulował, można zapisywać.
 */
export function confirmArticleSave(count: number): Promise<boolean> {
  return new Promise((resolve) => {
    const id = `article-save:${crypto.randomUUID?.() ?? Math.random()}`
    let left = SECONDS
    const finish = (confirmed: boolean) => {
      window.clearInterval(timer)
      toast.dismiss(id)
      if (!confirmed) toast.message('Anulowano: artykuły nie zostały zapisane')
      resolve(confirmed)
    }
    const show = () =>
      toast.warning(`Artykuły (${count}) zapiszą się za ${left} s`, {
        id,
        description: 'Po zapisie komputer sklepu od razu wczyta je do programu.',
        duration: Infinity,
        dismissible: false,
        action: { label: 'Anuluj', onClick: () => finish(false) },
      })
    const timer = window.setInterval(() => {
      left -= 1
      if (left <= 0) finish(true)
      else show()
    }, 1000)
    show()
  })
}
