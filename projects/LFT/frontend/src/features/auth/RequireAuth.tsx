import { Navigate, Outlet, useLocation } from 'react-router';
import { Loading } from '../../components/ui/States';
import { useAuth } from './AuthProvider';

export function RequireAuth() {
  const { status } = useAuth();
  const location = useLocation();
  if (status === 'initialising') {
    return (
      <div className="grid h-full place-items-center">
        <Loading label="Restoring session…" />
      </div>
    );
  }
  if (status !== 'authenticated') {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }
  return <Outlet />;
}

/** Login/register are only reachable while signed out. */
export function PublicOnly() {
  const { status } = useAuth();
  if (status === 'initialising') {
    return (
      <div className="grid h-full place-items-center">
        <Loading label="Restoring session…" />
      </div>
    );
  }
  return status === 'authenticated' ? <Navigate to="/" replace /> : <Outlet />;
}
