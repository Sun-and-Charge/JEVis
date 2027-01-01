/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from './stores/auth'

export const router = createRouter({
  history: createWebHistory('/app/'),
  routes: [
    { path: '/login', name: 'login', component: () => import('./views/LoginView.vue'), meta: { public: true } },
    { path: '/forgot', name: 'forgot', component: () => import('./views/ForgotPasswordView.vue'), meta: { public: true } },
    /* tender point 06: map for the Control Center's WebView, own token (URL fragment), no app frame */
    { path: '/embed/map', name: 'embedMap', component: () => import('./views/EmbedMapView.vue'), meta: { public: true, embed: true } },
    {
      path: '/',
      component: () => import('./views/AppShell.vue'),
      children: [
        { path: '', name: 'home', component: () => import('./views/HomeView.vue') },
        { path: 'password', name: 'password', component: () => import('./views/ChangePasswordView.vue') },
        { path: 'account/mfa', name: 'mfa', component: () => import('./views/AccountMfaView.vue') },
        { path: 'dashboards', name: 'dashboards', component: () => import('./views/DashboardsView.vue') },
        { path: 'analyses', name: 'analyses', component: () => import('./views/AnalysesView.vue') },
        { path: 'analyses/:id(\\d+)', name: 'analysis', component: () => import('./views/AnalysisView.vue'), props: (r) => ({ id: Number(r.params.id) }) },
        { path: 'dashboards/:id(\\d+)', name: 'dashboard', component: () => import('./views/DashboardView.vue'), props: (r) => ({ id: Number(r.params.id) }) },
        { path: 'recycle', name: 'recycle', component: () => import('./views/RecycleBinView.vue') },
        { path: 'appointments', name: 'appointments', component: () => import('./views/AppointmentsView.vue') },
        { path: 'maintenance', name: 'maintenance', component: () => import('./views/MaintenanceView.vue') },
        { path: 'actionplans', name: 'actionPlans', component: () => import('./views/ActionPlansView.vue') },
        { path: 'nonconformities', name: 'nonconformities', component: () => import('./views/NonconformitiesView.vue') },
        { path: 'legal', name: 'legal', component: () => import('./views/LegalView.vue') },
        { path: 'meters', name: 'meters', component: () => import('./views/RegisterView.vue'), props: { kind: 'meters' } },
        { path: 'basedata', name: 'basedata', component: () => import('./views/RegisterView.vue'), props: { kind: 'basedata' } },
        { path: 'equipment', name: 'equipment', component: () => import('./views/RegisterView.vue'), props: { kind: 'equipment' } },
        { path: 'readings', name: 'readings', component: () => import('./views/ReadingsView.vue') },
        { path: 'notes', name: 'notes', component: () => import('./views/NotesView.vue') },
        { path: 'corrections', name: 'corrections', component: () => import('./views/CorrectionsView.vue') },
        { path: 'alarms', name: 'alarms', component: () => import('./views/AlarmsView.vue') },
        /* tender point 14: "Steuerung" (control points, Steuerungsprotokoll; ?tab=log, ?id=<point>, ?point=<point>) */
        { path: 'operation', name: 'operation', component: () => import('./views/OperationView.vue') },
        { path: 'reports', name: 'reports', component: () => import('./views/ReportsView.vue') },
        /* tender point 07: "Bericht bearbeiten" */
        { path: 'reports/:id(\\d+)/edit', name: 'reportEdit', meta: { navParent: 'reports' }, component: () => import('./views/ReportEditView.vue'), props: (r) => ({ id: Number(r.params.id) }) },
        { path: 'contracts', name: 'contracts', component: () => import('./views/ContractsView.vue') },
        { path: 'costs', name: 'costs', component: () => import('./views/CostsView.vue') },
        { path: 'invoices', name: 'invoices', component: () => import('./views/InvoicesView.vue') },
        { path: 'certificates', name: 'certificates', component: () => import('./views/CertificatesView.vue') },
        { path: 'map', name: 'map', component: () => import('./views/MapView.vue') },
        { path: 'load-figures', name: 'loadFigures', component: () => import('./views/LoadFiguresView.vue') },
        {
          path: 'analyses/row/:row(\\d+)',
          name: 'rowAnalysis',
          component: () => import('./views/AnalysisView.vue'),
          props: (r) => ({ id: 0, row: Number(r.params.row) }),
        },
        { path: 'compare', name: 'compare', component: () => import('./views/CompareView.vue') },
        /* R19: group comparison with the group editor, allocation by area */
        { path: 'group-compare', name: 'groupCompare', component: () => import('./views/GroupCompareView.vue') },
        { path: 'allocations', name: 'allocations', component: () => import('./views/AllocationsView.vue') },
        /* R07: merged series of a meter */
        { path: 'merges', name: 'merges', component: () => import('./views/MergesView.vue') },
        { path: 'admin/users', name: 'adminUsers', component: () => import('./views/AdminUsersView.vue') },
        { path: 'admin/groups', name: 'adminGroups', component: () => import('./views/AdminGroupsView.vue') },
        { path: 'admin/sharing', name: 'adminSharing', component: () => import('./views/AdminSharingView.vue') },
        { path: 'admin/rights', name: 'adminRights', component: () => import('./views/AdminRightsView.vue') },
        /* tender 15 "Rechteübersicht" is the tab "Standort" of "Rechte" since 2026-12-28 */
        { path: 'admin/rights-matrix', name: 'adminRightsMatrix', redirect: { name: 'adminRights' } },
        { path: 'admin/objects/:id(\\d+)?', name: 'adminObjects', component: () => import('./views/AdminObjectsView.vue') },
        { path: 'admin/datasources/:id(\\d+)?', name: 'adminDataSources', component: () => import('./views/AdminDataSourcesView.vue') },
        { path: 'admin/import', name: 'adminImport', component: () => import('./views/AdminImportView.vue') },
        { path: 'admin/services', name: 'adminServices', component: () => import('./views/AdminServicesView.vue') },
        { path: 'admin/co2', name: 'adminCo2', component: () => import('./views/AdminCo2View.vue') },
        /* tender point 16: exports, handover package, scheduled exports, delete organisation (?tab=) */
        { path: 'admin/export', name: 'adminExport', component: () => import('./views/AdminExportView.vue') },
        { path: 'admin/apikeys', name: 'adminApiKeys', component: () => import('./views/AdminApiKeysView.vue') },
        { path: ':pathMatch(.*)*', name: 'notFound', component: () => import('./views/NotFoundView.vue') },
      ],
    },
  ],
})

let restored = false

router.beforeEach(async (to) => {
  /* the embed page brings its own token and must not touch the app's session */
  if (to.meta.embed) return true
  const auth = useAuthStore()
  if (!restored) {
    restored = true
    await auth.restore()
  }
  if (to.meta.public) {
    return auth.isLoggedIn && to.name === 'login' ? { name: 'home' } : true
  }
  if (!auth.isLoggedIn) {
    return { name: 'login', query: to.fullPath !== '/' ? { redirect: to.fullPath } : {} }
  }
  if (auth.mustChangePassword && to.name !== 'password') {
    return { name: 'password' }
  }
  return true
})
