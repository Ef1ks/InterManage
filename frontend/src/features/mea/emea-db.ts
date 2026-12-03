/*
 * Odczyt historii zamówień z lokalnej bazy eMEA (plik mea.db, SQLite, zwykle kilkaset MB) w przeglądarce, bez wysyłania
 * pliku na serwer: czytamy z dysku tylko strony potrzebnych tabel (`gazetki`, `pliki`), a na serwer idą same zamówienia.
 *
 * - `gazetki`: jeden wiersz na MEA (`numer`, `data_sent` = chwila wysyłki do ATHOS, `IdFile` = id wiersza w `pliki`).
 * - `pliki.dane`: gzip z obiektem .NET BinaryFormatter (`PriceChecker.ClassDokMEA`), w nim `pozycje` (lista
 *   `ClassItemMEA`): `kodMEA` (ITM8 promocyjny, do pliku V…), `i1`-`i4` kartony R1-R4 (-1 = rozrzut bez daty).
 *
 * Sprawdzone na mea.db sklepu 10023 (4133 formularze, wszystkie kody 6…, suma kartonów zgodna z `ilecoli` eMEA).
 */

// ---------------------------------------------------------------- SQLite (format pliku 3, tylko odczyt)

type SqlValue = number | bigint | string | Uint8Array | null

const BLOCK_BYTES = 1 << 20

export class EmeaFileError extends Error {}

class SqliteFile {
  private readonly cache = new Map<number, Uint8Array>()

  private readonly file: File
  private readonly pageSize: number
  private readonly usable: number
  private readonly text: TextDecoder

  private constructor(file: File, pageSize: number, usable: number, text: TextDecoder) {
    this.file = file
    this.pageSize = pageSize
    this.usable = usable
    this.text = text
  }

  static async open(file: File): Promise<SqliteFile> {
    const header = new Uint8Array(await file.slice(0, 100).arrayBuffer())
    if (new TextDecoder('ascii').decode(header.subarray(0, 15)) !== 'SQLite format 3') {
      throw new EmeaFileError('To nie jest baza eMEA (mea.db).')
    }
    const view = new DataView(header.buffer)
    const raw = view.getUint16(16)
    const pageSize = raw === 1 ? 65536 : raw
    const reserved = header[20]
    const encoding = view.getUint32(56)
    const text = new TextDecoder(encoding === 2 ? 'utf-16le' : encoding === 3 ? 'utf-16be' : 'utf-8')
    return new SqliteFile(file, pageSize, pageSize - reserved, text)
  }

  /** Strona z bloku 1 MB czytanego z dysku naraz (strony tabeli leżą zwykle obok siebie); bloki w pamięci do 64 MB. */
  private async page(number: number): Promise<Uint8Array> {
    const perBlock = Math.max(1, Math.floor(BLOCK_BYTES / this.pageSize))
    const block = Math.floor((number - 1) / perBlock)
    let bytes = this.cache.get(block)
    if (!bytes) {
      const start = block * perBlock * this.pageSize
      bytes = new Uint8Array(await this.file.slice(start, start + perBlock * this.pageSize).arrayBuffer())
      if (this.cache.size >= 64) this.cache.delete(this.cache.keys().next().value!)
      this.cache.set(block, bytes)
    }
    const offset = ((number - 1) % perBlock) * this.pageSize
    return bytes.subarray(offset, offset + this.pageSize)
  }

  /** Wiersze tabeli: rowid (dla `integer primary key` to wartość tej kolumny) i wartości kolumn. */
  async *rows(table: string): AsyncGenerator<{ rowid: number; columns: Map<string, SqlValue> }> {
    let root: number | null = null
    let sql = ''
    for await (const row of this.walk(1)) {
      const [type, name, , rootPage, createSql] = row.values
      if (type === 'table' && typeof name === 'string' && name.toLowerCase() === table.toLowerCase()) {
        root = Number(rootPage)
        sql = String(createSql ?? '')
      }
    }
    if (root === null) throw new EmeaFileError(`W pliku nie ma tabeli „${table}”. To nie jest baza eMEA (mea.db).`)
    const names = columnNames(sql)
    for await (const row of this.walk(root)) {
      const columns = new Map<string, SqlValue>()
      names.forEach((name, index) => columns.set(name.toLowerCase(), row.values[index] ?? null))
      yield { rowid: row.rowid, columns }
    }
  }

  /** Przejście b-drzewa tabeli od strony `root`: liście od lewej. */
  private async *walk(root: number): AsyncGenerator<{ rowid: number; values: SqlValue[] }> {
    const page = await this.page(root)
    const offset = root === 1 ? 100 : 0
    const type = page[offset]
    const view = new DataView(page.buffer, page.byteOffset, page.byteLength)
    const cells = view.getUint16(offset + 3)
    if (type === 0x05) {
      const pointers = offset + 12
      for (let index = 0; index < cells; index++) {
        const cell = view.getUint16(pointers + index * 2)
        yield* this.walk(view.getUint32(cell))
      }
      yield* this.walk(view.getUint32(offset + 8))
      return
    }
    if (type !== 0x0d) throw new EmeaFileError('Nie udało się odczytać bazy eMEA (nieznany rodzaj strony).')
    const pointers = offset + 8
    for (let index = 0; index < cells; index++) {
      let position = view.getUint16(pointers + index * 2)
      const [payloadSize, afterSize] = varint(page, position)
      position = afterSize
      const [rowid, afterRowid] = varint(page, position)
      position = afterRowid
      const payload = await this.payload(page, position, Number(payloadSize))
      yield { rowid: Number(rowid), values: this.record(payload) }
    }
  }

  /** Treść komórki liścia, z ciągiem stron przepełnienia, gdy nie mieści się na stronie. */
  private async payload(page: Uint8Array, start: number, size: number): Promise<Uint8Array> {
    const usable = this.usable
    const maxLocal = usable - 35
    if (size <= maxLocal) return page.subarray(start, start + size)
    const minLocal = Math.floor(((usable - 12) * 32) / 255) - 23
    const k = minLocal + ((size - minLocal) % (usable - 4))
    const local = k <= maxLocal ? k : minLocal
    const result = new Uint8Array(size)
    result.set(page.subarray(start, start + local), 0)
    let filled = local
    let next = new DataView(page.buffer, page.byteOffset).getUint32(start + local)
    while (filled < size && next !== 0) {
      const overflow = await this.page(next)
      const take = Math.min(usable - 4, size - filled)
      result.set(overflow.subarray(4, 4 + take), filled)
      filled += take
      next = new DataView(overflow.buffer, overflow.byteOffset).getUint32(0)
    }
    return result
  }

  private record(payload: Uint8Array): SqlValue[] {
    const [headerSize, first] = varint(payload, 0)
    const types: number[] = []
    let position = first
    while (position < Number(headerSize)) {
      const [type, next] = varint(payload, position)
      types.push(Number(type))
      position = next
    }
    const view = new DataView(payload.buffer, payload.byteOffset, payload.byteLength)
    const values: SqlValue[] = []
    let at = Number(headerSize)
    for (const type of types) {
      if (type === 0) values.push(null)
      else if (type >= 1 && type <= 6) {
        const length = [0, 1, 2, 3, 4, 6, 8][type]
        let value = BigInt(0)
        for (let i = 0; i < length; i++) value = (value << BigInt(8)) | BigInt(payload[at + i])
        const bits = BigInt(length * 8)
        if (value >= BigInt(1) << (bits - BigInt(1))) value -= BigInt(1) << bits
        values.push(
          value >= BigInt(Number.MIN_SAFE_INTEGER) && value <= BigInt(Number.MAX_SAFE_INTEGER) ? Number(value) : value,
        )
        at += length
      } else if (type === 7) {
        values.push(view.getFloat64(at))
        at += 8
      } else if (type === 8 || type === 9) values.push(type - 8)
      else if (type >= 12 && type % 2 === 0) {
        const length = (type - 12) / 2
        // Kopia: wycinek trzymałby w pamięci cały blok 1 MB z dysku.
        values.push(payload.slice(at, at + length))
        at += length
      } else if (type >= 13) {
        const length = (type - 13) / 2
        values.push(this.text.decode(payload.subarray(at, at + length)))
        at += length
      } else values.push(null)
    }
    return values
  }
}

/** Liczba o zmiennej długości SQLite (1-9 bajtów, starszy bit = ciąg dalej). */
function varint(bytes: Uint8Array, start: number): [bigint, number] {
  let value = BigInt(0)
  for (let i = 0; i < 8; i++) {
    const byte = bytes[start + i]
    value = (value << BigInt(7)) | BigInt(byte & 0x7f)
    if ((byte & 0x80) === 0) return [value, start + i + 1]
  }
  return [(value << BigInt(8)) | BigInt(bytes[start + 8]), start + 9]
}

/** Nazwy kolumn z `CREATE TABLE …` (bez ograniczeń tabeli: PRIMARY KEY(…), UNIQUE(…) itd.). */
function columnNames(sql: string): string[] {
  const body = sql.slice(sql.indexOf('(') + 1, sql.lastIndexOf(')'))
  const parts: string[] = []
  let depth = 0
  let current = ''
  for (const char of body) {
    if (char === '(') depth++
    if (char === ')') depth--
    if (char === ',' && depth === 0) {
      parts.push(current)
      current = ''
    } else current += char
  }
  parts.push(current)
  return parts
    .map((part) => part.trim())
    .filter((part) => part && !/^(primary|unique|check|foreign|constraint)\b/i.test(part))
    .map((part) => part.replace(/^[`"[]?([^`"\]\s]+)[`"\]]?.*$/s, '$1'))
}

// ---------------------------------------------------------------- .NET BinaryFormatter (MS-NRBF)

type NetValue = number | bigint | boolean | string | null | NetObject | NetValue[] | Ref
type NetObject = { [member: string]: NetValue }
type Ref = { ref: number }
type ClassLayout = { names: string[]; binaryTypes: number[]; extra: (number | null)[] }

const PRIMITIVE_SIZE: Record<number, number> = {
  1: 1,
  2: 1,
  6: 8,
  7: 2,
  8: 4,
  9: 8,
  10: 1,
  11: 4,
  12: 8,
  13: 8,
  14: 2,
  15: 4,
  16: 8,
}

class NrbfReader {
  private at = 0
  private readonly view: DataView
  private readonly objects = new Map<number, NetValue>()
  private readonly classes = new Map<number, ClassLayout>()
  private readonly utf8 = new TextDecoder('utf-8')

  private readonly bytes: Uint8Array

  constructor(bytes: Uint8Array) {
    this.bytes = bytes
    this.view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  }

  /** Pierwszy obiekt klasy w strumieniu (korzeń) i odczyt odwołań. */
  read(): { root: NetObject; resolve: (value: NetValue) => NetValue } {
    let root: NetObject | null = null
    for (;;) {
      const value = this.record()
      if (value === END) break
      if (root === null && value && typeof value === 'object' && !Array.isArray(value) && !('ref' in value)) {
        root = value as NetObject
      }
    }
    if (!root) throw new EmeaFileError('Pusty zapis zamówienia w eMEA.')
    const resolve = (value: NetValue): NetValue =>
      value && typeof value === 'object' && !Array.isArray(value) && 'ref' in value
        ? resolve(this.objects.get((value as Ref).ref) ?? null)
        : value
    return { root, resolve }
  }

  private u8() {
    return this.bytes[this.at++]
  }

  private i32() {
    const value = this.view.getInt32(this.at, true)
    this.at += 4
    return value
  }

  private string() {
    let length = 0
    let shift = 0
    for (;;) {
      const byte = this.u8()
      length |= (byte & 0x7f) << shift
      shift += 7
      if ((byte & 0x80) === 0) break
    }
    const value = this.utf8.decode(this.bytes.subarray(this.at, this.at + length))
    this.at += length
    return value
  }

  private primitive(type: number): NetValue {
    if (type === 5 || type === 18) return this.string() // Decimal (jako tekst), String
    if (type === 3) {
      const first = this.bytes[this.at]
      const length = first < 0x80 ? 1 : first < 0xe0 ? 2 : first < 0xf0 ? 3 : 4
      const value = this.utf8.decode(this.bytes.subarray(this.at, this.at + length))
      this.at += length
      return value
    }
    const size = PRIMITIVE_SIZE[type]
    if (!size) throw new EmeaFileError(`Nieznany typ danych w zapisie eMEA (${type}).`)
    const at = this.at
    this.at += size
    switch (type) {
      case 1:
        return this.view.getUint8(at) !== 0
      case 2:
        return this.view.getUint8(at)
      case 6:
        return this.view.getFloat64(at, true)
      case 7:
        return this.view.getInt16(at, true)
      case 8:
        return this.view.getInt32(at, true)
      case 10:
        return this.view.getInt8(at)
      case 11:
        return this.view.getFloat32(at, true)
      case 14:
        return this.view.getUint16(at, true)
      case 15:
        return this.view.getUint32(at, true)
      case 13:
        // DateTime: 62 bity taktów i 2 bity rodzaju; daty nie są nam potrzebne, zostają takty.
        return this.view.getBigUint64(at, true) & BigInt('0x3FFFFFFFFFFFFFFF')
      default: {
        const value = type === 16 ? this.view.getBigUint64(at, true) : this.view.getBigInt64(at, true)
        return value >= BigInt(Number.MIN_SAFE_INTEGER) && value <= BigInt(Number.MAX_SAFE_INTEGER)
          ? Number(value)
          : value
      }
    }
  }

  private typeExtra(binaryType: number): number | null {
    if (binaryType === 0 || binaryType === 7) return this.u8()
    if (binaryType === 3) this.string()
    else if (binaryType === 4) {
      this.string()
      this.i32()
    }
    return null
  }

  private layout(count: number, names: string[]): ClassLayout {
    const binaryTypes = Array.from({ length: count }, () => this.u8())
    const extra = binaryTypes.map((type) => this.typeExtra(type))
    return { names, binaryTypes, extra }
  }

  private values(layout: ClassLayout): NetObject {
    const result: NetObject = {}
    let index = 0
    while (index < layout.names.length) {
      if (layout.binaryTypes[index] === 0) {
        result[layout.names[index]] = this.primitive(layout.extra[index]!)
        index++
        continue
      }
      const value = this.record()
      if (value instanceof Nulls) {
        for (let n = 0; n < value.count && index < layout.names.length; n++) result[layout.names[index++]] = null
      } else {
        result[layout.names[index++]] = value as NetValue
      }
    }
    return result
  }

  private items(count: number, element: () => NetValue): NetValue[] {
    const result: NetValue[] = []
    while (result.length < count) {
      const value = element()
      if (value instanceof Nulls) for (let n = 0; n < value.count; n++) result.push(null)
      else result.push(value as NetValue)
    }
    return result
  }

  private record(): NetValue | Nulls | typeof END {
    const type = this.u8()
    switch (type) {
      case 0: // SerializationHeader
        this.at += 16
        return this.record()
      case 12: // BinaryLibrary
        this.i32()
        this.string()
        return this.record()
      case 4: // SystemClassWithMembersAndTypes
      case 5: {
        // ClassWithMembersAndTypes
        const id = this.i32()
        this.string()
        const count = this.i32()
        const names = Array.from({ length: count }, () => this.string())
        const layout = this.layout(count, names)
        if (type === 5) this.i32()
        this.classes.set(id, layout)
        const object = this.values(layout)
        this.objects.set(id, object)
        return object
      }
      case 1: {
        // ClassWithId
        const id = this.i32()
        const layout = this.classes.get(this.i32())
        if (!layout) throw new EmeaFileError('Uszkodzony zapis zamówienia w eMEA.')
        this.classes.set(id, layout)
        const object = this.values(layout)
        this.objects.set(id, object)
        return object
      }
      case 6: {
        // BinaryObjectString
        const id = this.i32()
        const value = this.string()
        this.objects.set(id, value)
        return value
      }
      case 9:
        return { ref: this.i32() }
      case 10:
        return null
      case 13:
        return new Nulls(this.u8())
      case 14:
        return new Nulls(this.i32())
      case 8:
        return this.primitive(this.u8())
      case 15: {
        // ArraySinglePrimitive
        const id = this.i32()
        const count = this.i32()
        const primitiveType = this.u8()
        if (primitiveType === 2) {
          // byte[] (np. zdjęcia produktów w formularzu eMEA, do kilkudziesięciu MB): pomijamy bez kopiowania.
          this.at += count
          this.objects.set(id, null)
          return null
        }
        const array = Array.from({ length: count }, () => this.primitive(primitiveType))
        this.objects.set(id, array)
        return array
      }
      case 16:
      case 17: {
        // ArraySingleObject, ArraySingleString
        const id = this.i32()
        const array = this.items(this.i32(), () => this.record() as NetValue)
        this.objects.set(id, array)
        return array
      }
      case 7: {
        // BinaryArray
        const id = this.i32()
        const kind = this.u8()
        const rank = this.i32()
        const lengths = Array.from({ length: rank }, () => this.i32())
        if (kind >= 3) for (let i = 0; i < rank; i++) this.i32()
        const elementType = this.u8()
        const extra = this.typeExtra(elementType)
        const count = lengths.reduce((product, length) => product * length, 1)
        const array =
          elementType === 0
            ? Array.from({ length: count }, () => this.primitive(extra!))
            : this.items(count, () => this.record() as NetValue)
        this.objects.set(id, array)
        return array
      }
      case 11:
        return END
      default:
        throw new EmeaFileError(`Nieznany zapis w danych eMEA (${type}).`)
    }
  }
}

class Nulls {
  readonly count: number

  constructor(count: number) {
    this.count = count
  }
}
const END = Symbol('end')

async function gunzip(bytes: Uint8Array): Promise<Uint8Array> {
  const stream = new Blob([bytes as BlobPart]).stream().pipeThrough(new DecompressionStream('gzip'))
  return new Uint8Array(await new Response(stream).arrayBuffer())
}

// ---------------------------------------------------------------- zamówienia

export type EmeaOrder = {
  number: string
  /** Chwila wysyłki z eMEA, czas sklepu, `RRRR-MM-DDTHH:MM:SS.fffffff`. */
  sentAt: string
  lines: { itm8: string; colis: number[] }[]
}

export type EmeaReadResult = {
  orders: EmeaOrder[]
  /** MEA w bazie eMEA razem i bez wysyłki (zamówienie przygotowane, ale niewysłane, nie wchodzi). */
  total: number
  notSent: number
  /** Formularze, których nie dało się odczytać (numer MEA i powód). */
  broken: { number: string; reason: string }[]
}

/** `2024-05-21 15:33:18.6372896` (tekst z SQLite) → `2024-05-21T15:33:18.6372896`; samą datę uzupełnia północą. */
function localDateTime(value: SqlValue): string | null {
  if (typeof value !== 'string') return null
  const match = /^(\d{4}-\d{2}-\d{2})(?:[ T](\d{2}:\d{2}(?::\d{2}(?:\.\d{1,9})?)?))?/.exec(value.trim())
  if (!match) return null
  const time = match[2] ?? '00:00:00'
  return `${match[1]}T${time.length === 5 ? `${time}:00` : time}`
}

const text = (value: SqlValue | undefined) => (value == null ? '' : String(value).trim())

/** Czyta zamówienia wysłane z eMEA; `onProgress` dostaje liczbę przejrzanych MEA. */
export async function readEmeaOrders(
  file: File,
  onProgress?: (done: number, total: number) => void,
): Promise<EmeaReadResult> {
  const db = await SqliteFile.open(file)
  type Leaflet = { number: string; sentAt: string | null; fileId: number | null }
  const leaflets: Leaflet[] = []
  for await (const row of db.rows('gazetki')) {
    const fileId = row.columns.get('idfile')
    leaflets.push({
      number: text(row.columns.get('numer')),
      sentAt: localDateTime(row.columns.get('data_sent') ?? null),
      fileId: typeof fileId === 'number' && fileId > 0 ? fileId : null,
    })
  }
  const sent = leaflets.filter((leaflet) => leaflet.sentAt !== null && leaflet.number !== '')
  const wanted = new Set(sent.map((leaflet) => leaflet.fileId).filter((id): id is number => id !== null))
  const wantedNumbers = new Set(sent.filter((leaflet) => leaflet.fileId === null).map((leaflet) => leaflet.number))

  // Formularz należy do gazetki po IdFile (ten sam numer MEA bywa w eMEA dwa razy); bez IdFile po numerze.
  const byId = new Map<number, Uint8Array>()
  const byNumber = new Map<string, Uint8Array>()
  for await (const row of db.rows('pliki')) {
    const data = row.columns.get('dane')
    if (!(data instanceof Uint8Array)) continue
    const id = typeof row.columns.get('id') === 'number' ? (row.columns.get('id') as number) : row.rowid
    if (wanted.has(id)) byId.set(id, data)
    const number = text(row.columns.get('numer'))
    if (wantedNumbers.has(number) && !byNumber.has(number)) byNumber.set(number, data)
  }

  const orders: EmeaOrder[] = []
  const broken: EmeaReadResult['broken'] = []
  let done = 0
  for (const leaflet of sent) {
    done++
    if (done % 50 === 0) onProgress?.(done, sent.length)
    const data = leaflet.fileId !== null ? byId.get(leaflet.fileId) : byNumber.get(leaflet.number)
    if (!data) {
      broken.push({ number: leaflet.number, reason: 'brak formularza w eMEA' })
      continue
    }
    try {
      const { root, resolve } = new NrbfReader(await gunzip(data)).read()
      const list = resolve(root.pozycje) as NetObject | null
      const items = ((resolve(list?._items ?? null) as NetValue[] | null) ?? []).slice(0, Number(list?._size ?? 0))
      const lines = items.map((raw) => {
        const item = resolve(raw) as NetObject
        const code = text((resolve(item.kodMEA) as string | null) ?? (resolve(item.itm8) as string | null))
        const colis = ['i1', 'i2', 'i3', 'i4'].map((key) => {
          const value = Number(item[key] ?? 0)
          return Number.isFinite(value) && value > 0 ? value : 0
        })
        return { itm8: code, colis }
      })
      if (lines.length === 0) continue
      orders.push({ number: leaflet.number, sentAt: leaflet.sentAt!, lines })
    } catch (error) {
      broken.push({
        number: leaflet.number,
        reason: error instanceof Error ? error.message : 'nie udało się odczytać',
      })
    }
  }
  onProgress?.(sent.length, sent.length)
  return { orders, total: leaflets.length, notSent: leaflets.length - sent.length, broken }
}
