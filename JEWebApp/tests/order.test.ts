/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import { byPathAndName, compareNames, comparePaths, pathLevels } from '../src/nav/order'

const sorted = (...names: (string | null)[]) => [...names].reverse().sort((a, b) => compareNames(a, b))

describe('list order', () => {
  it('numbers inside names by value', () => {
    expect(sorted('Halle 10', 'Halle 2', 'Halle 11', 'Halle 1', 'Halle 10a')).toEqual(['Halle 1', 'Halle 2', 'Halle 10', 'Halle 10a', 'Halle 11'])
    expect(sorted('MW 010', 'MW 2', 'MW 001')).toEqual(['MW 001', 'MW 2', 'MW 010'])
  })

  it('ignores case and puts umlauts next to their letter', () => {
    expect(sorted('Zähler', 'anlage', 'zentrale', 'Bad', 'Ärger')).toEqual(['anlage', 'Ärger', 'Bad', 'Zähler', 'zentrale'])
    expect(sorted('Mullerstraße', 'Müller', 'Muller')).toEqual(['Muller', 'Müller', 'Mullerstraße'])
  })

  it('puts empty names last', () => {
    expect(sorted(null, 'b', '', 'a').slice(0, 2)).toEqual(['a', 'b'])
  })

  it('splits string paths and compares level by level', () => {
    expect(pathLevels('Org A / Werk 2 › Halle')).toEqual(['Org A', 'Werk 2', 'Halle'])
    expect(comparePaths(['Org A', 'Werk 2'], ['Org A', 'Werk 10'])).toBeLessThan(0)
    expect(comparePaths(['Org A'], ['Org A', 'Werk 1'])).toBeLessThan(0)
    expect(comparePaths(null, ['Org A'])).toBeLessThan(0)
    const rows = [
      { path: ['Org B', 'Werk 1'], name: 'Zähler 1' },
      { path: ['Org A', 'Werk 10'], name: 'Zähler 1' },
      { path: ['Org A', 'Werk 2'], name: 'Zähler 10' },
      { path: ['Org A', 'Werk 2'], name: 'Zähler 9' },
      { path: ['Org A'], name: 'Anlage' },
    ]
    rows.sort(byPathAndName((r) => r.path, (r) => r.name))
    expect(rows.map((r) => [...r.path, r.name].join('/'))).toEqual([
      'Org A/Anlage',
      'Org A/Werk 2/Zähler 9',
      'Org A/Werk 2/Zähler 10',
      'Org A/Werk 10/Zähler 1',
      'Org B/Werk 1/Zähler 1',
    ])
  })
})

describe('admin lists', () => {
  it('sortByName orders numbers by value, ignores case and keeps umlauts with their letter', async () => {
    const { sortByName } = await import('../src/admin/admin')
    const names = ['Gruppe 10', 'gruppe 2', 'Ärzte', 'Zentrale', 'Anlage']
    expect(sortByName(names, (n) => n, 'de')).toEqual(['Anlage', 'Ärzte', 'gruppe 2', 'Gruppe 10', 'Zentrale'])
  })
})
