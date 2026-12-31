// Hook Stop: nie pozwala zakończyć odpowiedzi, gdy po ostatniej zmianie wyglądu we froncie nie było zrzutu
// ekranu z agent-browser. O tę samą zmianę upomina raz, więc nie zapętli rozmowy. Patrzy na czas zapisu
// plików, dlatego widzi też zmiany zrobione skryptem w terminalu. Przy błędzie przepuszcza.
import { execFileSync } from 'node:child_process'
import { existsSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { basename, join } from 'node:path'

const LOOK = /^frontend\/.*\.(tsx|css)$/
const TEST = /\.(test|spec)\.tsx$/

/** Niezapisane w commicie pliki wyglądu z czasem ostatniego zapisu. */
function changedFiles(cwd) {
  const git = (...args) => execFileSync('git', ['-C', cwd, ...args], { encoding: 'utf8' })
  const root = git('rev-parse', '--show-toplevel').trim()
  return git('-C', root, 'status', '--porcelain', '-z', '-uall', '--no-renames', '--', 'frontend')
    .split('\0')
    .map((line) => line.slice(3))
    .filter((path) => LOOK.test(path) && !TEST.test(path) && existsSync(join(root, path)))
    .map((path) => ({ path, savedAt: statSync(join(root, path)).mtimeMs }))
}

function* entriesOf(transcript) {
  for (const line of readFileSync(transcript, 'utf8').split('\n')) {
    if (!line.includes('"tool_use"') && !line.includes('"tool_result"')) continue
    try {
      yield JSON.parse(line)
    } catch {
      // niepełny wiersz
    }
  }
}

function startOf(transcript) {
  const stamp = readFileSync(transcript, 'utf8').match(/"timestamp":"([^"]+)"/)
  return stamp ? Date.parse(stamp[1]) : 0
}

/** Polecenia zmieniające pliki w tej sesji (także subagentów) i czas ostatniego udanego zrzutu ekranu. */
function readSession(transcript) {
  const subagents = join(transcript.replace(/\.jsonl$/, ''), 'subagents')
  const files = [transcript]
  if (existsSync(subagents)) {
    files.push(...readdirSync(subagents).filter((name) => name.endsWith('.jsonl')).map((name) => join(subagents, name)))
  }
  const touched = []
  const shots = new Set()
  let lastShot = 0
  for (const file of files) {
    for (const entry of entriesOf(file)) {
      const content = entry.message?.content
      if (!Array.isArray(content)) continue
      for (const block of content) {
        if (block.type === 'tool_use') {
          const { file_path: path, command } = block.input ?? {}
          if (/^(Edit|Write)$/.test(block.name) && path) touched.push(path)
          if (/^(Bash|PowerShell)$/.test(block.name) && command) {
            touched.push(command)
            if (/agent-browser/.test(command) && /\bscreenshot\b/.test(command)) shots.add(block.id)
          }
        } else if (block.type === 'tool_result' && shots.has(block.tool_use_id) && !block.is_error) {
          lastShot = Math.max(lastShot, Date.parse(entry.timestamp))
        }
      }
    }
  }
  return { touched, lastShot }
}

try {
  const input = JSON.parse(readFileSync(0, 'utf8'))
  const startedAt = startOf(input.transcript_path)
  const recent = changedFiles(input.cwd).filter((file) => file.savedAt > startedAt)
  if (recent.length > 0) {
    const { touched, lastShot } = readSession(input.transcript_path)
    // Pliku, którego ta sesja nie dotykała, pilnuje sesja, która go zmieniła
    const unchecked = recent.filter(
      (file) => file.savedAt > lastShot && touched.some((text) => text.includes(basename(file.path))),
    )
    const newest = Math.max(0, ...unchecked.map((file) => file.savedAt))
    const marker = join(tmpdir(), `intermanage-verify-${input.session_id}`)
    const reminded = existsSync(marker) ? Number(readFileSync(marker, 'utf8')) : 0
    if (newest > reminded) {
      writeFileSync(marker, String(newest))
      console.log(
        JSON.stringify({
          decision: 'block',
          reason:
            `Zmiany wyglądu bez sprawdzenia w przeglądarce: ${unchecked.map((file) => file.path).join(', ')}. ` +
            'Sprawdź je teraz skillem agent-browser według „Sprawdzanie w przeglądarce” w docs/zasady-frontend.md ' +
            '(zmieniony ekran, zrzut na szerokim ekranie i telefonie, jasny i ciemny motyw, konsola) i popraw znalezione błędy. ' +
            'Jeśli zmiana nie wpływa na wygląd, praca jeszcze trwa albo sprawdzić się nie da, napisz to wprost i zakończ.',
        }),
      )
    }
  }
} catch (error) {
  console.error(`verify-frontend: ${error.message}`)
}
