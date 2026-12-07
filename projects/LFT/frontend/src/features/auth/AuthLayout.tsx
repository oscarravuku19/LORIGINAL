import type { ReactNode } from 'react';
import { ShieldCheck } from 'lucide-react';

export function AuthLayout({ title, subtitle, children }: { title: string; subtitle: string; children: ReactNode }) {
  return (
    <div className="grid min-h-full lg:grid-cols-[1fr_minmax(420px,520px)]">
      <aside className="relative hidden flex-col justify-between border-r border-ink-800 bg-ink-900 p-10 lg:flex">
        <Brand />
        <div className="max-w-md">
          <p className="label-caps text-accent-400">Supervision console</p>
          <p className="mt-3 text-2xl font-semibold leading-snug text-ink-50">
            LFT runs the analysis. You supervise what it sees, decides and does.
          </p>
          <ul className="mt-6 space-y-2 text-[13px] text-ink-300">
            <li>Market data, analysis output and service health in one place.</li>
            <li>Read-only. No order entry, no manual charting, no risk overrides.</li>
            <li>Every unavailable metric is labelled, never estimated.</li>
          </ul>
        </div>
        <p className="flex items-center gap-2 text-[11.5px] text-ink-500">
          <ShieldCheck aria-hidden className="size-3.5" /> Trade execution is disabled in this release.
        </p>
      </aside>
      <main className="flex flex-col justify-center px-6 py-12 sm:px-12">
        <div className="mb-8 lg:hidden">
          <Brand />
        </div>
        <h1 className="text-xl font-semibold text-ink-50">{title}</h1>
        <p className="mt-1 text-[13px] text-ink-400">{subtitle}</p>
        <div className="mt-6">{children}</div>
      </main>
    </div>
  );
}

export function Brand({ compact = false }: { compact?: boolean }) {
  return (
    <div className="flex items-center gap-2.5">
      <svg aria-hidden viewBox="0 0 32 32" className="size-7 shrink-0">
        <rect width="32" height="32" rx="6" fill="#13161a" stroke="#252a31" />
        <path d="M8 22V10M8 22h7M18 22V10h6M18 16h5" stroke="#4fb0a1" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round" fill="none" />
      </svg>
      {!compact && (
        <div className="leading-tight">
          <p className="text-[13px] font-semibold tracking-wide text-ink-50">LORIGINAL</p>
          <p className="text-[10.5px] tracking-[0.14em] text-ink-400">FOREX TRADER</p>
        </div>
      )}
    </div>
  );
}
