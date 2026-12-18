import { Navigate, Route, Routes } from 'react-router'
import { useAuth } from './auth/AuthContext'
import { Shell } from './components/Shell'
import { Orb } from './components/ui'
import { AssistantPage } from './pages/Assistant'
import { ComingSoonPage, MorePage, features } from './pages/ComingSoon'
import { DashboardPage } from './pages/Dashboard'
import { SettingsPage } from './pages/Settings'
import { SignInPage } from './pages/SignIn'
import { ActivityPage, DevicesPage, DocumentsPage, MemoryPage, TasksPage } from './pages/Workspace'

export function App() {
  const { status } = useAuth()

  if (status === 'loading') {
    return (
      <div className="auth">
        <Orb size={96} label="Loading OrbitAI" />
      </div>
    )
  }
  if (status === 'signedOut') return <SignInPage />

  return (
    <Routes>
      <Route element={<Shell />}>
        <Route index element={<DashboardPage />} />
        <Route path="assistant" element={<AssistantPage />} />
        <Route path="assistant/:id" element={<AssistantPage />} />
        <Route path="memory" element={<MemoryPage />} />
        <Route path="tasks" element={<TasksPage />} />
        <Route path="research" element={<DocumentsPage />} />
        <Route path="agents" element={<ActivityPage />} />
        <Route path="devices" element={<DevicesPage />} />
        {Object.entries(features)
          .filter(([path]) => path === 'voice')
          .map(([path, feature]) => (
            <Route key={path} path={path} element={<ComingSoonPage feature={feature} />} />
          ))}
        <Route path="settings" element={<SettingsPage />} />
        <Route path="more" element={<MorePage />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  )
}
