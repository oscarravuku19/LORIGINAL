import { useEffect, useState, useSyncExternalStore } from 'react';
import { Card, KeyValue } from '../../components/ui/Card';
import { PageHeader } from '../../components/ui/PageHeader';
import { Notice } from '../../components/ui/Notice';
import { StatusBadge } from '../../components/ui/StatusBadge';
import { useAuth } from '../auth/AuthProvider';
import { tokenStore } from '../../lib/tokenStore';
import { env, refreshIntervals } from '../../lib/env';
import { executionStatus } from '../../domain/status';
import { formatUtc } from '../../utils/format';

function useExpiry() {
  const expiresAt = useSyncExternalStore(tokenStore.subscribe, tokenStore.getExpiresAt, tokenStore.getExpiresAt);
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, []);
  return { expiresAt, remaining: Math.max(0, Math.round((expiresAt - now) / 1000)) };
}

export default function SettingsPage() {
  const { user } = useAuth();
  const { expiresAt, remaining } = useExpiry();
  const exec = executionStatus(undefined);
  return (
    <>
      <PageHeader title="Settings" description="Session details and read-only configuration. Trading and risk settings cannot be changed from the frontend." />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card id="profile" title="Profile">
          <dl>
            <KeyValue k="Name" v={user ? `${user.firstName} ${user.lastName}` : '—'} />
            <KeyValue k="Email" v={user?.email ?? '—'} />
            <KeyValue k="Role" v={user?.role ?? '—'} mono />
            <KeyValue k="Account created" v={formatUtc(user?.createdAt)} mono />
          </dl>
        </Card>
        <Card id="session" title="Session">
          <dl>
            <KeyValue k="Access token expires" v={expiresAt ? `${formatUtc(new Date(expiresAt).toISOString(), true)} (${Math.floor(remaining / 60)}m ${remaining % 60}s)` : '—'} mono />
            <KeyValue k="Renewal" v="Automatic, 60 s before expiry (refresh-token rotation)" />
            <KeyValue k="Access token storage" v="Memory only" />
            <KeyValue k="Refresh token storage" v="sessionStorage (this tab only)" />
          </dl>
          <Notice tone="warn" title="Interim token storage" className="mt-3">
            The backend returns tokens in the response body and does not issue HttpOnly cookies. Keeping the refresh token in sessionStorage
            is weaker than an HttpOnly cookie because any script on this origin could read it.
          </Notice>
        </Card>
        <Card id="conn" title="Connections">
          <dl>
            <KeyValue k="Java API base" v={env.apiBaseUrl || 'Same origin (dev proxy → :8080)'} mono />
            <KeyValue k="Python service base" v={env.pythonBaseUrl || 'Disabled'} mono />
            <KeyValue k="Health refresh" v={`${refreshIntervals.health / 1000} s`} mono />
            <KeyValue k="Market status refresh" v={`${refreshIntervals.marketStatus / 1000} s`} mono />
            <KeyValue k="Price refresh" v={`${refreshIntervals.ticks / 1000} s`} mono />
          </dl>
        </Card>
        <Card id="safety" title="Trading safety" actions={<StatusBadge status={exec.status} label="Trade execution" />}>
          <dl>
            <KeyValue k="Trade execution" v="Disabled" />
            <KeyValue k="Manual order entry" v="Not available" />
            <KeyValue k="Risk settings" v="Read-only (no endpoint)" />
            <KeyValue k="Automatic trading activation" v="Not available" />
          </dl>
        </Card>
      </div>
    </>
  );
}
