/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/*
 * Calculated columns of a chart ("Berechnete Spalten", item 04 C): the client-side check of an expression (same rules
 * as the server: references [objectId] / [objectId:attribute] to rows of the same chart, decimal numbers with "." or
 * ",", + - * / (also × ÷ −), unary minus, brackets; no functions, no references to other calculated columns, no text
 * rows), the readable form with row names and the chart types that show calculated columns. The server computes the
 * values (JECommons `FormulaColumns`) and checks again.
 */

/** Calculated columns per chart (as the server). */
export const MAX_FORMULAS = 20
export const MAX_FORMULA_NAME = 100

/** Chart types that draw calculated columns with "Auch im Diagramm zeigen" as extra series. */
export const FORMULA_CHART_TYPES: readonly string[] = ['LINE', 'AREA', 'STACKED_AREA', 'COLUMN', 'STACKED_COLUMN', 'BAR']
/** Table charts always show calculated columns. */
export const FORMULA_TABLE_TYPES: readonly string[] = ['TABLE', 'TABLE_V', 'TABLE_H']

/** The chart type shows calculated columns at all (tables, line/area/column/bar); the others ignore them. */
export const showsFormulas = (type: string) => FORMULA_CHART_TYPES.includes(type) || FORMULA_TABLE_TYPES.includes(type)
/** The chart type can draw calculated columns as series. */
export const drawsFormulas = (type: string) => FORMULA_CHART_TYPES.includes(type)

/** Colour of a new calculated column (neutral grey, distinct from the row colours). */
export const FORMULA_COLOR = '#8a94a6'

/** A row of the chart a reference may point to. */
export interface FormulaRowRef {
  objectId: number
  attribute: string
  /** name shown in the readable expression */
  name?: string | null
  /** String Data rows cannot be calculated with */
  text?: boolean
}

export interface FormulaReference {
  objectId: number
  attribute: string
  /** position of the "[" (0-based) */
  pos: number
  /** the reference as written */
  raw: string
}

/** Problem of an expression: i18n key below `tableCalc.problem` plus parameters (`pos` 1-based). */
export interface ExpressionProblem {
  key: string
  params: Record<string, unknown>
}

/** the longest expression the server accepts */
export const MAX_EXPRESSION = 1000

export type ExpressionResult = { ok: true; references: FormulaReference[] } | { ok: false; problem: ExpressionProblem }

type Token =
  | { kind: 'num'; pos: number; text: string }
  | { kind: 'ref'; pos: number; ref: FormulaReference }
  | { kind: 'op'; pos: number; op: '+' | '-' | '*' | '/' }
  | { kind: '('; pos: number }
  | { kind: ')'; pos: number }

const OPS: Record<string, '+' | '-' | '*' | '/'> = { '+': '+', '-': '-', '−': '-', '*': '*', '×': '*', '/': '/', '÷': '/' }
const REF = /^\[\s*(\d+)\s*(?::\s*([^\]]*?)\s*)?\]/
const NUM = /^\d+(?:[.,]\d+)?/

class ExpressionError extends Error {
  constructor(readonly problem: ExpressionProblem) {
    super(problem.key)
  }
}

const fail = (key: string, params: Record<string, unknown> = {}): never => {
  throw new ExpressionError({ key: `tableCalc.problem.${key}`, params })
}

function tokenize(text: string): Token[] {
  const tokens: Token[] = []
  let i = 0
  while (i < text.length) {
    const c = text[i]
    if (/\s/.test(c)) {
      i++
      continue
    }
    if (c === '[') {
      const m = REF.exec(text.slice(i))
      if (!m) {
        const close = text.indexOf(']', i)
        if (close < 0) fail('refOpen', { pos: i + 1 })
        fail('refSyntax', { pos: i + 1, ref: text.slice(i, close + 1) })
      }
      const attribute = m![2] ? m![2] : 'Value'
      if (m![2] !== undefined && !m![2]) fail('refSyntax', { pos: i + 1, ref: m![0] })
      tokens.push({ kind: 'ref', pos: i, ref: { objectId: Number(m![1]), attribute, pos: i, raw: m![0] } })
      i += m![0].length
      continue
    }
    const n = NUM.exec(text.slice(i))
    if (n) {
      // "1,5,3" or "1.5.3": a second separator right after a number is a syntax error
      const after = text[i + n[0].length]
      if (after === '.' || after === ',') fail('unexpected', { pos: i + n[0].length + 1, char: after })
      tokens.push({ kind: 'num', pos: i, text: n[0] })
      i += n[0].length
      continue
    }
    if (OPS[c]) {
      tokens.push({ kind: 'op', pos: i, op: OPS[c] })
      i++
      continue
    }
    if (c === '(' || c === ')') {
      tokens.push({ kind: c, pos: i })
      i++
      continue
    }
    if (/[a-zA-ZäöüÄÖÜß_]/.test(c)) fail('function', { pos: i + 1 })
    fail('unexpected', { pos: i + 1, char: c })
  }
  return tokens
}

/** Recursive descent: expr := term (("+"|"-") term)*; term := factor (("*"|"/") factor)*; factor := "-" factor | number | ref | "(" expr ")". */
function parse(tokens: Token[], length: number): void {
  let at = 0
  const peek = () => tokens[at]
  const endPos = () => length + 1

  function factor(): void {
    const t = peek()
    if (!t) fail('end', { pos: endPos() })
    if (t.kind === 'op' && t.op === '-') {
      at++
      factor()
      return
    }
    if (t.kind === 'num' || t.kind === 'ref') {
      at++
      return
    }
    if (t.kind === '(') {
      at++
      expr()
      const close = peek()
      if (!close || close.kind !== ')') fail('bracketOpen', { pos: t.pos + 1 })
      at++
      return
    }
    if (t.kind === ')') fail('bracketClose', { pos: t.pos + 1 })
    fail('operand', { pos: t.pos + 1 })
  }

  function term(): void {
    factor()
    for (let t = peek(); t && t.kind === 'op' && (t.op === '*' || t.op === '/'); t = peek()) {
      at++
      factor()
    }
  }

  function expr(): void {
    term()
    for (let t = peek(); t && t.kind === 'op' && (t.op === '+' || t.op === '-'); t = peek()) {
      at++
      term()
    }
  }

  expr()
  const rest = peek()
  if (rest) fail(rest.kind === ')' ? 'bracketClose' : 'operator', { pos: rest.pos + 1 })
}

/**
 * Checks an expression. With `rows` every reference must point to one of them (attribute default "Value") and not to
 * a text row.
 */
export function checkExpression(expression: string, rows?: readonly FormulaRowRef[]): ExpressionResult {
  try {
    const text = expression ?? ''
    if (!text.trim()) fail('empty')
    /* as the server: at most 1000 characters and at least one row */
    if (text.length > MAX_EXPRESSION) fail('tooLong', { max: MAX_EXPRESSION })
    const tokens = tokenize(text)
    parse(tokens, text.length)
    const references = tokens.flatMap((t) => (t.kind === 'ref' ? [t.ref] : []))
    if (!references.length) fail('noRef')
    if (rows) {
      for (const ref of references) {
        const row = rows.find((r) => r.objectId === ref.objectId && (r.attribute || 'Value') === ref.attribute)
        if (!row) fail('unknownRef', { pos: ref.pos + 1, ref: ref.raw })
        if (row!.text) fail('textRef', { pos: ref.pos + 1, ref: ref.raw })
      }
    }
    return { ok: true, references }
  } catch (e) {
    if (e instanceof ExpressionError) return { ok: false, problem: e.problem }
    throw e
  }
}

/** The text that references a row: [2001] for "Value", else [2001:Attribute]. */
export function referenceText(row: Pick<FormulaRowRef, 'objectId' | 'attribute'>): string {
  return !row.attribute || row.attribute === 'Value' ? `[${row.objectId}]` : `[${row.objectId}:${row.attribute}]`
}

/** The expression with row names instead of ids, e.g. "[Halle 1] − [Halle 2]" (unknown references stay as written). */
export function readableExpression(expression: string, rows: readonly FormulaRowRef[]): string {
  return (expression ?? '').replace(/\[\s*(\d+)\s*(?::\s*([^\]]*?)\s*)?\]/g, (raw, id: string, attr: string | undefined) => {
    const attribute = attr || 'Value'
    const row = rows.find((r) => r.objectId === Number(id) && (r.attribute || 'Value') === attribute)
    if (!row?.name) return raw
    return attribute === 'Value' ? `[${row.name}]` : `[${row.name}:${attribute}]`
  })
}

/** Inserts `text` into `value` at the cursor (replacing the selection); returns the new value and cursor position. */
export function insertAt(value: string, text: string, start: number | null | undefined, end?: number | null): { value: string; cursor: number } {
  const from = Math.max(0, Math.min(start ?? value.length, value.length))
  const to = Math.max(from, Math.min(end ?? from, value.length))
  const before = value.slice(0, from)
  const after = value.slice(to)
  // a space between a reference and a neighbouring token keeps the expression readable
  const pad = (s: string) => (s && !/\s$/.test(s) && !/[([]$/.test(s) ? ' ' : '')
  const lead = pad(before)
  const trail = after && !/^\s/.test(after) && !/^[)\]]/.test(after) ? ' ' : ''
  const out = before + lead + text + trail + after
  return { value: out, cursor: (before + lead + text).length }
}

/** The next free id of a calculated column (f1, f2, …). */
export function nextFormulaId(existing: readonly { id: string }[]): string {
  let max = 0
  for (const f of existing) {
    const m = /^f(\d+)$/.exec(f.id)
    if (m) max = Math.max(max, Number(m[1]))
  }
  let n = max + 1
  while (existing.some((f) => f.id === `f${n}`)) n++
  return `f${n}`
}

/** References of the rows of a chart view (the readable expression of a calculated column in tables and tooltips). */
export function viewRowRefs(rows: readonly { objectId?: number; attribute?: string; name: string; readable?: boolean }[]): FormulaRowRef[] {
  return rows.flatMap((r) => (typeof r.objectId === 'number' ? [{ objectId: r.objectId, attribute: r.attribute || 'Value', name: r.readable === false ? null : r.name }] : []))
}
