// Hook PreToolUse (Edit, Write, NotebookEdit, Bash, PowerShell): blokuje edycję interfejsu, dopóki w sesji nie załadowano
// skilli wymaganych w CLAUDE.md. Przy każdym nieoczekiwanym błędzie przepuszcza, żeby nie zatrzymać pracy.
import { existsSync, readFileSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'

const RULES = [
  {
    // Cała aplikacja mobilna
    matches: (path) => path.startsWith('mobile/'),
    skills: ['vercel-react-native-skills'],
  },
  {
    // Tylko pliki wyglądu; zwykłe .ts (api, lista zmian) i testy bez blokady
    matches: (path) => /^frontend\/.*\.(tsx|css)$/.test(path) && !/\.(test|spec)\.tsx$/.test(path),
    skills: ['impeccable', 'emil-design-eng', 'apple-design'],
  },
]

/** Ścieżka względem katalogu repozytorium, także w osobnym worktree. */
function repoPath(file) {
  let dir = dirname(file)
  while (!existsSync(join(dir, '.git'))) {
    const parent = dirname(dir)
    if (parent === dir) return null
    dir = parent
  }
  return relative(dir, file).replaceAll('\\', '/')
}

/** Subagent ma własny kontekst, więc liczy się jego transkrypt, a nie głównej rozmowy. */
function transcriptOf(input) {
  if (input.agent_id) {
    const own = join(
      input.transcript_path.replace(/\.jsonl$/, ''),
      'subagents',
      `agent-${input.agent_id}.jsonl`,
    )
    if (existsSync(own)) return own
  }
  return input.transcript_path
}

function loadedSkills(transcript) {
  const loaded = new Set()
  for (const line of readFileSync(transcript, 'utf8').split('\n')) {
    if (!line.includes('"Skill"') && !line.includes('<command-name>')) continue
    let entry
    try {
      entry = JSON.parse(line)
    } catch {
      continue
    }
    const content = entry.message?.content
    if (entry.type === 'assistant' && Array.isArray(content)) {
      for (const block of content) {
        if (block.type === 'tool_use' && block.name === 'Skill') loaded.add(block.input?.skill)
      }
    }
    // Skill wpisany przez użytkownika jako /nazwa
    if (entry.type === 'user') {
      const texts = Array.isArray(content) ? content.map((block) => block.text ?? '') : [content ?? '']
      for (const text of texts) {
        for (const [, name] of text.matchAll(/<command-name>\/?([^<]+)<\/command-name>/g)) loaded.add(name)
      }
    }
  }
  return loaded
}

const SHELL_WRITE =
  /\b(sed|perl)\s+(-\w+\s+)*-\w*i|write_text|writeFileSync|\.write\(|Set-Content|Add-Content|Out-File|WriteAllText|\btee\s|>\s*['"]?[^\s'"&|]*\.(tsx|css)\b/

/** Polecenie terminala, które wygląda na zapis pliku: zwraca przykładową ścieżkę dla reguł wyżej. */
function shellPath(command) {
  if (!SHELL_WRITE.test(command)) return null
  if (/(?<!backend[/\\])\bmobile[/\\]\w|\bcd\s+\S*\bmobile\b/.test(command)) return 'mobile/ (polecenie w terminalu)'
  const file = /\bfrontend\b/.test(command) && command.match(/[\w./\\-]+\.(tsx|css)\b/)
  return file ? `frontend/${file[0].replaceAll('\\', '/').replace(/^.*frontend\//, '')}` : null
}

try {
  const input = JSON.parse(readFileSync(0, 'utf8'))
  const file = input.tool_input?.file_path ?? input.tool_input?.notebook_path
  const command = input.tool_input?.command
  const path = file ? repoPath(resolve(input.cwd ?? '.', file)) : command && shellPath(command)
  const rule = path && RULES.find((candidate) => candidate.matches(path))
  if (rule) {
    const loaded = loadedSkills(transcriptOf(input))
    const missing = rule.skills.filter((skill) => !loaded.has(skill))
    if (missing.length > 0) {
      console.log(
        JSON.stringify({
          hookSpecificOutput: {
            hookEventName: 'PreToolUse',
            permissionDecision: 'deny',
            permissionDecisionReason: `Przed edycją ${path} załaduj narzędziem Skill: ${missing.join(', ')} (zasada z CLAUDE.md). Potem ponów edycję, trzymając się tych skilli.`,
          },
        }),
      )
    }
  }
} catch (error) {
  console.error(`require-skills: ${error.message}`)
}
