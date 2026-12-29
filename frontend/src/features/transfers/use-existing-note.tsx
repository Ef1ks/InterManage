import { useState } from 'react'

import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { Button } from '@/components/ui/button'
import { formatDocumentDate } from '@/features/documents/format'
import { ApiError } from '@/lib/api'

type ExistingDocument = { id: string; number: string; date: string }

/** `documentId`: to ta sama MM, więc bez makra; `separate`: mimo takiego samego towaru to nowa. */
export type ExistingDecision = { documentId?: string; separate?: boolean }

type Question = { found: ExistingDocument[]; answer: (decision: ExistingDecision | null) => void }

/**
 * Tworzenie MM z pytaniem, gdy w Mercalys jest już dokument z tym samym towarem: bez niego makro wprowadziłoby towar
 * drugi raz. `dialog` trzeba wyrenderować obok przycisku, który wysyła MM.
 */
export function useExistingNote() {
  const [question, setQuestion] = useState<Question | null>(null)

  const send = async <T,>(request: (decision: ExistingDecision) => Promise<T>): Promise<T> => {
    try {
      return await request({})
    } catch (error) {
      const found = error instanceof ApiError ? (error.problem.existing as ExistingDocument[] | undefined) : undefined
      if (!found?.length) throw error
      const decision = await new Promise<ExistingDecision | null>((answer) => setQuestion({ found, answer }))
      setQuestion(null)
      if (!decision) throw new ApiError(409, 'MM jeszcze nie powstała: sprawdź w Mercalys, czy to ta sama.')
      return request(decision)
    }
  }

  const dialog = (
    <AlertDialog open={question !== null} onOpenChange={(open) => !open && question?.answer(null)}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>Ta MM wygląda na już wprowadzoną</AlertDialogTitle>
          <AlertDialogDescription>
            W Mercalys jest dokument z tym samym towarem i tymi samymi ilościami. Jeśli to ta sama MM, komputer sklepu
            nie wprowadzi jej drugi raz.
          </AlertDialogDescription>
        </AlertDialogHeader>
        <div className="grid gap-2">
          {question?.found.map(({ id, number, date }) => (
            <Button
              key={id}
              size="lg"
              className="h-auto min-h-10 py-2 whitespace-normal tabular-nums"
              onClick={() => question.answer({ documentId: id })}
            >
              To ta sama: {number} z {formatDocumentDate(date)}
            </Button>
          ))}
          <Button variant="outline" size="lg" onClick={() => question?.answer({ separate: true })}>
            To nowa MM, wprowadź ją
          </Button>
        </div>
        <AlertDialogFooter>
          <AlertDialogCancel>Anuluj</AlertDialogCancel>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
  return { send, dialog }
}
