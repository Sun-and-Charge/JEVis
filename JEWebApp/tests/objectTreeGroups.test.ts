/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { describe, expect, it } from 'vitest'
import type { TreeNode } from '../src/api/objects'
import { groupRoots, isVirtualNode, ROOT_GROUP_IDS, visibleRows } from '../src/admin/objects'

function node(id: number, name: string, rootGroup: TreeNode['rootGroup'] = null, hasChildren = false): TreeNode {
  return { id, name, jevisClass: 'Thing', hasChildren, canWrite: true, canCreate: true, canDelete: true, rootGroup }
}

const label = (g: string, n: number) => `${g} · ${n}`

describe('object tree: collecting folders for orphan roots', () => {
  it('keeps real roots on top and collects plugins, groups and others in that order', () => {
    const { roots, children } = groupRoots(
      [node(5, 'Office 1 Notizen Modul', 'GROUPS'), node(3, 'Büro 1', null, true), node(7, 'Notiz Plugin', 'PLUGINS'), node(8, 'Analysen Plugin', 'PLUGINS'), node(9, 'Einzelstück', 'OTHER')],
      label,
    )
    expect(roots.map((r) => r.name)).toEqual(['Büro 1', 'PLUGINS · 2', 'GROUPS · 1', 'OTHER · 1'])
    expect(roots[1].id).toBe(ROOT_GROUP_IDS.PLUGINS)
    expect(children.get(ROOT_GROUP_IDS.PLUGINS)!.map((n) => n.id)).toEqual([7, 8])
    expect(children.get(ROOT_GROUP_IDS.GROUPS)!.map((n) => n.id)).toEqual([5])
  })

  it('makes folders that are not objects: no rights, not deletable, marked virtual', () => {
    const { roots } = groupRoots([node(7, 'Notiz Plugin', 'PLUGINS')], label)
    const folder = roots[0]
    expect(isVirtualNode(folder)).toBe(true)
    expect(isVirtualNode(node(7, 'x'))).toBe(false)
    expect(folder).toMatchObject({ hasChildren: true, canWrite: false, canCreate: false, canDelete: false, isDirectory: true })
  })

  it('shows no folder without entries and leaves an admin tree unchanged', () => {
    const system = node(1, 'System', null, true)
    const { roots, children } = groupRoots([system], label)
    expect(roots).toEqual([system])
    expect(children.size).toBe(0)
  })

  it('opens a folder like a node: its entries one level deeper', () => {
    const { roots, children } = groupRoots([node(3, 'Büro 1', null, true), node(7, 'Notiz Plugin', 'PLUGINS')], label)
    const rows = visibleRows(roots, children, new Set([ROOT_GROUP_IDS.PLUGINS]))
    expect(rows.map((r) => [r.node.id, r.level])).toEqual([
      [3, 1],
      [ROOT_GROUP_IDS.PLUGINS, 1],
      [7, 2],
    ])
  })
})
