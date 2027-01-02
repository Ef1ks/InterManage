import { createBrowserRouter, Navigate, RouterProvider } from 'react-router'

import { AdminAlertsPage } from '@/admin/AdminAlertsPage'
import { AdminHomePage } from '@/admin/AdminHomePage'
import { AdminJobsPage } from '@/admin/AdminJobsPage'
import { AdminLayout } from '@/admin/AdminLayout'
import { AdminLoginPage } from '@/admin/AdminLoginPage'
import { AdminLoginsPage } from '@/admin/AdminLoginsPage'
import { AdminLogsPage } from '@/admin/AdminLogsPage'
import { AdminRequestsPage } from '@/admin/AdminRequestsPage'
import { AdminServerPage } from '@/admin/AdminServerPage'
import { AppErrorPage } from '@/components/AppErrorPage'
import { StoresPage } from '@/features/settings/StoresPage'
import { UsersPage } from '@/features/settings/UsersPage'

const createRouter = () =>
  createBrowserRouter([
    { path: '/logowanie', element: <AdminLoginPage />, errorElement: <AppErrorPage /> },
    {
      element: <AdminLayout />,
      errorElement: <AppErrorPage />,
      children: [
        { path: '/', element: <AdminHomePage /> },
        { path: '/konta', element: <UsersPage /> },
        { path: '/sklepy', element: <StoresPage /> },
        { path: '/alerty', element: <AdminAlertsPage /> },
        { path: '/logi', element: <AdminLogsPage /> },
        { path: '/ruch', element: <AdminRequestsPage /> },
        { path: '/logowania', element: <AdminLoginsPage /> },
        { path: '/zadania-w-tle', element: <AdminJobsPage /> },
        { path: '/serwer', element: <AdminServerPage /> },
        { path: '*', element: <Navigate to="/" replace /> },
      ],
    },
  ])

let router: ReturnType<typeof createRouter> | undefined

/** Panel administratora: osobna aplikacja z tego samego buildu, z własnym logowaniem (hasło + kod z telefonu). */
export function AdminApp() {
  router ??= createRouter()
  return <RouterProvider router={router} />
}
