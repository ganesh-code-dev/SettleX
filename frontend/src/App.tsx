import { Route, Routes } from 'react-router-dom';
import { AppLayout, NotFoundPage, ProtectedRoute, PublicOnlyRoute } from './components/Layout';
import { GroupLayout } from './components/GroupLayout';
import LoginPage from './pages/LoginPage';
import RegisterPage from './pages/RegisterPage';
import DashboardPage from './pages/DashboardPage';
import GroupsPage from './pages/GroupsPage';
import GroupOverviewPage from './pages/GroupOverviewPage';
import MembersPage from './pages/MembersPage';
import ExpensesPage from './pages/ExpensesPage';
import ExpenseFormPage from './pages/ExpenseFormPage';
import BalancesPage from './pages/BalancesPage';
import SettlementsPage from './pages/SettlementsPage';
import AnalyticsPage from './pages/AnalyticsPage';
import ProfilePage from './pages/ProfilePage';

export default function App() {
  return (
    <Routes>
      <Route element={<PublicOnlyRoute />}>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/register" element={<RegisterPage />} />
      </Route>

      <Route element={<ProtectedRoute />}>
        <Route element={<AppLayout />}>
          <Route index element={<DashboardPage />} />
          <Route path="groups" element={<GroupsPage />} />
          <Route path="groups/:groupId" element={<GroupLayout />}>
            <Route index element={<GroupOverviewPage />} />
            <Route path="members" element={<MembersPage />} />
            <Route path="expenses" element={<ExpensesPage />} />
            <Route path="expenses/new" element={<ExpenseFormPage />} />
            <Route path="expenses/:expenseId/edit" element={<ExpenseFormPage />} />
            <Route path="balances" element={<BalancesPage />} />
            <Route path="settlements" element={<SettlementsPage />} />
            <Route path="analytics" element={<AnalyticsPage />} />
          </Route>
          <Route path="profile" element={<ProfilePage />} />
          <Route path="*" element={<NotFoundPage />} />
        </Route>
      </Route>
    </Routes>
  );
}
